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
    private suspend fun checkReservedNames(reverse: Boolean, previousCopy: Boolean = false) {
        fun book(id: String, name: String, body: String, key: String? = null) = WorldBook(
            id, name, sourcePresetKey = key, sourcePresetVersion = if (key == null) null else 1,
            entries = listOf(WorldBookEntry("entry-$id", content = body, constant = true)))
        books.save(book("b", "b", "LOCAL_K", "K"))
        val original = record("world_books", "b").readBytes()
        val a = book("a", "b", "PACK_A")
        val c = book("c", "b (2)", "PACK_C")
        val k = book("remote", "remote", "PACK_K", "K")
        fun encode(items: List<WorldBook>) = storage.json.encodeToString(CharacterCardPackage.serializer(),
            CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic", greeting = "Hello"), worldBooks = items))
        if (previousCopy) {
            val earlier = transfers.importNew(transfers.decode(encode(listOf(a, k))))
            assertEquals("b (2)", books.getById(earlier.worldBookIds.first())!!.name)
        }
        val requested = if (reverse) listOf(k, c, a) else listOf(a, c, k)
        val raw = encode(requested)
        val rounds = List(3) {
            val disk = JsonFileStorage(app)
            val repo = WorldBookRepository(disk)
            val service = CharacterCardTransferService(app, CharacterRepository(disk), repo,
                FormatCardRepository(disk), RagRepository(disk), disk.json)
            val imported = service.importNew(service.decode(raw))
            val cold = JsonFileStorage(app)
            val card = CharacterRepository(cold).getById(imported.id, requireReadable = true)!!
            val stored = WorldBookRepository(cold)
            val selected = card.worldBookIds.map { stored.getById(it, requireReadable = true)!! }
            assertEquals("b", selected[requested.indexOf(k)].id)
            assertArrayEquals(original, record("world_books", "b").readBytes())
            selected to stored.getAll().size
        }
        val expected = requested.map { if (it == k) "LOCAL_K" else it.entries.single().content }
        assertEquals(List(3) { expected }, rounds.map { (items, _) -> items.map { it.entries.single().content } })
        val first = rounds.first().first
        if (!previousCopy) {
            assertEquals("b (2)", first[requested.indexOf(c)].name)
            assertEquals("b (3)", first[requested.indexOf(a)].name)
            assertEquals(3, rounds.first().second)
        }
        assertTrue(rounds.all { it == rounds.first() })
    }

    @Test fun reservedNamesForward(): Unit = runBlocking { checkReservedNames(false) }
    @Test fun reservedNamesReverse(): Unit = runBlocking { checkReservedNames(true) }
    @Test fun reservedNamesWithEarlierCopy(): Unit = runBlocking { checkReservedNames(false, true) }
    @Test fun reservedNamesWithEarlierCopyReverse(): Unit = runBlocking { checkReservedNames(true, true) }

    @Test fun reservedNamesRejectAmbiguousSuffixes(): Unit = runBlocking {
        val local = WorldBook("b", "b", sourcePresetKey = "K")
        val a = WorldBook("a", "b", entries = listOf(WorldBookEntry("entry", content = "PACK_A", constant = true)))
        books.save(local)
        books.save(a.copy(id = "one", name = "b (2)"))
        books.save(a.copy(id = "two", name = "b (3)"))
        val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic", greeting = "Hello"),
            worldBooks = listOf(a, local))
        val raw = storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)
        val imported = transfers.importNew(transfers.decode(raw))
        val cold = JsonFileStorage(app)
        val ids = CharacterRepository(cold).getById(imported.id, requireReadable = true)!!.worldBookIds
        assertEquals("b", ids.last())
        assertFalse(ids.first() in setOf("one", "two", "b"))
        assertEquals("PACK_A", WorldBookRepository(cold).getById(ids.first())!!.entries.single().content)
    }

    private suspend fun checkReplayMatrix(
        sameName: Boolean, occupied: Boolean,
        parent: String? = null, version: Int? = null, marker: String? = null, reverse: Boolean = false,
        neighborKey: String? = null, neighborVersion: Int? = 3
    ) {
        fun book(id: String, name: String, text: String) = WorldBook(id, name, sourcePresetKey = marker, sourcePresetVersion = version.takeIf { marker == "P" },
            entries = listOf(WorldBookEntry(id, content = text, constant = true)))
        val a = book("a", "Lore", "A")
        val c = book("c", if (sameName) " LORE " else " LORE (2) ", "C")
        val k = book("local", "Lore", "K").copy(sourcePresetKey = "K")
        if (occupied) books.save(k)
        val neighbor = neighborKey?.let { a.copy(id = "neighbor", sourcePresetKey = it, sourcePresetVersion = neighborVersion) }
        neighbor?.let { books.save(it) }
        val neighborBytes = neighbor?.let { record("world_books", it.id).readBytes() }
        val items = (if (occupied) listOf(a, c, k) else listOf(a, c)).let { if (reverse) it.reversed() else it }
        var bytes = emptyMap<File, ByteArray>()
        val identities = listOf(items, items.reversed(), items).map { order ->
            val disk = JsonFileStorage(app)
            val repo = WorldBookRepository(disk)
            val service = CharacterCardTransferService(app, CharacterRepository(disk), repo,
                FormatCardRepository(disk), RagRepository(disk), disk.json)
            val pkg = CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic", greeting = "Hello"),
                worldBooks = order)
            val imported = service.importNew(service.decode(storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)),
                presetKey = parent, presetVersion = version)
            val cold = JsonFileStorage(app)
            val card = CharacterRepository(cold).getById(imported.id, requireReadable = true)!!
            val stored = WorldBookRepository(cold)
            val selected = card.worldBookIds.map { stored.getById(it, requireReadable = true)!! }
            assertEquals(order.map { it.entries.single().content }, selected.map { it.entries.single().content })
            if (parent != null) selected.filter { it.id != "local" }.forEach {
                assertEquals(parent, it.sourcePresetKey)
                assertEquals(version, it.sourcePresetVersion)
            }
            if (bytes.isEmpty()) bytes = selected.associate { book ->
                val file = record("world_books", book.id)
                file to file.readBytes()
            }
            bytes.forEach { (file, value) -> assertArrayEquals(value, file.readBytes()) }
            selected.associate { it.entries.single().content to it.id } to stored.getAll().size
        }
        if (neighbor != null) {
            assertArrayEquals(neighborBytes, record("world_books", neighbor.id).readBytes())
            assertFalse(neighbor.id in identities.first().first.values)
        }
        assertEquals(List(3) { items.size + if (neighbor != null) 1 else 0 }, identities.map { it.second })
        assertEquals(List(3) { identities.first() }, identities)
    }

    @Test fun presetOtherSource(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, neighborKey = "Q")
    }
    @Test fun presetOtherVersion(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, reverse = true, neighborKey = "P", neighborVersion = 2)
    }
    @Test fun presetSameNameDifferentPayload(): Unit = runBlocking {
        checkReplayMatrix(true, false, "P", 3)
    }
    @Test fun presetVersion(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, null, false)
    }
    @Test fun presetVersionReverse(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, null, true)
    }
    @Test fun presetUnversioned(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", null, null, false)
    }
    @Test fun presetUnversionedReverse(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", null, null, true)
    }
    @Test fun presetBlank(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, " ", false)
    }
    @Test fun presetBlankReverse(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, " ", true)
    }
    @Test fun presetExplicit(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, "P", false)
    }
    @Test fun presetExplicitReverse(): Unit = runBlocking {
        checkReplayMatrix(false, false, "P", 3, "P", true)
    }
    @Test fun matrixSameNames(): Unit = runBlocking { checkReplayMatrix(true, false) }
    @Test fun matrixSameNamesOccupied(): Unit = runBlocking { checkReplayMatrix(true, true) }
    @Test fun matrixSuffix(): Unit = runBlocking { checkReplayMatrix(false, false) }
    @Test fun matrixSuffixOccupied(): Unit = runBlocking { checkReplayMatrix(false, true) }

    private suspend fun checkNameReplay(marker: String?, reverse: Boolean, rename: Boolean) {
        fun book(id: String, name: String, body: String, key: String?) = WorldBook(id, name,
            sourcePresetKey = key, sourcePresetVersion = if (key == "K") 1 else null,
            entries = listOf(WorldBookEntry(id, content = body, constant = true)))
        val k = book("remote", "remote", "REMOTE", "K")
        val a = book("a", "b", "A", marker)
        val c = book("c", "b (2)", "C", marker)
        books.save(book("k", "b", "LOCAL", "K"))
        fun file(id: String) = record("world_books", id)
        val originalK = file("k").readBytes()
        fun encode(items: List<WorldBook>) = storage.json.encodeToString(CharacterCardPackage.serializer(),
            CharacterCardPackage(card = PackagedCharacterCard(name = "Synthetic", greeting = "Hello"), worldBooks = items))
        suspend fun coldImport(raw: String): Pair<List<WorldBook>, Int> {
            val disk = JsonFileStorage(app)
            val transfer = CharacterCardTransferService(app, CharacterRepository(disk), WorldBookRepository(disk),
                FormatCardRepository(disk), RagRepository(disk), disk.json)
            val id = transfer.importNew(transfer.decode(raw)).id
            val cold = JsonFileStorage(app)
            val ids = CharacterRepository(cold).getById(id, requireReadable = true)!!.worldBookIds
            val stored = WorldBookRepository(cold)
            return ids.map { stored.getById(it, requireReadable = true)!! } to stored.getAll().size
        }
        val previous = if (rename) coldImport(encode(listOf(a, k))).first.first() else null
        if (previous != null) assertEquals("b (2)", previous.name)
        val items = if (rename) listOf(a, c, k) else listOf(a, k)
        val order = if (reverse) items.reversed() else items
        val raw = encode(order)
        val first = coldImport(raw)
        assertArrayEquals(originalK, file("k").readBytes())
        val originals = (first.first + listOfNotNull(previous)).filterNot { it.id == "k" }
            .associate { it.id to file(it.id).readBytes() }
        val local = first.first[order.indexOf(k)]
        assertEquals("k", local.id)
        if (rename) WorldBookRepository(JsonFileStorage(app)).save(local.copy(name = "z"))
        val afterEdit = file("k").readBytes()
        val rounds = listOf(first, coldImport(raw), coldImport(raw))
        val expected = order.map { if (it == k) "LOCAL" else it.entries.single().content }
        rounds.forEach { (selected, _) ->
            assertEquals("k", selected[order.indexOf(k)].id)
            assertEquals(expected, selected.map { it.entries.single().content })
        }
        assertEquals(List(3) { first.second }, rounds.map { it.second })
        assertEquals(List(3) { first.first.map { it.id } }, rounds.map { it.first.map { b -> b.id } })
        originals.forEach { (id, bytes) -> assertArrayEquals(bytes, file(id).readBytes()) }
        assertArrayEquals(afterEdit, file("k").readBytes())
        assertEquals(if (rename) "z" else "b", rounds.last().first[order.indexOf(k)].name)
    }

    @Test fun replayRenameNullForward(): Unit = runBlocking { checkNameReplay(null, false, true) }
    @Test fun replayRenameNullReverse(): Unit = runBlocking { checkNameReplay(null, true, true) }
    @Test fun replayRenameEmptyForward(): Unit = runBlocking { checkNameReplay("", false, true) }
    @Test fun replayRenameEmptyReverse(): Unit = runBlocking { checkNameReplay("", true, true) }
    @Test fun replayRenameSpaceForward(): Unit = runBlocking { checkNameReplay(" ", false, true) }
    @Test fun replayRenameSpaceReverse(): Unit = runBlocking { checkNameReplay(" ", true, true) }
    @Test fun replayOccupiedNullForward(): Unit = runBlocking { checkNameReplay(null, false, false) }
    @Test fun replayOccupiedNullReverse(): Unit = runBlocking { checkNameReplay(null, true, false) }
    @Test fun replayOccupiedEmptyForward(): Unit = runBlocking { checkNameReplay("", false, false) }
    @Test fun replayOccupiedEmptyReverse(): Unit = runBlocking { checkNameReplay("", true, false) }
    @Test fun replayOccupiedSpaceForward(): Unit = runBlocking { checkNameReplay(" ", false, false) }
    @Test fun replayOccupiedSpaceReverse(): Unit = runBlocking { checkNameReplay(" ", true, false) }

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
