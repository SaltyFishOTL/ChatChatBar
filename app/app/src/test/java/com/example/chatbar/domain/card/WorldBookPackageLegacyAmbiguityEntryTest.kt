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
class WorldBookPackageLegacyAmbiguityEntryTest {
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
    private suspend fun checkLegacyNames(reverse: Boolean, single: Boolean) {
        fun book(id: String, name: String, content: String) = WorldBook(id, name,
            entries = listOf(WorldBookEntry("entry-$id", content = content, constant = true)), createdAt = 1, updatedAt = 1)
        val local = book("stored", "  Shared Lore  ", "LOCAL_EDIT")
        books.save(local)
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1))
        val before = listOf(record("world_books", "stored"), record("character_cards", "unrelated")).associateWith { it.readBytes() }
        val a = book("a", "SHARED LORE", "PACK_A"); val b = book("b", "shared lore", "PACK_B")
        val requested = if (single) listOf(a) else if (reverse) listOf(b, a) else listOf(a, b)
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic legacy name card", greeting = "Synthetic greeting"), worldBooks = requested)
        val decoded = transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg))
        val imported = transfers.importNew(decoded)
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        val label = if (single) "SINGLE" else if (reverse) "REVERSE" else "FORWARD"
        File("build/origin-safety-evidence/LEGACY_NAMES_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds)
        if (single) {
            assertEquals(listOf("stored"), cold.worldBookIds)
            assertEquals(listOf("LOCAL_EDIT"), selected.map { it.entries.single().content })
            assertEquals(1, books.getAll().size)
        } else {
            assertEquals(2, selected.size)
            assertEquals("Ambiguous same-name requests cannot assign a local edit by package order",
                setOf("PACK_A", "PACK_B"), selected.map { it.entries.single().content }.toSet())
            assertEquals(3, books.getAll().size)
        }
    }
    @Test fun ambiguousLegacyNamesRetainBothRequestedContents(): Unit = runBlocking { checkLegacyNames(false, false) }
    @Test fun reversedLegacyNamesRetainTheSameRequestedContents(): Unit = runBlocking { checkLegacyNames(true, false) }
    @Test fun uniqueLegacyNameStillReusesItsLocalEditedBook(): Unit = runBlocking { checkLegacyNames(false, true) }

    @Test fun severalLocalSameNameBooksDoNotArbitrarilyProvideOnePayload(): Unit = runBlocking {
        fun book(id: String, content: String) = WorldBook(id, "Shared Lore",
            entries = listOf(WorldBookEntry("entry-$id", content = content, constant = true)), createdAt = 1, updatedAt = 1)
        books.save(book("local-a", "LOCAL_EDIT_A")); books.save(book("local-b", "LOCAL_EDIT_B"))
        val before = listOf(record("world_books", "local-a"), record("world_books", "local-b")).associateWith { it.readBytes() }
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic ambiguous stored name", greeting = "Synthetic greeting"), worldBooks = listOf(book("incoming", "PACK_A")))
        val imported = transfers.importNew(transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)))
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        File("build/origin-safety-evidence/LEGACY_NAMES_SEVERAL_LOCAL.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(listOf("PACK_A"), selected.map { it.entries.single().content })
        assertEquals(3, books.getAll().size)
    }
}
