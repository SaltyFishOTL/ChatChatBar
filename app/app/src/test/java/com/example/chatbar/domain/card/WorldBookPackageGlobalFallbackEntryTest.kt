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
class WorldBookPackageGlobalFallbackEntryTest {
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
    private suspend fun checkGlobalFallback(reverse: Boolean, remainingCountCase: Boolean) {
        fun book(id: String, name: String, version: Int?, content: String, key: String? = "K") = WorldBook(id, name,
            sourcePresetKey = key, sourcePresetVersion = version,
            entries = listOf(WorldBookEntry("entry-$id", content = content, constant = true)), createdAt = 1, updatedAt = 1)
        val localB = book("b", "b", 2, "LOCAL_B_EDIT")
        val localC = book("c", "c", if (remainingCountCase) 3 else 1, "LOCAL_C_EDIT")
        books.save(localB); books.save(localC)
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1))
        val before = listOf(record("world_books", "b"), record("world_books", "c"), record("character_cards", "unrelated")).associateWith { it.readBytes() }
        val legacyA = book("legacy-a", if (remainingCountCase) "c" else "b", null, "PACK_A", key = null)
        val declaredB = if (remainingCountCase) book("wanted-v1", "wanted-v1", 1, "PACK_B") else book("b", "b", 2, "PACK_B")
        val requested = if (reverse) listOf(declaredB, legacyA) else listOf(legacyA, declaredB)
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic global fallback card", greeting = "Synthetic greeting"), worldBooks = requested)
        val decoded = transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg))
        val imported = transfers.importNew(decoded)
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        val aIndex = requested.indexOf(legacyA); val bIndex = requested.indexOf(declaredB)
        val label = (if (remainingCountCase) "COUNT" else "NAME") + (if (reverse) "_REVERSE" else "_FORWARD")
        File("build/origin-safety-evidence/GLOBAL_FALLBACK_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("order", JsonArray(requested.map { JsonPrimitive(it.id) }))
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("versions", JsonArray(selected.map { it.sourcePresetVersion?.let(::JsonPrimitive) ?: JsonNull }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds); assertEquals(2, selected.size)
        if (remainingCountCase) {
            assertEquals("An earlier selection cannot redefine several stored versions as one original local match", 1, selected[bIndex].sourcePresetVersion)
            assertEquals("PACK_B", selected[bIndex].entries.single().content)
            assertEquals("c", selected[aIndex].id); assertEquals("LOCAL_C_EDIT", selected[aIndex].entries.single().content)
        } else {
            assertEquals("Legacy name fallback must not take another dependency's explicit declared ID", "PACK_A", selected[aIndex].entries.single().content)
            assertEquals("b", selected[bIndex].id); assertEquals(2, selected[bIndex].sourcePresetVersion)
            assertEquals("LOCAL_B_EDIT", selected[bIndex].entries.single().content)
        }
        assertEquals(3, books.getAll().size)
    }
    @Test fun legacyNameFallbackCannotTakeALaterDeclaredIdentity(): Unit = runBlocking { checkGlobalFallback(false, false) }
    @Test fun reversedLegacyNameOrderKeepsTheSameDeclaredIdentity(): Unit = runBlocking { checkGlobalFallback(true, false) }
    @Test fun previouslySelectedBookCannotCreateASingleSourceShortcut(): Unit = runBlocking { checkGlobalFallback(false, true) }
    @Test fun reversedOrderPreservesTheOriginalSourceCount(): Unit = runBlocking { checkGlobalFallback(true, true) }
}
