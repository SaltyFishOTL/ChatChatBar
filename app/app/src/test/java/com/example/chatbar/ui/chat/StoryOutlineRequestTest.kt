package com.example.chatbar.ui.chat

import com.example.chatbar.data.local.entity.FormatPromptPosition
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.StoryOutlineState
import com.example.chatbar.domain.chat.ChatApiMessage
import com.example.chatbar.domain.chat.ChatRequestMemoryPolicy
import com.example.chatbar.domain.chat.PlaceholderRenderer
import com.example.chatbar.domain.chat.PromptCacheKeyFactory
import com.example.chatbar.domain.chat.StoryOutlineFork
import com.example.chatbar.domain.chat.StoryOutlineSnapshot
import com.example.chatbar.domain.chat.StreamingChatService
import com.example.chatbar.domain.prompt.PromptTemplates
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class StoryOutlineRequestTest {
    private val stable = buildCcbStablePrefixMessages(
        coreSystemPrompt = "fixture-core",
        stableContextSystemPrompt = "fixture-character",
        positionedRequirementsSystemPrompt = "fixture-start",
        formatPromptPosition = FormatPromptPosition.BOTH
    )
    private val cacheKey = PromptCacheKeyFactory.cacheKey(stable)

    @Test
    fun bothSwitchesGateInjectionAndSnapshotsKeepOriginalContent() {
        val original = StoryOutlineState(content = "\$username 遇到 \$botname")
        val replacement = original.copy(content = "changed")
        val captured = StoryOutlineSnapshot.capture(true, true, original)
        for ((global, session) in listOf(false to true, true to false, false to false)) {
            val disabled = StoryOutlineSnapshot.capture(global, session, original)
            assertNull(disabled.injection(::render))
            assertEquals(request(StoryOutlineSnapshot(true, null)), request(disabled))
        }
        assertNull(StoryOutlineSnapshot.capture(true, true, original.copy(content = "  ")).injection(::render))
        val outgoing = request(captured).first
        val injected = requireNotNull(captured.injection(::render))
        val index = outgoing.indexOf(injected)
        assertEquals("system", injected.role)
        assertTrue(injected.content.jsonPrimitive.content.endsWith("玩家 遇到 角色"))
        assertEquals("fixture-head", outgoing[index - 1].content.jsonPrimitive.content)
        assertEquals("fixture-previous", outgoing[index + 1].content.jsonPrimitive.content)
        assertEquals(cacheKey, PromptCacheKeyFactory.cacheKey(outgoing.take(stable.size)))
        val updated = request(StoryOutlineSnapshot.capture(true, true, replacement)).first
        assertEquals(cacheKey, PromptCacheKeyFactory.cacheKey(updated.take(stable.size)))
        assertNotEquals(outgoing[index], updated[index])
        assertEquals("\$username 遇到 \$botname", original.content)
    }

    @Test
    fun automaticForkCopiesExactPrefixAndUsesOrdinaryTransportEvenWithExperimentalSetting() {
        val (main, boundary) = request(StoryOutlineSnapshot(true, "fixture-outline"))
        val service = StreamingChatService(allowCleartextHttp = { true })
        for (baseUrl in listOf("https://example.test/v1", "http://127.0.0.1:1234/v1")) {
            val model = ModelConfig(
                id = "fixture", displayName = "fixture", modelName = "fixture",
                baseUrl = baseUrl, apiKey = "", createdAt = 0L
            )
            val baseFork = StoryOutlineFork(
                model, main.take(boundary), cacheKey, true, emptyList(), "reply", 0L, "fixture-reply"
            )
            val rawTone = "\$username 和 {{user}} 联手\$botname\n逐步解开港口之谜"
            val renderedTone = "玩家 和 玩家 联手角色\n逐步解开港口之谜"
            val directed = baseFork.withCoreTone(rawTone, ::render)
            val fork = directed.messages()
            assertEquals(main.take(boundary), fork.take(boundary))
            assertEquals(ChatApiMessage.text("assistant", "fixture-reply"), fork[boundary])
            assertEquals(baseFork.messages().dropLast(1), fork.dropLast(1))
            assertEquals(renderedTone, directed.coreTone)
            assertEquals(ChatApiMessage.text("user", PromptTemplates.storyOutlineDirectorUserPrompt(true, renderedTone)), fork.last())
            assertEquals(cacheKey, directed.promptCacheKey)
            assertEquals(cacheKey, PromptCacheKeyFactory.cacheKey(fork.take(stable.size)))
            val primary = decode(service.buildRequestBody(
                main, model, stream = true, promptCacheKey = cacheKey, experimentalApiMode = false
            ))
            val director = decode(service.buildRequestBody(
                fork, model, stream = true, promptCacheKey = directed.promptCacheKey,
                experimentalApiMode = true, storyOutlineRequest = true
            ))
            val primaryMessages = primary.getValue("messages").jsonArray
            val directorMessages = director.getValue("messages").jsonArray
            assertArrayEquals(
                primaryMessages.take(boundary).toString().toByteArray(Charsets.UTF_8),
                directorMessages.take(boundary).toString().toByteArray(Charsets.UTF_8)
            )
            assertEquals(primary["model"], director["model"])
            assertEquals(primary["prompt_cache_key"], director["prompt_cache_key"])
            assertFalse(primaryMessages.toString().contains("逐步解开港口之谜"))
            assertFalse(directorMessages.dropLast(1).toString().contains("逐步解开港口之谜"))
            val instruction = directorMessages.last().jsonObject
            assertEquals("user", instruction.getValue("role").jsonPrimitive.content)
            assertTrue(instruction.getValue("content").jsonPrimitive.content.contains(renderedTone))
            assertFalse("tools" in director)
            assertFalse("tool_choice" in director)
            for (tail in listOf("fixture-post", "fixture-strong", "fixture-mode-tail")) {
                assertFalse(directorMessages.toString().contains(tail))
            }
            assertFalse(directorMessages.toString().contains(PromptTemplates.CCB_POST_USER_ACK_ASSISTANT_PROMPT.trim()))
        }
    }

    private fun request(snapshot: StoryOutlineSnapshot): Pair<List<ChatApiMessage>, Int> {
        val messages = stable.toMutableList()
        messages.addAll(ChatRequestMemoryPolicy.orderedDynamicMessages(
            "fixture-memory-rag", "fixture-archive", "fixture-head", "玩家", "角色", snapshot.injection(::render)
        ))
        messages.add(ChatApiMessage.text("assistant", "fixture-previous"))
        messages.add(ChatApiMessage.text("system", "fixture-continuation"))
        val boundary = appendCurrentUserAndCcbTailMessages(
            messages, ChatApiMessage.withImage("user", "fixture-input", "AA=="),
            "fixture-strong", "fixture-post", "fixture-mode-tail"
        )
        return messages to boundary
    }

    private fun render(text: String): String = PlaceholderRenderer.render(text, "玩家", "角色")

    private fun decode(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}
