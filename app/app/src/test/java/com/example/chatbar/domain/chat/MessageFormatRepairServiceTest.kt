package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageFormatRepairServiceTest {
    @Test
    fun `repair stream allows long silent model responses`() {
        assertEquals(600L, MessageFormatRepairService.FORMAT_REPAIR_READ_TIMEOUT_SECONDS)
    }

    @Test
    fun `retries once with thinking disabled when model returns reasoning only`() = runBlocking {
        val responses = listOf(
            sseBody(
                """{"choices":[{"delta":{"reasoning_content":"先思考一下格式"},"finish_reason":null}]}""",
                """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
            ),
            sseBody(
                """{"choices":[{"delta":{"content":"[[CHATBAR_FORMAT_OK]]"},"finish_reason":null}]}""",
                """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
            )
        )
        withMockSseServer(responses) { baseUrl, requestBodies ->
            val service = MessageFormatRepairService(
                StreamingChatService(allowCleartextHttp = { true })
            )
            val model = ModelConfig(
                id = "repair-model",
                displayName = "Repair",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                reasoningEffort = "high",
                maxOutputTokens = 2048,
                createdAt = 0
            )
            val events = service.streamRepair(
                originalContent = "原文",
                formatCard = "格式规则",
                segmentedBubbleFormat = null,
                modelConfig = model
            ).toList()

            assertEquals(2, requestBodies.size)
            val firstBody = Json.parseToJsonElement(requestBodies[0]).jsonObject
            val secondBody = Json.parseToJsonElement(requestBodies[1]).jsonObject
            assertEquals("high", firstBody["reasoning_effort"]?.jsonPrimitive?.content)
            assertEquals("none", secondBody["reasoning_effort"]?.jsonPrimitive?.content)
            assertFalse("max_tokens" in secondBody)

            val deltas = events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
            assertEquals("[[CHATBAR_FORMAT_OK]]", deltas)
            assertTrue(events.any { it === StreamEvent.Done })
            assertTrue(events.none { it is StreamEvent.Error })
        }
    }

    @Test
    fun `retries once when model emits only inline think block in content`() = runBlocking {
        val responses = listOf(
            sseBody(
                """{"choices":[{"delta":{"content":"<think>检查中</think>"},"finish_reason":null}]}""",
                """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
            ),
            sseBody(
                """{"choices":[{"delta":{"content":"修复后的正文"},"finish_reason":null}]}""",
                """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
            )
        )
        withMockSseServer(responses) { baseUrl, requestBodies ->
            val service = MessageFormatRepairService(
                StreamingChatService(allowCleartextHttp = { true })
            )
            val model = ModelConfig(
                id = "repair-model",
                displayName = "Repair",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            val events = service.streamRepair(
                originalContent = "原文",
                formatCard = "格式规则",
                segmentedBubbleFormat = null,
                modelConfig = model
            ).toList()

            assertEquals(2, requestBodies.size)
            val rawDeltas = events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
            assertEquals("修复后的正文", MessageFormatRepairPolicy.stripModelThinkingBlocks(rawDeltas))
            assertTrue(events.any { it === StreamEvent.Done })
            assertTrue(events.none { it is StreamEvent.Error })
        }
    }

    @Test
    fun `unclosed think tag on first attempt does not pollute retried repair deltas`() = runBlocking {
        val firstResponse = sseBody(
            """{"choices":[{"delta":{"content":"<think>仍在思考未闭合就截断"},"finish_reason":"length"}]}"""
        )
        val secondResponse = sseBody(
            """{"choices":[{"delta":{"content":"干净的修复结果"},"finish_reason":"stop"}]}"""
        )
        withMockSseServer(listOf(firstResponse, secondResponse)) { baseUrl, requestBodies ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val model = ModelConfig(
                id = "m-unclosed",
                displayName = "ThinkingModel",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            val events = service.streamRepair(
                originalContent = "原文",
                formatCard = "格式规则",
                segmentedBubbleFormat = null,
                modelConfig = model
            ).toList()

            assertEquals(2, requestBodies.size)
            val rawDeltas = events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
            assertEquals("干净的修复结果", rawDeltas)
            assertEquals("干净的修复结果", MessageFormatRepairPolicy.stripModelThinkingBlocks(rawDeltas))
            assertTrue(events.any { it === StreamEvent.Done })
        }
    }

    private suspend fun withMockSseServer(
        responses: List<String>,
        block: suspend (baseUrl: String, requestBodies: List<String>) -> Unit
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val bodies = CopyOnWriteArrayList<String>()
        val counter = AtomicInteger(0)
        server.createContext("/v1/chat/completions") { exchange ->
            bodies += exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
            val idx = counter.getAndIncrement().coerceAtMost(responses.lastIndex)
            val bytes = responses[idx].toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/v1", bodies)
        } finally {
            server.stop(0)
        }
    }

    private fun sseBody(vararg payloads: String): String = buildString {
        for (payload in payloads) {
            append("data: ").append(payload).append("\n\n")
        }
        append("data: [DONE]\n\n")
    }
}
