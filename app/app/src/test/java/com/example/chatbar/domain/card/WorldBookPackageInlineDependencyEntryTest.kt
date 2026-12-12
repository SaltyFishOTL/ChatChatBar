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
class WorldBookPackageInlineDependencyEntryTest {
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
    private fun book(id: String, version: Int, content: String) = WorldBook(
        id, "Synthetic world", description = "Description $version",
        entries = listOf(WorldBookEntry("entry-$version", content = content, constant = true,
            extensions = "{\"synthetic\":\"preserve-$version\"}")),
        sourcePresetKey = "synthetic-source", sourcePresetVersion = version, createdAt = 1, updatedAt = 1)
    private fun explicit() = book("explicit-v2", 2, "EXPLICIT_V2")
    private fun inline() = book("inline-v1", 1, "INLINE_V1")
    private fun pkg(explicit: WorldBook = explicit(), inline: WorldBook? = inline()) = CharacterCardPackage(
        card = PackagedCharacterCard(name = "Synthetic inline dependency card", greeting = "Synthetic greeting",
            characterBook = inline), worldBooks = listOf(explicit))
    private fun decoded(value: CharacterCardPackage) = transfers.decode(
        storage.json.encodeToString(CharacterCardPackage.serializer(), value))
    private suspend fun seedUnrelated() {
        cards.save(CharacterCard("unrelated", "Unrelated synthetic card", greeting = "Synthetic greeting",
            extensions = "{\"original\":true}", createdAt = 1, updatedAt = 1))
    }
    private fun snapshots(): Map<File, ByteArray> = File(app.filesDir, "entities").walkTopDown()
        .filter { it.isFile }.associateWith { it.readBytes() }
    private fun assertOriginals(before: Map<File, ByteArray>) = before.forEach { (file, bytes) ->
        assertTrue("Original record must remain: ${file.name}", file.isFile)
        assertArrayEquals("Original record bytes must remain: ${file.name}", bytes, file.readBytes())
    }
    private suspend fun selected(card: CharacterCard): Pair<CharacterCard, List<WorldBook>> {
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(card.id, requireReadable = true)!!
        val coldBooks = WorldBookRepository(coldStorage)
        assertEquals(card.worldBookIds, cold.worldBookIds)
        assertNull(cold.characterBook)
        return cold to cold.worldBookIds.map { coldBooks.getById(it, requireReadable = true)!! }
    }
    private suspend fun assertBoth(label: String, card: CharacterCard) {
        val (cold, selected) = selected(card)
        File("build/origin-safety-evidence/INLINE_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("ids", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("versions", JsonArray(selected.map { JsonPrimitive(it.sourcePresetVersion) }))
                put("contents", JsonArray(selected.map { JsonPrimitive(it.entries.single().content) }))
            }.toString())
        }
        assertEquals("Both declared dependencies must survive cold import", 2, selected.size)
        assertEquals(2, cold.worldBookIds.distinct().size)
        assertEquals(setOf(1, 2), selected.map { it.sourcePresetVersion }.toSet())
        assertEquals(setOf("INLINE_V1", "EXPLICIT_V2"), selected.map { it.entries.single().content }.toSet())
        selected.forEach {
            assertEquals("synthetic-source", it.sourcePresetKey)
            assertEquals("Description ${it.sourcePresetVersion}", it.description)
            assertEquals("{\"synthetic\":\"preserve-${it.sourcePresetVersion}\"}", it.entries.single().extensions)
        }
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val matches = engine.evaluateAll(selected, emptyList())
        val prompt = engine.buildWorldBookPrompt(matches, "Synthetic character", "Synthetic player")
        assertEquals(2, matches.size)
        assertEquals(1, Regex("INLINE_V1").findAll(prompt).count())
        assertEquals(1, Regex("EXPLICIT_V2").findAll(prompt).count())
    }

    @Test fun newImportPreservesBothInlineAndExplicitVersionsInEmptyStore(): Unit = runBlocking {
        seedUnrelated(); val before = snapshots()
        val imported = transfers.importNew(decoded(pkg()))
        assertBoth("NEW_EMPTY", imported); assertOriginals(before)
    }

    @Test fun newImportReusesEachVersionAndPreservesStoredBytes(): Unit = runBlocking {
        seedUnrelated(); books.save(inline().copy(id = "local-v1")); books.save(explicit().copy(id = "local-v2"))
        val before = snapshots()
        val imported = transfers.importNew(decoded(pkg()))
        assertBoth("NEW_EXISTING", imported); assertOriginals(before)
        assertEquals(setOf("local-v1", "local-v2"), imported.worldBookIds.toSet())
        assertEquals(2, books.getAll().size)
    }

    @Test fun overwriteBindsBothVersionsWithoutChangingOtherOwners(): Unit = runBlocking {
        seedUnrelated(); books.save(inline().copy(id = "local-v1")); books.save(explicit().copy(id = "local-v2"))
        val target = CharacterCard("target", "Target synthetic card", greeting = "Original greeting", createdAt = 1, updatedAt = 1)
        cards.save(target)
        val before = snapshots().filterKeys { it != record("character_cards", "target") }
        val imported = transfers.overwrite("target", decoded(pkg()))
        assertEquals("target", imported.id); assertEquals(target.name, imported.name)
        assertBoth("OVERWRITE", imported); assertOriginals(before)
    }

    @Test fun duplicatePreservesBothLegacyBindingsAndSourceCard(): Unit = runBlocking {
        seedUnrelated(); books.save(explicit().copy(id = "local-v2"))
        val source = CharacterCard("source", "Legacy source", greeting = "Synthetic greeting",
            worldBookIds = listOf("local-v2"), characterBook = inline(), createdAt = 1, updatedAt = 1)
        cards.save(source); val before = snapshots()
        val copy = transfers.duplicate(source.id)
        assertNotEquals(source.id, copy.id)
        assertBoth("DUPLICATE", copy); assertOriginals(before)
    }

    @Test fun equivalentInlineDeclarationStillActivatesOnce(): Unit = runBlocking {
        seedUnrelated(); val before = snapshots(); val source = explicit()
        val equivalent = source.copy(name = " Synthetic world ", createdAt = 9, updatedAt = 10,
            entries = source.entries.map { it.copy(id = "regenerated") })
        val imported = transfers.importNew(decoded(pkg(source, equivalent)))
        val (_, chosen) = selected(imported)
        assertEquals(1, chosen.size); assertEquals("EXPLICIT_V2", chosen.single().entries.single().content)
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val matches = engine.evaluateAll(chosen, emptyList())
        assertEquals(1, matches.size)
        assertEquals(1, Regex("EXPLICIT_V2").findAll(engine.buildWorldBookPrompt(matches, "Synthetic", "Player")).count())
        assertOriginals(before)
    }

    @Test fun sameIdDifferentPayloadDoesNotReplaceUnrelatedOriginal(): Unit = runBlocking {
        seedUnrelated(); val source = explicit().copy(id = "shared")
        books.save(source.copy(entries = source.entries.map { it.copy(content = "ORIGINAL_LOCAL") }))
        val before = snapshots()
        val different = source.copy(entries = source.entries.map { it.copy(content = "INLINE_OTHER") })
        val imported = transfers.importNew(decoded(pkg(source, different)))
        val (cold, chosen) = selected(imported)
        assertEquals(2, chosen.size); assertEquals(2, cold.worldBookIds.distinct().size)
        assertEquals(setOf("EXPLICIT_V2", "INLINE_OTHER"), chosen.map { it.entries.single().content }.toSet())
        assertFalse(cold.worldBookIds.contains("shared"))
        assertOriginals(before)
    }

    @Test fun reexportAndReimportRetainEachVersionOnce(): Unit = runBlocking {
        seedUnrelated(); val first = transfers.importNew(decoded(pkg()))
        assertBoth("ROUND_FIRST", first)
        val before = snapshots()
        val reexported = transfers.decode(transfers.exportJson(first.id))
        assertNull(reexported.card.characterBook); assertEquals(2, reexported.worldBooks.size)
        val again = transfers.importNew(reexported)
        assertBoth("ROUND_AGAIN", again); assertOriginals(before)
        assertEquals(first.worldBookIds.toSet(), again.worldBookIds.toSet())
        assertEquals(2, books.getAll().size)
    }

}
