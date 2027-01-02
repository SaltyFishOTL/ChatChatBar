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

    @Test
    fun `split leading think tag fragments match whole input and never overwrite on mid-stream stop`() = runBlocking {
        val splitResponse = sseBody(
            """{"choices":[{"delta":{"content":"<thi"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"content":"nk>分析</think>"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"content":"修复后的正文"},"finish_reason":"stop"}]}"""
        )
        val wholeResponse = sseBody(
            """{"choices":[{"delta":{"content":"<think>分析</think>修复后的正文"},"finish_reason":"stop"}]}"""
        )
        val model = ModelConfig(
            id = "m-split",
            displayName = "SplitModel",
            baseUrl = "http://127.0.0.1/v1",
            apiKey = "test-key",
            modelName = "thinking-model",
            createdAt = 0
        )
        withMockSseServer(listOf(splitResponse, wholeResponse)) { baseUrl, _ ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val splitEvents = service.streamRepair("原始消息", "格式规则", null, model.copy(baseUrl = baseUrl)).toList()
            val wholeEvents = service.streamRepair("原始消息", "格式规则", null, model.copy(baseUrl = baseUrl)).toList()
            val splitText = splitEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
            val wholeText = wholeEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }
            assertEquals("修复后的正文", splitText)
            assertEquals(wholeText, splitText)
            assertTrue(splitEvents.any { it === StreamEvent.Done })
        }

        // Stopping after only "<thi" arrived (before [DONE]) must produce no emitted delta and keep original message unchanged.
        val partialOnly = "data: " + """{"choices":[{"delta":{"content":"<thi"},"finish_reason":null}]}""" + "\n\n"
        withMockSseServer(listOf(partialOnly)) { baseUrl, _ ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val partialDeltas = mutableListOf<String>()
            service.streamRepair("原始消息", "格式规则", null, model.copy(baseUrl = baseUrl)).collect { event ->
                if (event is StreamEvent.Delta) partialDeltas += event.text
            }
            val emittedBeforeStop = partialDeltas.joinToString("")
            assertEquals("", emittedBeforeStop)
            val originalMessage = com.example.chatbar.data.local.entity.ChatMessage.create(
                sessionId = "s",
                role = com.example.chatbar.data.local.entity.MessageRole.ASSISTANT,
                content = "原始消息"
            )
            val stoppedOverlay = MessageFormatRepairPolicy.progressiveOverlay(originalMessage.displayContent, emittedBeforeStop)
            val savedOnStop = MessageFormatRepairPolicy.afterStoppedRepair(originalMessage, stoppedOverlay)
            assertEquals("原始消息", savedOnStop.displayContent)
        }
    }

    @Test
    fun `format-card protected draft block and body code fence survive repair streaming`() = runBlocking {
        val original = "<draft>保留草稿</draft>\n正文\n```xml\n<think>示例</think>\n```"
        val encodedContent = kotlinx.serialization.json.JsonPrimitive("<think>额外思考</think>\n$original").toString()
        val response = sseBody(
            """{"choices":[{"delta":{"content":$encodedContent},"finish_reason":"stop"}]}"""
        )
        withMockSseServer(listOf(response)) { baseUrl, _ ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val model = ModelConfig(
                id = "m-protected",
                displayName = "Protected",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            val events = service.streamRepair(
                originalContent = original,
                formatCard = "输出必须保留 <draft>...</draft>",
                segmentedBubbleFormat = null,
                modelConfig = model
            ).toList()
            val text = events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text }.trimStart('\r', '\n')
            assertEquals(original, text)
            assertTrue(events.any { it === StreamEvent.Done })
        }
    }

    @Test
    fun `normal terminal frame after partial thinking tag prefix fails without overwriting original`() = runBlocking {
        val response = sseBody(
            """{"choices":[{"delta":{"content":"<thi"},"finish_reason":"stop"}]}"""
        )
        withMockSseServer(listOf(response)) { baseUrl, requestBodies ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val model = ModelConfig(
                id = "m-partial-stop",
                displayName = "PartialStop",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            val events = service.streamRepair("原始消息", "格式规则", null, model).toList()
            assertEquals(1, requestBodies.size)
            assertTrue(events.filterIsInstance<StreamEvent.Delta>().isEmpty())
            assertFalse(events.any { it === StreamEvent.Done })
            assertTrue(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `plain empty response with thinking disabled makes single request and keeps original error`() = runBlocking {
        val emptyStop = sseBody(
            """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
        )
        for (enableThinking in listOf(false, true)) {
            withMockSseServer(listOf(emptyStop)) { baseUrl, requestBodies ->
                val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
                val model = ModelConfig(
                    id = "m-empty-$enableThinking",
                    displayName = "Empty",
                    baseUrl = baseUrl,
                    apiKey = "test-key",
                    modelName = "plain-model",
                    enableThinking = enableThinking,
                    maxOutputTokens = 2048,
                    createdAt = 0
                )
                val events = service.streamRepair("原始消息", "格式规则", null, model).toList()
                assertEquals("enableThinking=$enableThinking should only request once", 1, requestBodies.size)
                val reqJson = Json.parseToJsonElement(requestBodies.single()).jsonObject
                assertEquals("2048", reqJson["max_tokens"]?.jsonPrimitive?.content)
                assertFalse(events.any { it === StreamEvent.Done })
                assertTrue(events.any { it is StreamEvent.Error })
            }
        }
    }

    @Test
    fun `experimental multipart repair strips leading thinking and adjusts part lengths for echo removal`() = runBlocking {
        val prepared = MessageFormatRepairService.PreparedRequest(
            originalContent = "原始内容",
            renderedFormatCard = "分段输出规则",
            renderedSegmentedBubbleFormat = null
        )
        val part0Raw = "<think>分析格式</think>修复后的正文。"
        val part1Echo = prepared.systemPrompt
        val arg0 = kotlinx.serialization.json.JsonPrimitive("""{"content":"$part0Raw"}""").toString()
        val arg1 = kotlinx.serialization.json.JsonPrimitive(
            """{"content":${kotlinx.serialization.json.JsonPrimitive(part1Echo)}}"""
        ).toString()
        val response = sseBody(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"game_content","arguments":$arg0}}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"name":"game_content","arguments":$arg1}}]},"finish_reason":"tool_calls"}]}"""
        )
        withMockSseServer(listOf(response)) { baseUrl, _ ->
            val service = MessageFormatRepairService(
                StreamingChatService(experimentalApiModeEnabled = { true }, allowCleartextHttp = { true })
            )
            val model = ModelConfig(
                id = "m-exp-echo",
                displayName = "ExpEcho",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            var prefixReader: (() -> List<String>)? = null
            val repairEcho = prepared.historyCleanup()
            val previewCleaner = repairEcho.streamingPreview()
            var repairedPrefix = ""
            var repairPartLengths = emptyList<Int>()
            var lastPreview = ""
            var sawDone = false

            service.streamRepair(prepared, model, onToolReplyPrefixReader = { prefixReader = it }).collect { event ->
                when (event) {
                    is StreamEvent.Delta -> {
                        val prevLen = repairedPrefix.length
                        repairedPrefix += event.text
                        repairPartLengths = event.toolReplyPartLengths
                        lastPreview = previewCleaner.appendedBody(repairedPrefix, prevLen, repairPartLengths)
                    }
                    StreamEvent.Done -> sawDone = true
                    else -> Unit
                }
            }

            assertTrue(sawDone)
            assertEquals(listOf("修复后的正文。".length, part1Echo.length), repairPartLengths)
            assertEquals("修复后的正文。", lastPreview)
            assertEquals("修复后的正文。", repairEcho.completedBody(repairedPrefix, partLengths = repairPartLengths))

            // Verify wrapped interrupted prefix reader also strips leading thinking and preserves part boundaries.
            val stoppedParts = MessageFormatRepairPolicy.stripLeadingThinkingFromMultipartParts(
                parts = listOf(part0Raw, part1Echo),
                protectedTags = prepared.protectedThinkingTags
            )
            assertEquals(listOf("修复后的正文。", part1Echo), stoppedParts)
            val stoppedCleaned = repairEcho.completedBody(
                stoppedParts.joinToString("\n"),
                interrupted = true,
                partLengths = stoppedParts.map(String::length)
            )
            assertEquals("修复后的正文。", stoppedCleaned)
            assertTrue(prefixReader != null)
        }
    }

    @Test
    fun `standalone refusal remaining after stripping thinking block fails with REFUSAL without retry or overwriting original`() = runBlocking {
        val refusalContent = "<think>检查</think>\n抱歉，我无法完成这个请求。"
        val jsonCompletion = """{"choices":[{"message":{"content":${kotlinx.serialization.json.JsonPrimitive(refusalContent)}},"finish_reason":"stop"}]}"""
        val sseCompletion = sseBody(
            """{"choices":[{"delta":{"content":${kotlinx.serialization.json.JsonPrimitive(refusalContent)}},"finish_reason":"stop"}]}"""
        )
        for ((contentType, payload) in listOf(
            "application/json; charset=utf-8" to jsonCompletion,
            "text/event-stream; charset=utf-8" to sseCompletion
        )) {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val bodies = CopyOnWriteArrayList<String>()
            server.createContext("/v1/chat/completions") { exchange ->
                bodies += exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
                val bytes = payload.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", contentType)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            try {
                val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
                val model = ModelConfig(
                    id = "m-refusal",
                    displayName = "Refusal",
                    baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                    apiKey = "test-key",
                    modelName = "thinking-model",
                    createdAt = 0
                )
                val events = service.streamRepair("原本的无菜单消息", "格式规则", null, model).toList()
                assertEquals(1, bodies.size)
                assertFalse(events.any { it === StreamEvent.Done })
                val error = events.filterIsInstance<StreamEvent.Error>().single()
                assertEquals(com.example.chatbar.domain.prompt.AiTaskFailureKind.REFUSAL, error.failureKind)

                // Applying failedAttemptNotice keeps the original message and any existing undo/redo recovery pair intact.
                val priorMessage = MessageFormatRepairPolicy.replaceCurrentDisplayContent(
                    message = com.example.chatbar.data.local.entity.ChatMessage.create(
                        sessionId = "s",
                        role = com.example.chatbar.data.local.entity.MessageRole.ASSISTANT,
                        content = "更早原消息"
                    ),
                    replacement = "原本的无菜单消息",
                    notice = MessageFormatRepairPolicy.completedRepairNotice("更早原消息", "原本的无菜单消息")
                )
                val failed = priorMessage.copy(
                    formatRepairNotice = MessageFormatRepairPolicy.failedAttemptNotice(priorMessage, error.message)
                )
                assertEquals("原本的无菜单消息", failed.displayContent)
                assertEquals("更早原消息", MessageFormatRepairPolicy.restoreOriginal(failed)?.displayContent)
            } finally {
                server.stop(0)
            }
        }
    }

    @Test
    fun `experimental sse reasoning-only stop keeps EMPTY retry parity with http 200 json while invalid tool args stay FORMAT`() = runBlocking {
        val sseReasoningOnly = sseBody(
            """{"choices":[{"delta":{"reasoning_content":"先思考一下格式"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"finish_reason":"stop"}]}"""
        )
        val sseSuccess = sseBody(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"重试后修复正文\"}"}}]},"finish_reason":"tool_calls"}]}"""
        )
        val jsonReasoningOnly = """{"choices":[{"message":{"reasoning_content":"先思考一下格式","content":""},"finish_reason":"stop"}]}"""
        val jsonSuccess = """{"choices":[{"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"重试后修复正文\"}"}}]},"finish_reason":"tool_calls"}]}"""

        suspend fun runScenario(replies: List<Pair<String, String>>): Pair<List<StreamEvent>, List<String>> {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val bodies = CopyOnWriteArrayList<String>()
            val idx = AtomicInteger(0)
            server.createContext("/v1/chat/completions") { exchange ->
                bodies += exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
                val (contentType, payload) = replies[idx.getAndIncrement().coerceAtMost(replies.lastIndex)]
                val bytes = payload.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", contentType)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            return try {
                val service = MessageFormatRepairService(
                    StreamingChatService(experimentalApiModeEnabled = { true }, allowCleartextHttp = { true })
                )
                val model = ModelConfig(
                    id = "m-exp-retry",
                    displayName = "ExpRetry",
                    baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                    apiKey = "test-key",
                    modelName = "thinking-model",
                    createdAt = 0
                )
                service.streamRepair("原正文", "格式规则", null, model).toList() to bodies.toList()
            } finally {
                server.stop(0)
            }
        }

        val (sseEvents, sseBodies) = runScenario(
            listOf(
                "text/event-stream; charset=utf-8" to sseReasoningOnly,
                "text/event-stream; charset=utf-8" to sseSuccess
            )
        )
        val (jsonEvents, jsonBodies) = runScenario(
            listOf(
                "application/json; charset=utf-8" to jsonReasoningOnly,
                "application/json; charset=utf-8" to jsonSuccess
            )
        )

        assertEquals(2, sseBodies.size)
        assertEquals(2, jsonBodies.size)
        assertEquals(sseBodies[1], jsonBodies[1])
        assertTrue(sseBodies[1].contains("\"reasoning_effort\":\"none\"") || sseBodies[1].contains("\"enable_thinking\":false"))
        assertEquals("重试后修复正文", sseEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
        assertEquals("重试后修复正文", jsonEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
        assertTrue(sseEvents.any { it === StreamEvent.Done })
        assertTrue(jsonEvents.any { it === StreamEvent.Done })

        // Broken tool arguments remain strictly classified as FORMAT and do not retry.
        val sseBrokenTool = sseBody(
            """{"choices":[{"delta":{"reasoning_content":"先想一下","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"半截"}}]},"finish_reason":"tool_calls"}]}"""
        )
        val (brokenEvents, brokenBodies) = runScenario(
            listOf("text/event-stream; charset=utf-8" to sseBrokenTool)
        )
        assertEquals(1, brokenBodies.size)
        assertEquals(
            com.example.chatbar.domain.prompt.AiTaskFailureKind.FORMAT,
            brokenEvents.filterIsInstance<StreamEvent.Error>().single().failureKind
        )
    }

    @Test
    fun `same-line consecutive thinking blocks trigger empty retry and chunked blocks emit only body`() = runBlocking {
        val consecutiveOnly = sseBody(
            """{"choices":[{"delta":{"content":"<think>分析</think><cot>核对</cot>"},"finish_reason":"stop"}]}"""
        )
        val retrySuccess = sseBody(
            """{"choices":[{"delta":{"content":"禁用思考后正文"},"finish_reason":"stop"}]}"""
        )
        withMockSseServer(listOf(consecutiveOnly, retrySuccess)) { baseUrl, bodies ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val model = ModelConfig(
                id = "m-consec",
                displayName = "Consec",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            val events = service.streamRepair("原正文", "格式规则", null, model).toList()
            assertEquals(2, bodies.size)
            assertEquals("禁用思考后正文", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertTrue(events.any { it === StreamEvent.Done })
        }

        val chunkedConsecutive = sseBody(
            """{"choices":[{"delta":{"content":"<think>分析</think><c"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"content":"ot>核对</cot>干净正文"},"finish_reason":"stop"}]}"""
        )
        withMockSseServer(listOf(chunkedConsecutive)) { baseUrl, bodies ->
            val service = MessageFormatRepairService(StreamingChatService(allowCleartextHttp = { true }))
            val model = ModelConfig(
                id = "m-consec-chunk",
                displayName = "ConsecChunk",
                baseUrl = baseUrl,
                apiKey = "test-key",
                modelName = "thinking-model",
                createdAt = 0
            )
            val events = service.streamRepair("原正文", "格式规则", null, model).toList()
            assertEquals(1, bodies.size)
            assertEquals("干净正文", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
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
