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
import kotlinx.serialization.json.*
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
class PresetDependencyIdentityBoundaryTest {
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
            val twins = Json.parseToJsonElement(presetFixtureJson("twins.json")).jsonObject
            val single = JsonArray(twins.getValue("worldBooks").jsonArray.take(1))
            zip.putNextEntry(ZipEntry("assets/source-review/single.json"))
            zip.write(JsonObject(twins + ("worldBooks" to single)).toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for (name in listOf("card.json", "world.json", "other.json", "same-name-other.json", "same-id-other.json", "collision-card.json", "blank-card.json", "versions-card.json", "twins.json", "swapped.json")) {
                zip.putNextEntry(ZipEntry("assets/source-review/$name"))
                zip.write(presetFixtureJson(name).toByteArray(Charsets.UTF_8))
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
        reopen()
    }

    private fun reopen() {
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

    private suspend fun coldSelected(id: String, count: Int): List<WorldBook> {
        val coldStorage = JsonFileStorage(app)
        val coldCard = CharacterRepository(coldStorage).getById(id, requireReadable = true)!!
        assertEquals(count, coldCard.worldBookIds.size)
        assertEquals(count, coldCard.worldBookIds.distinct().size)
        val coldBooks = WorldBookRepository(coldStorage)
        return coldCard.worldBookIds.map { coldBooks.getById(it, requireReadable = true)!! }
    }

    @Test fun explicitVersionsSurviveManifestSupplementAndColdReimport(): Unit = runBlocking {
        val entry = character.copy(file = "source-review/versions-card.json",
            worldBookPresetKeys = listOf("source", "other", "other"))
        val first = service.importEntryAsNew(entry)
        val selected = coldSelected(first, 3)
        assertEquals(listOf("source", "source", "other"), selected.map { it.sourcePresetKey })
        assertEquals(listOf(2, 1, 1), selected.map { it.sourcePresetVersion })
        assertEquals(listOf("explicit two", "explicit one", "different synthetic content"),
            selected.map { it.entries.single().content })
        assertEquals(listOf("explicit-2", "explicit-1", "other-world"),
            service.characterPackage(entry).worldBooks.map { it.id })
        val originals = books.getAll().associate { it.id to record("world_books", it.id).readBytes() }
        val again = coldSelected(service.importEntryAsNew(entry), 3)
        assertEquals(selected.map { it.id }, again.map { it.id })
        assertEquals(3, books.getAll().size)
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
    }

    @Test fun distinctDeclaredSourcesWithSameRawIdAreBothMaterialized(): Unit = runBlocking {
        inject(service, "manifest", PresetManifest(entries = listOf(character, world,
            other.copy(file = "source-review/same-id-other.json"))))
        val entry = character.copy(worldBookPresetKeys = listOf("source", "other"))
        val pkg = service.characterPackage(entry)
        assertEquals(2, pkg.worldBooks.size)
        assertEquals(1, pkg.worldBooks.map { it.id }.distinct().size)
        val first = service.importEntryAsNew(entry)
        val selected = coldSelected(first, 2)
        assertEquals(setOf("source", "other"), selected.map { it.sourcePresetKey }.toSet())
        assertEquals(setOf("same synthetic content", "different synthetic content"),
            WorldBookEngine().evaluateAll(selected, emptyList()).map { it.entry.content }.toSet())
        val originals = books.getAll().associate { it.id to record("world_books", it.id).readBytes() }
        val second = service.importEntryAsNew(entry)
        assertEquals(selected.map { it.id }, coldSelected(second, 2).map { it.id })
        assertEquals(2, books.getAll().size)
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
    }

    @Test fun declaredKeyCannotCollideWithUnkeyedRawId(): Unit = runBlocking {
        val entry = character.copy(file = "source-review/collision-card.json")
        val pkg = service.characterPackage(entry)
        assertEquals("Declared and legacy identity namespaces must stay separate", 2, pkg.worldBooks.size)
        val id = service.importEntryAsNew(entry)
        val selected = coldSelected(id, 2)
        assertEquals(setOf("character", "source"), selected.map { it.sourcePresetKey }.toSet())
        assertEquals(setOf("legacy namespace content", "same synthetic content"),
            WorldBookEngine().evaluateAll(selected, emptyList()).map { it.entry.content }.toSet())
    }

    @Test fun blankKeysRetainSeparateLegacyIdsThroughCatalogResolution(): Unit = runBlocking {
        val entry = character.copy(file = "source-review/blank-card.json", worldBookPresetKeys = emptyList())
        val pkg = service.characterPackage(entry)
        assertEquals("Blank keys are not a shared dependency identity", 2, pkg.worldBooks.size)
        val id = service.importEntryAsNew(entry)
        val selected = coldSelected(id, 2)
        assertEquals(setOf("Legacy 1", "Legacy 2"), selected.map { it.name }.toSet())
        assertEquals(setOf("legacy content 1", "legacy content 2"),
            WorldBookEngine().evaluateAll(selected, emptyList()).map { it.entry.content }.toSet())
    }

    @Test fun ordinaryDecodedPackageRetainsSameIdSourcesInReverseOrder(): Unit = runBlocking {
        inject(service, "manifest", PresetManifest(entries = listOf(character, world,
            other.copy(file = "source-review/same-id-other.json"))))
        val pkg = service.characterPackage(character.copy(worldBookPresetKeys = listOf("other", "source")))
        // Exercise normal JSON import validation too, without a catalog preset key.
        val raw = storage.json.encodeToString(CharacterCardPackage.serializer(), pkg.copy(
            worldBooks = pkg.worldBooks.map { it.copy(name = "World") }))
        val decoded = transfers.decode(raw)
        assertEquals(listOf("other", "source"), decoded.worldBooks.map { it.sourcePresetKey })
        val first = transfers.importNew(decoded)
        val selected = coldSelected(first.id, 2)
        assertEquals(listOf("other", "source"), selected.map { it.sourcePresetKey })
        assertEquals(setOf("different synthetic content", "same synthetic content"),
            WorldBookEngine().evaluateAll(selected, emptyList()).map { it.entry.content }.toSet())
        val originals = selected.associate { it.id to record("world_books", it.id).readBytes() }
        val second = transfers.importNew(decoded)
        assertEquals(selected.map { it.id }, coldSelected(second.id, 2).map { it.id })
        assertEquals(2, books.getAll().size)
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
    }

    @Test fun emptyKeyOrdinaryPackageCreatesThenReusesLegacyBookWithoutRewritingIt(): Unit = runBlocking {
        val pkg = service.characterPackage(character)
        val decoded = transfers.decode(storage.json.encodeToString(CharacterCardPackage.serializer(),
            pkg.copy(worldBooks = pkg.worldBooks.map { it.copy(sourcePresetKey = "") })))
        val first = transfers.importNew(decoded)
        val selected = coldSelected(first.id, 1).single()
        assertNull(selected.sourcePresetKey)
        assertEquals("same synthetic content", WorldBookEngine().evaluateAll(listOf(selected), emptyList()).single().entry.content)
        val original = record("world_books", selected.id).readBytes()
        val second = transfers.importNew(decoded)
        assertEquals(listOf(selected.id), coldSelected(second.id, 1).map { it.id })
        assertEquals(1, books.getAll().size)
        assertArrayEquals(original, record("world_books", selected.id).readBytes())
    }
    @Test fun claimedSiblingStillAmbiguousWithTwoFreeCopies(): Unit = runBlocking {
        val a = WorldBook("a", "Lore", sourcePresetKey = "K", sourcePresetVersion = 2,
            entries = listOf(WorldBookEntry(id = "entry", content = "A", constant = true)))
        val originals = listOf(a, a.copy(id = "one"), a.copy(id = "two"))
        originals.forEach { books.save(it) }
        val pkg = service.characterPackage(character).copy(
            worldBooks = listOf(a.copy(sourcePresetVersion = null), a.copy(id = "remote")))
        val raw = storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)
        reopen()
        val imported = transfers.importNew(transfers.decode(raw))
        val (base, explicit) = coldSelected(imported.id, 2)
        assertEquals(a.id, base.id)
        assertFalse(originals.any { it.id == explicit.id })
        assertEquals(4, books.getAll().size)
    }

    private suspend fun checkClaimedSibling(content: String, reverse: Boolean) {
        fun book(id: String, body: String) = WorldBook(id, "Lore", sourcePresetKey = "K",
            sourcePresetVersion = 2, entries = listOf(WorldBookEntry(id = "entry-$id", content = body, constant = true)))
        val a = book("a", "A")
        val b = book("b", "B")
        books.save(a)
        books.save(b)
        val originals = listOf(a, b).associate { it.id to record("world_books", it.id).readBytes() }
        val declarations = listOf(a.copy(sourcePresetVersion = null), book("remote", content))
        val pkg = service.characterPackage(character).copy(
            worldBooks = if (reverse) declarations.reversed() else declarations)
        val raw = storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)
        reopen()
        val imported = transfers.importNew(transfers.decode(raw))
        val selected = coldSelected(imported.id, 2)
        val (unversioned, explicit) = if (reverse) selected.reversed() else selected
        assertEquals(a.id, unversioned.id)
        assertEquals(content, explicit.entries.single().content)
        assertEquals("K", explicit.sourcePresetKey)
        assertEquals(2, explicit.sourcePresetVersion)
        if (content == "B") {
            assertEquals(b.id, explicit.id)
            assertEquals(2, books.getAll().size)
        } else {
            assertFalse(explicit.id in originals)
            assertEquals(3, books.getAll().size)
        }
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
        val repeats = List(2) {
            reopen()
            val copy = transfers.importNew(transfers.decode(raw))
            val loaded = coldSelected(copy.id, 2)
            val (base, versioned) = if (reverse) loaded.reversed() else loaded
            assertEquals(a.id, base.id)
            assertEquals(content, versioned.entries.single().content)
            assertEquals("K", versioned.sourcePresetKey)
            assertEquals(2, versioned.sourcePresetVersion)
            originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
            books.getAll().size to versioned.id
        }
        assertEquals(List(2) { (if (content == "B") 2 else 3) to explicit.id }, repeats)
    }

    @Test fun claimedSiblingSamePayload(): Unit = runBlocking { checkClaimedSibling("A", false) }
    @Test fun claimedSiblingSamePayloadReversed(): Unit = runBlocking { checkClaimedSibling("A", true) }
    @Test fun claimedSiblingNewPayload(): Unit = runBlocking { checkClaimedSibling("C", false) }
    @Test fun claimedSiblingNewPayloadReversed(): Unit = runBlocking { checkClaimedSibling("C", true) }
    @Test fun claimedSiblingAvailablePayload(): Unit = runBlocking { checkClaimedSibling("B", false) }
    @Test fun claimedSiblingAvailablePayloadReversed(): Unit = runBlocking { checkClaimedSibling("B", true) }

    @Test fun localCopyKeepsAmbiguousLegacyBinding(): Unit = runBlocking {
        val a = WorldBook("a", "Lore", description = "original A")
        val b = WorldBook("b", "lore", description = "original B")
        books.save(a)
        books.save(b)
        val card = CharacterCard.create("Synthetic", greeting = "Hello").copy(worldBookIds = listOf(a.id))
        cards.save(card)
        val originals = listOf(a, b).associate { it.id to record("world_books", it.id).readBytes() }
        val copies = List(2) { transfers.duplicate(card.id).id }
        reopen()
        assertEquals(2, books.getAll().size)
        copies.forEach { assertEquals(a.id, coldSelected(it, 1).single().id) }
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
        books.save(a.copy(description = "edited A"))
        copies.forEach { assertEquals("edited A", coldSelected(it, 1).single().description) }

        val external = transfers.importNew(transfers.decode(transfers.exportJson(card.id)))
        assertFalse(coldSelected(external.id, 1).single().id in setOf(a.id, b.id))
        assertEquals(3, books.getAll().size)
    }

    @Test fun singleAfterTwinsKeepsOriginalBindingAcrossColdImports(): Unit = runBlocking {
        val twins = character.copy(file = "source-review/twins.json")
        val first = coldSelected(service.importEntryAsNew(twins), 2)
        val target = first.single { it.entries.single().content == "explicit two" }
        assertNotEquals("explicit-2", target.id)
        val originals = first.associate { it.id to record("world_books", it.id).readBytes() }
        repeat(2) {
            reopen()
            val selected = coldSelected(service.importEntryAsNew(character.copy(file = "source-review/single.json")), 1)
            assertEquals(2, books.getAll().size)
            assertEquals(target.id, selected.single().id)
            originals.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
        }
    }

    private suspend fun checkTwins(reverse: Boolean) {
        fun preset(swapped: Boolean) = character.copy(
            file = if (swapped) "source-review/swapped.json" else "source-review/twins.json",
            worldBookPresetKeys = listOf("source", "source"))
        val first = coldSelected(service.importEntryAsNew(preset(reverse)), 2)
        val ids = first.associate { it.entries.single().content to it.id }
        assertEquals(setOf("explicit one", "explicit two"), ids.keys)
        assertEquals(2, books.getAll().size)
        val original = first.associate { it.id to record("world_books", it.id).readBytes() }
        for (swap in listOf(reverse, !reverse)) {
            reopen()
            val again = coldSelected(service.importEntryAsNew(preset(swap)), 2)
            assertEquals(2, books.getAll().size)
            val order = listOf("explicit two", "explicit one").let { if (swap) it.reversed() else it }
            assertEquals(order.map { ids.getValue(it) }, again.map { it.id })
            original.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
        }
    }

    @Test fun twinsStayBound(): Unit = runBlocking { checkTwins(false) }
    @Test fun reversedTwinsStayBound(): Unit = runBlocking { checkTwins(true) }
}
