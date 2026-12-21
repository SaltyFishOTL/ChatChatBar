package com.example.chatbar.domain.chat

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChatSession
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatSearchOwnershipReviewTest {
    @get:Rule val temp = TemporaryFolder()
    private val root by lazy { temp.newFolder() }
    private val storage by lazy { JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir() = root }) }
    private val search by lazy { ChatBodySearch(storage) }
    private suspend fun sessions() {
        for (id in listOf("chat", "chat_extra")) storage.saveEntity("chat_sessions", id,
            ChatSession.create("card", id).copy(id = id), ChatSession.serializer())
    }
    private fun raw(id: String, owner: String, content: String = "\"needle\"", extra: String = "") =
        """{"id":"$id","sessionId":"$owner","role":"USER","content":$content,"createdAt":1,"updatedAt":1$extra}"""
    private fun file(key: String, raw: String, gzip: Boolean = false) = File(root, "entities/chat_messages/$key.json").apply {
        parentFile!!.mkdirs()
        if (gzip) GZIPOutputStream(outputStream()).use { it.write(raw.toByteArray()) } else writeText(raw)
    }
    private fun bytes() = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readBytes().toList() }
    private suspend fun expectUnreadable(scope: String?) {
        val before = bytes()
        try { search.search("needle", scope); fail("Unknown ownership or selected invalid body must remain visible") } catch (_: IOException) {}
        assertEquals(before, bytes())
    }
    @Test fun overlappingForeignOwnerWithInvalidBodyIsExcluded() = runTest {
        sessions(); file("chat_m1", raw("m1", "chat")); file("chat_extra_b1", raw("b1", "chat_extra", "{}"))
        val before = bytes(); assertEquals("m1", search.search("needle", "chat").hits.single().messageId); assertEquals(before, bytes())
    }
    @Test fun opaqueCurrentMessageIdMustNotBeRemovedByLongestSessionPrefix() = runTest {
        sessions(); file("chat_extra_m1", raw("extra_m1", "chat")); file("chat_extra_b1", raw("b1", "chat_extra", "{}"))
        val before = bytes(); assertEquals("extra_m1", search.search("needle", "chat").hits.single().messageId); assertEquals(before, bytes())
    }
    @Test fun ancestorOwnerWithInvalidBodyIsNotChildSessionBody() = runTest {
        sessions(); file("chat_extra_m1", raw("m1", "chat_extra")); file("chat_extra_parent", raw("extra_parent", "chat", "{}"))
        val before = bytes(); assertEquals("m1", search.search("needle", "chat_extra").hits.single().messageId); assertEquals(before, bytes())
    }
    @Test fun selectedOwnerInvalidBodyStillFails() = runTest {
        sessions(); file("chat_m1", raw("m1", "chat", "{}")); expectUnreadable("chat")
    }
    @Test fun destroyedAmbiguousOwnerStillFailsInsteadOfGuessing() = runTest {
        sessions(); file("chat_extra_b1", "{invalid"); expectUnreadable("chat")
    }
    @Test fun duplicateLastCurrentOwnerCannotBeSkippedAsForeign() = runTest {
        sessions(); file("chat_extra_b1", raw("extra_b1", "chat_extra", "{}", ",\"sessionId\":\"chat\"")); expectUnreadable("chat")
    }
    @Test fun duplicateLastForeignOwnerUsesSameDecoderSemantics() = runTest {
        sessions(); file("chat_m1", raw("m1", "chat")); file("chat_extra_b1", raw("b1", "chat", "{}", ",\"sessionId\":\"chat_extra\""))
        val before = bytes(); assertEquals("m1", search.search("needle", "chat").hits.single().messageId); assertEquals(before, bytes())
    }
    @Test fun unsupportedGzipMessageIsAnExplicitReadError() = runTest {
        sessions(); file("chat_m1", raw("m1", "chat"), gzip = true); file("chat_extra_b1", raw("b1", "chat_extra", "{}"), gzip = true)
        expectUnreadable("chat")
    }
    @Test fun globalSearchStillReportsMalformedBodyWithKnownForeignOwner() = runTest {
        sessions(); file("chat_extra_b1", raw("b1", "chat_extra", "{}")); expectUnreadable(null)
    }
}
