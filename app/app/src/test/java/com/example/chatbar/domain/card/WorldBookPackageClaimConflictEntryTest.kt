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
class WorldBookPackageClaimConflictEntryTest {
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
        reopen()
    }

    private fun reopen() {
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
    private suspend fun checkClaims(reverse: Boolean, mode: String) {
        fun book(version: Int?, content: String) = WorldBook("shared", "Incoming book", sourcePresetKey = "K", sourcePresetVersion = version,
            entries = listOf(WorldBookEntry("same-entry", content = content, constant = true)), createdAt = 1, updatedAt = 1)
        val local = book(1, "LOCAL_EDIT").copy(name = "Original local book")
        books.save(local)
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1))
        val before = listOf(record("world_books", "shared"), record("character_cards", "unrelated")).associateWith { it.readBytes() }
        val sameContent = mode == "IDENTICAL" || mode == "TIMESTAMPS"
        val a = book(if (mode == "NULL_SPECIFIC") null else 1, if (sameContent) "PACK_DUP" else "PACK_A")
        val b = when (mode) {
            "IDENTICAL" -> a.copy()
            "TIMESTAMPS" -> a.copy(createdAt = 2, updatedAt = 3)
            else -> book(1, "PACK_B")
        }
        val requested = if (reverse) listOf(b, a) else listOf(a, b)
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic claim conflict card", greeting = "Synthetic greeting"), worldBooks = requested)
        val imported = transfers.importNew(transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)))
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        val label = mode + if (reverse) "_REVERSE" else "_FORWARD"
        File("build/origin-safety-evidence/CLAIM_CONFLICT_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("versions", JsonArray(selected.map { it.sourcePresetVersion?.let(::JsonPrimitive) ?: JsonNull }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds)
        if (sameContent) {
            assertEquals(listOf("shared"), cold.worldBookIds)
            assertEquals(listOf("LOCAL_EDIT"), selected.map { it.entries.single().content })
            assertEquals(1, com.example.chatbar.domain.worldbook.WorldBookEngine().evaluateAll(selected, emptyList()).size)
            assertEquals(1, books.getAll().size)
        } else {
            assertEquals("Different explicit payload/version descriptors cannot silently share one physical binding", 2, selected.size)
            if (mode == "NULL_SPECIFIC") {
                val unknown = selected[requested.indexOf(a)]; val specific = selected[requested.indexOf(b)]
                assertEquals("PACK_A", unknown.entries.single().content); assertNull(unknown.sourcePresetVersion)
                assertEquals("shared", specific.id); assertEquals("LOCAL_EDIT", specific.entries.single().content)
                assertEquals(1, specific.sourcePresetVersion); assertEquals(2, books.getAll().size)
                assertEquals(setOf("PACK_A", "LOCAL_EDIT"), com.example.chatbar.domain.worldbook.WorldBookEngine().evaluateAll(selected, emptyList()).map { it.entry.content }.toSet())

                val bytes = record("world_books", unknown.id).readBytes()
                reopen()
                val again = transfers.importNew(transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)))
                val reloaded = CharacterRepository(JsonFileStorage(app)).getById(again.id, requireReadable = true)!!
                assertEquals(2, books.getAll().size)
                assertEquals(cold.worldBookIds, reloaded.worldBookIds)
                assertArrayEquals(bytes, record("world_books", unknown.id).readBytes())
                before.forEach { (file, original) -> assertArrayEquals(file.name, original, file.readBytes()) }
            } else {
                assertEquals(setOf("PACK_A", "PACK_B"), selected.map { it.entries.single().content }.toSet())
                assertFalse("shared" in cold.worldBookIds)
                assertEquals(3, books.getAll().size)
                assertEquals(setOf("PACK_A", "PACK_B"), com.example.chatbar.domain.worldbook.WorldBookEngine().evaluateAll(selected, emptyList()).map { it.entry.content }.toSet())
            }
        }
    }
    @Test fun unspecifiedAndSpecificVersionsKeepSeparateBindings(): Unit = runBlocking { checkClaims(false, "NULL_SPECIFIC") }
    @Test fun reversedUnspecifiedAndSpecificVersionsKeepSeparateBindings(): Unit = runBlocking { checkClaims(true, "NULL_SPECIFIC") }
    @Test fun sameIdentityDifferentPayloadsAreBothRetained(): Unit = runBlocking { checkClaims(false, "CONFLICT") }
    @Test fun identicalRepeatedDescriptorDoesNotDuplicateInjection(): Unit = runBlocking { checkClaims(false, "IDENTICAL") }
    @Test fun timestampsAloneDoNotDuplicateTheSamePayload(): Unit = runBlocking { checkClaims(false, "TIMESTAMPS") }
}
