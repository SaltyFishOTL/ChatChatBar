package com.example.chatbar.domain.card

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.local.entity.WorldBookEntry
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.FormatCardRepository
import com.example.chatbar.data.repository.WorldBookRepository
import com.example.chatbar.domain.rag.RagRepository
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real package entry points; host framework, synthetic records, no UI or API. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class WorldBookPackageReservedIdentityEntryTest {
    private lateinit var app: ChatBarApp
    private lateinit var storage: JsonFileStorage
    private lateinit var cards: CharacterRepository
    private lateinit var books: WorldBookRepository
    private lateinit var transfers: CharacterCardTransferService
    private var previousApp: Any? = null

    private fun inject(owner: Any, name: String, value: Any) {
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
    }
    @Before fun setup() {
        app = ChatBarApp()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }.invoke(app, RuntimeEnvironment.getApplication())
        val instance = ChatBarApp::class.java.getDeclaredField("instance").apply { isAccessible = true }
        previousApp = instance.get(null); instance.set(null, app)
        storage = JsonFileStorage(app)
        cards = CharacterRepository(storage); books = WorldBookRepository(storage)
        val formats = FormatCardRepository(storage)
        inject(app, "jsonFileStorage", storage); inject(app, "characterRepository", cards)
        inject(app, "worldBookRepository", books); inject(app, "formatCardRepository", formats)
        transfers = CharacterCardTransferService(app, cards, books, formats, RagRepository(storage), storage.json)
    }
    @After fun teardown() {
        app.applicationScope.cancel()
        ChatBarApp::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, previousApp)
    }
    private fun record(type: String, id: String) = File(app.filesDir, "entities/$type/$id.json")
    private suspend fun assertReservedOrder(reverse: Boolean) {
        fun book(id: String, version: Int?, content: String) = WorldBook(id, id,
            sourcePresetKey = "K", sourcePresetVersion = version,
            entries = listOf(WorldBookEntry("entry-$id", content = content, constant = true)), createdAt = 1, updatedAt = 1)
        val localB = book("b", 1, "LOCAL_B_EDIT")
        val localC = book("c", 2, "LOCAL_C")
        books.save(localB); books.save(localC)
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1))
        val before = listOf(record("world_books", "b"), record("world_books", "c"), record("character_cards", "unrelated")).associateWith { it.readBytes() }
        val requestedA = book("a", 1, "PACK_A")
        val requestedB = book("b", null, "PACK_B")
        val requested = if (reverse) listOf(requestedB, requestedA) else listOf(requestedA, requestedB)
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic reserved ID card", greeting = "Synthetic greeting"), worldBooks = requested)
        val decoded = transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg))
        val imported = transfers.importNew(decoded)
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        val aIndex = requested.indexOf(requestedA); val bIndex = requested.indexOf(requestedB)
        val label = if (reverse) "REVERSE" else "FORWARD"
        File("build/origin-safety-evidence/RESERVED_ID_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("order", JsonArray(requested.map { JsonPrimitive(it.id) }))
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds)
        assertEquals(2, selected.size)
        assertEquals("A version fallback must not take B's explicit local identity", "PACK_A", selected[aIndex].entries.single().content)
        assertEquals("b", selected[bIndex].id)
        assertEquals("LOCAL_B_EDIT", selected[bIndex].entries.single().content)
        assertEquals(3, books.getAll().size)
    }
    @Test fun laterExplicitLocalIdentityCannotBeTakenByAnEarlierVersionFallback(): Unit = runBlocking { assertReservedOrder(false) }
    @Test fun reversingTheSamePackageKeepsTheSameBindingsAndLocalEdits(): Unit = runBlocking { assertReservedOrder(true) }
}
