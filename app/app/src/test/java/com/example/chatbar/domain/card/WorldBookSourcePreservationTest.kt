package com.example.chatbar.domain.card

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.local.entity.WorldBookEntry
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.WorldBookRepository
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Source identity only; unknown-field preservation has its own regressions. */
class WorldBookSourcePreservationTest {
    @get:Rule val temp = TemporaryFolder()

    private inner class Fixture(
        childKey: String? = "child-world-source", childVersion: Int? = 7,
        parentKey: String? = "parent-card-source", parentVersion: Int? = 3
    ) {
        val root = temp.newFolder()
        val storage = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = root })
        val cards = CharacterRepository(storage)
        val books = WorldBookRepository(storage)
        val embedded = WorldBook("legacy", "Synthetic book",
            entries = listOf(WorldBookEntry("entry", content = "Synthetic known body")),
            sourcePresetKey = childKey, sourcePresetVersion = childVersion, createdAt = 1, updatedAt = 1)
        val originalCard = CharacterCard("card", "Synthetic card", characterBook = embedded,
            boundWorldBookId = embedded.id, sourcePresetKey = parentKey,
            sourcePresetVersion = parentVersion, createdAt = 1, updatedAt = 1)
        suspend fun seed() { cards.save(originalCard) }
        suspend fun migrate() { WorldBookMigration(storage, cards, books).run() }
        suspend fun resultId() = cards.getById("card", requireReadable = true)!!.worldBookIds.single()
        suspend fun result() = books.getById(resultId(), requireReadable = true)!!
        fun bookFile(id: String = "legacy") = File(root, "entities/world_books/$id.json")
        suspend fun standalone(key: String?, version: Int?): ByteArray {
            books.save(embedded.copy(sourcePresetKey = key, sourcePresetVersion = version))
            return bookFile().readBytes()
        }
    }

    private suspend fun checkEntryIds(
        key: String = "K", version: Int? = 2, body: String = "Original", explicit: Boolean = true,
        inherit: Boolean = false, parentVersion: Int? = 3,
        inheritedLocal: String? = null, localVersion: Int? = parentVersion, blank: Boolean = false, sameEntry: Boolean = false, otherId: Boolean = false
    ) {
        val f = if (inherit) Fixture(childKey = if (blank) " " else null, childVersion = null, parentKey = "P", parentVersion = parentVersion)
            else Fixture(childKey = "K", childVersion = 2)
        val embedded = f.embedded.copy(entries = listOf(WorldBookEntry("inline", content = "Original", constant = true)))
        val local = embedded.copy(sourcePresetKey = if (inherit) inheritedLocal else key,
            sourcePresetVersion = if (inherit) localVersion.takeIf { inheritedLocal != null } else version,
            entries = listOf(embedded.entries.single().copy(id = if (sameEntry) "inline" else "local", content = body)))
        val card = f.originalCard.copy(characterBook = if (otherId) embedded.copy(id = "other") else embedded,
            worldBookIds = if (explicit) listOf(local.id) else emptyList(),
            boundWorldBookId = if (explicit) null else embedded.id)
        f.books.save(local)
        val original = f.bookFile().readBytes()
        val persisted = f.books.getById(local.id, requireReadable = true)!!
        fun cold() = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = f.root })
        suspend fun bindings(): List<WorldBook> {
            val disk = cold()
            val migrated = CharacterRepository(disk).getById(card.id, requireReadable = true)!!
            assertNull(migrated.characterBook)
            assertNull(migrated.boundWorldBookId)
            val books = WorldBookRepository(disk)
            return migrated.worldBookIds.map { books.getById(it, requireReadable = true)!! }
        }
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        fun prompt(books: List<WorldBook>) = engine.buildWorldBookPrompt(
            engine.evaluateAll(books.distinctBy { it.id }, emptyList()), "Synthetic", "Player")
        val equivalent = explicit && !otherId && key == "K" && version == 2 && body == "Original" &&
            (!inherit || inheritedLocal == null || (inheritedLocal == "P" && localVersion == parentVersion))
        val prompts = mutableListOf<String>()
        val snapshots = List(3) { round ->
            // First migration, retry from the old card, then a normalized cold start.
            if (round < 2) CharacterRepository(cold()).save(card)
            val disk = cold()
            WorldBookMigration(disk, CharacterRepository(disk), WorldBookRepository(disk)).run()
            assertArrayEquals(original, f.bookFile().readBytes())
            val selected = bindings()
            prompts += prompt(selected)
            val stored = WorldBookRepository(cold())
            stored.initialize()
            selected to stored.getAll().size
        }
        val (first, count) = snapshots.first()
        assertTrue(snapshots.all { it == snapshots.first() })
        if (equivalent) {
            WorldBookRepository(cold()).save(local.copy(entries = listOf(local.entries.single().copy(content = "Edited"))))
            prompts += prompt(bindings())
            assertEquals(listOf("Original", "Original", "Original", "Edited"), prompts)
            assertEquals(listOf(persisted), first)
            assertEquals(1, count)
        } else {
            assertEquals(2, count)
            assertEquals(if (explicit) 2 else 1, first.size)
            if (explicit) assertEquals(persisted, first.first())
            assertNotEquals(local.id, first.last().id)
            assertEquals(if (inherit) "P" else "K", first.last().sourcePresetKey)
            assertEquals(if (inherit) parentVersion else 2, first.last().sourcePresetVersion)
            assertEquals("Original", first.last().entries.single().content)
        }
    }

    @Test fun inheritedDifferentBookId(): Unit = runBlocking {
        checkEntryIds(inherit = true, inheritedLocal = "P", otherId = true)
    }
    @Test fun inheritedSameEntryDifferentSource(): Unit = runBlocking {
        checkEntryIds(inherit = true, inheritedLocal = "Q", sameEntry = true)
    }
    @Test fun inheritedSource(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "P") }
    @Test fun inheritedNoVersion(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "P", parentVersion = null) }
    @Test fun inheritedBlank(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "P", blank = true) }
    @Test fun inheritedOtherSource(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "Q") }
    @Test fun inheritedOtherVersion(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "P", localVersion = 2) }
    @Test fun inheritedOtherBody(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "P", body = "Local") }
    @Test fun inheritedLegacyOnly(): Unit = runBlocking { checkEntryIds(inherit = true, inheritedLocal = "P", explicit = false) }
    @Test fun entryIdsBeforeParentInheritance(): Unit = runBlocking { checkEntryIds(inherit = true) }
    @Test fun entryIdsOnlyInjectOnce(): Unit = runBlocking { checkEntryIds() }
    @Test fun entryIdsDifferentSource(): Unit = runBlocking { checkEntryIds(key = "other") }
    @Test fun entryIdsDifferentVersion(): Unit = runBlocking { checkEntryIds(version = 1) }
    @Test fun entryIdsMissingVersion(): Unit = runBlocking { checkEntryIds(version = null) }
    @Test fun entryIdsDifferentBody(): Unit = runBlocking { checkEntryIds(body = "Different") }
    @Test fun entryIdsLegacyBindingOnly(): Unit = runBlocking { checkEntryIds(explicit = false) }

    private suspend fun checkExplicitBinding(
        standaloneVersion: Int?, embeddedVersion: Int?, legacy: String? = null, standalone: Boolean = true
    ) {
        val f = Fixture(childKey = "K", childVersion = embeddedVersion)
        val id = f.embedded.id
        val original = if (standalone) f.standalone("K", standaloneVersion) else null
        val card = f.originalCard.copy(worldBookIds = listOf(id), boundWorldBookId = legacy)
        f.cards.save(card)
        fun cold() = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = f.root })
        suspend fun migrateCold() {
            val disk = cold()
            WorldBookMigration(disk, CharacterRepository(disk), WorldBookRepository(disk)).run()
        }
        suspend fun readBindings(): List<WorldBook> {
            val disk = cold()
            val current = CharacterRepository(disk).getById(card.id, requireReadable = true)!!
            assertNull(current.characterBook)
            assertNull(current.boundWorldBookId)
            val books = WorldBookRepository(disk)
            return current.worldBookIds.map { books.getById(it, requireReadable = true)!! }
        }

        migrateCold()
        val first = readBindings()
        val split = standalone && standaloneVersion != embeddedVersion
        if (original != null) assertArrayEquals(original, f.bookFile().readBytes())
        assertEquals(id, first.first().id)
        assertEquals(if (split) 2 else 1, first.size)
        if (standalone) assertEquals(standaloneVersion, first.first().sourcePresetVersion)
        assertEquals("K", first.last().sourcePresetKey)
        assertEquals(embeddedVersion, first.last().sourcePresetVersion)
        assertEquals(f.embedded.entries.single().content, first.last().entries.single().content)

        // Retry with the original card after book publication, then run on the normalized card.
        CharacterRepository(cold()).save(card)
        repeat(2) {
            migrateCold()
            assertEquals(first, readBindings())
            val books = WorldBookRepository(cold())
            books.initialize()
            assertEquals(first.size, books.getAll().size)
            if (original != null) assertArrayEquals(original, f.bookFile().readBytes())
        }
        if (split) {
            val book = first.first()
            WorldBookRepository(cold()).save(book.copy(entries = listOf(book.entries.single().copy(content = "edited"))))
            val edited = readBindings()
            assertEquals("edited", edited.first().entries.single().content)
            assertEquals(first.last(), edited.last())
        }
    }

    @Test fun explicitOnlyKeepsStandalone(): Unit = runBlocking { checkExplicitBinding(1, 2) }
    @Test fun explicitAndLegacyKeepBoth(): Unit = runBlocking { checkExplicitBinding(1, 2, "legacy") }
    @Test fun explicitUnversionedStandalone(): Unit = runBlocking { checkExplicitBinding(null, 2) }
    @Test fun explicitUnversionedEmbedded(): Unit = runBlocking { checkExplicitBinding(1, null) }
    @Test fun explicitSameVersionReuses(): Unit = runBlocking { checkExplicitBinding(2, 2) }
    @Test fun explicitMissingStandaloneUsesEmbedded(): Unit = runBlocking {
        checkExplicitBinding(null, 2, standalone = false)
    }

    @Test fun explicitEmbeddedSourceWinsOverParent(): Unit = runBlocking {
        val f = Fixture(); f.seed(); f.migrate()
        assertEquals("child-world-source", f.result().sourcePresetKey)
        assertEquals(7, f.result().sourcePresetVersion)
        assertEquals("parent-card-source", f.cards.getById("card")!!.sourcePresetKey)
        assertNull(f.cards.getById("card")!!.characterBook)
    }

    @Test fun embeddedNullVersionDoesNotAcquireParentVersion(): Unit = runBlocking {
        val f = Fixture(childVersion = null); f.seed(); f.migrate()
        assertEquals("child-world-source", f.result().sourcePresetKey)
        assertNull(f.result().sourcePresetVersion)
    }

    @Test fun absentEmbeddedSourceRetainsParentFallbackPair(): Unit = runBlocking {
        val f = Fixture(childKey = null); f.seed(); f.migrate()
        assertEquals("parent-card-source", f.result().sourcePresetKey)
        assertEquals(3, f.result().sourcePresetVersion)
    }

    @Test fun neitherSourcePreservesExistingLegacyVersionValue(): Unit = runBlocking {
        val f = Fixture(childKey = null, childVersion = 8, parentKey = null); f.seed(); f.migrate()
        assertNull(f.result().sourcePresetKey)
        assertEquals(8, f.result().sourcePresetVersion)
    }

    @Test fun differentSourceDoesNotCollapseSameBody(): Unit = runBlocking {
        val f = Fixture(parentKey = null); f.seed()
        val existing = f.standalone("standalone-source", 7)
        f.migrate()
        assertNotEquals("legacy", f.resultId())
        assertEquals("child-world-source", f.result().sourcePresetKey)
        assertEquals(7, f.result().sourcePresetVersion)
        assertArrayEquals(existing, f.bookFile().readBytes())
    }

    @Test fun differentVersionDoesNotCollapseSameBody(): Unit = runBlocking {
        val f = Fixture(parentKey = null); f.seed()
        val existing = f.standalone("child-world-source", 6)
        f.migrate()
        assertNotEquals("legacy", f.resultId())
        assertEquals(7, f.result().sourcePresetVersion)
        assertArrayEquals(existing, f.bookFile().readBytes())
    }

    @Test fun sameSourceAndVersionReuseExistingBytes(): Unit = runBlocking {
        val f = Fixture(); f.seed()
        val existing = f.standalone("child-world-source", 7)
        f.migrate()
        assertEquals("legacy", f.resultId())
        assertEquals(1, f.books.getAll().size)
        assertArrayEquals(existing, f.bookFile().readBytes())
    }

    @Test fun absentEmbeddedSourceKeepsLegacyReuseBehavior(): Unit = runBlocking {
        val f = Fixture(childKey = null); f.seed()
        val existing = f.standalone("existing-unrelated-source", 12)
        f.migrate()
        assertEquals("legacy", f.resultId())
        assertEquals("existing-unrelated-source", f.result().sourcePresetKey)
        assertEquals(12, f.result().sourcePresetVersion)
        assertArrayEquals(existing, f.bookFile().readBytes())
    }

    @Test fun sourceSpecificCollisionCopyIsStableAcrossMigrationRetry(): Unit = runBlocking {
        val f = Fixture(); f.seed()
        val existing = f.standalone("standalone-source", 7)
        f.migrate()
        val first = f.result()
        assertNotEquals("legacy", first.id)
        assertEquals("child-world-source", first.sourcePresetKey)
        val copied = f.bookFile(first.id).readBytes()
        // Simulate interruption after the separate book was saved but before the
        // original inline payload was cleared. Retry the real migration entry.
        f.cards.save(f.originalCard)
        f.migrate()
        assertEquals(first.id, f.resultId())
        assertEquals(first.entries.map { it.id }, f.result().entries.map { it.id })
        assertEquals(2, f.books.getAll().size)
        assertArrayEquals(copied, f.bookFile(first.id).readBytes())
        assertArrayEquals(existing, f.bookFile().readBytes())
    }

    @Test fun explicitSourceAndNullVersionSurviveColdNativeExport(): Unit = runBlocking {
        val f = Fixture(childVersion = null); f.seed(); f.migrate()
        val id = f.resultId()
        val disk = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = f.root })
        val cold = WorldBookRepository(disk)
        val transfer = WorldBookTransferService(cold, disk.json)
        val exported = transfer.decode(transfer.exportJson(id)).book
        assertEquals("child-world-source", exported.sourcePresetKey)
        assertNull(exported.sourcePresetVersion)
        assertEquals(f.result().entries, exported.entries)
    }

    @Test fun occupiedFirstCopyKeepsItsSourceAndColdRetryReusesSecondCopy(): Unit = runBlocking {
        val f = Fixture(); f.seed()
        val original = f.standalone("standalone-source", 7)
        f.migrate()
        val first = f.result()
        assertNotEquals("legacy", first.id)
        f.books.save(first.copy(sourcePresetKey = "occupied-copy-source", sourcePresetVersion = 99))
        val occupied = f.bookFile(first.id).readBytes()
        f.cards.save(f.originalCard)
        val disk = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = f.root })
        val cards = CharacterRepository(disk); val books = WorldBookRepository(disk)
        WorldBookMigration(disk, cards, books).run()
        val secondId = cards.getById("card")!!.worldBookIds.single()
        val second = books.getById(secondId)!!
        assertNotEquals("legacy", secondId); assertNotEquals(first.id, secondId)
        assertEquals("child-world-source", second.sourcePresetKey)
        assertEquals(7, second.sourcePresetVersion)
        val secondBytes = f.bookFile(secondId).readBytes()
        cards.save(f.originalCard)
        val disk2 = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = f.root })
        val cards2 = CharacterRepository(disk2); val books2 = WorldBookRepository(disk2)
        WorldBookMigration(disk2, cards2, books2).run()
        assertEquals(secondId, cards2.getById("card")!!.worldBookIds.single())
        assertEquals(second.entries.map { it.id }, books2.getById(secondId)!!.entries.map { it.id })
        assertEquals(3, books2.getAll().size)
        assertArrayEquals(secondBytes, f.bookFile(secondId).readBytes())
        assertArrayEquals(occupied, f.bookFile(first.id).readBytes())
        assertArrayEquals(original, f.bookFile().readBytes())
    }

    @Test fun failedCardPublishKeepsInlineAndColdRetryReusesAlreadySavedBook(): Unit = runBlocking {
        val f = Fixture(); f.seed()
        val originalBook = f.standalone("standalone-source", 7)
        val cardFile = File(f.root, "entities/character_cards/card.json")
        val originalCard = cardFile.readBytes()
        val directory = cardFile.parentFile.toPath()
        org.junit.Assume.assumeTrue(directory.fileSystem.supportedFileAttributeViews().contains("posix"))
        val permissions = Files.getPosixFilePermissions(directory)
        try {
            Files.setPosixFilePermissions(directory, setOf(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ,
                PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
                PosixFilePermission.OTHERS_EXECUTE))
            val denied = runCatching { Files.createTempFile(directory, ".synthetic-write-denial-", ".tmp") }
            denied.getOrNull()?.let { Files.delete(it) }
            assertTrue("The real filesystem must deny card staging before this test is meaningful", denied.exceptionOrNull() is IOException)
            assertTrue(runCatching { f.migrate() }.exceptionOrNull() is IOException)
            assertArrayEquals(originalCard, cardFile.readBytes())
            assertEquals(f.embedded, f.cards.getById("card", requireReadable = true)!!.characterBook)
            assertEquals(2, f.books.getAll().size)
            assertFalse(File(f.root, "entities/world_book_migration_state.json").exists())
        } finally { Files.setPosixFilePermissions(directory, permissions) }
        val saved = f.books.getAll().single { it.id != "legacy" }
        assertEquals("child-world-source", saved.sourcePresetKey)
        val bytes = f.bookFile(saved.id).readBytes()
        val disk = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = f.root })
        val cards = CharacterRepository(disk); val books = WorldBookRepository(disk)
        WorldBookMigration(disk, cards, books).run()
        assertEquals(saved.id, cards.getById("card")!!.worldBookIds.single())
        assertNull(cards.getById("card")!!.characterBook)
        assertEquals(saved.entries.map { it.id }, books.getById(saved.id)!!.entries.map { it.id })
        assertEquals(2, books.getAll().size)
        assertArrayEquals(bytes, f.bookFile(saved.id).readBytes())
        assertArrayEquals(originalBook, f.bookFile().readBytes())
    }
}
