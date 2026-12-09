package com.example.chatbar.domain.chat

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatSearchReviewScopeTest {
    @get:Rule val temp = TemporaryFolder()
    private val root by lazy { temp.newFolder() }
    private val storage by lazy { JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = root }) }
    private val search by lazy { ChatBodySearch(storage) }
    private suspend fun fixture() {
        for (id in listOf("s", "other")) storage.saveEntity("chat_sessions", id,
            ChatSession.create("card", id).copy(id = id), ChatSession.serializer())
        storage.saveEntity("chat_messages", "s_m", ChatMessage("m", "s", MessageRole.USER, "needle", createdAt = 1, updatedAt = 1), ChatMessage.serializer())
    }
    private fun broken(type: String, id: String) = File(root, "entities/$type/$id.json").apply { parentFile!!.mkdirs(); writeText("{invalid") }
    private fun bytes() = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }
    @Test fun otherSessionMalformedMessageCannotBreakScopedSearch() = runTest {
        fixture(); broken("chat_messages", "other_bad"); val before = bytes()
        assertEquals("m", search.search("needle", "s").hits.single().messageId)
        assertEquals(before, bytes())
    }
    @Test fun otherMalformedSessionCannotBreakScopedSearch() = runTest {
        fixture(); broken("chat_sessions", "other"); val before = bytes()
        assertEquals("m", search.search("needle", "s").hits.single().messageId)
        assertEquals(before, bytes())
    }
    @Test fun scopedMalformedBodyStillFailsWithoutChangingData() = runTest {
        fixture(); broken("chat_messages", "s_bad"); val before = bytes()
        try { search.search("needle", "s"); fail("Scoped unreadable message must remain visible") } catch (_: IOException) {}
        assertEquals(before, bytes())
    }
    @Test fun globalMalformedBodyStillFailsWithoutPartialSuccess() = runTest {
        fixture(); broken("chat_messages", "other_bad"); val before = bytes()
        try { search.search("needle"); fail("Global unreadable message must remain visible") } catch (_: IOException) {}
        assertEquals(before, bytes())
    }
    @Test fun missingScopedSessionDoesNotReadOtherBodies() = runTest {
        fixture(); broken("chat_messages", "other_bad"); val before = bytes()
        assertEquals(0, search.search("needle", "missing").total)
        assertEquals(before, bytes())
    }
}
