package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.WorldBook
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryPublicationCancellationTest {
    @get:Rule val temp = TemporaryFolder()
    private fun diskName(storage: JsonFileStorage, file: File) =
        storage.json.parseToJsonElement(file.readText()).jsonObject.getValue("name").jsonPrimitive.content

    private suspend fun <T : Any> cancelAtRealPublication(
        storage: JsonFileStorage, type: String, serializer: KSerializer<T>, file: File,
        name: (T) -> String, save: suspend () -> Unit
    ) = coroutineScope {
        val observed = AtomicBoolean(false)
        var nameAtBoundary: String? = null
        val publishing = launch(start = CoroutineStart.LAZY) { save() }
        val observer = launch(Dispatchers.Unconfined) {
            storage.observeAll(type, serializer).collect { current ->
                if (current.any { name(it) == "After" } && observed.compareAndSet(false, true)) {
                    nameAtBoundary = diskName(storage, file)
                    publishing.cancel(CancellationException("synthetic cancellation after actual storage publication"))
                }
            }
        }
        try { publishing.start(); withTimeout(15_000) { publishing.join() } }
        finally { observer.cancelAndJoin() }
        assertTrue("The real storage publication signal must fire", observed.get())
        assertTrue("The real publishing job must have been cancelled at that signal", publishing.isCancelled)
        assertEquals("The file must already be committed at the observed boundary", "After", nameAtBoundary)
        assertEquals("Cancellation must not erase the committed file", "After", diskName(storage, file))
    }

    @Test fun committedWorldBookRemainsVisibleInWarmAndColdRepositoriesAfterCancellation(): Unit = runBlocking {
        val root = temp.newFolder(); val context = object : ContextWrapper(null) { override fun getFilesDir() = root }
        val storage = JsonFileStorage(context); val books = WorldBookRepository(storage)
        val file = File(root, "entities/world_books/w.json").apply {
            parentFile!!.mkdirs(); writeText("""{"id":"w","name":"Before","entries":[],"createdAt":1,"updatedAt":1}""")
        }
        val original = books.getAll().single(); assertEquals("Before", original.name)
        cancelAtRealPublication(storage, "world_books", WorldBook.serializer(), file, { it.name }) {
            books.save(original.copy(name = "After"))
        }
        assertEquals("Cold read must retain the committed data", "After", WorldBookRepository(JsonFileStorage(context)).getAll().single().name)
        assertEquals("Warm repository must agree with the committed file after publication cancellation", "After", books.getAll().single().name)
    }

    @Test fun committedCharacterRemainsVisibleInWarmAndColdRepositoriesAfterCancellation(): Unit = runBlocking {
        val root = temp.newFolder(); val context = object : ContextWrapper(null) { override fun getFilesDir() = root }
        val storage = JsonFileStorage(context); val cards = CharacterRepository(storage)
        val file = File(root, "entities/character_cards/c.json").apply {
            parentFile!!.mkdirs(); writeText("""{"id":"c","name":"Before","greeting":"Synthetic greeting","createdAt":1,"updatedAt":1}""")
        }
        val original = cards.getAll().single(); assertEquals("Before", original.name)
        cancelAtRealPublication(storage, "character_cards", CharacterCard.serializer(), file, { it.name }) {
            cards.save(original.copy(name = "After", updatedAt = 2))
        }
        assertEquals("Cold read must retain the committed data", "After", CharacterRepository(JsonFileStorage(context)).getAll().single().name)
        assertEquals("Warm repository must agree with the committed file after publication cancellation", "After", cards.getAll().single().name)
    }
}
