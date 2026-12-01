package com.example.chatbar.domain.card

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.local.entity.WorldBookEntry
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.WorldBookRepository
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorldBookMigrationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun preservesDistinctEmbeddedBooksAndReusesAnAlreadyMigratedCopy() = runTest {
        val root = temp.newFolder()
        val storage = storage(root)
        val cards = CharacterRepository(storage)
        val books = WorldBookRepository(storage)
        val standalone = WorldBook("shared", "synthetic", entries = listOf(WorldBookEntry("entry", content = "standalone")))
        val embedded = standalone.copy(entries = listOf(standalone.entries.single().copy(content = "embedded")))
        val other = standalone.copy(id = "uncontested")
        val legacy = CharacterCard.create("synthetic").copy(id = "legacy", characterBook = embedded, boundWorldBookId = standalone.id)
        books.save(standalone)
        cards.save(legacy)
        cards.save(legacy.copy(id = "identical", name = "identical", characterBook = standalone))
        cards.save(legacy.copy(id = "other", name = "other", characterBook = other, boundWorldBookId = null))

        WorldBookMigration(storage, cards, books).run()
        val migrated = requireNotNull(cards.getById(legacy.id))
        val migratedId = migrated.worldBookIds.single()
        assertNotEquals(standalone.id, migratedId)
        assertNull(migrated.characterBook)
        assertEquals("embedded", books.getById(migratedId)?.entries?.single()?.content)
        assertEquals("standalone", books.getById(standalone.id)?.entries?.single()?.content)
        assertEquals(listOf(standalone.id), cards.getById("identical")?.worldBookIds)
        assertEquals(listOf(other.id), cards.getById("other")?.worldBookIds)

        cards.save(legacy) // Interrupted after saving the separate book, before rewriting its card.
        val cold = storage(root)
        val coldCards = CharacterRepository(cold)
        val coldBooks = WorldBookRepository(cold)
        WorldBookMigration(cold, coldCards, coldBooks).run()
        assertEquals(listOf(migratedId), coldCards.getById(legacy.id)?.worldBookIds)
        assertEquals(3, coldBooks.getAll().size)
    }

    private fun storage(root: File) = JsonFileStorage(object : ContextWrapper(null) {
        override fun getFilesDir() = root
    })
}
