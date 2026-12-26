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
class WorldBookInheritanceTest {
    private lateinit var app: ChatBarApp
    private lateinit var storage: JsonFileStorage
    private lateinit var cards: CharacterRepository
    private lateinit var books: WorldBookRepository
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
    }
    @After fun teardown() {
        app.applicationScope.cancel()
        ChatBarApp::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, previousApp)
    }
    private fun record(type: String, id: String) = File(app.filesDir, "entities/$type/$id.json")
    private fun book(id: String, name: String, text: String, key: String? = null, version: Int? = null) =
        WorldBook(id, name, sourcePresetKey = key, sourcePresetVersion = version,
            entries = listOf(WorldBookEntry(id, constant = true, content = text)))

    private suspend fun load(
        rows: List<WorldBook>, inline: WorldBook? = null, previous: String? = null
    ): Pair<String, List<WorldBook>> {
        val disk = JsonFileStorage(app)
        val service = CharacterCardTransferService(app, CharacterRepository(disk), WorldBookRepository(disk),
            FormatCardRepository(disk), RagRepository(disk), disk.json)
        val pkg = CharacterCardPackage(
            card = PackagedCharacterCard(name = "Demo", greeting = "Hello", characterBook = inline),
            worldBooks = rows
        )
        val decoded = service.decode(disk.json.encodeToString(CharacterCardPackage.serializer(), pkg))
        val card = if (previous == null) service.importNew(decoded, presetKey = "P", presetVersion = 3)
            else service.overwrite(previous, decoded, "P", 3)
        val cold = JsonFileStorage(app)
        val ids = CharacterRepository(cold).getById(card.id, requireReadable = true)!!.worldBookIds
        val stored = WorldBookRepository(cold)
        return card.id to ids.map { stored.getById(it, requireReadable = true)!! }
    }

    @Test fun materializedAliasKeepsOneBindingAcrossOverwrite(): Unit = runBlocking {
        val x = book("x", "Lore", "X", "P", 3)
        val inline = book("x", "Lore", "X").copy(entries = listOf(x.entries.single().copy(id = "inline")))
        val (id, first) = load(listOf(x), inline)
        val file = record("world_books", first.single().id)
        val original = file.readBytes()
        assertEquals(first, load(listOf(x), inline, id).second)
        assertEquals(first, load(listOf(x), inline).second)
        assertArrayEquals(original, file.readBytes())
        assertEquals(1, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun growingPackageKeepsInheritedBookForItsOwner(): Unit = runBlocking {
        val a = book("a", "Alpha", "A")
        val b = book("b", "Beta", "B", "P", 2)
        val seed = load(listOf(a)).second.single()
        val first = load(listOf(b, a)).second
        assertEquals(seed, first.last())
        assertEquals(listOf("B", "A"), first.map { it.entries.single().content })
        assertEquals(first.reversed(), load(listOf(a, b)).second)
        assertEquals(2, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun identicalTextCannotProveAnAbsentIdOrResolveATie() {
        val raw = book("", "Lore", "X")
        val declared = raw.copy(sourcePresetKey = "P", sourcePresetVersion = 3)
        assertEquals(2, WorldBookReusePolicy.packagedDependencies(listOf(raw), declared, "P", 3).size)
        val sources = listOf(declared.copy(id = "a"), declared.copy(id = "b"))
        assertEquals(listOf(null, null), WorldBookReusePolicy.reusablePackagedDependencies(
            sources, listOf(declared.copy(id = "stored"))))
    }

    @Test fun equalBodiesAreNotAliasesAcrossBookIds(): Unit = runBlocking {
        val a = book("a", "Alpha", "Shared")
        val b = book("b", "Beta", "Shared", "P", 3)
        val seed = load(listOf(b)).second.single()
        val first = load(listOf(a, b)).second
        assertEquals(listOf("Alpha", "Beta"), first.map { it.name })
        assertEquals(seed, first.last())
        assertNotEquals(first.first().id, seed.id)
        assertEquals(first.reversed(), load(listOf(b, a)).second)
        assertEquals(first, load(listOf(a, b)).second)
        assertEquals(2, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun editedInheritedBindingAndExplicitSiblingStayInOrder(): Unit = runBlocking {
        val a = book("a", "Alpha", "A")
        val b = book("b", "Beta", "B", "P", 3)
        val seed = load(listOf(a)).second.single()
        books.save(seed.copy(entries = listOf(seed.entries.single().copy(content = "Edited"))))
        val original = record("world_books", seed.id).readBytes()
        val result = load(listOf(b, a)).second
        assertEquals(seed.id, result.last().id)
        assertEquals(seed.entries.single().id, result.last().entries.single().id)
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        assertEquals("B\n\nEdited", engine.buildWorldBookPrompt(
            engine.evaluateAll(result, emptyList()), "Demo", "Player"))
        assertEquals(result.reversed(), load(listOf(a, b)).second)
        assertArrayEquals(original, record("world_books", seed.id).readBytes())
    }

    @Test fun unnamedOverwriteUsesOnlyThisCardsBoundPayload(): Unit = runBlocking {
        val rows = listOf(book("a", "", "A"))
        val (id, first) = load(rows)
        val other = load(rows).second
        assertNotEquals(first.single().id, other.single().id)
        repeat(2) { assertEquals(first, load(rows, previous = id).second) }
        assertEquals(2, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun retryRecognizesFilledNameButNotDifferentParentVersion(): Unit = runBlocking {
        val card = CharacterCard("card", "Demo", createdAt = 1, updatedAt = 1,
            worldBookIds = listOf("x"), characterBook = book("x", "", "X"))
        suspend fun migrate(input: CharacterCard): List<WorldBook> {
            CharacterRepository(JsonFileStorage(app)).save(input)
            val disk = JsonFileStorage(app)
            WorldBookMigration(disk, CharacterRepository(disk), WorldBookRepository(disk)).run()
            val cold = JsonFileStorage(app)
            val ids = CharacterRepository(cold).getById(input.id, requireReadable = true)!!.worldBookIds
            val stored = WorldBookRepository(cold)
            return ids.map { stored.getById(it, requireReadable = true)!! }
        }
        val first = migrate(card)
        assertEquals("x", first.single().id)
        assertEquals(first, migrate(card))
        books.save(book("x", "Local", "Local", "Q", 1))
        val v2 = card.copy(sourcePresetKey = "P", sourcePresetVersion = 2)
        val v3 = v2.copy(sourcePresetVersion = 3)
        val prior = migrate(v2).last()
        val next = migrate(v3).last()
        assertEquals(2, prior.sourcePresetVersion)
        assertEquals(3, next.sourcePresetVersion)
        assertNotEquals(prior.id, next.id)
        assertEquals(next, migrate(v3).last())
    }
}
