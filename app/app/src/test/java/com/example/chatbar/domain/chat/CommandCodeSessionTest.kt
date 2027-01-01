package com.example.chatbar.domain.chat

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommandCodeSessionTest {
    private val endpoint = "https://api.commandcode.ai/provider/v1/chat/completions"
    private val header = "CommandCode-Session-Id"

    @Test
    fun sameConversationKeepsOneHeaderAndDifferentConversationsAreIsolated() {
        val request = buildChatRequest(endpoint, "key", "conversation-1", """{"stream":true}""", stream = true)
        val id = requireNotNull(request.header(header))
        assertEquals(listOf(id), request.headers(header))
        assertEquals("Bearer key", request.header("Authorization"))
        assertEquals("text/event-stream", request.header("Accept"))

        val nonStreaming = buildChatRequest(
            endpoint.uppercase(), "rotated", "conversation-1", """{"stream":false}""", stream = false
        )
        assertEquals(listOf(id), nonStreaming.headers(header))
        assertNull(nonStreaming.header("Accept"))
        val next = buildChatRequest(endpoint, "key", "conversation-2", "{}", stream = true)
        assertNotEquals(id, requireNotNull(next.header(header)))
    }

    @Test
    fun arbitraryImportedIdsBecomeValidUuidsAndUnscopedCallsAreIndependent() {
        val imported = "导入\r\n".repeat(100)
        fun session(value: String) = requireNotNull(buildChatRequest(endpoint, "key", value, "{}", false).header(header))
        val id = session(imported)
        assertEquals(UUID.fromString(id).toString(), id)
        assertEquals(id, session(imported))
        assertNotEquals(session(""), session(""))
        assertNotEquals(session(" "), session(" "))
    }

    @Test
    fun otherProvidersAndLookalikesNeverReceiveTheSessionHeader() {
        for (url in listOf(
            "https://api.openai.com/v1/chat/completions",
            "https://api.commandcode.ai.example.org/provider/v1/chat/completions",
            "https://api.commandcode.ai@example.org/provider/v1/chat/completions",
            "https://example.org/api.commandcode.ai/chat/completions",
            "http://api.commandcode.ai/provider/v1/chat/completions",
            "https://api.commandcode.ai:8443/provider/v1/chat/completions"
        )) {
            assertNull(buildChatRequest(url, "key", "conversation", "{}", stream = true).header(header))
        }
    }
}
