package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiChatTemplatePolicyTest {
    private val model = ModelConfig(
        id = "fixture",
        displayName = "fixture",
        modelName = "models/gemini-3.5-flash-lite",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/",
        apiKey = "",
        createdAt = 0L
    )
    private val messages = listOf(
        ChatApiMessage.text("system", "core"),
        ChatApiMessage.text("assistant", "opening"),
        ChatApiMessage.text("user", "earlier input"),
        ChatApiMessage.text("assistant", "earlier answer"),
        ChatApiMessage.text("assistant", "earlier continuation"),
        ChatApiMessage.withImage("user", "current input", "image-fixture"),
        ChatApiMessage.text("system", "post-history requirement"),
        ChatApiMessage.text("assistant", "reply prefix")
    )

    @Test
    fun `Gemini chat sends valid outer roles with original prefix tail and image retained`() {
        for (stream in listOf(false, true)) {
            val body = request(model, stream)
            val sent = body.getValue("messages").jsonArray
            assertEquals("gemini-3.5-flash-lite", body.getValue("model").jsonPrimitive.content)
            assertEquals(listOf("system", "user", "assistant", "user"), sent.roles())
            assertEquals(messages[0].content, sent[0].jsonObject["content"])
            val opening = sent[1].jsonObject.getValue("content").jsonPrimitive.content
            assertEquals(messages[1].content, Json.parseToJsonElement(opening.substringBefore("\n\n"))
                .jsonArray.single().jsonObject["content"])
            assertEquals("earlier input", opening.substringAfter("\n\n"))
            assertEquals(JsonPrimitive("earlier answer\n\nearlier continuation"), sent[2].jsonObject["content"])

            val parts = sent.last().jsonObject.getValue("content").jsonArray
            assertEquals(messages[5].content, JsonArray(parts.dropLast(1)))
            val tail = Json.parseToJsonElement(parts.last().jsonObject.getValue("text").jsonPrimitive.content).jsonArray
            assertEquals(listOf("system", "assistant"), tail.roles())
            assertEquals(messages.takeLast(2).map { it.content }, tail.map { it.jsonObject["content"] })
        }
    }

    @Test
    fun `legacy and compatible Google URLs use the same chat endpoint`() {
        val base = "https://generativelanguage.googleapis.com/v1beta/openai"
        assertEquals("$base/chat/completions", model.chatCompletionsUrl())
        assertEquals("$base/chat/completions", model.copy(baseUrl = "$base/").chatCompletionsUrl())
    }

    @Test
    fun `Gemini proxy uses adapted roles and preserves its endpoint and model ID`() {
        val baseUrl = "https://proxy.example/v1beta"
        for (modelName in listOf(model.modelName, "google/Gemini-3.8-flash")) {
            val proxy = model.copy(baseUrl = baseUrl, modelName = modelName)
            val body = request(proxy, stream = true)
            assertEquals("$baseUrl/chat/completions", proxy.chatCompletionsUrl())
            assertEquals(modelName, body.getValue("model").jsonPrimitive.content)
            assertEquals(
                request(model, stream = true)["messages"],
                body["messages"]
            )
        }
    }

    @Test
    fun `other providers keep their endpoint model ID and roles`() {
        val proxy = model.copy(baseUrl = "https://proxy.example/v1beta", modelName = "models/custom")
        val body = request(proxy, stream = true)
        assertEquals("https://proxy.example/v1beta/chat/completions", proxy.chatCompletionsUrl())
        assertEquals(proxy.modelName, body.getValue("model").jsonPrimitive.content)
        assertEquals(messages.map { it.role }, body.getValue("messages").jsonArray.roles())
    }

    @Test
    fun `experimental transport retains its protocol user and tool descriptions`() {
        val config = model.copy(baseUrl = "https://proxy.example/v1")
        val standard = request(config, stream = true, experimental = true)
        val gemini = request(model, stream = true, experimental = true)
        assertEquals(listOf("system", "user"), gemini.getValue("messages").jsonArray.roles())
        assertEquals(standard["messages"], gemini["messages"])
        assertEquals(standard["tools"], gemini["tools"])
    }

    @Test
    fun `mid-conversation system and HEAD blocks attach to next user without polluting assistant`() {
        val convo = listOf(
            ChatApiMessage.text("system", "core"),
            ChatApiMessage.text("user", "turn 1 user"),
            ChatApiMessage.text("assistant", "turn 1 reply"),
            ChatApiMessage.text("system", "【HEAD｜当前状态｜截至 T1】\n位置：卧室"),
            ChatApiMessage.text("system", "【上一轮】"),
            ChatApiMessage.text("user", "turn 2 user"),
            ChatApiMessage.text("system", "后置要求")
        )
        val adapted = GeminiChatTemplatePolicy.adaptMessages(convo)
        assertEquals(listOf("system", "user", "assistant", "user"), adapted.map { it.role })
        // Assistant turn must remain completely clean so Gemini does not imitate system/HEAD JSON.
        assertEquals("turn 1 reply", adapted[2].content.jsonPrimitive.content)
        assertEquals(
            "【HEAD｜当前状态｜截至 T1】\n位置：卧室\n\n【上一轮】\n\nturn 2 user\n\n后置要求",
            adapted[3].content.jsonPrimitive.content
        )
    }

    @Test
    fun `CCB stable prefix keeps START requirements and character settings before context approval`() {
        val prefix = com.example.chatbar.ui.chat.buildCcbStablePrefixMessages(
            coreSystemPrompt = "核心规则",
            stableContextSystemPrompt = "【人物设定】\n角色：白露",
            positionedRequirementsSystemPrompt = "START格式要求",
            formatPromptPosition = com.example.chatbar.data.local.entity.FormatPromptPosition.START,
            settingReferenceSystemPrompt = "【世界书】\n设定A",
            playerSystemPrompt = "玩家名称: 林岚"
        )
        val fullRequest = prefix + listOf(
            ChatApiMessage.text("assistant", "开场白：她抬头看向你。"),
            ChatApiMessage.text("user", "你好，白露。")
        )
        val adapted = GeminiChatTemplatePolicy.adaptMessages(fullRequest)
        assertEquals(listOf("system", "user", "assistant", "user", "assistant", "user"), adapted.map { it.role })
        val settingsUser = adapted[3].content.jsonPrimitive.content
        val approvalAndOpening = adapted[4].content.jsonPrimitive.content
        assertTrue(settingsUser.contains("START格式要求"))
        assertTrue(settingsUser.contains("角色：白露"))
        assertTrue(settingsUser.contains("设定A"))
        assertTrue(approvalAndOpening.contains(com.example.chatbar.domain.prompt.PromptTemplates.CCB_CONTEXT_APPROVAL_ASSISTANT_PROMPT.trim()))
        assertTrue(approvalAndOpening.contains("开场白：她抬头看向你。"))
        assertEquals("你好，白露。", adapted[5].content.jsonPrimitive.content)
    }

    private fun request(config: ModelConfig, stream: Boolean, experimental: Boolean = false) =
        Json.parseToJsonElement(
            StreamingChatService().buildRequestBody(messages, config, stream, experimentalApiMode = experimental)
        ).jsonObject

    private fun JsonArray.roles() = map { it.jsonObject.getValue("role").jsonPrimitive.content }
}
