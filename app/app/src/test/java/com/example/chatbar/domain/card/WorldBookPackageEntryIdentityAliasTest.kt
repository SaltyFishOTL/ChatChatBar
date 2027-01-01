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
class WorldBookPackageEntryIdentityAliasTest {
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
    private suspend fun checkEntryIdentityAliases(hasLocal: Boolean, difference: String) {
        val local = WorldBook("shared", "Original local book", sourcePresetKey = "K", sourcePresetVersion = 1,
            entries = listOf(WorldBookEntry("local-entry", content = "LOCAL_EDIT", constant = true)), createdAt = 1, updatedAt = 1)
        if (hasLocal) books.save(local)
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1))
        val originalCard = record("character_cards", "unrelated").readBytes()
        val before = if (hasLocal) record("world_books", "shared").readBytes() else null
        val first = WorldBook("shared", "Incoming book", sourcePresetKey = "K", sourcePresetVersion = 1,
            entries = listOf(WorldBookEntry("entry-a", content = "PACK_DUP", constant = true)), createdAt = 1, updatedAt = 1)
        val changedEntry = first.entries.single().copy(id = "entry-b",
            content = if (difference == "CONTENT") "PACK_OTHER" else "PACK_DUP",
            enabled = difference != "ENABLED")
        val second = first.copy(entries = listOf(changedEntry))
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic entry identity aliases", greeting = "Synthetic greeting"), worldBooks = listOf(first, second))
        val imported = transfers.importNew(transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)))
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        if (before != null) assertArrayEquals(before, record("world_books", "shared").readBytes())
        assertArrayEquals(originalCard, record("character_cards", "unrelated").readBytes())
        val equivalent = difference == "NONE"
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val matches = engine.evaluateAll(selected, emptyList())
        val prompt = engine.buildWorldBookPrompt(matches, "Synthetic character", "Synthetic player")
        File("build/origin-safety-evidence/ENTRY_ALIAS_${hasLocal}_${difference}.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("activated", matches.size)
                put("prompt", prompt)
                put("unrelatedCardBytesRetained", record("character_cards", "unrelated").readBytes().contentEquals(originalCard))
                put("originalBytesRetained", before == null || record("world_books", "shared").readBytes().contentEquals(before))
            }.toString())
        }
        assertEquals(if (equivalent) 1 else 2, selected.size)
        assertEquals(if (hasLocal) listOf("shared") else cold.worldBookIds.distinct(), cold.worldBookIds)
        if (equivalent) {
            assertEquals(listOf(if (hasLocal) "LOCAL_EDIT" else "PACK_DUP"), selected.map { it.entries.single().content })
            assertEquals(1, books.getAll().size)
        } else {
            assertEquals(listOf(first.entries.single().content, changedEntry.content), selected.map { it.entries.single().content })
            assertEquals(listOf(true, changedEntry.enabled), selected.map { it.entries.single().enabled })
            assertEquals(2, books.getAll().size)
        }
        assertEquals(if (difference == "CONTENT") 2 else 1, matches.size)
        if (equivalent) assertEquals(if (hasLocal) "LOCAL_EDIT" else "PACK_DUP", matches.single().entry.content)
        assertEquals(if (hasLocal) 0 else 1, Regex("PACK_DUP").findAll(prompt).count())
        assertEquals(if (difference == "CONTENT") 1 else 0, Regex("PACK_OTHER").findAll(prompt).count())
    }
    @Test fun regeneratedEntryIdsDoNotDuplicateEquivalentIncomingBook(): Unit = runBlocking { checkEntryIdentityAliases(false, "NONE") }
    @Test fun regeneratedEntryIdsStillReuseOneOriginalLocalEdit(): Unit = runBlocking { checkEntryIdentityAliases(true, "NONE") }
    @Test fun differentEntryContentsRemainSeparateDependencies(): Unit = runBlocking { checkEntryIdentityAliases(false, "CONTENT") }
    @Test fun differentEntryEnabledStateRemainsSeparateDependencies(): Unit = runBlocking { checkEntryIdentityAliases(false, "ENABLED") }
}
