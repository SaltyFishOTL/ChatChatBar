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
class WorldBookPackageRankPriorityEntryTest {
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
    private suspend fun checkRank(reverse: Boolean, uniqueVersion: Boolean) {
        fun book(id: String, name: String, version: Int?, content: String, key: String? = "K") = WorldBook(id, name,
            sourcePresetKey = key, sourcePresetVersion = version,
            entries = listOf(WorldBookEntry("entry-$id", content = content, constant = true)), createdAt = 1, updatedAt = 1)
        books.save(book("b", "b", 1, "LOCAL_B_EDIT"))
        if (uniqueVersion) books.save(book("c", "c", 2, "LOCAL_C_EDIT"))
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1))
        val originalFiles = mutableListOf(record("world_books", "b"), record("character_cards", "unrelated"))
        if (uniqueVersion) originalFiles += record("world_books", "c")
        val before = originalFiles.associateWith { it.readBytes() }
        val a = book("legacy-a", if (uniqueVersion) "c" else "b", null, "PACK_A", key = null)
        val b = book("remote-b", "remote-b", 2, "PACK_B")
        val requested = if (reverse) listOf(b, a) else listOf(a, b)
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic ranked source card", greeting = "Synthetic greeting"), worldBooks = requested)
        val imported = transfers.importNew(transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)))
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        val aIndex = requested.indexOf(a); val bIndex = requested.indexOf(b)
        val label = (if (uniqueVersion) "VERSION" else "SINGLE_SOURCE") + (if (reverse) "_REVERSE" else "_FORWARD")
        File("build/origin-safety-evidence/RANK_PRIORITY_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds); assertEquals(2, selected.size)
        assertEquals("A weak name fallback cannot consume B's declared source match", "PACK_A", selected[aIndex].entries.single().content)
        assertEquals(if (uniqueVersion) "c" else "b", selected[bIndex].id)
        assertEquals(if (uniqueVersion) "LOCAL_C_EDIT" else "LOCAL_B_EDIT", selected[bIndex].entries.single().content)
        assertEquals(if (uniqueVersion) 3 else 2, books.getAll().size)
    }
    @Test fun uniqueDeclaredSourceEditPrecedesLegacyNameFallback(): Unit = runBlocking { checkRank(false, false) }
    @Test fun reversedUniqueDeclaredSourceKeepsItsLocalEdit(): Unit = runBlocking { checkRank(true, false) }
    @Test fun uniqueDeclaredVersionPrecedesLegacyNameFallback(): Unit = runBlocking { checkRank(false, true) }
    @Test fun reversedUniqueDeclaredVersionKeepsItsLocalEdit(): Unit = runBlocking { checkRank(true, true) }
}
