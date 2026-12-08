package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiGenerationRecipe
import com.example.chatbar.domain.image.NovelAiHistoryFoldType
import com.example.chatbar.domain.image.NovelAiImageStorage
import com.example.chatbar.ui.imageprompt.NovelAiHistoryFilterPolicy
import com.example.chatbar.ui.imageprompt.foldHistoryImages
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NovelAiHistoryIndexStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun reconcilesOnlyChangedFilesAndDropsDeletedRows() = runBlocking {
        val index = NovelAiHistoryIndexStore(File(temp.newFolder(), "history.sqlite"))
        val first = stamp(1)
        val changed = stamp(2)
        val calls = mutableListOf<String>()
        try {
            index.reconcile(mapOf("1" to first, "2" to first)) { id ->
                calls += id
                entry(id.toInt()) to first
            }
            assertEquals(listOf("1", "2"), calls)
            calls.clear()
            index.reconcile(mapOf("1" to first, "2" to changed, "3" to first)) { id ->
                calls += id
                entry(id.toInt()) to if (id == "2") changed else first
            }
            assertEquals(listOf("2", "3"), calls)
            index.reconcile(mapOf("1" to first, "2" to changed)) { error("unchanged file was decoded") }
            assertEquals(listOf("2", "1"), index.recent(12).map { it.id })
        } finally {
            index.reset()
        }
    }

    @Test fun repositoryRebuildsCorruptCacheAndObservesExternalWritesAndRecovery() = runBlocking {
        val root = temp.newFolder()
        val file = File(root, "history.sqlite").apply { writeText("broken SQLite bytes".repeat(300)) }
        val context = object : ContextWrapper(null) { override fun getFilesDir() = root }
        val storage = JsonFileStorage(context)
        val repo = NovelAiStudioRepository(storage, NovelAiImageStorage(context), file)
        val entity = "novelai_generation_history"
        val serializer = NovelAiGenerationHistoryEntry.serializer()
        repo.saveHistory(entry(1))
        assertEquals(listOf("1"), repo.observeRecentHistory(12).first().map { it.id })
        repo.saveHistory(entry(2))
        assertEquals(listOf("2", "1"), repo.queryHistory().entries.map { it.id })
        val replacement = entry(2).copy(recipe = NovelAiGenerationRecipe(basePrompt = "vivid sky"))
        storage.saveEntityUncached(entity, "2", replacement, serializer)
        assertEquals(listOf("2"), repo.queryHistory("VIVID").entries.map { it.id })
        val jsonFile = File(root, "entities/$entity/2.json")
        val oldTime = jsonFile.lastModified()
        // Simulate a recovery retaining the previous size and last-modified timestamp.
        jsonFile.writeText(jsonFile.readText().replace("vivid", "quiet"))
        assertTrue(jsonFile.setLastModified(oldTime))
        storage.invalidateRecoveredEntities(setOf(entity))
        assertEquals(listOf("2"), repo.queryHistory("quiet").entries.map { it.id })
        assertEquals("quiet sky", repo.loadHistory("2")?.recipe?.basePrompt)
        repo.deleteHistory("1")
        assertEquals(listOf("2"), repo.queryHistory().entries.map { it.id })
        repo.clearHistory()
        assertTrue(repo.queryHistory().entries.isEmpty())
    }

    @Test fun sendsExistingRecentBeforeReconcilingExternalAddition() = runBlocking {
        val root = temp.newFolder()
        val storage = storage(root)
        val file = File(root, "history.sqlite")
        seedIndex(storage, file, (1..20).map(::entry))
        storage.saveEntityUncached(ENTITY, "21", entry(21), SERIALIZER)

        val repo = repository(root, file)
        // The fresh process has no write signal. Disk is ahead of its saved projection.
        val snapshots = withTimeout(10_000L) { repo.observeRecentHistory(12).take(2).toList() }
        assertEquals((20 downTo 9).map(Int::toString), snapshots[0].map { it.id })
        assertEquals((21 downTo 10).map(Int::toString), snapshots[1].map { it.id })
    }

    @Test fun coldIndexPublishesLatestModifiedTwentyBeforeReadingOlderFiles() = runBlocking {
        val index = NovelAiHistoryIndexStore(File(temp.newFolder(), "history.sqlite"))
        val mutex = Mutex()
        val calls = mutableListOf<Int>()
        var firstPublication = emptyList<String>()
        try {
            val files = (1..280).associate { it.toString() to stamp(it.toLong()) }
            index.reconcile(files, mutex, onPriorityIndexed = {
                assertFalse(mutex.isLocked)
                assertEquals((280 downTo 261).toList(), calls)
                firstPublication = index.recent(12).map { it.id }
            }) { id ->
                val number = id.toInt()
                calls += number
                entry(number) to files.getValue(id)
            }
            assertEquals((280 downTo 269).map(Int::toString), firstPublication)
            assertEquals(280, calls.size)
            assertEquals(280, index.query().entries.size)
        } finally {
            index.reset()
        }
    }

    @Test fun fingerprintHitSkipsRecordStatsAndReplacementAndRecoveryInvalidateIt() = runBlocking {
        val root = temp.newFolder()
        val external = storage(root)
        val file = File(root, "history.sqlite")
        seedIndex(external, file, listOf(entry(1), entry(2)))
        val repo = repository(root, file)
        assertFalse(repo.refreshHistoryIndex(verifyDirectory = true))

        val directory = File(root, "entities/$ENTITY")
        val record = File(directory, "2.json")
        val priorTime = Files.getLastModifiedTime(record.toPath())
        val priorDirTime = directory.lastModified()
        val replacement = File(directory, ".replacement").apply {
            writeText(record.readText().replace("group 2", "red sky"))
        }
        Files.setLastModifiedTime(replacement.toPath(), priorTime)
        Files.move(replacement.toPath(), record.toPath(), StandardCopyOption.REPLACE_EXISTING)
        Files.setLastModifiedTime(directory.toPath(), FileTime.fromMillis(priorDirTime + 2_000))
        assertTrue(repo.refreshHistoryIndex(verifyDirectory = true))
        assertEquals(listOf("2"), repo.queryHistory("red sky").entries.map { it.id })

        external.saveEntityUncached(ENTITY, "3", entry(3), SERIALIZER)
        assertTrue(repo.refreshHistoryIndex(verifyDirectory = true))
        assertTrue(File(directory, "1.json").delete())
        assertTrue(repo.refreshHistoryIndex(verifyDirectory = true))
        assertEquals(listOf("3", "2"), repo.queryHistory().entries.map { it.id })
        assertFalse(repo.refreshHistoryIndex(verifyDirectory = true))

        repo.invalidateHistoryIndex()
        repo.warmRecentFromExistingIndex()
        assertNull(repo.cachedRecentHistory.value)
        assertTrue(repo.refreshHistoryIndex(verifyDirectory = true))
        assertEquals(listOf("3", "2"), repo.cachedRecentHistory.value?.map { it.id })
    }

    @Test fun warmupMovesLegacyIndexWithoutScanningJson() = runBlocking {
        val root = temp.newFolder()
        val legacy = File(root, "cache/history.sqlite")
        val target = File(root, "no_backup/history.sqlite")
        seedIndex(storage(root), legacy, listOf(entry(1)))
        // A new record must not appear until the separate reconciliation runs.
        storage(root).saveEntityUncached(ENTITY, "2", entry(2), SERIALIZER)
        val repo = repository(root, target, legacy)
        repo.warmRecentFromExistingIndex()
        assertFalse(legacy.exists())
        assertTrue(target.isFile)
        assertEquals(listOf("1"), repo.cachedRecentHistory.value?.map { it.id })
        assertTrue(repo.refreshHistoryIndex(verifyDirectory = true))
        assertEquals(listOf("2", "1"), repo.cachedRecentHistory.value?.map { it.id })
    }

    @Test(timeout = 35_000) fun fiveThousandRowsLimitRecentQueryAndFoldOnWorker() = runBlocking {
        val index = NovelAiHistoryIndexStore(File(temp.newFolder(), "history.sqlite"))
        try {
            val stamp = stamp(1)
            val files = (1..5_000).associate { it.toString() to stamp }
            index.reconcile(files) { id -> entry(id.toInt()) to stamp }
            index.reconcile(files) { error("stable index decoded a JSON record") }
            assertEquals((5_000 downTo 4_989).map(Int::toString), index.recent(12).map { it.id })
            val albums = withContext(Dispatchers.Default) {
                val records = index.query("group", NovelAiHistoryFoldType.BASE)
                val images = NovelAiHistoryFilterPolicy.filterSummaries(records.entries, null, checkActive = { ensureActive() })
                foldHistoryImages(images, NovelAiHistoryFoldType.BASE, records.fingerprints) { ensureActive() }
            }
            assertEquals(5_000, albums.sumOf { it.images.size })
            assertEquals("5000", albums.first().cover.entry.id)
        } finally {
            index.reset()
        }
    }

    private fun stamp(tick: Long) = JsonFileStorage.FileStamp(300, FileTime.fromMillis(tick), "synthetic")

    private fun context(root: File) = object : ContextWrapper(null) { override fun getFilesDir() = root }

    private fun storage(root: File) = JsonFileStorage(context(root))

    private fun repository(root: File, file: File, legacy: File? = null) =
        NovelAiStudioRepository(storage(root), NovelAiImageStorage(context(root)), file, legacy)

    private suspend fun seedIndex(storage: JsonFileStorage, file: File, entries: List<NovelAiGenerationHistoryEntry>) {
        storage.saveAllUncached(ENTITY, entries.associateBy { it.id }, SERIALIZER)
        val directory = storage.entityDirectorySnapshot(ENTITY)
        val store = NovelAiHistoryIndexStore(file)
        try {
            store.reconcile(storage.entityFileStamps(ENTITY, directory.ids)) {
                storage.loadEntityWithStamp(ENTITY, it, SERIALIZER)
            }
            store.writeFingerprint(directory.fingerprint)
        } finally {
            store.close()
        }
    }

    private companion object {
        const val ENTITY = "novelai_generation_history"
        val SERIALIZER = NovelAiGenerationHistoryEntry.serializer()
    }

    private fun entry(number: Int) = NovelAiGenerationHistoryEntry(
        id = number.toString(),
        images = listOf(NovelAiGenerationHistoryImage("$number.png", number.toLong())),
        recipe = NovelAiGenerationRecipe(basePrompt = "group ${number % 20}"),
        createdAt = number.toLong()
    )
}
