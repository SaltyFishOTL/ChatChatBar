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
class WorldBookPackageImportAliasNormalEntryTest {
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
    private suspend fun checkImportAliases(legacy: Boolean) {
        val id = if (legacy) "stored" else "shared"
        val local = WorldBook(id, if (legacy) "Imported book" else "Original local book",
            sourcePresetKey = if (legacy) null else "K", sourcePresetVersion = if (legacy) 7 else 1,
            entries = listOf(WorldBookEntry("local-entry", content = "LOCAL_EDIT", constant = true)), createdAt = 1, updatedAt = 1)
        books.save(local)
        val before = record("world_books", id).readBytes()
        val incoming = WorldBook(if (legacy) "incoming" else "shared", if (legacy) "Imported book" else "  Imported book  ",
            sourcePresetKey = if (legacy) null else "K", sourcePresetVersion = 1,
            entries = listOf(WorldBookEntry("incoming-entry", content = "PACK_DUP", constant = true)), createdAt = 1, updatedAt = 1)
        val alias = if (legacy) incoming.copy(sourcePresetKey = "   ", sourcePresetVersion = 2) else incoming.copy(name = "Imported book")
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic import alias card", greeting = "Synthetic greeting"), worldBooks = listOf(incoming, alias))
        val imported = transfers.importNew(transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)))
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        assertArrayEquals(before, record("world_books", id).readBytes())
        assertEquals(listOf(id), cold.worldBookIds)
        assertEquals(listOf("LOCAL_EDIT"), selected.map { it.entries.single().content })
        assertEquals(if (legacy) 7 else 1, selected.single().sourcePresetVersion)
        assertEquals(1, books.getAll().size)
        assertEquals(1, com.example.chatbar.domain.worldbook.WorldBookEngine().evaluateAll(selected, emptyList()).size)
    }
    @Test fun absentSourceMarkersDoNotDuplicateTheSameLegacyPayload(): Unit = runBlocking { checkImportAliases(true) }
    @Test fun importNormalizedNamesDoNotDuplicateTheSamePayload(): Unit = runBlocking { checkImportAliases(false) }
}
