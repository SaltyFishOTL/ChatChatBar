package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.local.entity.SaveSlotImagePolicy
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real package transactions, synthetic inputs and a private filesDir; no codec or live data. */
class SaveSlotPartialCleanupTest {
    @get:Rule val temporary = TemporaryFolder(File(System.getProperty("java.io.tmpdir")).canonicalFile)

    private fun context(root: File): Context = object : ContextWrapper(null) {
        override fun getFilesDir(): File = root
        override fun getCacheDir(): File = File(root, "cache").also { it.mkdirs() }
        override fun getApplicationContext(): Context = this
    }

    private fun slot(id: String = "slot") = SaveSlot(
        id = id, sessionId = "source", name = "synthetic", playerSetting = "keep setting", createdAt = 1
    )

    private suspend fun create(store: SaveSlotPackageStorage, id: String = "slot") = store.createPackage(
        slot(id), SaveSlotImagePolicy.NONE, false,
        messageSource = { emit -> emit(message()) }, ragSource = {}, voices = emptyList()
    )

    private fun message() = ChatMessage(
        id = "message", sessionId = "source", role = MessageRole.USER,
        content = "keep original body", createdAt = 1, updatedAt = 1
    )

    private fun parts(root: File) = File(root, "save_slot_packages").listFiles().orEmpty().filter { it.extension == "part" }

    private fun packageFile(root: File, slot: SaveSlot) = File(root, "save_slot_packages/${requireNotNull(slot.packageRef).fileName}")

    private suspend fun assertReadable(store: SaveSlotPackageStorage, root: File, slot: SaveSlot) {
        // Verify real ZIP bytes/CRC independently of Android's mocked unit-test APIs.
        ZipFile(packageFile(root, slot)).use { zip ->
            for (entry in zip.entries().asSequence()) {
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                assertEquals(entry.crc, CRC32().apply { update(bytes) }.value)
            }
        }
        store.openReader(slot).use { reader ->
            reader.validate()
            val rows = mutableListOf<ChatMessage>()
            reader.streamMessages("target") { rows += it }
            assertEquals(listOf(message().copy(sessionId = "target")), rows)
        }
        assertEquals("keep setting", slot.playerSetting)
    }

    @Test fun importSurvivesCleanupAfterStagingClosesAcrossCanonicalRootAliases(): Unit = runBlocking {
        val sourceRoot = temporary.newFolder()
        val source = SaveSlotPackageStorage(context(sourceRoot))
        val original = create(source)
        val before = packageFile(sourceRoot, original).readBytes()
        val destination = temporary.newFolder()
        File(destination, "alias").mkdir()
        val importer = SaveSlotPackageStorage(context(destination))
        val cleaner = SaveSlotPackageStorage(context(File(destination, "alias/..")))
        var reachedClosedStage = false
        var stagePath: File? = null
        val imported = importer.importPackage(before.inputStream(), "target") { name ->
            val staged = parts(destination).single()
            stagePath = staged
            // Windows also permits deletion here: both staging and manifest streams are closed.
            ZipFile(staged).use { assertNotNull(it.getEntry("manifest.json")) }
            reachedClosedStage = true
            cleaner.cleanupPartialFiles()
            assertTrue("Cleanup must retain an active, closed import stage", staged.isFile)
            name
        }.slot
        assertTrue(reachedClosedStage)
        assertReadable(importer, destination, imported)
        assertArrayEquals(before, packageFile(sourceRoot, original).readBytes())
        assertTrue(parts(destination).isEmpty())
        val retiredPath = requireNotNull(stagePath)
        retiredPath.writeText("later abandoned import")
        cleaner.cleanupPartialFiles()
        assertFalse("Successful publication must release the stage", retiredPath.exists())
    }

    @Test fun cleanupKeepsCompleteDotPrefixedArchivesAndOtherFilesButRetiresAbandonedParts(): Unit = runBlocking {
        val root = temporary.newFolder()
        val store = SaveSlotPackageStorage(context(root))
        val complete = create(store, ".opaque-archive")
        val before = packageFile(root, complete).readBytes()
        val abandoned = File(root, "save_slot_packages/.interrupted.part").apply { writeText("crash residue") }
        val hidden = File(root, "save_slot_packages/.unrelated").apply { writeText("keep hidden file") }
        val ordinary = File(root, "save_slot_packages/ordinary.txt").apply { writeText("keep ordinary file") }
        store.cleanupPartialFiles()
        assertTrue("A complete package is not a partial file", packageFile(root, complete).isFile)
        assertArrayEquals(before, packageFile(root, complete).readBytes())
        assertFalse(abandoned.exists())
        assertEquals("keep hidden file", hidden.readText())
        assertEquals("keep ordinary file", ordinary.readText())
        assertReadable(store, root, complete)
    }

    @Test fun cleanupDuringOpenCreateKeepsBothActiveWritersAndRetiresOnlyOrphan(): Unit = runBlocking {
        val root = temporary.newFolder()
        val writer = SaveSlotPackageStorage(context(root))
        val other = SaveSlotPackageStorage(context(root))
        val reached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstStage: File? = null
        val first = async(Dispatchers.IO) {
            writer.createPackage(slot("first"), SaveSlotImagePolicy.NONE, false, {
                firstStage = parts(root).single()
                reached.complete(Unit)
                release.await()
                it(message())
            }, {}, emptyList())
        }
        try {
            withTimeout(5_000) { reached.await() }
            val live = parts(root).single()
            val orphan = File(root, "save_slot_packages/unused.part").apply { writeText("orphan") }
            val second = other.createPackage(slot("second"), SaveSlotImagePolicy.NONE, false, {
                assertEquals(3, parts(root).size)
                other.cleanupPartialFiles()
                assertFalse(orphan.exists())
                assertTrue("An unrelated active writer must survive", live.isFile)
                assertEquals(2, parts(root).size)
                it(message())
            }, {}, emptyList())
            assertReadable(other, root, second)
        } finally {
            release.complete(Unit)
        }
        assertReadable(writer, root, first.await())
        assertTrue(parts(root).isEmpty())
        val released = requireNotNull(firstStage)
        released.writeText("later abandoned create")
        other.cleanupPartialFiles()
        assertFalse("Successful create must release its stage", released.exists())
    }

    @Test fun failedAndCancelledCreateReleaseTheirOwnPartWithoutDeletingPublishedArchive(): Unit = runBlocking {
        val root = temporary.newFolder()
        val store = SaveSlotPackageStorage(context(root))
        val published = create(store, "published")
        val before = packageFile(root, published).readBytes()
        var failedPart: File? = null
        val failed = runCatching {
            store.createPackage(slot("failure"), SaveSlotImagePolicy.NONE, false, {
                failedPart = parts(root).single()
                throw IOException("synthetic writer failure")
            }, {}, emptyList())
        }.exceptionOrNull()
        assertTrue(failed is IOException)
        val failurePath = requireNotNull(failedPart)
        assertFalse(failurePath.exists())
        // A leaked active lease would incorrectly protect a later crash remnant at this path.
        failurePath.writeText("later abandoned residue")
        store.cleanupPartialFiles()
        assertFalse(failurePath.exists())

        val captured = CompletableDeferred<File>()
        val job = async(Dispatchers.IO) {
            store.createPackage(slot("cancelled"), SaveSlotImagePolicy.NONE, false, {
                captured.complete(parts(root).single())
                awaitCancellation()
            }, {}, emptyList())
        }
        val cancelledPath = withTimeout(5_000) { captured.await() }
        job.cancelAndJoin()
        assertFalse(cancelledPath.exists())
        cancelledPath.writeText("later abandoned residue")
        store.cleanupPartialFiles()
        assertFalse(cancelledPath.exists())
        assertArrayEquals(before, packageFile(root, published).readBytes())
        assertReadable(store, root, published)
    }

    @Test fun failedImportReleasesStageAndKeepsOtherRootAndOriginalInput(): Unit = runBlocking {
        val root = temporary.newFolder()
        val store = SaveSlotPackageStorage(context(root))
        val original = create(store)
        val before = packageFile(root, original).readBytes()
        val target = temporary.newFolder()
        val importer = SaveSlotPackageStorage(context(target))
        var stage: File? = null
        val input = object : InputStream() {
            override fun read(): Int = error("buffered read expected")
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                stage = parts(target).single()
                throw IOException("synthetic input failure")
            }
        }
        val failure = runCatching { importer.importPackage(input, "target") { it } }.exceptionOrNull()
        assertTrue(failure is IOException)
        val failedPath = requireNotNull(stage)
        assertFalse(failedPath.exists())
        failedPath.writeText("abandoned import")
        importer.cleanupPartialFiles()
        assertFalse(failedPath.exists())
        assertArrayEquals(before, packageFile(root, original).readBytes())
        assertReadable(store, root, original)
    }

    @Test fun normalImportRetainsOriginalImageBytesAndMessageReferences(): Unit = runBlocking {
        val root = temporary.newFolder()
        val image = File(root, "synthetic.png").apply {
            writeBytes(Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a9WQAAAAASUVORK5CYII="))
        }
        val before = image.readBytes()
        val store = SaveSlotPackageStorage(context(root))
        val row = message().copy(images = listOf(image.absolutePath))
        val original = store.createPackage(slot(), SaveSlotImagePolicy.ORIGINAL, false,
            { it(row) }, {}, emptyList())
        val exported = ByteArrayOutputStream().also { store.export(original, it) }.toByteArray()
        val targetRoot = temporary.newFolder()
        val target = SaveSlotPackageStorage(context(targetRoot))
        val imported = target.importPackage(exported.inputStream(), "target") { it }.slot
        target.cleanupPartialFiles()
        target.openReader(imported).use { reader ->
            reader.validate()
            val rows = mutableListOf<ChatMessage>()
            reader.streamMessages("target") { rows += it }
            assertEquals(row.content, rows.single().content)
            assertArrayEquals(before, File(rows.single().images.single()).readBytes())
        }
        assertArrayEquals(before, image.readBytes())
    }

    @Test fun cancelledAndRejectedImportReleaseOnlyTheirStagesWhileAnotherWriterRemainsActive(): Unit = runBlocking {
        val sourceRoot = temporary.newFolder()
        val source = SaveSlotPackageStorage(context(sourceRoot))
        val original = create(source)
        val input = packageFile(sourceRoot, original).readBytes()
        val root = temporary.newFolder()
        val store = SaveSlotPackageStorage(context(root))
        val reached = CompletableDeferred<File>()
        val release = CompletableDeferred<Unit>()
        val writer = async(Dispatchers.IO) {
            store.createPackage(slot("active"), SaveSlotImagePolicy.NONE, false, {
                reached.complete(parts(root).single())
                release.await()
                it(message())
            }, {}, emptyList())
        }
        try {
            val active = withTimeout(5_000) { reached.await() }
            for (cancel in listOf(true, false)) {
                var importStage: File? = null
                val failure = runCatching {
                    store.importPackage(input.inputStream(), "target") {
                        importStage = parts(root).single { file -> file != active }
                        if (cancel) throw CancellationException("synthetic import cancellation")
                        "" // Validation must still reject an empty archive name.
                    }
                }.exceptionOrNull()
                if (cancel) assertTrue(failure is CancellationException)
                else assertTrue(failure is IllegalArgumentException)
                val failed = requireNotNull(importStage)
                assertFalse(failed.exists())
                failed.writeText("later abandoned import")
                store.cleanupPartialFiles()
                assertFalse(failed.exists())
                assertTrue(active.isFile)
                assertFalse(writer.isCompleted)
            }
        } finally {
            release.complete(Unit)
        }
        assertReadable(store, root, writer.await())
        assertArrayEquals(input, packageFile(sourceRoot, original).readBytes())
    }

    @Test fun activeWriterDoesNotProtectSameNamedOrphanInAnotherRoot(): Unit = runBlocking {
        val root = temporary.newFolder()
        val otherRoot = temporary.newFolder()
        val store = SaveSlotPackageStorage(context(root))
        val cleaner = SaveSlotPackageStorage(context(otherRoot))
        val reached = CompletableDeferred<File>()
        val release = CompletableDeferred<Unit>()
        val writer = async(Dispatchers.IO) {
            store.createPackage(slot(), SaveSlotImagePolicy.NONE, false, {
                reached.complete(parts(root).single())
                release.await()
                it(message())
            }, {}, emptyList())
        }
        try {
            val active = withTimeout(5_000) { reached.await() }
            val orphan = File(otherRoot, "save_slot_packages/${active.name}").apply { writeText("other-root residue") }
            cleaner.cleanupPartialFiles()
            assertFalse(orphan.exists())
            assertTrue(active.isFile)
        } finally {
            release.complete(Unit)
        }
        assertReadable(store, root, writer.await())
    }

    @Test fun realV8PackageAndLegacyRestorePersistThinkingOverrideAcrossSessionReopen(): Unit = runBlocking {
        val sourceRoot = temporary.newFolder()
        val restoreRoot = temporary.newFolder()
        val sourceStore = SaveSlotPackageStorage(context(sourceRoot))
        val restoreStore = SaveSlotPackageStorage(context(restoreRoot))

        // 1. Create and export a real schemaVersion=8 ZIP package carrying thinkingOverride="off".
        val v8Base = slot("v8-thinking").copy(thinkingOverride = "off")
        val packaged = sourceStore.createPackage(
            v8Base, SaveSlotImagePolicy.NONE, false,
            messageSource = { emit -> emit(message()) }, ragSource = {}, voices = emptyList()
        )
        assertEquals(8, packaged.schemaVersion)
        assertNotNull(packaged.packageRef)
        assertEquals("off", packaged.thinkingOverride)

        val exportedBytes = ByteArrayOutputStream().also { sourceStore.export(packaged, it) }.toByteArray()
        val imported = restoreStore.importPackage(exportedBytes.inputStream(), "target") { "v8-thinking" }.slot
        assertEquals(8, imported.schemaVersion)
        assertNotNull(imported.packageRef)
        assertEquals("off", imported.thinkingOverride)
        assertReadable(restoreStore, restoreRoot, imported)

        // Persist restored session settings and verify reopening via a fresh ChatRepository reads back "off".
        val repoContext = context(restoreRoot)
        val initialSession = com.example.chatbar.data.local.entity.ChatSession.create("card-1", "会话")
            .copy(id = "target", thinkingOverride = "on")
        val repo1 = com.example.chatbar.data.repository.ChatRepository(
            com.example.chatbar.data.local.JsonFileStorage(repoContext)
        )
        repo1.createSession(initialSession)
        repo1.updateSession(
            com.example.chatbar.ui.chat.applySaveSlotSessionSettings(initialSession, imported, imported.chatBackground),
            restoreNarrativeMode = true
        )
        val reopenedAfterV8 = com.example.chatbar.data.repository.ChatRepository(
            com.example.chatbar.data.local.JsonFileStorage(repoContext)
        ).getSession("target")
        assertEquals("off", reopenedAfterV8?.thinkingOverride)

        // 2. Restore a legacy inline JSON save without thinkingOverride -> resets back to null (follow model) across reopen.
        val legacyJson = """{"id":"legacy-1","sessionId":"target","name":"旧档","createdAt":100}"""
        val legacySlot = SaveSlotJsonTransfer.read(legacyJson.byteInputStream())
        assertNull(legacySlot.thinkingOverride)
        val repo2 = com.example.chatbar.data.repository.ChatRepository(
            com.example.chatbar.data.local.JsonFileStorage(repoContext)
        )
        val currentSession = requireNotNull(repo2.getSession("target"))
        repo2.updateSession(
            com.example.chatbar.ui.chat.applySaveSlotSessionSettings(currentSession, legacySlot, legacySlot.chatBackground),
            restoreNarrativeMode = true
        )
        val reopenedAfterLegacy = com.example.chatbar.data.repository.ChatRepository(
            com.example.chatbar.data.local.JsonFileStorage(repoContext)
        ).getSession("target")
        assertNull(reopenedAfterLegacy?.thinkingOverride)
    }
}
