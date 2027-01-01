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
        rows: List<WorldBook>, inline: WorldBook? = null, previous: String? = null,
        requestedName: String = "Demo", parent: String? = "P",
        documents: List<PackagedDocument> = emptyList()
    ): Pair<String, List<WorldBook>> {
        val disk = JsonFileStorage(app)
        val service = CharacterCardTransferService(app, CharacterRepository(disk), WorldBookRepository(disk),
            FormatCardRepository(disk), RagRepository(disk), disk.json)
        val pkg = CharacterCardPackage(
            card = PackagedCharacterCard(name = "Demo", greeting = "Hello", characterBook = inline),
            worldBooks = rows, documents = documents
        )
        val decoded = service.decode(disk.json.encodeToString(CharacterCardPackage.serializer(), pkg))
        val card = if (previous == null) service.importNew(decoded, requestedName, parent, parent?.let { 3 })
            else service.overwrite(previous, decoded, parent, parent?.let { 3 })
        val cold = JsonFileStorage(app)
        val ids = CharacterRepository(cold).getById(card.id, requireReadable = true)!!.worldBookIds
        val stored = WorldBookRepository(cold)
        return card.id to ids.map { stored.getById(it, requireReadable = true)!! }
    }

    @Test fun bindingBlankFirstEditUnnamedUnknownForward() = runBlocking { exerciseColdEdit(false, false, false, false) }
    @Test fun bindingBlankFirstEditUnnamedUnknownReverse() = runBlocking { exerciseColdEdit(false, false, false, true) }
    @Test fun bindingBlankFirstEditUnnamedKnownForward() = runBlocking { exerciseColdEdit(false, false, true, false) }
    @Test fun bindingBlankFirstEditUnnamedKnownReverse() = runBlocking { exerciseColdEdit(false, false, true, true) }
    @Test fun bindingBlankFirstEditNamedUnknownForward() = runBlocking { exerciseColdEdit(false, true, false, false) }
    @Test fun bindingBlankFirstEditNamedUnknownReverse() = runBlocking { exerciseColdEdit(false, true, false, true) }
    @Test fun bindingLiteralFirstEditUnnamedUnknownForward() = runBlocking { exerciseColdEdit(true, false, false, false) }
    @Test fun bindingLiteralFirstEditUnnamedUnknownReverse() = runBlocking { exerciseColdEdit(true, false, false, true) }
    @Test fun bindingLiteralFirstEditUnnamedKnownForward() = runBlocking { exerciseColdEdit(true, false, true, false) }
    @Test fun bindingLiteralFirstEditUnnamedKnownReverse() = runBlocking { exerciseColdEdit(true, false, true, true) }
    @Test fun bindingLiteralFirstEditNamedKnownForward() = runBlocking { exerciseColdEdit(true, true, true, false) }
    @Test fun bindingLiteralFirstEditNamedKnownReverse() = runBlocking { exerciseColdEdit(true, true, true, true) }
    @Test fun foreignAnchorUnchangedForward() = runBlocking { exerciseColdEdit(false, false, false, false, foreignEdited = false) }
    @Test fun foreignAnchorUnchangedReverse() = runBlocking { exerciseColdEdit(false, false, false, true, foreignEdited = false) }
    @Test fun foreignAnchorEditedForward() = runBlocking { exerciseColdEdit(false, false, false, false, foreignEdited = true) }
    @Test fun foreignAnchorEditedReverse() = runBlocking { exerciseColdEdit(false, false, false, true, foreignEdited = true) }

    @Test fun editedAnchorWithinSameOrigin() = runBlocking {
        exerciseColdEdit(false, false, false, false, foreignEdited = true, key = "P", version = 3)
    }
    @Test fun editedAnchorWithinSameOriginReverse() = runBlocking {
        exerciseColdEdit(false, false, false, true, foreignEdited = true, key = "P", version = 3)
    }
    @Test fun editedAnchorOtherVersion() = runBlocking {
        exerciseColdEdit(false, false, false, true, foreignEdited = true, key = "P", version = 4)
    }
    @Test fun ambiguousOverwriteStopsBeforeAttachments() = runBlocking {
        exerciseColdEdit(false, true, false, false, includeDocument = true)
    }

    private suspend fun exerciseColdEdit(
        literalFirst: Boolean, editLiteral: Boolean, explicit: Boolean, reverse: Boolean,
        foreignEdited: Boolean? = null, key: String = "Q", version: Int = 4,
        includeDocument: Boolean = false
    ) {
        val title = "Demo 世界书"
        val numbered = "$title (2)"
        val foreign = if (foreignEdited == null) emptyList() else listOf(book("q", "$title (3)", "Z", key, version))
        val old = listOf(
            book("u", if (literalFirst) numbered else title, "X", "P", 3),
            book("v", if (literalFirst) title else numbered, "Y", "P", 3)
        ) + foreign
        val storedOrder = if (literalFirst) old.indices.reversed().toList() else old.indices.toList()
        for (i in storedOrder) books.save(old[i])
        cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1,
            worldBookIds = storedOrder.map { old[it].id }))
        val edited = if (foreignEdited != null) 2 else if (editLiteral) 1 else 0
        val local = old[edited]
        val changed = local.copy(entries = listOf(local.entries.single().copy(
            content = if (foreignEdited != null) "Z*" else "Local " + local.entries.single().content)))
        val editor = WorldBookRepository(JsonFileStorage(app))
        val previouslyStored = editor.getById(local.id, requireReadable = true)!!
        assertEquals(local.copy(updatedAt = previouslyStored.updatedAt), previouslyStored)
        if (foreignEdited != false) editor.save(changed)
        val seed = old.toMutableList().apply { if (foreignEdited != false) set(edited, changed) }
        val before = JsonFileStorage(app)
        val prior = CharacterRepository(before).getById("old", requireReadable = true)!!
        assertEquals(storedOrder.map { seed[it].id }, prior.worldBookIds)
        val original = WorldBookRepository(before)
        assertEquals(old.size, original.getAll().size)
        val expected = seed.map { wanted ->
            val saved = original.getById(wanted.id, requireReadable = true)!!
            assertEquals(wanted.copy(updatedAt = saved.updatedAt), saved)
            saved
        }
        val bytes = old.associate { it.id to record("world_books", it.id).readBytes() }
        val cardBefore = record("character_cards", "old").readBytes()
        val input = listOf(
            book(if (explicit && !editLiteral) "u" else "a", "", "X", "P", 3),
            book(if (explicit && editLiteral) "v" else "b", title, "Y", "P", 3)
        ) + foreign
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val first = if (reverse) storedOrder.reversed() else storedOrder
        // These legacy collisions cannot preserve the previously bound pair
        // by title alone. The card, files and active prompt must survive both orders.
        val ambiguous = foreignEdited == null && !explicit && (!editLiteral || !literalFirst)
        val docs = if (includeDocument) listOf(PackagedDocument("note.txt", "txt", "demo")) else emptyList()
        val docRoot = File(app.filesDir, "documents")
        if (includeDocument) assertFalse(docRoot.exists())
        for ((round, order) in listOf(first, first.reversed()).withIndex()) {
            val (id, result) = try {
                load(order.map { input[it] }, previous = "old", parent = null, documents = docs)
            } catch (conflict: WorldBookBindingConflict) {
                if (!ambiguous) throw conflict
                assertTrue(conflict.message.orEmpty().contains("未覆盖"))
                assertArrayEquals(cardBefore, record("character_cards", "old").readBytes())
                bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
                if (includeDocument) assertFalse(docRoot.exists())
                val disk = JsonFileStorage(app)
                val unchanged = CharacterRepository(disk).getById("old", requireReadable = true)!!
                assertEquals(prior, unchanged)
                val stored = WorldBookRepository(disk)
                assertEquals(old.size, stored.getAll().size)
                val stillBound = unchanged.worldBookIds.map { stored.getById(it, requireReadable = true)!! }
                val retained = storedOrder.map { expected[it] }
                assertEquals(retained, stillBound)
                val active = engine.evaluateAll(stillBound, emptyList())
                assertEquals(unchanged.worldBookIds, active.map { it.sourceBookId })
                assertEquals(retained.map { it.entries.single().id }, active.map { it.entry.id })
                assertEquals(retained.joinToString("\n\n") { it.entries.single().content },
                    engine.buildWorldBookPrompt(active, "Demo", "Test"))
                continue
            }
            assertFalse("Ambiguous overwrite unexpectedly succeeded", ambiguous)
            val current = JsonFileStorage(app)
            val active = engine.evaluateAll(result, emptyList())
            val prompt = engine.buildWorldBookPrompt(active, "Demo", "Test")
            val planned = order.map { expected[it] }
            val actualIds = result.map { it.id }
            val total = WorldBookRepository(current).getAll().size
            val cold = CharacterRepository(current).getById("old", requireReadable = true)!!
            val kept = bytes.all { (key, data) -> record("world_books", key).readBytes().contentEquals(data) }
            val expectedIds = planned.map { it.id }
            assertEquals("old", id)
            assertTrue("Original book bytes", kept)
            assertEquals("Bindings round $round", expectedIds, actualIds)
            assertEquals(expectedIds, cold.worldBookIds)
            assertEquals(old.size, total)
            assertEquals(planned, result)
            assertEquals(expectedIds, active.map { it.sourceBookId })
            assertEquals(planned.map { it.entries.single().id }, active.map { it.entry.id })
            assertEquals(planned.joinToString("\n\n") { it.entries.single().content }, prompt)
        }
    }

    @Test fun anchorMissingVersion() = runBlocking { checkAnchorReplay(null) }
    @Test fun anchorMissingVersionReverse() = runBlocking { checkAnchorReplay(null, reverse = true) }
    @Test fun anchorExplicitVersion() = runBlocking { checkAnchorReplay(4) }
    @Test fun anchorExplicitVersionReverse() = runBlocking { checkAnchorReplay(4, reverse = true) }
    @Test fun anchorSameGroupMissingVersion() = runBlocking { checkAnchorReplay(null, sameGroup = true) }
    @Test fun anchorLocalEdit() = runBlocking { checkAnchorReplay(null, edited = true) }
    @Test fun anchorOtherVersionInLibrary() = runBlocking { checkAnchorReplay(null, anotherVersion = true) }
    @Test fun anchorWithNewSibling() = runBlocking { checkAnchorReplay(null, addSibling = true) }
    @Test fun anchorOnBlankSide() = runBlocking { checkAnchorReplay(null, onBlank = true) }

    private suspend fun checkAnchorReplay(
        incomingVersion: Int?, reverse: Boolean = false, sameGroup: Boolean = false,
        edited: Boolean = false, anotherVersion: Boolean = false,
        addSibling: Boolean = false, onBlank: Boolean = false
    ) {
        val title = "Demo 世界书"
        val key = if (sameGroup) "P" else "Q"
        val version = if (sameGroup) 3 else 4
        val local = book("q", if (onBlank) "$title (2)" else title, if (onBlank) "X" else "Y", key, version)
        books.save(local)
        if (anotherVersion) books.save(book("r", "$title (3)", "Y", "Q", 5))
        val original = WorldBookRepository(JsonFileStorage(app)).getAll()
        val bytes = original.associate { it.id to record("world_books", it.id).readBytes() }.toMutableMap()
        val fixed = original.single { it.id == "q" }
        val anchor = book("q", if (onBlank) "" else title, if (onBlank) "X" else "Y", key, incomingVersion)
        val other = if (onBlank) book("b", title, "Y") else book("a", "", "X")
        val input = if (reverse || onBlank) listOf(anchor, other) else listOf(other, anchor)
        val (id, first) = load(input)
        val generated = first[input.indexOf(other)]
        assertFalse(generated.id in bytes)
        assertEquals(other.entries.single().content, generated.entries.single().content)
        assertEquals("P", generated.sourcePresetKey)
        assertEquals(3, generated.sourcePresetVersion)
        bytes[generated.id] = record("world_books", generated.id).readBytes()
        assertSplitReplay(input.map { if (it == anchor) fixed else generated }, first, bytes)
        val prior = mutableMapOf(id to record("character_cards", id).readBytes())
        val expected = mutableMapOf(anchor to fixed, other to generated)
        if (edited) {
            books.save(fixed.copy(name = "Local", entries = listOf(fixed.entries.single().copy(content = "Local Y"))))
            val saved = WorldBookRepository(JsonFileStorage(app)).getById("q", requireReadable = true)!!
            assertEquals("Local Y", saved.entries.single().content)
            assertEquals(fixed.entries.single().id, saved.entries.single().id)
            expected[anchor] = saved
            bytes["q"] = record("world_books", "q").readBytes()
        }
        val sibling = book("new", "$title (3)", "Z", "Q", 4)
        val rows = if (addSibling) input + sibling else input
        for (order in listOf(rows, rows.reversed(), rows)) {
            val (created, replay) = load(order)
            assertFalse(created in prior)
            prior.forEach { (old, data) -> assertArrayEquals(data, record("character_cards", old).readBytes()) }
            prior[created] = record("character_cards", created).readBytes()
            if (addSibling && sibling !in expected) {
                val added = replay[order.indexOf(sibling)]
                assertFalse(added.id in bytes)
                assertEquals("Z", added.entries.single().content)
                assertEquals("Q", added.sourcePresetKey)
                assertEquals(4, added.sourcePresetVersion)
                expected[sibling] = added
                bytes[added.id] = record("world_books", added.id).readBytes()
            }
            assertSplitReplay(order.map { expected.getValue(it) }, replay, bytes)
        }
    }

    @Test fun anchorDifferentVersion() = runBlocking { checkNoWitness(WitnessGap.DIFFERENT_VERSION) }
    @Test fun anchorDifferentVersionReverse() = runBlocking { checkNoWitness(WitnessGap.DIFFERENT_VERSION, true) }
    @Test fun anchorOnlyWeakVersion() = runBlocking { checkNoWitness(WitnessGap.SINGLE_VERSION_FALLBACK) }
    @Test fun anchorOnlyWeakSource() = runBlocking { checkNoWitness(WitnessGap.OTHER_ID) }
    @Test fun anchorNotOnOldCard() = runBlocking { checkNoWitness(WitnessGap.OFF_CARD) }
    @Test fun anchorContested() = runBlocking { checkNoWitness(WitnessGap.CONTESTED) }
    @Test fun anchorContestedReverse() = runBlocking { checkNoWitness(WitnessGap.CONTESTED, true) }

    private enum class WitnessGap { DIFFERENT_VERSION, SINGLE_VERSION_FALLBACK, OTHER_ID, OFF_CARD, CONTESTED }

    private suspend fun checkNoWitness(gap: WitnessGap, reverse: Boolean = false) {
        val title = "Demo 世界书"
        books.save(book("u", "$title (2)", "X", "P", 3))
        books.save(book("q", title, "Y", "Q", 4))
        if (gap == WitnessGap.DIFFERENT_VERSION) books.save(book("r", "$title (3)", "Y", "Q", 5))
        val ids = if (gap == WitnessGap.OFF_CARD) listOf("u") else listOf("u", "q")
        cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1, worldBookIds = ids,
            sourcePresetKey = "P", sourcePresetVersion = 3))
        val old = record("character_cards", "old").readBytes()
        val original = WorldBookRepository(JsonFileStorage(app)).getAll().associateBy { it.id }
        val bytes = original.keys.associateWith { record("world_books", it).readBytes() }.toMutableMap()
        val version = when (gap) {
            WitnessGap.DIFFERENT_VERSION, WitnessGap.SINGLE_VERSION_FALLBACK -> 5
            else -> null
        }
        val other = book("a", "", "X")
        val named = book(if (gap == WitnessGap.OTHER_ID) "remote" else "q", title, "Y", "Q", version)
        val rows = listOf(other, named) + if (gap == WitnessGap.CONTESTED)
            listOf(book("q", "$title (3)", "Z", "Q")) else emptyList()
        val input = if (reverse) rows.reversed() else rows
        val (id, result) = load(input)
        assertNotEquals("old", id)
        assertArrayEquals(old, record("character_cards", "old").readBytes())
        assertEquals(input.size, result.distinctBy { it.id }.size)
        val generated = result[input.indexOf(other)]
        assertFalse("An unrelated ID authorized reuse of the blank row", generated.id in original)
        assertEquals("P", generated.sourcePresetKey)
        assertEquals(3, generated.sourcePresetVersion)
        if (gap == WitnessGap.CONTESTED) {
            assertTrue(result.none { it.id in original })
        } else {
            // The single-source fallback can still reuse q, but it cannot
            // establish ownership of u. With a v5 alternative it must use r.
            val owner = if (gap == WitnessGap.DIFFERENT_VERSION) "r" else "q"
            assertEquals(original.getValue(owner), result[input.indexOf(named)])
        }
        assertEquals(input.map { it.entries.single().content }, result.map { it.entries.single().content })
        result.filterNot { it.id in original }.forEach { bytes[it.id] = record("world_books", it.id).readBytes() }
        val disk = JsonFileStorage(app)
        val saved = CharacterRepository(disk).getById(id, requireReadable = true)!!
        val library = WorldBookRepository(disk)
        assertEquals(result.map { it.id }, saved.worldBookIds)
        assertSplitReplay(saved.worldBookIds.map { library.getById(it, requireReadable = true)!! }, result, bytes)
    }

    @Test fun splitSinglePriorCard() = runBlocking { checkSinglePrior() }
    @Test fun splitSinglePriorCardReverse() = runBlocking { checkSinglePrior(reverse = true) }
    @Test fun splitSinglePriorUnrelatedTitle() = runBlocking { checkSinglePrior(title = "Elsewhere") }
    @Test fun splitSinglePriorWrongOrigin() = runBlocking { checkSinglePrior(unrelated = true) }
    @Test fun splitSeparatePriorCards() = runBlocking { checkSinglePrior(separate = true) }
    @Test fun splitSinglePriorExplicitId() = runBlocking { checkSinglePrior(explicit = true) }

    private suspend fun checkSinglePrior(
        reverse: Boolean = false, title: String = "Demo 世界书", unrelated: Boolean = false,
        separate: Boolean = false, explicit: Boolean = false
    ) {
        val default = "Demo 世界书"
        val old = listOf(book("old", default, "X")) +
            if (unrelated) listOf(book("other", "$default (2)", "Y", "R", 5)) else emptyList()
        val (firstId, first) = load(old)
        val u = first.first()
        assertEquals(default, u.name)
        assertEquals("P", u.sourcePresetKey)
        assertEquals(3, u.sourcePresetVersion)
        val priorCards = mutableMapOf(firstId to record("character_cards", firstId).readBytes())
        val sibling = if (separate) {
            val (id, pair) = load(listOf(book("other", default, "Y", "Q", 4)))
            priorCards[id] = record("character_cards", id).readBytes()
            pair.single()
        } else null
        val before = first + listOfNotNull(sibling)
        val bytes = before.associate { it.id to record("world_books", it.id).readBytes() }.toMutableMap()
        val blank = if (explicit) book(u.id, "", "X", "P", 3) else book("a", "", "X")
        val named = book("b", title, "Y", "Q", 4)
        val rows = if (reverse) listOf(named, blank) else listOf(blank, named)
        val (newId, actual) = load(rows)
        assertFalse(newId in priorCards)
        val x = actual[rows.indexOf(blank)]
        val y = actual[rows.indexOf(named)]
        assertNotEquals(x.id, y.id)
        assertEquals(listOf("X", "Y"), listOf(x, y).map { it.entries.single().content })
        assertEquals(listOf("P", "Q"), listOf(x, y).map { it.sourcePresetKey })
        assertEquals(listOf(3, 4), listOf(x, y).map { it.sourcePresetVersion })
        if (explicit) assertEquals(u, x) else {
            assertFalse("Shared a single old book by title", x.id in bytes)
            assertNotEquals(u.entries.single().id, x.entries.single().id)
        }
        if (sibling != null) assertEquals(sibling, y) else assertFalse(y.id in bytes)
        for (current in actual) {
            if (current.id !in bytes) bytes[current.id] = record("world_books", current.id).readBytes()
        }
        assertEquals(if (explicit) 2 else if (unrelated) 4 else 3, bytes.size)
        priorCards.forEach { (id, data) -> assertArrayEquals(data, record("character_cards", id).readBytes()) }
        val expected = rows.map { if (it == blank) x else y }
        assertEquals(rows.map { it.entries.single().content }, expected.map { it.entries.single().content })
        assertSplitReplay(expected, actual, bytes)
        if (title == default) {
            // The successful new import now supplies both witnesses. Further
            // numbered copies must reuse them without going back to the old card.
            priorCards[newId] = record("character_cards", newId).readBytes()
            for (order in listOf(rows.reversed(), rows)) {
                val (id, replay) = load(order)
                assertFalse(id in priorCards)
                priorCards.forEach { (key, data) -> assertArrayEquals(data, record("character_cards", key).readBytes()) }
                priorCards[id] = record("character_cards", id).readBytes()
                assertSplitReplay(order.map { expected[rows.indexOf(it)] }, replay, bytes)
            }
        }
    }

    @Test fun splitPriorEditedAnchor(): Unit = runBlocking {
        val blank = book("a", "", "X")
        val named = book("b", "Demo 世界书", "Y", "Q", 4)
        val (id, first) = load(listOf(blank, named))
        val owner = first.last()
        val original = record("character_cards", id).readBytes()
        books.save(owner.copy(entries = listOf(owner.entries.single().copy(content = "Local Y"))))
        val edited = WorldBookRepository(JsonFileStorage(app)).getById(owner.id, requireReadable = true)!!
        assertEquals("Local Y", edited.entries.single().content)
        val bytes = first.associate { it.id to record("world_books", it.id).readBytes() }
        val (created, pair) = load(listOf(named.copy(id = owner.id), blank))
        assertNotEquals(id, created)
        assertArrayEquals(original, record("character_cards", id).readBytes())
        assertSplitReplay(listOf(edited, first.first()), pair, bytes)
    }

    @Test fun editedSplitOriginCannotLoseAnExistingBinding(): Unit = runBlocking {
        val title = "Demo 世界书"
        books.save(book("u", title, "X", "P", 3))
        books.save(book("v", "$title (2)", "Y"))
        cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1, worldBookIds = listOf("u", "v")))
        val transfer = WorldBookTransferService(books, storage.json)
        transfer.importNew(transfer.decode(transfer.exportJson("u")))
        val third = book("w", "Atlas", "W", "W", 1)
        for (editedTitle in listOf(title, "Custom", "Renamed with third binding")) {
            val others = if (editedTitle == "Renamed with third binding") {
                books.save(third)
                cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1, worldBookIds = listOf("u", "v", "w")))
                listOf(third)
            } else emptyList()
            books.save(book("u", editedTitle, "Local X", "P", 3))
            val rows = listOf(book("a", "", "X", "P", 3), book("b", title, "Y")) + others
            val before = (books.getAll().map { record("world_books", it.id) } +
                record("character_cards", "old")).associateWith { it.readBytes() }
            for (order in listOf(rows, rows.reversed())) {
                val error = runCatching { load(order, previous = "old", parent = null) }.exceptionOrNull()
                assertTrue(error is WorldBookBindingConflict)
                before.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
                assertEquals(3 + others.size, WorldBookRepository(JsonFileStorage(app)).getAll().size)
            }
        }
    }

    @Test fun unkeyedNumberedTitleKeepsEditsOnOverwrite(): Unit = runBlocking {
        val rows = listOf(book("a", "Lore", "A"), book("b", "LORE (2)", "C"))
        val (id, first) = load(rows, parent = null)
        val numbered = first.last()
        val duplicate = WorldBookTransferService(books, storage.json).duplicate(numbered.id)
        val copyFile = record("world_books", duplicate.id)
        val copyBytes = copyFile.readBytes()
        books.save(numbered.copy(entries = listOf(numbered.entries.single().copy(content = "Local C"))))
        for (order in listOf(rows.reversed(), rows)) {
            val actual = load(order, previous = id, parent = null).second
            assertEquals(order.map { first[rows.indexOf(it)].id }, actual.map { it.id })
            assertEquals("Local C", actual.single { it.id == numbered.id }.entries.single().content)
            assertArrayEquals(copyBytes, copyFile.readBytes())
            assertEquals(3, WorldBookRepository(JsonFileStorage(app)).getAll().size)
        }
    }

    @Test fun splitOriginOverwrite() = runBlocking { checkSplitOverwrite(extraCopy = false) }
    @Test fun splitOriginOverwriteWithCopy() = runBlocking { checkSplitOverwrite(extraCopy = true) }
    @Test fun splitOriginOverwriteWithCopyReverse() = runBlocking { checkSplitOverwrite(true, reverse = true) }

    private suspend fun checkSplitOverwrite(extraCopy: Boolean, reverse: Boolean = false) {
        val title = "Demo 世界书"
        books.save(book("u", title, "X", "P", 3))
        books.save(book("v", "$title (2)", "Y"))
        cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1, worldBookIds = listOf("u", "v")))
        val before = WorldBookRepository(JsonFileStorage(app))
        val pair = listOf("u", "v").map { before.getById(it, requireReadable = true)!! }
        val bytes = pair.associate { it.id to record("world_books", it.id).readBytes() }.toMutableMap()
        if (extraCopy) {
            // Import through the library, retaining the source but getting a new ID.
            val transfer = WorldBookTransferService(books, storage.json)
            val other = transfer.importNew(transfer.decode(transfer.exportJson("u")))
            assertFalse(other.id in bytes)
            assertEquals("P", other.sourcePresetKey)
            assertEquals(3, other.sourcePresetVersion)
            assertEquals("X", other.entries.single().content)
            assertNotEquals(pair.first().entries.single().id, other.entries.single().id)
            bytes[other.id] = record("world_books", other.id).readBytes()
        }
        val rows = listOf(book("a", "", "X", "P", 3), book("b", title, "Y"))
        repeat(3) { round ->
            val order = if (reverse != (round == 1)) listOf(1, 0) else listOf(0, 1)
            val (id, actual) = load(order.map { rows[it] }, previous = "old", parent = null)
            assertEquals("old", id)
            assertSplitReplay(order.map { pair[it] }, actual, bytes)
        }
    }

    @Test fun splitPresetReplay() = runBlocking { checkSplitPreset("Q", 4) }
    @Test fun splitPresetReplayReverse() = runBlocking { checkSplitPreset("Q", 4, reverse = true) }
    @Test fun splitPresetDifferentVersion() = runBlocking { checkSplitPreset("P", 4) }
    @Test fun splitPresetSharedParent() = runBlocking { checkSplitPreset(null, null) }

    private suspend fun checkSplitPreset(key: String?, version: Int?, reverse: Boolean = false) {
        val rows = listOf(book("a", "", "X"), book("b", "Demo 世界书", "Y", key, version))
        val input = if (reverse) rows.reversed() else rows
        val (id, first) = load(input)
        assertEquals(2, first.distinctBy { it.id }.size)
        val pair = rows.map { first[input.indexOf(it)] }
        assertEquals(listOf("X", "Y"), pair.map { it.entries.single().content })
        assertEquals(listOf("P", key ?: "P"), pair.map { it.sourcePresetKey })
        assertEquals(listOf(3, version ?: 3), pair.map { it.sourcePresetVersion })
        val bytes = first.associate { it.id to record("world_books", it.id).readBytes() }
        val priorCards = mutableMapOf(id to record("character_cards", id).readBytes())
        for (order in listOf(input, input, input.reversed())) {
            val (created, actual) = load(order)
            assertFalse(created in priorCards)
            priorCards.forEach { (old, data) -> assertArrayEquals(data, record("character_cards", old).readBytes()) }
            priorCards[created] = record("character_cards", created).readBytes()
            assertSplitReplay(order.map { pair[rows.indexOf(it)] }, actual, bytes)
        }
    }

    private suspend fun assertSplitReplay(
        expected: List<WorldBook>, actual: List<WorldBook>, bytes: Map<String, ByteArray>
    ) {
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val active = engine.evaluateAll(actual, emptyList())
        val prompt = engine.buildWorldBookPrompt(active, "Demo", "Test")
        val ids = WorldBookRepository(JsonFileStorage(app)).getAll().map { it.id }
        bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
        assertEquals("Inventory $ids, prompt $prompt", expected.map { it.id }, actual.map { it.id })
        assertEquals(bytes.size, ids.size)
        assertEquals(bytes.keys, ids.toSet())
        assertEquals(expected, actual)
        assertEquals(expected.map { it.id }, active.map { it.sourceBookId })
        assertEquals(expected.map { it.entries.single().id }, active.map { it.entry.id })
        assertEquals(expected.joinToString("\n\n") { it.entries.single().content }, prompt)
    }

    @Test fun splitPresetCannotUseUnboundBlankLookalike(): Unit = runBlocking {
        books.save(book("z", "Demo 世界书", "X", "P", 3))
        val bytes = record("world_books", "z").readBytes()
        val (_, actual) = load(listOf(book("a", "", "X"), book("b", "Demo 世界书", "Y", "Q", 4)))
        assertEquals(listOf("X", "Y"), actual.map { it.entries.single().content })
        assertTrue(actual.none { it.id == "z" })
        assertEquals(3, WorldBookRepository(JsonFileStorage(app)).getAll().size)
        assertArrayEquals(bytes, record("world_books", "z").readBytes())
    }

    @Test fun replayBlankFirst() = runBlocking { checkTitleReplay() }
    @Test fun replayLiteralFirst() = runBlocking { checkTitleReplay(reverse = true) }
    @Test fun replayOldNames() = runBlocking { checkTitleReplay(legacy = true) }
    @Test fun replayOldNamesReordered() = runBlocking { checkTitleReplay(legacy = true, reverse = true) }
    @Test fun replayOldNamesAfterMigration() = runBlocking { checkTitleReplay(legacy = true, migrate = true) }
    @Test fun replayOldInheritedPreset() = runBlocking { checkTitleReplay(legacy = true, preset = true) }
    @Test fun replayOldOtherOrigin() = runBlocking { checkTitleReplay(legacy = true, key = "Q") }
    @Test fun replayOldOtherVersion() = runBlocking { checkTitleReplay(legacy = true, version = 2) }
    @Test fun replayOldMissingVersion() = runBlocking { checkTitleReplay(legacy = true, version = null) }
    @Test fun replayOldUnkeyed() = runBlocking { checkTitleReplay(legacy = true, key = null, version = null) }
    @Test fun replayNumberReserved() = runBlocking { checkTitleReplay(numbered = true) }
    @Test fun replayEditedLiteral() = runBlocking { checkTitleReplay(edit = true, reverse = true) }
    @Test fun replayOldEditedWithStrongId() = runBlocking { checkTitleReplay(legacy = true, edit = true) }

    @Test fun replayStrongIdsOverrideAnOppositePayloadPlan(): Unit = runBlocking {
        val left = book("u", "Demo 世界书", "X", "P", 3)
        val right = book("v", "Demo 世界书 (2)", "Y", "P", 3)
        books.save(left)
        books.save(right)
        cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1, worldBookIds = listOf("u", "v")))
        val files = listOf("u", "v").associateWith { record("world_books", it).readBytes() }
        val incoming = listOf(book("v", "", "X", "P", 3), book("u", "Demo 世界书", "Y", "P", 3))
        for (order in listOf(incoming, incoming.reversed())) {
            val result = load(order, previous = "old", parent = null).second
            assertEquals(order.map { it.id }, result.map { it.id })
            assertEquals(listOf("Y", "X"), incoming.map { result[order.indexOf(it)].entries.single().content })
            files.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
            assertEquals(2, WorldBookRepository(JsonFileStorage(app)).getAll().size)
        }
    }

    private suspend fun checkTitleReplay(
        reverse: Boolean = false, legacy: Boolean = false, migrate: Boolean = false,
        preset: Boolean = false, key: String? = "P", version: Int? = 3,
        numbered: Boolean = false, edit: Boolean = false
    ) {
        val title = "Demo 世界书"
        val parent = if (preset) "P" else null
        val a = if (preset || key == null) book("a", "", "X") else book("a", "", "X", "P", 3)
        val b = if (preset) book("b", title, "Y") else book("b", title, "Y", key, version)
        val rows = if (numbered) listOf(a, b, book("c", "$title (2)", "Z", "P", 3)) else listOf(a, b)
        val input = if (reverse) rows.reversed() else rows
        // Seed the layout produced by blank-first builds independently of the
        // current importer. Local IDs and entry IDs are unrelated to the package.
        val (cardId, first) = if (legacy) {
            val old = listOf(
                book("u", title, "X", if (key == null) null else "P", if (key == null) null else 3),
                book("v", "$title (2)", "Y", key, version)
            )
            old.forEach { books.save(it) }
            cards.save(CharacterCard("old", "Demo", createdAt = 1, updatedAt = 1,
                sourcePresetKey = parent, sourcePresetVersion = parent?.let { 3 },
                worldBookIds = if (migrate) listOf("u", "v", "u") else listOf("u", "v")))
            if (migrate) {
                val disk = JsonFileStorage(app)
                WorldBookMigration(disk, CharacterRepository(disk), WorldBookRepository(disk)).run()
                val cold = CharacterRepository(JsonFileStorage(app))
                assertEquals(listOf("u", "v"), cold.getById("old", requireReadable = true)!!.worldBookIds)
            }
            "old" to old
        } else {
            val (id, imported) = load(input, parent = parent)
            assertEquals(input.map { it.entries.single().content }, imported.map { it.entries.single().content })
            id to rows.map { imported[input.indexOf(it)] }
        }
        assertEquals(rows.size, first.distinctBy { it.id }.size)
        if (edit) {
            val named = first[1]
            books.save(named.copy(entries = listOf(named.entries.single().copy(content = "Local Y"))))
        }

        val cold = WorldBookRepository(JsonFileStorage(app))
        val expected = first.map { cold.getById(it.id, requireReadable = true)!! }
        assertEquals(if (edit) "Local Y" else "Y", expected[1].entries.single().content)
        val files = expected.associate { it.id to record("world_books", it.id).readBytes() }
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        repeat(3) { round ->
            val order = if (round == 1) input.reversed() else input
            val packageRows = order.map { if (legacy && edit && it == b) b.copy(id = "v") else it }
            val (id, actual) = load(packageRows, previous = if (preset) null else cardId, parent = parent)
            if (preset) assertNotEquals(cardId, id) else assertEquals(cardId, id)
            files.forEach { (key, bytes) -> assertArrayEquals(bytes, record("world_books", key).readBytes()) }
            val planned = order.map { expected[rows.indexOf(it)] }
            assertEquals("Bindings after replay $round", planned.map { it.id }, actual.map { it.id })
            assertEquals(planned, actual)
            assertEquals(rows.size, WorldBookRepository(JsonFileStorage(app)).getAll().size)
            val active = engine.evaluateAll(actual, emptyList())
            assertEquals(planned.map { it.id }, active.map { it.sourceBookId })
            assertEquals(planned.map { it.entries.single().id }, active.map { it.entry.id })
            assertEquals(planned.joinToString("\n\n") { it.entries.single().content },
                engine.buildWorldBookPrompt(active, "Demo", "Test"))
        }
        if (!legacy) {
            assertEquals(title, first[1].name)
            assertEquals(if (numbered) "$title (3)" else "$title (2)", first[0].name)
            if (numbered) assertEquals("$title (2)", first[2].name)
        }
    }

    @Test fun generatedNameAfterEditedTitle() = runBlocking { checkGeneratedName() }
    @Test fun generatedNameBeforeEditedTitle() = runBlocking { checkGeneratedName(reverse = true) }
    @Test fun generatedNameInherited() = runBlocking { checkGeneratedName(inherited = true) }
    @Test fun generatedNameWhitespace() = runBlocking { checkGeneratedName(blank = "  ", reverse = true) }
    @Test fun generatedNameLiteralDefault() = runBlocking { checkGeneratedName(title = "Demo 世界书") }
    @Test fun generatedNameWithoutEdit() = runBlocking { checkGeneratedName(edit = false) }
    @Test fun generatedNameOtherSource() = runBlocking { checkGeneratedName(key = "Q") }
    @Test fun generatedNameOtherVersion() = runBlocking { checkGeneratedName(version = 2) }
    @Test fun generatedNameUnkeyed() = runBlocking { checkGeneratedName(inherited = true, parent = null) }

    private suspend fun checkGeneratedName(
        reverse: Boolean = false, inherited: Boolean = false, edit: Boolean = true,
        blank: String = "", title: String = "Demo 世界书 (2)", parent: String? = "P",
        key: String = "P", version: Int = 3
    ) {
        val named = if (inherited) book("named", title, "Y") else book("named", title, "Y", "P", 3)
        val (id, initial) = load(listOf(named), parent = parent)
        val seed = initial.single()
        assertNotEquals(named.id, seed.id)
        if (edit) books.save(seed.copy(entries = listOf(seed.entries.single().copy(content = "Edited Y"))))
        val expected = WorldBookRepository(JsonFileStorage(app)).getById(seed.id, requireReadable = true)!!
        val text = if (edit) "Edited Y" else "Y"
        assertEquals(text, expected.entries.single().content)
        assertEquals(seed.entries.single().id, expected.entries.single().id)
        val original = record("world_books", seed.id).readBytes()
        val added = if (inherited) book("added", blank, text) else book("added", blank, text, key, version)
        val rows = if (reverse) listOf(added, named) else listOf(named, added)
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        suspend fun applyInOrder(order: List<WorldBook>): WorldBook {
            val (card, actual) = load(order, previous = id, parent = parent)
            assertEquals(id, card)
            assertArrayEquals(original, record("world_books", seed.id).readBytes())
            assertEquals(2, actual.distinctBy { it.id }.size)
            assertEquals("Lost named binding in ${actual.map { it.id to it.name }}",
                expected, actual[order.indexOf(named)])
            val other = actual[order.indexOf(added)]
            assertNotEquals(expected.id, other.id)
            assertNotEquals(expected.entries.single().id, other.entries.single().id)
            assertEquals(text, other.entries.single().content)
            assertEquals(if (inherited) parent else key, other.sourcePresetKey)
            assertEquals(if (inherited) parent?.let { 3 } else version, other.sourcePresetVersion)
            assertEquals(2, WorldBookRepository(JsonFileStorage(app)).getAll().size)
            val active = engine.evaluateAll(actual, emptyList())
            assertEquals(actual.map { it.id }, active.map { it.sourceBookId })
            assertEquals(actual.map { it.entries.single().id }, active.map { it.entry.id })
            assertEquals("$text\n\n$text", engine.buildWorldBookPrompt(active, "Demo", "Test"))
            return other
        }
        val second = applyInOrder(rows)
        val copyBytes = record("world_books", second.id).readBytes()
        for (order in listOf(rows, rows.reversed())) {
            assertEquals(second, applyInOrder(order))
            assertArrayEquals(copyBytes, record("world_books", second.id).readBytes())
        }
    }

    @Test fun generatedNameStrongIdStillWins(): Unit = runBlocking {
        val named = book("named", "Demo 世界书 (2)", "Y", "P", 3)
        val (id, first) = load(listOf(named))
        val owner = first.single()
        val bytes = record("world_books", owner.id).readBytes()
        val exact = book(owner.id, "", "Changed", "P", 3)
        val result = load(listOf(named, exact), previous = id).second
        assertEquals(2, result.size)
        assertEquals(owner, result.last())
        assertNotEquals(owner.id, result.first().id)
        assertArrayEquals(bytes, record("world_books", owner.id).readBytes())
    }

    @Test fun generatedNameAmbiguousTargetsStayUnclaimed(): Unit = runBlocking {
        val (id, rows) = load(listOf(book("a", "Demo 世界书", "Y"), book("b", "Demo 世界书 (2)", "Y")))
        val files = rows.associate { it.id to record("world_books", it.id).readBytes() }
        assertEquals(2, files.size)
        val added = load(listOf(book("c", "", "Y")), previous = id).second.single()
        assertFalse(added.id in files)
        files.forEach { (key, bytes) -> assertArrayEquals(bytes, record("world_books", key).readBytes()) }
    }

    @Test fun generatedNameAmbiguousClaimsStayUnassigned(): Unit = runBlocking {
        val (id, rows) = load(listOf(book("a", "", "Y")))
        val original = rows.single()
        val bytes = record("world_books", original.id).readBytes()
        val result = load(listOf(book("b", "", "Y"), book("c", " ", "Y")), previous = id).second
        assertEquals(2, result.distinctBy { it.id }.size)
        assertTrue(result.none { it.id == original.id })
        assertArrayEquals(bytes, record("world_books", original.id).readBytes())
    }

    @Test fun pendingEditForward() = runBlocking { checkPendingEdit() }
    @Test fun pendingEditReverse() = runBlocking { checkPendingEdit(reverse = true) }
    @Test fun pendingEditOlderCopy() = runBlocking { checkPendingEdit(version = 2) }
    @Test fun pendingEditOtherSource() = runBlocking { checkPendingEdit(key = "Q") }
    @Test fun pendingEditInherited() = runBlocking { checkPendingEdit(inherited = true) }
    @Test fun pendingEditAmbiguousBase() = runBlocking { checkPendingEdit(ambiguous = true) }

    private suspend fun checkPendingEdit(
        reverse: Boolean = false, key: String = "P", version: Int = 3,
        inherited: Boolean = false, ambiguous: Boolean = false
    ) {
        val left = book("left", "Lore", "X", "P", 3)
        val right = if (inherited) book("right", "Lore (2)", "Y") else book("right", "Lore (2)", "Y", "P", 3)
        val rows = if (reverse) listOf(right, left) else listOf(left, right)
        val pkg = CharacterCardPackage(
            card = PackagedCharacterCard(name = "Demo", greeting = "Hello"), worldBooks = rows
        )
        val raw = storage.json.encodeToString(CharacterCardPackage.serializer(), pkg)
        suspend fun applyPackage(id: String? = null): Pair<String, List<WorldBook>> {
            val disk = JsonFileStorage(app)
            val service = CharacterCardTransferService(app, CharacterRepository(disk), WorldBookRepository(disk),
                FormatCardRepository(disk), RagRepository(disk), disk.json)
            val decoded = service.decode(raw)
            val parent = if (inherited) "P" else null
            val saved = if (id == null) service.importNew(decoded, presetKey = parent, presetVersion = parent?.let { 3 })
                else service.overwrite(id, decoded, parent, parent?.let { 3 })
            val cold = JsonFileStorage(app)
            val ids = CharacterRepository(cold).getById(saved.id, requireReadable = true)!!.worldBookIds
            val library = WorldBookRepository(cold)
            return saved.id to ids.map { library.getById(it, requireReadable = true)!! }
        }

        val (id, first) = applyPackage()
        val base = first[rows.indexOf(left)]
        val edited = first[rows.indexOf(right)]
        assertEquals(2, first.distinctBy { it.id }.size)
        assertTrue(first.none { it.id == left.id || it.id == right.id })
        // The management screen's create-new operation retains the source, unlike duplicate().
        val transfer = WorldBookTransferService(books, storage.json)
        val exported = transfer.decode(transfer.exportJson(edited.id))
        val input = if (key == "P" && version == 3) exported else exported.copy(
            book = exported.book.copy(sourcePresetKey = key, sourcePresetVersion = version))
        val extra = transfer.importNew(input)
        assertNotEquals(edited.id, extra.id)
        assertNotEquals(edited.entries.single().id, extra.entries.single().id)
        assertEquals(key, extra.sourcePresetKey)
        assertEquals(version, extra.sourcePresetVersion)
        assertEquals("Y", extra.entries.single().content)
        if (ambiguous) transfer.importNew(transfer.decode(transfer.exportJson(base.id)))
        books.save(base.copy(name = "Custom"))
        books.save(edited.copy(entries = listOf(edited.entries.single().copy(content = "Edited Y"))))

        val before = WorldBookRepository(JsonFileStorage(app)).getAll().associateBy { it.id }
        assertEquals(if (ambiguous) 4 else 3, before.size)
        val expected = first.map { before.getValue(it.id) }
        val files = before.keys.associateWith { record("world_books", it).readBytes() }
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val results = List(if (ambiguous) 1 else 2) { applyPackage(id) }
        files.forEach { (bookId, data) -> assertArrayEquals(data, record("world_books", bookId).readBytes()) }
        val bindings = results.map { (_, booksOnDisk) -> booksOnDisk.map { it.id to it.entries.single().content } }
        for ((cardId, actual) in results) {
            assertEquals(id, cardId)
            assertEquals(2, actual.distinctBy { it.id }.size)
            assertFalse("Unbound copy ${extra.id} in $bindings", actual.any { it.id == extra.id })
            if (ambiguous) {
                assertTrue(actual.none { it.id in before })
            } else {
                assertEquals(expected, actual)
                val prompt = engine.buildWorldBookPrompt(engine.evaluateAll(actual, emptyList()), "Demo", "Test")
                assertEquals(if (reverse) "Edited Y\n\nX" else "X\n\nEdited Y", prompt)
            }
        }
        if (!ambiguous) assertEquals(3, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun regeneratedBaseAndEditedSuffixKeepBindingsAcrossOrderChanges(): Unit = runBlocking {
        val rows = listOf(book("remote-a", "Lore", "X", "P", 3), book("remote-b", "Lore (2)", "Y", "P", 3))
        val (card, first) = load(rows)
        assertTrue(first.none { stored -> rows.any { it.id == stored.id } })
        books.save(first[0].copy(name = "Custom"))
        books.save(first[1].copy(entries = listOf(first[1].entries.single().copy(content = "Edited Y"))))
        val stored = WorldBookRepository(JsonFileStorage(app))
        val expected = first.map { stored.getById(it.id, requireReadable = true)!! }
        val bytes = expected.associate { it.id to record("world_books", it.id).readBytes() }
        val extra = book("c", "Third", "Edited Y", "P", 3)
        val expanded = load(listOf(extra) + rows.reversed(), previous = card).second
        assertEquals(3, expanded.distinctBy { it.id }.size)
        assertEquals(expected.reversed(), expanded.drop(1))
        assertEquals(expected, load(rows, previous = card).second)
        assertEquals(expected.reversed(), load(rows.reversed()).second)
        assertEquals(3, WorldBookRepository(JsonFileStorage(app)).getAll().size)
        bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
    }

    @Test fun inheritedInlineConflictSurvivesCopiesAndSubsequentMigration(): Unit = runBlocking {
        val x = book("x", "", "X", "P", 3)
        val inline = book("x", "Demo 世界书", "Extra")
        val other = book("y", inline.name, "Unrelated")
        books.save(x)
        books.save(other)
        cards.save(CharacterCard("src", "Demo", createdAt = 1, updatedAt = 1, sourcePresetKey = "P",
            sourcePresetVersion = 3, worldBookIds = listOf("x", "x"), characterBook = inline))
        val bytes = listOf(x, other).associate { it.id to record("world_books", it.id).readBytes() }
        val src = record("character_cards", "src").readBytes()
        var saved: WorldBook? = null
        repeat(3) { round ->
            val disk = JsonFileStorage(app)
            val repository = CharacterRepository(disk)
            val library = WorldBookRepository(disk)
            if (round == 2) WorldBookMigration(disk, repository, library).run()
            val copy = CharacterCardTransferService(app, repository, library, FormatCardRepository(disk),
                RagRepository(disk), disk.json).duplicate("src")
            val cold = JsonFileStorage(app)
            val card = CharacterRepository(cold).getById(copy.id, requireReadable = true)!!
            assertNull(card.sourcePresetKey)
            assertNull(card.sourcePresetVersion)
            assertEquals(2, card.worldBookIds.size)
            assertEquals("x", card.worldBookIds.first())
            val extra = WorldBookRepository(cold).getById(card.worldBookIds.last(), requireReadable = true)!!
            assertEquals("P", extra.sourcePresetKey)
            assertEquals(3, extra.sourcePresetVersion)
            assertEquals("Extra", extra.entries.single().content)
            if (round == 0) saved = extra else assertEquals(saved, extra)
            assertEquals(3, WorldBookRepository(cold).getAll().size)
            bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
            if (round < 2) assertArrayEquals(src, record("character_cards", "src").readBytes())
            else assertEquals(card.worldBookIds, CharacterRepository(cold).getById("src", requireReadable = true)!!.worldBookIds)
        }
    }

    @Test fun assignedBaseSurvivesEditsAndAnInheritedSiblingInEitherOrder(): Unit = runBlocking {
        val base = book("original", "Lore", "L", "P", 3)
        val sibling = book("remote", "Lore (2)", "R")
        books.save(base)
        val rows = listOf(base, sibling)
        val (card, first) = load(rows)
        assertEquals(base.id, first.first().id)
        val second = first.last()
        assertEquals("P", second.sourcePresetKey)
        assertEquals(3, second.sourcePresetVersion)
        books.save(base.copy(name = "Renamed", entries = listOf(base.entries.single().copy(content = "Local L"))))
        books.save(second.copy(entries = listOf(second.entries.single().copy(content = "Local R"))))
        books.save(book("older", sibling.name, "R", "P", 2))
        books.save(book("foreign", sibling.name, "R", "Q", 3))
        val stored = WorldBookRepository(JsonFileStorage(app)).getAll()
        val bytes = stored.associate { it.id to record("world_books", it.id).readBytes() }
        val expected = first.map { row -> stored.single { it.id == row.id } }
        assertEquals(listOf("Local L", "Local R"), expected.map { it.entries.single().content })
        repeat(2) {
            assertEquals(expected.reversed(), load(rows.reversed(), previous = card).second)
            assertEquals(expected, load(rows).second)
        }
        assertEquals(4, WorldBookRepository(JsonFileStorage(app)).getAll().size)
        bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
    }

    @Test fun settledBaseCannotBreakATieBetweenTwoIdenticalSuffixes(): Unit = runBlocking {
        val base = book("base", "Lore", "L", "P", 3)
        val suffix = book("remote", "Lore (2)", "L", "P", 3)
        val stored = listOf(base.copy(name = "Custom"), suffix.copy(id = "a"), suffix.copy(id = "b"))
        stored.forEach { books.save(it) }
        val bytes = stored.associate { it.id to record("world_books", it.id).readBytes() }
        val result = load(listOf(suffix, base)).second
        assertEquals(2, result.size)
        assertEquals(base.id, result.last().id)
        assertFalse(result.first().id in bytes)
        assertEquals(4, WorldBookRepository(JsonFileStorage(app)).getAll().size)
        bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
    }

    @Test fun duplicateBindingsKeepFirstOrderBeforeAndAfterStartupMigration(): Unit = runBlocking {
        val x = book("x", "", "X")
        val alias = x.copy(name = "Demo 世界书", entries = listOf(x.entries.single().copy(id = "alias")))
        val stored = listOf(x, book("y", alias.name, "Other"), book("z", "End", "Z"))
        stored.forEach { books.save(it) }
        cards.save(CharacterCard("card", "Demo", createdAt = 1, updatedAt = 1,
            worldBookIds = listOf("x", "z", "x", "z"), characterBook = alias))
        val bytes = stored.associate { it.id to record("world_books", it.id).readBytes() }
        val original = record("character_cards", "card").readBytes()
        repeat(3) { round ->
            val disk = JsonFileStorage(app)
            val repo = CharacterRepository(disk)
            val library = WorldBookRepository(disk)
            if (round > 0) {
                WorldBookMigration(disk, repo, library).run()
                val migrated = repo.getById("card", requireReadable = true)!!
                assertEquals(listOf("x", "z"), migrated.worldBookIds)
                assertNull(migrated.characterBook)
            }
            val copy = CharacterCardTransferService(app, repo, library, FormatCardRepository(disk),
                RagRepository(disk), disk.json).duplicate("card")
            val cold = JsonFileStorage(app)
            val ids = CharacterRepository(cold).getById(copy.id, requireReadable = true)!!.worldBookIds
            assertEquals(listOf("x", "z"), ids)
            val saved = WorldBookRepository(cold)
            val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
            val rows = ids.map { saved.getById(it, requireReadable = true)!! }
            assertEquals("X\n\nZ", engine.buildWorldBookPrompt(engine.evaluateAll(rows, emptyList()), "Demo", "Test"))
            assertEquals(3, saved.getAll().size)
            bytes.forEach { (id, data) -> assertArrayEquals(data, record("world_books", id).readBytes()) }
            if (round == 0) assertArrayEquals(original, record("character_cards", "card").readBytes())
        }
    }

    @Test fun blankBindingDoesNotEraseDistinctInlineDeclarations(): Unit = runBlocking {
        val original = book("x", "", "X", "P", 3)
        books.save(original)
        val before = record("world_books", original.id).readBytes()
        val alias = original.copy(name = "Demo 世界书")
        val variants = listOf(
            alias.copy(name = "Custom"),
            alias.copy(sourcePresetKey = "Q"),
            alias.copy(sourcePresetVersion = 2),
            alias.copy(entries = listOf(alias.entries.single().copy(content = "Different")))
        )
        variants.forEachIndexed { index, inline ->
            cards.save(CharacterCard("card-$index", "Demo", createdAt = 1, updatedAt = 1,
                worldBookIds = listOf("x", "x"), characterBook = inline))
        }
        val copies = mutableMapOf<Int, WorldBook>()
        repeat(2) { round ->
            val disk = JsonFileStorage(app)
            WorldBookMigration(disk, CharacterRepository(disk), WorldBookRepository(disk)).run()
            val cold = JsonFileStorage(app)
            val repo = CharacterRepository(cold)
            val library = WorldBookRepository(cold)
            variants.forEachIndexed { index, inline ->
                val card = repo.getById("card-$index", requireReadable = true)!!
                assertEquals(2, card.worldBookIds.size)
                assertEquals("x", card.worldBookIds.first())
                val other = library.getById(card.worldBookIds.last(), requireReadable = true)!!
                assertNotEquals("x", other.id)
                assertEquals(inline.name, other.name)
                assertEquals(inline.sourcePresetKey, other.sourcePresetKey)
                assertEquals(inline.sourcePresetVersion, other.sourcePresetVersion)
                assertEquals(inline.entries.single().content, other.entries.single().content)
                if (round == 0) copies[index] = other else assertEquals(copies[index], other)
            }
            assertArrayEquals(before, record("world_books", original.id).readBytes())
            assertEquals(1 + variants.size, library.getAll().size)
        }
    }

    @Test fun originalNumberedTitlesSurviveReorderAndEditedOverwrite(): Unit = runBlocking {
        val rows = listOf("Lore", "Lore (2)", "Lore (2) (3)").mapIndexed { index, title ->
            book("source-$index", title, "Same", "P", 3)
        }
        val (id, first) = load(rows)
        assertEquals(rows.map { it.name }, first.map { it.name })
        assertEquals(3, first.distinctBy { it.id }.size)
        assertEquals(first.reversed(), load(rows.reversed()).second)
        val edited = first.mapIndexed { index, row ->
            if (index == 1) row.copy(entries = listOf(row.entries.single().copy(content = "Edited"))) else row
        }
        books.save(edited[1])
        val saved = WorldBookRepository(JsonFileStorage(app)).getById(edited[1].id, requireReadable = true)!!
        assertEquals(edited[1].copy(updatedAt = saved.updatedAt), saved)
        val expected = listOf(first[0], saved, first[2])
        val bytes = edited.associate { it.id to record("world_books", it.id).readBytes() }
        repeat(2) {
            assertEquals(expected, load(rows, previous = id).second)
            assertEquals(expected.reversed(), load(rows.reversed()).second)
        }
        bytes.forEach { (key, original) -> assertArrayEquals(original, record("world_books", key).readBytes()) }
        assertEquals(3, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun foldingInlineTitleKeepsOnlyTheBoundLocalObject(): Unit = runBlocking {
        val x = book("x", "", "X")
        val inline = x.copy(name = "Demo 世界书", entries = listOf(x.entries.single().copy(id = "inline")))
        books.save(x)
        val saved = WorldBookRepository(JsonFileStorage(app)).getById(x.id, requireReadable = true)!!
        assertEquals(x.copy(updatedAt = saved.updatedAt), saved)
        cards.save(CharacterCard("card", "Demo", createdAt = 1, updatedAt = 1,
            worldBookIds = listOf(x.id), characterBook = inline))
        val bytes = record("world_books", x.id).readBytes()
        repeat(2) {
            val disk = JsonFileStorage(app)
            val copy = CharacterCardTransferService(app, CharacterRepository(disk), WorldBookRepository(disk),
                FormatCardRepository(disk), RagRepository(disk), disk.json).duplicate("card")
            val cold = JsonFileStorage(app)
            assertEquals(listOf(x.id), CharacterRepository(cold).getById(copy.id, requireReadable = true)!!.worldBookIds)
            assertEquals(listOf(saved), WorldBookRepository(cold).getAll())
        }
        // A decoded external descriptor has no authority over the local blank title.
        val imported = load(listOf(x), inline, parent = null).second.single()
        assertNotEquals(x.id, imported.id)
        assertArrayEquals(bytes, record("world_books", x.id).readBytes())
    }

    @Test fun unrelatedNamesDoNotDisturbExistingOwners(): Unit = runBlocking {
        val a = book("a", "Beta", "Shared", "P", 3)
        val b = book("b", "Lore (2)", "Shared", "P", 3)
        val first = load(listOf(a, b)).second
        val original = first.associate { it.id to record("world_books", it.id).readBytes() }
        for ((key, version, body) in listOf(
            Triple("Q", 3, "Shared"), Triple("P", 9, "Shared"), Triple("P", 3, "Different")
        )) {
            val other = book("noise", "Lore", body, key, version)
            val rows = listOf(a, b, other)
            for (order in listOf(rows, rows.reversed(), listOf(b, other, a))) {
                val result = load(order).second
                assertEquals(first[0], result[order.indexOf(a)])
                assertEquals(first[1], result[order.indexOf(b)])
                assertEquals(3, result.distinctBy { it.id }.size)
            }
        }
        original.forEach { (id, bytes) -> assertArrayEquals(bytes, record("world_books", id).readBytes()) }
    }

    @Test fun aliasUsesOriginalCardNameBeforeLocalRenaming(): Unit = runBlocking {
        val named = book("x", "Demo 世界书", "X")
        val blank = named.copy(name = "", entries = listOf(named.entries.single().copy(id = "inline")))
        val original = load(listOf(blank), named, parent = null).second.single()
        val bytes = record("world_books", original.id).readBytes()
        for (name in listOf("Demo", "Demo (2)", "Other")) {
            assertEquals(original, load(listOf(named), blank, requestedName = name, parent = null).second.single())
        }
        assertArrayEquals(bytes, record("world_books", original.id).readBytes())
        assertEquals(1, WorldBookRepository(JsonFileStorage(app)).getAll().size)
    }

    @Test fun editedNameOwnerBeatsAnotherBooksContentOnlyClaim(): Unit = runBlocking {
        checkEditedOwner("Edited")
    }

    @Test fun unrelatedTextCannotChangeEditedOwner(): Unit = runBlocking {
        checkEditedOwner("Different")
    }

    @Test fun unrelatedPresetCannotVouchForAnEditedTitle(): Unit = runBlocking {
        val a = book("a", "Alpha", "Original", "P", 3)
        val b = book("b", "Beta", "Different", "P", 3)
        val seed = load(listOf(a, b), parent = "Other").second
        books.save(seed.first().copy(entries = listOf(seed.first().entries.single().copy(content = "Local"))))
        val bytes = record("world_books", seed.first().id).readBytes()
        val result = load(listOf(b, a)).second
        assertEquals(seed.last(), result.first())
        assertNotEquals(seed.first().id, result.last().id)
        assertEquals("Original", result.last().entries.single().content)
        assertArrayEquals(bytes, record("world_books", seed.first().id).readBytes())
    }

    private suspend fun checkEditedOwner(siblingText: String) {
        val a = book("a", "Alpha", "Original", "P", 3)
        val b = book("b", "Beta", siblingText, "P", 3)
        val seed = load(listOf(a)).second.single()
        books.save(seed.copy(entries = listOf(seed.entries.single().copy(content = "Edited"))))
        val bytes = record("world_books", seed.id).readBytes()
        val result = load(listOf(b, a)).second
        assertEquals(seed.id, result.last().id)
        assertNotEquals(seed.id, result.first().id)
        assertEquals("Beta", result.first().name)
        assertEquals(siblingText, result.first().entries.single().content)
        assertEquals(result.reversed(), load(listOf(a, b)).second)
        assertArrayEquals(bytes, record("world_books", seed.id).readBytes())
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
