package com.example.chatbar.domain.chat

import android.content.ContextWrapper
import com.example.chatbar.ChatRoute
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ChatBodySearchTest {
    @get:Rule val temp = TemporaryFolder()
    private val dir by lazy { temp.newFolder() }
    private val storage by lazy { JsonFileStorage(object : ContextWrapper(null) {
        override fun getFilesDir(): File = dir
    }) }
    private val search by lazy { ChatBodySearch(storage) }

    private suspend fun session(id: String = "s", title: String = "Neutral", display: String? = null) {
        val value = ChatSession.create("card", title).copy(id = id, displayTitleOverride = display)
        storage.saveEntity("chat_sessions", id, value, ChatSession.serializer())
    }
    private suspend fun message(id: String, body: String, owner: String = "s", time: Long = 1L,
                                alternatives: List<String> = emptyList(), current: Int = 0,
                                reasoning: String? = null) {
        val value = ChatMessage(id, owner, MessageRole.ASSISTANT, body,
            alternatives = alternatives, currentAlternativeIndex = current,
            reasoningContent = reasoning, createdAt = time, updatedAt = time)
        storage.saveEntity("chat_messages", "${owner}_$id", value, ChatMessage.serializer())
    }
    private fun bytes() = dir.walkTopDown().filter { it.isFile }.associate {
        it.relativeTo(dir).invariantSeparatorsPath to it.readBytes().toList()
    }

    @Test fun findsPersistedOldBodyOutsideInitialWindowAndLoadsThatWindow() = runTest {
        session()
        repeat(165) { message("m$it", if (it == 0) "ancient needle" else "ordinary $it", time = it.toLong() + 1) }
        val repo = ChatRepository(storage)
        repo.initialize()
        // Existing API only matched session names: the same fixture is invisible there.
        assertTrue(repo.searchSessions("needle").isEmpty())
        assertFalse(repo.getInitialMessagePage("s").messages.any { it.id == "m0" })
        val hit = search.search("needle").hits.single()
        assertEquals("m0", hit.messageId)
        assertTrue(repo.getInitialMessagePage(hit.sessionId, hit.messageId).messages.any { it.id == hit.messageId })
    }

    @Test fun globalIncludesTitleDisplayTitleAndBodyButScopedSearchOnlyBodies() = runTest {
        session("a", "Needle name"); session("b", display = "NEEDLE alias"); session("c")
        message("m", "A needle body", "c")
        assertEquals(setOf("a", "b", "c"), search.search("needle").hits.map { it.sessionId }.toSet())
        assertTrue(search.search("needle", "a").hits.isEmpty())
        assertEquals("c", search.search("needle", "c").hits.single().sessionId)
    }

    @Test fun selectedAlternativeOnlyAndNormalBodyFallbackWithoutChangingSelection() = runTest {
        session()
        message("a", "hidden original", alternatives = listOf("hidden alternative", "chosen body"), current = 1)
        message("b", "fallback body", alternatives = listOf("hidden other"), current = 9)
        val before = bytes()
        assertEquals("a", search.search("chosen").hits.single().messageId)
        assertEquals("b", search.search("fallback").hits.single().messageId)
        assertTrue(search.search("hidden").hits.isEmpty())
        assertEquals(before, bytes())
    }

    @Test fun excludesReasoningOrphansOtherSessionsAndStandaloneArchives() = runTest {
        session(); session("other")
        message("reason", "normal", reasoning = "secret needle")
        message("orphan", "needle", "deleted")
        message("other", "needle", "other")
        storage.saveEntity("save_slots", "independent", "needle", String.serializer())
        assertTrue(search.search("needle", "s").hits.isEmpty())
        assertEquals("other", search.search("needle").hits.single().sessionId)
    }

    @Test fun limitBoundsResultsButNotScanAndIsStableNewestFirst() = runTest {
        session()
        repeat(8) { message("m$it", "needle repeated needle", time = it.toLong()) }
        val page = search.search("needle", limit = 3)
        assertEquals(8, page.total)
        assertEquals(listOf("m7", "m6", "m5"), page.hits.map { it.messageId })
        assertEquals(page, search.search("needle", limit = 3))
    }

    @Test fun treatsQueryLiterallyAndMatchesUnicodeCaseInsensitively() = runTest {
        session(); message("literal", "中文 海堤 [a.*] ABC 100%")
        for (query in listOf("海堤", "[a.*]", "abc", "100%", "  海堤  ")) {
            assertEquals("literal", search.search(query).hits.single().messageId)
        }
        assertTrue(search.search("a.+").hits.isEmpty())
        assertTrue(search.search("  ").hits.isEmpty())
    }

    @Test fun repeatedReadKeepsRawUnknownFieldsDraftsAndAllFileBytes() = runTest {
        session(); message("a", "needle")
        val repo = ChatRepository(storage)
        repo.updateSessionDraft("s", " untouched draft\n  spaces ")
        val file = File(dir, "entities/chat_messages/s_a.json")
        file.writeText(file.readText().trimEnd().dropLast(1) + ",\"future_unknown\":{\"raw\":[1,true]}}")
        val before = bytes()
        repeat(2) { assertEquals("a", search.search("needle").hits.single().messageId) }
        assertEquals(before, bytes())
        assertEquals(" untouched draft\n  spaces ", repo.getSessionDraft("s"))
    }

    @Test fun nextSearchReflectsColdEditsAndDeletedRecordsWithoutStaleIndex() = runTest {
        session(); message("a", "before")
        assertTrue(search.search("needle").hits.isEmpty())
        message("a", "needle")
        assertEquals(1, search.search("needle").total)
        assertTrue(File(dir, "entities/chat_messages/s_a.json").delete())
        assertTrue(search.search("needle").hits.isEmpty())
    }

    @Test fun malformedRecordFailsVisiblyInsteadOfReturningIncompleteSuccess() = runTest {
        session(); message("a", "needle")
        File(dir, "entities/chat_messages/s_broken.json").writeText("{invalid")
        val before = bytes()
        try { search.search("needle"); fail("Unreadable record must be reported") }
        catch (expected: IOException) { }
        assertEquals(before, bytes())
    }

    @Test fun previewPreservesEmojiAtClippingBoundaries() = runTest {
        session(); message("a", "x".repeat(2) + "😀" + "x".repeat(47) + "needle" + "x".repeat(79) + "😀tail")
        val preview = search.search("needle").hits.single().snippet
        assertTrue(preview.contains("needle"))
        for (i in preview.indices) {
            if (preview[i].isLowSurrogate()) assertTrue(i > 0 && preview[i-1].isHighSurrogate())
            if (preview[i].isHighSurrogate()) assertTrue(i+1 < preview.length && preview[i+1].isLowSurrogate())
        }
    }

    @Test fun oldChatRouteDecodesAndSearchDestinationRoundTrips() {
        assertEquals(ChatRoute("s"), Json.decodeFromString(ChatRoute.serializer(), "{\"sessionId\":\"s\"}"))
        val route = ChatRoute("s", "old-message")
        assertEquals(route, Json.decodeFromString(ChatRoute.serializer(), Json.encodeToString(ChatRoute.serializer(), route)))
    }

    @Test fun repeatedScopedQueriesRecheckBytesOwnershipAndCurrentSelection() = runTest {
        session()
        message("m", "before")
        val file = File(dir, "entities/chat_messages/s_m.json")
        val saved = file.readBytes()
        val modified = file.lastModified()
        suspend fun count(q: String) = search.search(q, "s").total
        assertEquals(1, count("before"))
        file.writeText(file.readText().replace("before", "second"))
        assertEquals(saved.size.toLong(), file.length())
        assertTrue(file.setLastModified(modified))
        assertEquals(0, count("before"))
        assertEquals(1, count("second"))
        message("m", "before", alternatives = listOf("visible"))
        assertEquals(0, count("before"))
        assertEquals(1, count("visible"))
        storage.deleteEntityUncached("chat_messages", "s_m")
        assertEquals(0, count("visible"))
        file.writeBytes(saved)
        assertEquals(1, count("before"))
        val other = ChatMessage("m", "s_other", MessageRole.ASSISTANT, "before", createdAt = 1, updatedAt = 1)
        file.writeText(storage.json.encodeToString(ChatMessage.serializer(), other))
        assertEquals(0, count("before"))
        file.writeText("{")
        try {
            count("before")
            fail("unreadable owner must not reuse the cached row")
        } catch (_: IOException) { }
        file.writeBytes(saved)
        assertEquals(1, count("before"))
        storage.deleteEntityUncached("chat_sessions", "s")
        assertEquals(0, count("before"))
        session()
        assertEquals(1, count("before"))
    }

    @Test fun repeatedScansKeepShortPrefixBeyondCapacityAndReadLongTail() = runTest {
        session()
        val memo = JsonFileStorage.SelectionMemo<ChatMessage, ChatMessage>()
        val serializer = ChatMessage.serializer()
        val limit = JsonFileStorage.SelectionMemo.MAX_ROWS
        val directory = File(dir, "entities/chat_messages").apply { mkdirs() }
        fun put(i: Int, body: String) {
            val m = ChatMessage("m$i", "s", MessageRole.USER, body, createdAt = 1, updatedAt = 1)
            File(directory, "s_m$i.json").writeText(storage.json.encodeToString(serializer, m))
        }
        put(0, "x".repeat(10_000) + "long-end")
        for (i in 1..limit + 1) put(i, "short $i")
        suspend fun scan(): List<ChatMessage> {
            val cursor = JsonFileStorage.SelectionMemo.Scan(memo)
            return (0..limit + 1).map { i ->
                checkNotNull(storage.loadEntityIfSelected("chat_messages", "s_m$i",
                    serializer, serializer, cursor) { it.sessionId == "s" })
            }
        }
        val first = scan()
        val second = scan()
        assertEquals(first, second)
        assertTrue(second.first().content.endsWith("long-end"))
        assertNotSame(first.first(), second.first())
        for (i in 1..limit) assertSame(first[i], second[i])
        assertNotSame(first.last(), second.last())
        put(1, "edited!")
        assertEquals("edited!", scan()[1].content)
        assertEquals(limit, search.search("short", "s").total)
        assertEquals("m0", search.search("long-end", "s").hits.single().messageId)
    }
}
