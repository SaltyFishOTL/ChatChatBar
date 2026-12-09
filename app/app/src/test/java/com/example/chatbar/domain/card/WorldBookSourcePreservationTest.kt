package com.example.chatbar.domain.card

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.local.entity.WorldBookEntry
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.WorldBookRepository
import java.io.File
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
}
