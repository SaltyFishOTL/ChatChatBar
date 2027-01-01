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
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.junit.rules.TemporaryFolder

@RunWith(Parameterized::class)
class WorldBookBlankSourceBoundaryTest(private val childKey: String?) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "keyCase={index}")
        fun keys(): List<Array<String?>> = listOf(arrayOf(""), arrayOf(" \t\n"), arrayOf(null))
    }
    @get:Rule val temp = TemporaryFolder()
    private inner class Fixture(val parentKey: String? = "parent-card-source") {
        val root = temp.newFolder()
        val storage = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = root })
        val cards = CharacterRepository(storage)
        val books = WorldBookRepository(storage)
        val embedded = WorldBook("legacy", "Synthetic book",
            entries = listOf(WorldBookEntry("entry", content = "Synthetic body")),
            sourcePresetKey = childKey, sourcePresetVersion = null, createdAt = 1)
        suspend fun seed() { cards.save(CharacterCard("card", "Synthetic card",
            characterBook = embedded, boundWorldBookId = embedded.id,
            sourcePresetKey = parentKey, sourcePresetVersion = 3, createdAt = 1, updatedAt = 1)) }
        suspend fun migrate() { WorldBookMigration(storage, cards, books).run() }
        suspend fun resultId() = cards.getById("card", requireReadable = true)!!.worldBookIds.single()
        suspend fun result() = books.getById(resultId(), requireReadable = true)!!
        fun bookFile() = File(root, "entities/world_books/legacy.json")
        suspend fun standalone(key: String, version: Int): ByteArray {
            books.save(embedded.copy(sourcePresetKey = key, sourcePresetVersion = version))
            return bookFile().readBytes()
        }
    }

    @Test fun noExplicitChildSourceUsesParentPair(): Unit = runBlocking {
        val f = Fixture(); f.seed(); f.migrate()
        assertEquals("parent-card-source", f.result().sourcePresetKey)
        assertEquals(3, f.result().sourcePresetVersion)
        assertEquals("parent-card-source", f.cards.getById("card")!!.sourcePresetKey)
    }
    @Test fun noParentAndNoExplicitChildSourceCanReuseExisting(): Unit = runBlocking {
        val f = Fixture(parentKey = null); f.seed()
        val before = f.standalone("independent-existing-source", 12)
        f.migrate()
        assertEquals("legacy", f.resultId())
        assertEquals("independent-existing-source", f.result().sourcePresetKey)
        assertEquals(12, f.result().sourcePresetVersion)
        assertEquals(1, f.books.getAll().size)
        assertArrayEquals(before, f.bookFile().readBytes())
    }
    @Test fun parentFallbackReusesSameBodyWithoutChangingExisting(): Unit = runBlocking {
        val f = Fixture(); f.seed()
        val before = f.standalone("parent-card-source", 3)
        f.migrate()
        assertEquals("legacy", f.resultId())
        assertEquals(1, f.books.getAll().size)
        assertArrayEquals(before, f.bookFile().readBytes())
    }
}
