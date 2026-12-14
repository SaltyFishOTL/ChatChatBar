package com.example.chatbar.domain.card

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.*
import com.example.chatbar.domain.rag.RagRepository
import com.example.chatbar.domain.worldbook.WorldBookEngine
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class PresetDependencySelectionTest {
    private lateinit var app: ChatBarApp
    private lateinit var storage: JsonFileStorage
    private lateinit var cards: CharacterRepository
    private lateinit var books: WorldBookRepository
    private lateinit var transfers: CharacterCardTransferService
    private lateinit var service: PresetCatalogService
    private var previousApp: Any? = null
    private lateinit var fixtureAssets: AssetManager
    private lateinit var fixtureArchive: File
    private val world = PresetEntry("source", PresetType.WORLD_BOOK, 2, file = "source-review/world.json", displayName = "World")
    private val other = PresetEntry("other", PresetType.WORLD_BOOK, 1, file = "source-review/other.json", displayName = "Other")
    private val character = PresetEntry("character", PresetType.CHARACTER, 1, file = "source-review/card.json", displayName = "Card",
        worldBookPresetKeys = listOf("source"))

    private fun inject(owner: Any, name: String, value: Any) {
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(owner, value)
    }

    @Before fun setup() {
        // Attach the real Application class without running app startup/network.
        app = ChatBarApp()
        val runtime = RuntimeEnvironment.getApplication()
        fixtureArchive = File.createTempFile("preset-source-fixture-", ".zip", runtime.cacheDir)
        ZipOutputStream(fixtureArchive.outputStream()).use { zip ->
            for (name in listOf("card.json", "world.json", "other.json")) {
                zip.putNextEntry(ZipEntry("assets/source-review/$name"))
                requireNotNull(javaClass.getResourceAsStream("/pr27/source-review/$name")).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        fixtureAssets = AssetManager::class.java.getDeclaredConstructor().newInstance()
        val cookie = AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java)
            .apply { isAccessible = true }.invoke(fixtureAssets, fixtureArchive.absolutePath) as Int
        check(cookie > 0)
        val context = object : ContextWrapper(runtime) { override fun getAssets() = fixtureAssets }
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }.invoke(app, context)
        val field = ChatBarApp::class.java.getDeclaredField("instance").apply { isAccessible = true }
        previousApp = field.get(null); field.set(null, app)
        storage = JsonFileStorage(app)
        cards = CharacterRepository(storage); books = WorldBookRepository(storage)
        val formats = FormatCardRepository(storage); val rag = RagRepository(storage)
        inject(app, "jsonFileStorage", storage); inject(app, "characterRepository", cards)
        inject(app, "worldBookRepository", books); inject(app, "formatCardRepository", formats)
        transfers = CharacterCardTransferService(app, cards, books, formats, rag, storage.json)
        service = PresetCatalogService(app, storage, transfers, FormatCardTransferService(formats, storage.json),
            WorldBookTransferService(books, storage.json), rag, storage.json)
        inject(service, "manifest", PresetManifest(entries = listOf(character, world, other)))
    }

    @After fun teardown() {
        app.applicationScope.cancel()
        if (::fixtureAssets.isInitialized) fixtureAssets.close()
        if (::fixtureArchive.isInitialized) fixtureArchive.delete()
        ChatBarApp::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, previousApp)
    }

    private fun record(type: String, id: String) = File(app.filesDir, "entities/$type/$id.json")

    @Test fun migratedSameSourceVersionsRemainStoredButPresetBindsOnlyItsResolvedBook(): Unit = runBlocking {
        val old = WorldBook("world", "World", entries = listOf(WorldBookEntry("entry", content = "same synthetic content", constant = true)),
            sourcePresetKey = "source", sourcePresetVersion = 1, createdAt = 1, updatedAt = 1)
        books.save(old)
        val oldBytes = record("world_books", "world").readBytes()
        cards.save(CharacterCard("legacy", "Legacy", greeting = "Synthetic greeting",
            characterBook = old.copy(sourcePresetVersion = 2), createdAt = 1, updatedAt = 1))
        WorldBookMigration(storage, cards, books).run()
        val preserved = books.getAll()
        assertEquals(setOf(1, 2), preserved.map { it.sourcePresetVersion }.toSet())
        assertEquals(2, preserved.size)
        val originals = preserved.associate { it.id to record("world_books", it.id).readBytes() }
        val pkg = service.characterPackage(character)
        // Direct transfer is the production resolution result. The catalog must
        // not broaden it afterward by binding every local version of that key.
        val directlyResolved = transfers.importNew(pkg, presetKey = character.presetKey, presetVersion = character.version)
        assertEquals(1, directlyResolved.worldBookIds.size)
        val importedId = service.importEntryAsNew(character)
        val actual = cards.getById(importedId, requireReadable = true)!!
        val selected = actual.worldBookIds.map { books.getById(it, requireReadable = true)!! }
        assertEquals("One resolved dependency must produce one chat injection", 1,
            WorldBookEngine().evaluateAll(selected, emptyList()).size)
        assertEquals(directlyResolved.worldBookIds, actual.worldBookIds)
        assertEquals(2, books.getAll().size)
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
        assertArrayEquals(oldBytes, record("world_books", "world").readBytes())
    }

    @Test fun missingLocalDependencyIsMaterializedAndBoundOnce(): Unit = runBlocking {
        val id = service.importEntryAsNew(character)
        val actual = cards.getById(id, requireReadable = true)!!
        assertEquals(1, actual.worldBookIds.size)
        val book = books.getById(actual.worldBookIds.single(), requireReadable = true)!!
        assertEquals("source", book.sourcePresetKey); assertEquals(2, book.sourcePresetVersion)
        assertEquals(1, books.getAll().size)
        assertEquals(1, WorldBookEngine().evaluateAll(listOf(book), emptyList()).size)
    }

    @Test fun separateDeclaredKeysAreNotCollapsedAndUnrelatedLocalBooksStayUnbound(): Unit = runBlocking {
        books.save(WorldBook("unrelated", "Unrelated", sourcePresetKey = "not-a-dependency", sourcePresetVersion = 9))
        val entry = character.copy(worldBookPresetKeys = listOf("source", "other"))
        val id = service.importEntryAsNew(entry)
        val actual = cards.getById(id, requireReadable = true)!!
        val selected = actual.worldBookIds.map { books.getById(it, requireReadable = true)!! }
        assertEquals(2, selected.size)
        assertEquals(setOf("source", "other"), selected.map { it.sourcePresetKey }.toSet())
        assertFalse("unrelated" in actual.worldBookIds)
        assertEquals(2, WorldBookEngine().evaluateAll(selected, emptyList()).size)
        assertEquals(3, books.getAll().size)
    }
}
