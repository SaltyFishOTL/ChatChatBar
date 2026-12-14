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
class WorldBookPackageVersionRoundTripTest {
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
    private fun book(id: String, version: Int) = WorldBook(id, if (version == 1) "A first local v1" else "Z last local v2",
        description = "Local edited description $version",
        entries = listOf(WorldBookEntry("entry-$version", content = "Local edited content $version", constant = true)),
        sourcePresetKey = "synthetic-source", sourcePresetVersion = version, createdAt = version.toLong(), updatedAt = version.toLong())
    private suspend fun seed(ids: List<String>): CharacterCard {
        books.save(book("local-v1", 1)); books.save(book("local-v2", 2))
        assertEquals(listOf("local-v1", "local-v2"), books.getAll().map { it.id })
        return CharacterCard("source-card", "Synthetic source card", greeting = "Synthetic greeting",
            worldBookIds = ids, createdAt = 1, updatedAt = 1).also { cards.save(it) }
    }
    private fun snapshots(): Map<File, ByteArray> = mapOf(
        record("character_cards", "source-card").let { it to it.readBytes() },
        record("world_books", "local-v1").let { it to it.readBytes() },
        record("world_books", "local-v2").let { it to it.readBytes() })
    private suspend fun checkImported(label: String, pkg: CharacterCardPackage, expected: List<String>, before: Map<File, ByteArray>) {
        val imported = transfers.importNew(pkg)
        val cold = CharacterRepository(JsonFileStorage(app)).getById(imported.id, requireReadable = true)!!
        val preserved = before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) }
        File("build/origin-safety-evidence/PACKAGE_VERSION_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("expected", JsonArray(expected.map(::JsonPrimitive)))
                put("actual", JsonArray(imported.worldBookIds.map(::JsonPrimitive)))
                put("cold", JsonArray(cold.worldBookIds.map(::JsonPrimitive)))
                put("sourceBytesRetained", preserved)
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds)
        assertEquals("Explicit packaged dependencies must not be replaced by repository order", expected.sorted(), imported.worldBookIds.sorted())
    }
    @Test fun exportedV2ReimportsItsExactBookWhenV1SortsFirst(): Unit = runBlocking {
        val source = seed(listOf("local-v2")); val before = snapshots()
        val pkg = transfers.decode(transfers.exportJson(source.id))
        assertEquals("local-v2", pkg.worldBooks.single().id); assertEquals(2, pkg.worldBooks.single().sourcePresetVersion)
        checkImported("EXACT_ID", pkg, listOf("local-v2"), before)
    }
    @Test fun explicitVersionSelectsV2WhenPackageIdIsNotLocal(): Unit = runBlocking {
        val source = seed(listOf("local-v2")); val before = snapshots()
        val exported = transfers.decode(transfers.exportJson(source.id))
        val pkg = exported.copy(worldBooks = exported.worldBooks.map { it.copy(id = "remote-v2") })
        checkImported("VERSION", pkg, listOf("local-v2"), before)
    }
    @Test fun twoExplicitSelectedVersionsAreNotCollapsedDuringRoundTrip(): Unit = runBlocking {
        val source = seed(listOf("local-v1", "local-v2")); val before = snapshots()
        val pkg = transfers.decode(transfers.exportJson(source.id))
        assertEquals(setOf("local-v1", "local-v2"), pkg.worldBooks.map { it.id }.toSet())
        checkImported("TWO_EXPLICIT", pkg, listOf("local-v1", "local-v2"), before)
    }
    @Test fun onlyOneMatchingLocalSourceKeepsItsEditedBook(): Unit = runBlocking {
        val source = seed(listOf("local-v2"))
        val pkg = transfers.decode(transfers.exportJson(source.id))
        books.delete("local-v2")
        val before = mapOf(record("character_cards", source.id).let { it to it.readBytes() }, record("world_books", "local-v1").let { it to it.readBytes() })
        checkImported("SINGLE_EDITED", pkg, listOf("local-v1"), before)
        assertEquals("Local edited content 1", books.getById("local-v1", requireReadable = true)!!.entries.single().content)
    }

    private suspend fun assertMaterializedVersions(label: String, pkg: CharacterCardPackage,
        expected: List<Int>, before: Map<File, ByteArray>) {
        val imported = transfers.importNew(pkg)
        val coldStorage = JsonFileStorage(app)
        val cold = CharacterRepository(coldStorage).getById(imported.id, requireReadable = true)!!
        val selected = cold.worldBookIds.map { WorldBookRepository(coldStorage).getById(it, requireReadable = true)!! }
        val versions = selected.map { it.sourcePresetVersion }
        File("build/origin-safety-evidence/PACKAGE_VERSION_$label.json").apply {
            parentFile!!.mkdirs(); writeText(buildJsonObject {
                put("expectedVersions", JsonArray(expected.map(::JsonPrimitive)))
                put("actualVersions", JsonArray(versions.map { it?.let(::JsonPrimitive) ?: JsonNull }))
                put("originalBytesRetained", before.all { (file, bytes) -> file.isFile && file.readBytes().contentEquals(bytes) })
            }.toString())
        }
        before.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
        assertEquals(imported.worldBookIds, cold.worldBookIds)
        assertEquals(expected.size, selected.size)
        assertEquals(expected.toSet(), versions.toSet())
        assertEquals(expected.map { "Local edited content $it" }.toSet(), selected.flatMap { it.entries }.map { it.content }.toSet())
    }
    @Test fun twoExportedVersionsMaterializeSeparatelyWhenBothAreAbsent(): Unit = runBlocking {
        val source = seed(listOf("local-v1", "local-v2"))
        val pkg = transfers.decode(transfers.exportJson(source.id))
        books.delete("local-v1"); books.delete("local-v2")
        val before = mapOf(record("character_cards", source.id).let { it to it.readBytes() })
        assertMaterializedVersions("EMPTY_TARGET", pkg, listOf(1, 2), before)
    }
    @Test fun legacyInlineDistinctVersionRemainsBoundAlongsideExplicitVersion(): Unit = runBlocking {
        val source = seed(listOf("local-v2")); val before = snapshots()
        val exported = transfers.decode(transfers.exportJson(source.id))
        val pkg = exported.copy(card = exported.card.copy(characterBook = book("inline-v1", 1)))
        checkImported("INLINE_DISTINCT_VERSION", pkg, listOf("local-v2", "local-v1"), before)
    }
    @Test fun missingRequestedVersionCreatesItWithoutBorrowingAnotherVersion(): Unit = runBlocking {
        val source = seed(listOf("local-v2")); val before = snapshots()
        val exported = transfers.decode(transfers.exportJson(source.id))
        assertMaterializedVersions("MISSING_VERSION", exported.copy(worldBooks = listOf(book("remote-v3", 3))), listOf(3), before)
        assertEquals(3, books.getAll().size)
    }
    @Test fun sameVersionDistinctExplicitBindingsMaterializeWithoutCollapsing(): Unit = runBlocking {
        val source = seed(listOf("local-v2")); val exported = transfers.decode(transfers.exportJson(source.id))
        books.delete("local-v1"); books.delete("local-v2")
        val before = mapOf(record("character_cards", source.id).let { it to it.readBytes() })
        val first = book("variant-a", 2)
        val second = book("variant-b", 2).copy(entries = listOf(WorldBookEntry("variant-entry", content = "Different explicit variant", constant = true)))
        val imported = transfers.importNew(exported.copy(worldBooks = listOf(first, second)))
        before.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
        val cold = CharacterRepository(JsonFileStorage(app)).getById(imported.id, requireReadable = true)!!
        assertEquals(2, cold.worldBookIds.distinct().size)
        val contents = cold.worldBookIds.map { books.getById(it, requireReadable = true)!!.entries.single().content }.toSet()
        assertEquals(setOf("Local edited content 2", "Different explicit variant"), contents)
    }
    @Test fun duplicateRetainsAllExplicitBindingsWithoutChangingSourceRecords(): Unit = runBlocking {
        val source = seed(listOf("local-v1", "local-v2")); val before = snapshots()
        val copy = transfers.duplicate(source.id)
        before.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
        assertEquals(listOf("local-v1", "local-v2"), copy.worldBookIds)
        assertEquals(copy.worldBookIds, CharacterRepository(JsonFileStorage(app)).getById(copy.id, requireReadable = true)!!.worldBookIds)
    }
    @Test fun overwriteUsesThePackagedVersionAndKeepsOtherOriginalRecords(): Unit = runBlocking {
        val source = seed(listOf("local-v2")); val before = snapshots()
        cards.save(source.copy(id = "overwrite-target", name = "Keep target name", worldBookIds = listOf("local-v1")))
        val pkg = transfers.decode(transfers.exportJson(source.id))
        val updated = transfers.overwrite("overwrite-target", pkg)
        before.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
        assertEquals("Keep target name", updated.name)
        assertEquals(listOf("local-v2"), updated.worldBookIds)
        assertEquals(updated.worldBookIds, CharacterRepository(JsonFileStorage(app)).getById(updated.id, requireReadable = true)!!.worldBookIds)
    }
}
