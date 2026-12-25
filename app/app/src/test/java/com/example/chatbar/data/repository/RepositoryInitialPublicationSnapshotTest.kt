package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryInitialPublicationSnapshotTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun aBookSavedBeforeInitializationRetainsItsCommittedProjectionWhenTheNextReadFails(): Unit = runBlocking {
        val root = temp.newFolder(); val context = object : ContextWrapper(null) { override fun getFilesDir() = root }
        val storage = JsonFileStorage(context); val repo = WorldBookRepository(storage)
        val file = File(root, "entities/world_books/a.json")
        var published: ByteArray? = null
        val observer = launch(Dispatchers.Unconfined) {
            storage.observeAll("world_books", WorldBook.serializer()).collect { rows ->
                if (published == null && rows.any { it.id == "a" && it.name == "Committed" }) {
                    published = file.readBytes()
                    file.writeText("{ synthetic temporary unreadable book }")
                }
            }
        }
        val outcome = try { runCatching { repo.save(WorldBook(id="a",name="Committed",createdAt=1,updatedAt=1)) } }
            finally { observer.cancelAndJoin() }
        try {
            assertNotNull("Actual file was committed before the controlled read failure", published)
            assertEquals("Initial publication is a real last-good snapshot too", listOf("Committed"), repo.worldBooks.first().map { it.name })
            assertTrue("Committed write must finish successfully", outcome.isSuccess)
            assertFalse("Incomplete reread must be reported separately", repo.refreshWarning.first().isNullOrBlank())
        } finally { published?.let { file.writeBytes(it) } }
        assertEquals(listOf("Committed"), repo.getAll().map { it.name })
        assertArrayEquals(published, file.readBytes())
    }

    @Test fun aCardSavedBeforeInitializationRetainsItsCommittedProjectionWhenTheNextReadFails(): Unit = runBlocking {
        val root = temp.newFolder(); val context = object : ContextWrapper(null) { override fun getFilesDir() = root }
        val storage = JsonFileStorage(context); val repo = CharacterRepository(storage)
        val file = File(root, "entities/character_cards/a.json")
        var published: ByteArray? = null
        val observer = launch(Dispatchers.Unconfined) {
            storage.observeAll("character_cards", CharacterCard.serializer()).collect { rows ->
                if (published == null && rows.any { it.id == "a" && it.name == "Committed" }) {
                    published = file.readBytes()
                    file.writeText("{ synthetic temporary unreadable card }")
                }
            }
        }
        val outcome = try { runCatching { repo.save(CharacterCard(id="a",name="Committed",greeting="Synthetic",createdAt=1,updatedAt=1)) } }
            finally { observer.cancelAndJoin() }
        try {
            assertNotNull(published)
            assertEquals("First-save callback must not be erased by permissive initialization", listOf("Committed"), repo.characters.first().map { it.name })
            assertTrue(outcome.isSuccess)
            assertFalse(repo.refreshWarning.first().isNullOrBlank())
        } finally { published?.let { file.writeBytes(it) } }
        assertEquals(listOf("Committed"), repo.getAll().map { it.name })
        assertArrayEquals(published, file.readBytes())
    }
}
