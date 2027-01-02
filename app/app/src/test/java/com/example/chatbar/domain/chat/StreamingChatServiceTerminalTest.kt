package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.EmbeddingConfig
import com.example.chatbar.data.local.entity.ParamValue
import com.example.chatbar.domain.rag.EmbeddingService
import com.example.chatbar.utils.DebugLogManager
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingChatServiceTerminalTest {
    @Test
    fun `provider errors do not expose the current Authorization key`() = runBlocking {
        val messages = listOf(ChatApiMessage.text("user", "hello"))
        // Resolved defaults and pending legacy inline migrations can both carry a key without an account ID.
        val credentials = listOf(
            "synthetic-named" to "test-account",
            "synthetic-effective-default" to null,
            "synthetic-pending-migration" to null
        )
        for ((key, accountId) in credentials) {
            val escapedKey = key.map { "\\u%04x".format(it.code) }.joinToString("")
            val response = """{"error":{"message":"Invalid Authorization: Bearer $key / $escapedKey; check access"}}"""
            for (transport in listOf("chat", "text", "nonstream")) {
                SseTestServer(emptyList(), "401 Unauthorized", response).use { server ->
                    val model = model(server.baseUrl).copy(apiKey = key, llmAccountId = accountId)
                    val error = withTimeout(5_000) {
                        when (transport) {
                            "chat" -> service().streamChat("error", messages, model).toList()
                                .filterIsInstance<StreamEvent.Error>().single().message
                            "text" -> service().streamText(messages, model).toList()
                                .filterIsInstance<StreamEvent.Error>().single().message
                            else -> runCatching { service().completeText(messages, model) }.exceptionOrNull()?.message.orEmpty()
                        }
                    }
                    assertTrue(error.contains("401"))
                    assertTrue(error.contains("API Key"))
                    assertFalse(error.contains("check access"))
                    assertFalse(error.contains(key))
                    assertFalse(error.contains(escapedKey))
                    assertEquals("Bearer $key", server.authorization)
                }
            }
        }
    }

    @Test
    fun `authenticated parser errors and request logs exclude raw provider content even without an account ID`() = runBlocking {
        val key = "synthetic-provider-echo"
        val session = "account-invalid-provider-chunk"
        val messages = listOf(ChatApiMessage.text("user", "hello"))
        val payloads = listOf(
            """{"choices":[{"delta":{"content":"normal visible reply"},"finish_reason":null}]}""",
            """{"error":{"message":"provider-private error $key"}}"""
        )
        try {
            SseTestServer(payloads).use { server ->
                val model = model(server.baseUrl).copy(apiKey = key)
                val events = withTimeout(5_000) { service().streamChat(session, messages, model).toList() }
                assertEquals("normal visible reply", events.filterIsInstance<StreamEvent.Delta>().single().text)
                val error = events.filterIsInstance<StreamEvent.Error>().single()
                assertTrue(error.message.contains("格式"))
                assertFalse(error.message.contains("provider-private"))
                val log = DebugLogManager.logs.value.single { it.sessionId == session }
                assertTrue(log.rawSseOutputText.contains("normal visible reply"))
                assertFalse(log.rawSseOutputText.contains("provider-private"))
                assertEquals("normal visible reply", log.rawAiOutputText)
                assertFalse(log.error.orEmpty().contains("provider-private"))
            }
        } finally {
            DebugLogManager.clearLogs(session)
        }
    }

    @Test
    fun `authenticated success keeps redacted response and output estimates without provider usage`() = runBlocking {
        val session = "account-success-provider-chunk"
        val key = "synthetic-echoed-key"
        val encodedKey = key.map { "\\u%04x".format(it.code) }.joinToString("")
        val payload = """{"choices":[{"delta":{"content":"Visible reply $encodedKey"},"finish_reason":"stop"}]}"""
        try {
            SseTestServer(listOf(payload, "[DONE]")).use { server ->
                val model = model(server.baseUrl).copy(apiKey = key, llmAccountId = "named-account")
                val events = withTimeout(5_000) {
                    service().streamChat(session, listOf(ChatApiMessage.text("user", "hello")), model).toList()
                }
                assertTrue(events.any { it is StreamEvent.Done })
                assertEquals("Visible reply $key", events.filterIsInstance<StreamEvent.Delta>().single().text)
                val log = DebugLogManager.logs.value.single { it.sessionId == session }
                assertEquals("Visible reply <redacted>", log.rawAiOutputText)
                assertTrue(log.rawSseOutputText.contains("Visible reply <redacted>"))
                assertFalse(log.rawSseOutputText.contains(encodedKey))
                assertFalse(log.rawSseOutputText.contains(key))
                assertNull(log.apiCompletionTokens)
                assertTrue(log.estimatedCompletionTokens > 0)
            }
        } finally {
            DebugLogManager.clearLogs(session)
        }
    }

    @Test
    fun `both streaming paths redact fragmented credentials without losing ordinary diagnostics`() = runBlocking {
        val first = "fixture-credential-start"
        val second = "-fixture-credential-end"
        val key = first + second
        val encodedSecond = second.map { "\\u%04x".format(it.code) }.joinToString("")
        val payloads = listOf(
            """{"choices":[{"delta":{"content":"Before $first","reasoning_content":"Consider $first"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"content":"$encodedSecond after","reasoning_content":"$encodedSecond more"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        val messages = listOf(ChatApiMessage.text("user", "hello"))
        for (chat in listOf(true, false)) {
            val session = "fragmented-credential-$chat"
            val existing = DebugLogManager.logs.value.map { it.id }.toSet()
            SseTestServer(payloads).use { server ->
                val model = model(server.baseUrl).copy(apiKey = key)
                val events = withTimeout(5_000) {
                    if (chat) service().streamChat(session, messages, model).toList()
                    else service().streamText(messages, model).toList()
                }
                val log = DebugLogManager.logs.value.single { it.id !in existing }
                try {
                    assertTrue(events.any { it is StreamEvent.Done })
                    assertEquals("Before $key after", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
                    assertEquals("Before <redacted> after", log.rawAiOutputText)
                    assertEquals("Consider <redacted> more", log.rawReasoningOutputText)
                    assertTrue(log.rawSseOutputText.contains("Before <redacted>"))
                    assertTrue(log.rawSseOutputText.contains(" after"))
                    assertTrue(log.rawSseOutputText.contains("finish_reason"))
                    listOf(first, second, encodedSecond).forEach { assertFalse(log.rawSseOutputText.contains(it)) }
                    assertNull(log.apiCompletionTokens)
                    assertTrue(log.estimatedCompletionTokens > 0)
                } finally {
                    DebugLogManager.clearLogs(log.sessionId)
                }
            }
        }
    }

    @Test
    fun `authenticated embedding failures omit the provider body while anonymous access stays usable`() = runBlocking {
        val key = "synthetic-inherited-vectors"
        val body = """{"error":{"message":"invalid Authorization Bearer $key"}}"""
        for (configKey in listOf(key, "")) {
            SseTestServer(emptyList(), "401 Unauthorized", body).use { server ->
                val config = EmbeddingConfig("vec", "Vec", server.baseUrl, configKey, "vectors", 1)
                val error = withTimeout(5_000) {
                    runCatching { EmbeddingService { true }.getEmbedding("sample", config) }.exceptionOrNull()
                }
                assertTrue(error?.message.orEmpty().contains("401"))
                if (configKey.isNotEmpty()) {
                    assertEquals("Bearer $key", server.authorization)
                    assertFalse(error?.message.orEmpty().contains(key))
                    assertTrue(error?.message.orEmpty().contains("API Key"))
                } else {
                    assertEquals(null, server.authorization)
                    assertTrue(error?.message.orEmpty().contains("invalid Authorization"))
                }
            }
        }
        SseTestServer(emptyList(), "200 OK", """{"data":[{"index":0,"embedding":[0.5]}]}""").use { server ->
            val config = EmbeddingConfig("vec", "Vec", server.baseUrl, "", "vectors", 1)
            assertEquals(listOf(0.5f), withTimeout(5_000) { EmbeddingService { true }.getEmbedding("sample", config) })
            assertEquals(null, server.authorization)
        }
    }

    @Test
    fun `named accounts and explicit vision endpoints refuse redirects across all chat transports`() = runBlocking {
        val variants = listOf("test-account" to false, null to true, "test-account" to true)
        val messages = listOf(ChatApiMessage.text("user", "hello"))
        for ((account, explicit) in variants) {
            for (transport in listOf("chat", "text", "nonstream")) {
                SseTestServer(emptyList(), "307 Temporary Redirect", "", "/other/v1/chat/completions").use { server ->
                    val model = model(server.baseUrl).copy(
                        apiKey = "synthetic-route-key", llmAccountId = account, requiresExplicitApiKey = explicit
                    )
                    val error = withTimeout(5_000) {
                        when (transport) {
                            "chat" -> service().streamChat("redirect", messages, model).toList()
                                .filterIsInstance<StreamEvent.Error>().single().cause
                            "text" -> service().streamText(messages, model).toList()
                                .filterIsInstance<StreamEvent.Error>().single().cause
                            else -> runCatching { service().completeText(messages, model) }.exceptionOrNull()
                        }
                    }
                    assertEquals(307, (error as ModelRequestException).httpStatus)
                    assertEquals("Bearer synthetic-route-key", server.authorization)
                }
            }
        }
    }

    @Test
    fun `completion evidence preserves truncation refusal and missing reason`() = runBlocking {
        listOf(
            """{"choices":[{"delta":{"content":"partial"},"finish_reason":"length"}]}""" to ChatReplyCompletion("length"),
            """{"choices":[{"delta":{"content":"refusal","refusal":"blocked"},"finish_reason":"stop"}]}""" to ChatReplyCompletion("stop", refused = true),
            """{"choices":[{"delta":{"content":"text"},"finish_reason":"content_filter"}]}""" to ChatReplyCompletion("content_filter", refused = true),
            """{"choices":[{"delta":{"content":"text"}}]}""" to ChatReplyCompletion()
        ).forEach { (payload, expected) ->
            SseTestServer(listOf(payload, "[DONE]")).use { server ->
                var completion: ChatReplyCompletion? = null
                withTimeout(5_000) {
                    service().streamChat(
                        sessionId = "auto-image-completion",
                        messages = listOf(ChatApiMessage.text("user", "hello")),
                        modelConfig = model(server.baseUrl),
                        maxTokens = 1_000,
                        onReplyCompletion = { completion = it }
                    ).collect { event ->
                        if (event is StreamEvent.Done) assertEquals(expected, completion)
                    }
                }
                assertEquals(expected, completion)
            }
        }
    }

    @Test
    fun `finish reason completes chat stream without done sentinel`() = runBlocking {
        val payloads = listOf(
            """{"choices":[{"delta":{"content":"完成"},"finish_reason":"stop"}]}"""
        )

        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "finish-reason-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    maxTokens = 1_000
                ).toList()
            }

            assertEquals("完成", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `usage after finish reason is delivered before done sentinel`() = runBlocking {
        val payloads = listOf(
            """{"choices":[{"delta":{"content":"完成"},"finish_reason":"stop"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":10,"prompt_tokens_details":{"cached_tokens":4}}}""",
            "[DONE]"
        )

        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "usage-after-finish-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    maxTokens = 1_000
                ).toList()
            }

            val usage = events.filterIsInstance<StreamEvent.Usage>().single().usage
            assertEquals(10, usage.promptTokens)
            assertEquals(4, usage.cachedTokens)
            assertTrue(events.indexOfFirst { it is StreamEvent.Usage } < events.indexOfFirst { it is StreamEvent.Done })
            assertEquals(1, events.count { it is StreamEvent.Done })
        }
    }

    @Test
    fun `nullable PPIO stream objects do not abort partial output`() = runBlocking {
        val payloads = listOf(
            """{"choices":[{"delta":{"content":"完整回复"},"finish_reason":null}],"usage":null}""",
            """{"choices":[null],"usage":null}""",
            """{"choices":[{"delta":null,"finish_reason":"stop"}],"usage":{"prompt_tokens":10,"prompt_tokens_details":null}}""",
            "[DONE]"
        )

        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "ppio-nullable-chunk-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    maxTokens = 1_000
                ).toList()
            }

            assertEquals("完整回复", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(10, events.filterIsInstance<StreamEvent.Usage>().single().usage.promptTokens)
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `terminal event and every queued delta survive a fast stream`() = runBlocking {
        val expected = (0 until 160).joinToString(separator = "") { "$it," }
        val payloads = (0 until 160).map { index ->
            """{"choices":[{"delta":{"content":"$index,"},"finish_reason":null}]}"""
        } + "[DONE]"
        val events = mutableListOf<StreamEvent>()

        SseTestServer(payloads).use { server ->
            withTimeout(10_000) {
                service().streamChat(
                    sessionId = "buffer-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    maxTokens = 1_000
                ).collect { event ->
                    events += event
                    delay(2)
                }
            }
        }

        assertEquals(expected, events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
        assertEquals(1, events.count { it is StreamEvent.Done })
        assertFalse(events.any { it is StreamEvent.Error })
    }

    @Test
    fun `connection close without terminal signal is explicit error`() = runBlocking {
        val payloads = listOf(
            """{"choices":[{"delta":{"content":"部分"},"finish_reason":null}]}"""
        )

        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "abnormal-close-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    maxTokens = 1_000
                ).toList()
            }

            assertEquals("部分", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertFalse(events.any { it is StreamEvent.Done })
            assertTrue(
                events.filterIsInstance<StreamEvent.Error>().single().message
                    .contains("未收到 finish_reason 或 [DONE]")
            )
        }
    }

    @Test
    fun `blank sse keepalive data and non-primitive reasoning or usage do not break stream`() = runBlocking {
        val payloads = listOf(
            "",
            "   ",
            """{"choices":[{"delta":{"thinking":[{"text":"先推演"}],"thought":{"text":"再补充"}},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"content":"正常正文"},"finish_reason":"stop"}],"usage":{"prompt_tokens":"invalid","completion_tokens":12}}""",
            "[DONE]"
        )

        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "non-standard-sse-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }

            assertEquals("先推演", events.filterIsInstance<StreamEvent.ReasoningDelta>().joinToString("") { it.text })
            assertEquals("正常正文", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(12, events.filterIsInstance<StreamEvent.Usage>().single().usage.completionTokens)
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `content array thinking parts split into reasoning and message fallback works`() = runBlocking {
        val payloads = listOf(
            """{"choices":[{"delta":{"content":[{"type":"thinking","thinking":"内心思考1"},{"type":"text","text":"正文A"}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"reasoning_details":[{"type":"reasoning.summary","summary":"摘要2"}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"content":"正文B"},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"cache_read_input_tokens":40,"cache_creation_input_tokens":10,"completion_tokens":20}}""",
            "[DONE]"
        )

        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "mixed-content-reasoning-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }

            assertEquals("内心思考1摘要2", events.filterIsInstance<StreamEvent.ReasoningDelta>().joinToString("") { it.text })
            assertEquals("正文A正文B", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            val usage = events.filterIsInstance<StreamEvent.Usage>().single().usage
            assertEquals(40, usage.cachedTokens)
            assertEquals(10, usage.cacheWriteTokens)
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `http 200 non-stream json completion falls back gracefully on stream endpoints`() = runBlocking {
        val nonStreamJson = """{"choices":[{"message":{"reasoning_content":"先想一下","content":"非流式降级正文"},"finish_reason":"stop"}],"usage":{"prompt_tokens":50,"cached_tokens":12,"completion_tokens":8}}"""
        for (chat in listOf(true, false)) {
            SseTestServer(emptyList(), "200 OK", nonStreamJson).use { server ->
                val model = model(server.baseUrl)
                val events = withTimeout(5_000) {
                    if (chat) service().streamChat("nonstream-fallback", listOf(ChatApiMessage.text("user", "hello")), model).toList()
                    else service().streamText(listOf(ChatApiMessage.text("user", "hello")), model).toList()
                }
                assertEquals("先想一下", events.filterIsInstance<StreamEvent.ReasoningDelta>().joinToString("") { it.text })
                assertEquals("非流式降级正文", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
                assertEquals(12, events.filterIsInstance<StreamEvent.Usage>().single().usage.cachedTokens)
                assertEquals(1, events.count { it is StreamEvent.Done })
                assertFalse(events.any { it is StreamEvent.Error })
            }
        }
    }

    @Test
    fun `streamChat retries transient 502 before output and succeeds`() = runBlocking {
        val responses = listOf(
            SseResponse("502 Bad Gateway", """{"error":{"message":"upstream gateway timeout"}}""", isJson = true),
            SseResponse("200 OK", """data: {"choices":[{"delta":{"content":"重试成功"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", isJson = false)
        )
        MultiResponseSseServer(responses).use { server ->
            val events = withTimeout(8_000) {
                service().streamChat(
                    sessionId = "retry-502-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            assertEquals(2, server.requestCount)
            assertEquals("重试成功", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `streamChat downgrades stream_options on HTTP 400 and retries once`() = runBlocking {
        val responses = listOf(
            SseResponse("400 Bad Request", """{"error":{"message":"Unknown field: stream_options.include_usage"}}""", isJson = true),
            SseResponse("200 OK", """data: {"choices":[{"delta":{"content":"降级成功"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", isJson = false)
        )
        MultiResponseSseServer(responses).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "downgrade-stream-options-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            assertEquals(2, server.requestCount)
            assertEquals("降级成功", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `streamChat downgrades session thinkingOverride on HTTP 400 and retries once`() = runBlocking {
        val responses = listOf(
            SseResponse("400 Bad Request", """{"error":{"message":"Invalid value 'none' for reasoning_effort"}}""", isJson = true),
            SseResponse("200 OK", """data: {"choices":[{"delta":{"content":"覆盖降级成功"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", isJson = false)
        )
        MultiResponseSseServer(responses).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "downgrade-thinking-override-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    thinkingOverride = "off"
                ).toList()
            }
            assertEquals(2, server.requestCount)
            assertEquals("覆盖降级成功", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `completeText rejects finish_reason error explicitly`() = runBlocking {
        val body = """{"choices":[{"message":{"content":""},"finish_reason":"error"}]}"""
        SseTestServer(emptyList(), "200 OK", body).use { server ->
            val error = withTimeout(5_000) {
                runCatching {
                    service().completeText(listOf(ChatApiMessage.text("user", "hello")), model(server.baseUrl))
                }.exceptionOrNull()
            }
            assertTrue(error is ModelRequestException)
            assertTrue(error?.message.orEmpty().contains("finish_reason=error"))
        }
    }

    @Test
    fun `streamChat cancels abandoned retry inactivity timer before prolonged second attempt`() = runBlocking {
        val responses = listOf(
            SseResponse("502 Bad Gateway", """{"error":{"message":"transient"}}""", isJson = true),
            SseResponse(
                status = "200 OK",
                body = "",
                isJson = false,
                chunkedPayloads = listOf(
                    220L to """{"choices":[{"delta":{"content":"第一段"},"finish_reason":null}]}""",
                    220L to """{"choices":[{"delta":{"content":"第二段"},"finish_reason":null}]}""",
                    220L to """{"choices":[{"delta":{"content":"第三段"},"finish_reason":"stop"}]}""",
                    50L to "[DONE]"
                )
            )
        )
        MultiResponseSseServer(responses).use { server ->
            val shortTimeoutService = StreamingChatService(allowCleartextHttp = { true }).apply {
                chatInactivityTimeoutMillis = 450L
            }
            val events = withTimeout(8_000) {
                shortTimeoutService.streamChat(
                    sessionId = "retry-timer-cleanup-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            assertEquals(2, server.requestCount)
            assertEquals("第一段第二段第三段", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `sse message fallback handles pure message final recap and mixed continuation without duplicating`() = runBlocking {
        // 1. Pure message-only frames
        val pureMessage = listOf(
            """{"choices":[{"delta":{},"message":{"content":"纯消息回复"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        // 2. Incremental delta followed by final-frame full message recap
        val finalRecap = listOf(
            """{"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"content":"你好"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        // 3. Incremental delta followed by cumulative message extension
        val mixedExtension = listOf(
            """{"choices":[{"delta":{"content":"你"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"content":"你好"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        for ((name, payloads, expected) in listOf(
            Triple("pure-message", pureMessage, "纯消息回复"),
            Triple("final-recap", finalRecap, "你好"),
            Triple("mixed-extension", mixedExtension, "你好")
        )) {
            SseTestServer(payloads).use { server ->
                val events = withTimeout(5_000) {
                    service().streamChat(name, listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
                }
                assertEquals(name, expected, events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
                assertEquals(name, 1, events.count { it is StreamEvent.Done })
                assertFalse(name, events.any { it is StreamEvent.Error })
            }
        }
    }

    @Test
    fun `experimental http 200 json tool reply matches sse completion evidence and multipart lengths`() = runBlocking {
        val part1 = "第一段剧情描写。"
        val part2 = "第二段对话回复。"
        val ssePayloads = listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"$part1\"}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"name":"game_content","arguments":"{\"content\":\"$part2\"}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]"
        )
        val jsonBody = """{"choices":[{"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"$part1\"}"}},{"index":1,"function":{"name":"game_content","arguments":"{\"content\":\"$part2\"}"}}]},"finish_reason":"tool_calls"}]}"""

        val expService = StreamingChatService(
            experimentalApiModeEnabled = { true },
            allowCleartextHttp = { true }
        )
        var sseCompletion: ChatReplyCompletion? = null
        val sseEvents = SseTestServer(ssePayloads).use { server ->
            withTimeout(5_000) {
                expService.streamChat(
                    sessionId = "exp-sse-multipart",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    onReplyCompletion = { sseCompletion = it }
                ).toList()
            }
        }
        var jsonCompletion: ChatReplyCompletion? = null
        val jsonEvents = SseTestServer(emptyList(), "200 OK", jsonBody).use { server ->
            withTimeout(5_000) {
                expService.streamChat(
                    sessionId = "exp-json-multipart",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    onReplyCompletion = { jsonCompletion = it }
                ).toList()
            }
        }

        val expectedText = "$part1\n$part2"
        val expectedLengths = listOf(part1.length, part2.length)
        assertEquals(expectedText, sseEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
        assertEquals(expectedText, jsonEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
        assertEquals(expectedLengths, jsonEvents.filterIsInstance<StreamEvent.Delta>().last().toolReplyPartLengths)
        assertEquals(sseCompletion, jsonCompletion)
        assertEquals(true, jsonCompletion?.toolReplyCompleted)
        assertEquals(expectedLengths, jsonCompletion?.toolReplyPartLengths)
        assertNull(AutomaticChatImagePolicy.skipReason(sseCompletion, expectedText))
        assertNull(AutomaticChatImagePolicy.skipReason(jsonCompletion, expectedText))
    }

    @Test
    fun `experimental ordinary text deduplicates final message recap and cumulative snapshots across streamChat and streamText`() = runBlocking {
        val expService = StreamingChatService(
            experimentalApiModeEnabled = { true },
            allowCleartextHttp = { true }
        )
        val finalRecap = listOf(
            """{"choices":[{"delta":{"content":"你好"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"content":"你好"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        val cumulativeExpansion = listOf(
            """{"choices":[{"delta":{},"message":{"content":"你"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"content":"你好"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        for ((name, payloads) in listOf("final-recap" to finalRecap, "cumulative-expansion" to cumulativeExpansion)) {
            SseTestServer(payloads).use { server ->
                val chatEvents = withTimeout(5_000) {
                    expService.streamChat("exp-chat-$name", listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
                }
                assertEquals("streamChat/$name", "你好", chatEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
                assertEquals("streamChat/$name", 1, chatEvents.count { it is StreamEvent.Done })
                assertFalse("streamChat/$name", chatEvents.any { it is StreamEvent.Error })
            }
            SseTestServer(payloads).use { server ->
                val textEvents = withTimeout(5_000) {
                    expService.streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
                }
                assertEquals("streamText/$name", "你好", textEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
                assertEquals("streamText/$name", 1, textEvents.count { it is StreamEvent.Done })
                assertFalse("streamText/$name", textEvents.any { it is StreamEvent.Error })
            }
        }
    }

    @Test
    fun `streamChat downgrade strips customParams thinking keys and records distinct initial vs retry debug logs`() = runBlocking {
        val sessionId = "downgrade-custom-thinking-debug-test"
        DebugLogManager.clearLogs(sessionId)
        val responses = listOf(
            SseResponse("400 Bad Request", """{"error":{"message":"Unsupported parameter: reasoning_effort"}}""", isJson = true),
            SseResponse("200 OK", """data: {"choices":[{"delta":{"content":"降级成功"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", isJson = false)
        )
        MultiResponseSseServer(responses).use { server ->
            val customThinkingModel = model(server.baseUrl).copy(
                customParams = mapOf("reasoning_effort" to ParamValue.StringValue("high"))
            )
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = sessionId,
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = customThinkingModel,
                    thinkingOverride = "on"
                ).toList()
            }
            assertEquals(2, server.requestCount)
            assertEquals(2, server.recordedBodies.size)
            val firstReq = Json.parseToJsonElement(server.recordedBodies[0]).jsonObject
            val secondReq = Json.parseToJsonElement(server.recordedBodies[1]).jsonObject
            assertEquals("high", firstReq["reasoning_effort"]?.jsonPrimitive?.content)
            assertFalse(secondReq.containsKey("reasoning_effort"))
            assertEquals("降级成功", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })

            val logs = DebugLogManager.logs.value.filter { it.sessionId == sessionId }
            assertEquals(2, logs.size)
            assertTrue(logs[0].requestBodyJson.contains("\"reasoning_effort\":\"high\""))
            assertTrue(logs[0].error != null)
            assertFalse(logs[1].requestBodyJson.contains("reasoning_effort"))
            assertNull(logs[1].error)
            assertTrue(logs[1].isCompleted)
        }
    }

    @Test
    fun `streamChat stream_options downgrade records distinct initial vs retry debug logs`() = runBlocking {
        val sessionId = "downgrade-stream-options-debug-test"
        DebugLogManager.clearLogs(sessionId)
        val responses = listOf(
            SseResponse("400 Bad Request", """{"error":{"message":"Unknown field: stream_options.include_usage"}}""", isJson = true),
            SseResponse("200 OK", """data: {"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", isJson = false)
        )
        MultiResponseSseServer(responses).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = sessionId,
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            assertEquals(2, server.recordedBodies.size)
            assertTrue(server.recordedBodies[0].contains("stream_options"))
            assertFalse(server.recordedBodies[1].contains("stream_options"))
            assertEquals("OK", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })

            val logs = DebugLogManager.logs.value.filter { it.sessionId == sessionId }
            assertEquals(2, logs.size)
            assertTrue(logs[0].requestBodyJson.contains("stream_options"))
            assertTrue(logs[0].error != null)
            assertFalse(logs[1].requestBodyJson.contains("stream_options"))
            assertNull(logs[1].error)
            assertTrue(logs[1].isCompleted)
        }
    }

    @Test
    fun `experimental streamText reports finish_reason error as ModelRequestException instead of FORMAT`() = runBlocking {
        val expService = StreamingChatService(
            experimentalApiModeEnabled = { true },
            allowCleartextHttp = { true }
        )
        val payloads = listOf(
            """{"choices":[{"delta":{},"finish_reason":"error"}]}""",
            "[DONE]"
        )
        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                expService.streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            val error = events.filterIsInstance<StreamEvent.Error>().single()
            assertTrue(error.cause is ModelRequestException)
            assertEquals(com.example.chatbar.domain.prompt.AiTaskFailureKind.NETWORK, error.failureKind)
            assertTrue(error.message.contains("finish_reason=error"))
        }
    }

    @Test
    fun `experimental streams reconcile duplicate expanded and mismatched message tool_calls snapshots`() = runBlocking {
        val expService = StreamingChatService(
            experimentalApiModeEnabled = { true },
            allowCleartextHttp = { true }
        )
        // 1. Exact duplicate recap after delta tool_calls
        val duplicateRecap = listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"你好\"}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"你好\"}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]"
        )
        // 2. Progressive message snapshot adding a new part (index 1) in final frame
        val expandedSnapshot = listOf(
            """{"choices":[{"delta":{},"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"第一段\"}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"第一段\"}"}},{"index":1,"function":{"name":"game_content","arguments":"{\"content\":\"第二段\"}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]"
        )
        // 3. Mismatched snapshot must fail instead of silently marking partial reply complete
        val mismatchedSnapshot = listOf(
            """{"choices":[{"delta":{},"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"第一段\"}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"delta":{},"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"篡改段\"}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]"
        )

        SseTestServer(duplicateRecap).use { server ->
            val chatEvents = withTimeout(5_000) {
                expService.streamChat("exp-tool-recap", listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            assertEquals("你好", chatEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, chatEvents.count { it is StreamEvent.Done })
            assertFalse(chatEvents.any { it is StreamEvent.Error })
        }
        SseTestServer(duplicateRecap).use { server ->
            val textEvents = withTimeout(5_000) {
                expService.streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            assertEquals("你好", textEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, textEvents.count { it is StreamEvent.Done })
            assertFalse(textEvents.any { it is StreamEvent.Error })
        }

        // Expanded snapshot adding index 1 must emit both segments and report complete multipart lengths.
        var expandedCompletion: ChatReplyCompletion? = null
        SseTestServer(expandedSnapshot).use { server ->
            val chatEvents = withTimeout(5_000) {
                expService.streamChat(
                    "exp-tool-expanded",
                    listOf(ChatApiMessage.text("user", "hi")),
                    model(server.baseUrl),
                    onReplyCompletion = { expandedCompletion = it }
                ).toList()
            }
            assertEquals("第一段\n第二段", chatEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(listOf(3, 3), expandedCompletion?.toolReplyPartLengths)
            assertEquals(true, expandedCompletion?.toolReplyCompleted)
            assertEquals(1, chatEvents.count { it is StreamEvent.Done })
            assertFalse(chatEvents.any { it is StreamEvent.Error })
        }
        SseTestServer(expandedSnapshot).use { server ->
            val textEvents = withTimeout(5_000) {
                expService.streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            assertEquals("第一段\n第二段", textEvents.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(listOf(3, 3), textEvents.filterIsInstance<StreamEvent.Delta>().last().toolReplyPartLengths)
            assertEquals(1, textEvents.count { it is StreamEvent.Done })
            assertFalse(textEvents.any { it is StreamEvent.Error })
        }

        // Mismatched snapshot must report error and never mark complete.
        var mismatchedCompletion: ChatReplyCompletion? = null
        SseTestServer(mismatchedSnapshot).use { server ->
            val chatEvents = withTimeout(5_000) {
                expService.streamChat(
                    "exp-tool-mismatch",
                    listOf(ChatApiMessage.text("user", "hi")),
                    model(server.baseUrl),
                    onReplyCompletion = { mismatchedCompletion = it }
                ).toList()
            }
            assertFalse(chatEvents.any { it is StreamEvent.Done })
            assertTrue(chatEvents.any { it is StreamEvent.Error })
            assertFalse(mismatchedCompletion?.toolReplyCompleted == true)
        }
        SseTestServer(mismatchedSnapshot).use { server ->
            val textEvents = withTimeout(5_000) {
                expService.streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            assertFalse(textEvents.any { it is StreamEvent.Done })
            assertTrue(textEvents.any { it is StreamEvent.Error })
        }
    }

    @Test
    fun `array refusal field with partial content is detected on both SSE and HTTP 200 non-stream fallback`() = runBlocking {
        val ssePayloads = listOf(
            """{"choices":[{"delta":{"content":"部分正文","refusal":[{"type":"refusal","text":"拒绝执行"}]},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        val nonStreamJson = """{"choices":[{"message":{"content":"部分正文","refusal":[{"type":"refusal","text":"拒绝执行"}]},"finish_reason":"stop"}]}"""

        SseTestServer(ssePayloads).use { server ->
            val textEvents = withTimeout(5_000) {
                service().streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            assertFalse(textEvents.any { it is StreamEvent.Done })
            val err = textEvents.filterIsInstance<StreamEvent.Error>().single()
            assertEquals(com.example.chatbar.domain.prompt.AiTaskFailureKind.REFUSAL, err.failureKind)
        }
        SseTestServer(emptyList(), "200 OK", nonStreamJson).use { server ->
            val textEvents = withTimeout(5_000) {
                service().streamText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl)).toList()
            }
            assertFalse(textEvents.any { it is StreamEvent.Done })
            val err = textEvents.filterIsInstance<StreamEvent.Error>().single()
            assertEquals(com.example.chatbar.domain.prompt.AiTaskFailureKind.REFUSAL, err.failureKind)
        }
        var chatCompletion: ChatReplyCompletion? = null
        SseTestServer(emptyList(), "200 OK", nonStreamJson).use { server ->
            withTimeout(5_000) {
                service().streamChat(
                    "array-refusal-chat",
                    listOf(ChatApiMessage.text("user", "hi")),
                    model(server.baseUrl),
                    onReplyCompletion = { chatCompletion = it }
                ).toList()
            }
            assertEquals(true, chatCompletion?.refused)
        }
        SseTestServer(emptyList(), "200 OK", nonStreamJson).use { server ->
            val err = withTimeout(5_000) {
                runCatching {
                    service().completeText(listOf(ChatApiMessage.text("user", "hi")), model(server.baseUrl))
                }.exceptionOrNull()
            }
            assertTrue(err is com.example.chatbar.domain.prompt.AiTaskRefusalException)
        }
    }

    @Test
    fun `streamChat does not prematurely retry when 429 Retry-After exceeds local limit and retries when within limit`() = runBlocking {
        // Retry-After: 60 exceeds local 10s cap -> fail immediately after 1 request with retryAfterMillis=60_000.
        val longLimitResponses = listOf(
            SseResponse(
                status = "429 Too Many Requests",
                body = """{"error":{"message":"rate limited"}}""",
                isJson = true,
                headers = mapOf("Retry-After" to "60")
            ),
            SseResponse(
                status = "200 OK",
                body = """data: {"choices":[{"delta":{"content":"不应触达"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n",
                isJson = false
            )
        )
        MultiResponseSseServer(longLimitResponses).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "retry-after-60-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            assertEquals(1, server.requestCount)
            val err = events.filterIsInstance<StreamEvent.Error>().single()
            val cause = err.cause as? ModelRequestException
            assertEquals(60_000L, cause?.retryAfterMillis)
            assertTrue(err.message.contains("60"))
        }

        // Retry-After: 1 is within local cap -> waits and retries cleanly.
        val shortLimitResponses = listOf(
            SseResponse(
                status = "429 Too Many Requests",
                body = """{"error":{"message":"short rate limit"}}""",
                isJson = true,
                headers = mapOf("Retry-After" to "1")
            ),
            SseResponse(
                status = "200 OK",
                body = """data: {"choices":[{"delta":{"content":"限流后成功"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n",
                isJson = false
            )
        )
        MultiResponseSseServer(shortLimitResponses).use { server ->
            val start = System.currentTimeMillis()
            val events = withTimeout(6_000) {
                service().streamChat(
                    sessionId = "retry-after-1-test",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            val elapsed = System.currentTimeMillis() - start
            assertEquals(2, server.requestCount)
            assertTrue("Should respect Retry-After >= 900ms, elapsed=$elapsed", elapsed >= 900L)
            assertEquals("限流后成功", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
        }
    }

    @Test
    fun `experimental final snapshot with null or role placeholder delta merges later tool parts in both streams`() = runBlocking {
        val part0 = "第一段场景描写。"
        val part1 = "第二段角色对白。"
        val expectedText = "$part0\n$part1"
        val expectedLengths = listOf(part0.length, part1.length)
        val expService = StreamingChatService(
            experimentalApiModeEnabled = { true },
            allowCleartextHttp = { true }
        )

        for (placeholderDelta in listOf(
            """{"content":null}""",
            """{"role":"assistant"}""",
            """{"role":"assistant","content":null,"tool_calls":[]}""",
            """{"tool_calls":[{"index":0,"function":{"arguments":""}}]}"""
        )) {
            val payloads = listOf(
                """{"choices":[{"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"$part0\"}"}}]},"finish_reason":null}]}""",
                """{"choices":[{"delta":$placeholderDelta,"message":{"role":"assistant","tool_calls":[{"index":0,"function":{"name":"game_content","arguments":"{\"content\":\"$part0\"}"}},{"index":1,"function":{"name":"game_content","arguments":"{\"content\":\"$part1\"}"}}]},"finish_reason":"tool_calls"}]}""",
                "[DONE]"
            )

            // streamChat path
            var chatCompletion: ChatReplyCompletion? = null
            SseTestServer(payloads).use { server ->
                val events = withTimeout(5_000) {
                    expService.streamChat(
                        sessionId = "exp-placeholder-chat",
                        messages = listOf(ChatApiMessage.text("user", "hi")),
                        modelConfig = model(server.baseUrl),
                        onReplyCompletion = { chatCompletion = it }
                    ).toList()
                }
                val deltas = events.filterIsInstance<StreamEvent.Delta>()
                assertEquals("streamChat delta text for $placeholderDelta", expectedText, deltas.joinToString("") { it.text })
                assertEquals("streamChat partLengths for $placeholderDelta", expectedLengths, deltas.last().toolReplyPartLengths)
                assertEquals("streamChat completion lengths for $placeholderDelta", expectedLengths, chatCompletion?.toolReplyPartLengths)
                assertEquals("streamChat toolReplyCompleted for $placeholderDelta", true, chatCompletion?.toolReplyCompleted)
                assertEquals(1, events.count { it is StreamEvent.Done })
                assertFalse(events.any { it is StreamEvent.Error })
            }

            // streamText path
            SseTestServer(payloads).use { server ->
                val events = withTimeout(5_000) {
                    expService.streamText(
                        messages = listOf(ChatApiMessage.text("user", "hi")),
                        modelConfig = model(server.baseUrl)
                    ).toList()
                }
                val deltas = events.filterIsInstance<StreamEvent.Delta>()
                assertEquals("streamText delta text for $placeholderDelta", expectedText, deltas.joinToString("") { it.text })
                assertEquals("streamText partLengths for $placeholderDelta", expectedLengths, deltas.last().toolReplyPartLengths)
                assertEquals(1, events.count { it is StreamEvent.Done })
                assertFalse(events.any { it is StreamEvent.Error })
            }
        }
    }

    @Test
    fun `streamChat does not retry unrelated HTTP 400 under thinkingOverride and keeps original error`() = runBlocking {
        val responses = listOf(
            SseResponse("400 Bad Request", """{"error":{"message":"Unsupported parameter: temperature"}}""", isJson = true),
            SseResponse("200 OK", """data: {"choices":[{"delta":{"content":"不应触达"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", isJson = false)
        )
        MultiResponseSseServer(responses).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "unrelated-400-no-retry",
                    messages = listOf(ChatApiMessage.text("user", "hello")),
                    modelConfig = model(server.baseUrl),
                    thinkingOverride = "off"
                ).toList()
            }
            assertEquals(1, server.requestCount)
            val err = events.filterIsInstance<StreamEvent.Error>().single()
            assertTrue("Original 400 message should be preserved, got: ${err.message}", err.message.contains("Unsupported parameter: temperature"))
            assertFalse(events.any { it is StreamEvent.Done })
        }

        // Unit check: only errors explicitly referencing a sent thinking key qualify.
        assertFalse(isThinkingParameterUnsupportedError("""{"error":"Unsupported parameter: temperature"}""", setOf("reasoning_effort")))
        assertFalse(isThinkingParameterUnsupportedError("""{"error":"Unknown parameter: enable_thinking"}""", setOf("reasoning_effort")))
        assertTrue(isThinkingParameterUnsupportedError("""{"error":"Unsupported parameter: reasoning_effort"}""", setOf("reasoning_effort")))
        assertTrue(isThinkingParameterUnsupportedError("""{"error":"enable_thinking is not supported"}""", setOf("enable_thinking")))
        assertFalse(isThinkingParameterUnsupportedError("""{"error":"Unsupported parameter: reasoning_effort"}""", emptySet()))
    }

    @Test
    fun `final frame with delta reasoning and full message content merges snapshot cleanly in both streams`() = runBlocking {
        val payloads = listOf(
            """{"choices":[{"message":{"role":"assistant","content":"第一段"},"finish_reason":null}]}""",
            """{"choices":[{"delta":{"reasoning_content":"检查完毕"},"message":{"role":"assistant","content":"第一段第二段"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )

        // streamChat path
        var chatCompletion: ChatReplyCompletion? = null
        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamChat(
                    sessionId = "mixed-delta-reasoning-message-content-chat",
                    messages = listOf(ChatApiMessage.text("user", "hi")),
                    modelConfig = model(server.baseUrl),
                    onReplyCompletion = { chatCompletion = it }
                ).toList()
            }
            assertEquals("第一段第二段", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals("检查完毕", events.filterIsInstance<StreamEvent.ReasoningDelta>().joinToString("") { it.text })
            assertEquals("stop", chatCompletion?.finishReason)
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }

        // streamText path
        SseTestServer(payloads).use { server ->
            val events = withTimeout(5_000) {
                service().streamText(
                    messages = listOf(ChatApiMessage.text("user", "hi")),
                    modelConfig = model(server.baseUrl)
                ).toList()
            }
            assertEquals("第一段第二段", events.filterIsInstance<StreamEvent.Delta>().joinToString("") { it.text })
            assertEquals("检查完毕", events.filterIsInstance<StreamEvent.ReasoningDelta>().joinToString("") { it.text })
            assertEquals(1, events.count { it is StreamEvent.Done })
            assertFalse(events.any { it is StreamEvent.Error })
        }
    }

    private fun service() = StreamingChatService(allowCleartextHttp = { true })

    private fun model(baseUrl: String) = ModelConfig(
        id = "test-model",
        displayName = "Test Model",
        baseUrl = baseUrl,
        apiKey = "",
        modelName = "test-model",
        createdAt = 0L
    )
}

private class SseTestServer(
    payloads: List<String>,
    private val status: String = "200 OK",
    errorBody: String? = null,
    location: String? = null
) : AutoCloseable {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val baseUrl: String = "http://127.0.0.1:${server.localPort}/v1"
    @Volatile var authorization: String? = null
        private set
    private val worker = thread(name = "sse-test-server", isDaemon = true) {
        server.accept().use { socket ->
            val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            while (true) {
                val line = reader.readLine()?.takeIf { it.isNotEmpty() } ?: break
                if (line.startsWith("Authorization:", ignoreCase = true)) authorization = line.substringAfter(':').trim()
            }

            val body = (errorBody ?: payloads.joinToString(separator = "") { "data: $it\n\n" })
                .toByteArray(Charsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: ${if (errorBody == null) "text/event-stream" else "application/json"}\r\n")
                if (location != null) append("Location: $location\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII)

            socket.getOutputStream().apply {
                write(headers)
                write(body)
                flush()
            }
        }
    }

    override fun close() {
        server.close()
        worker.join(1_000)
    }
}

private data class SseResponse(
    val status: String,
    val body: String,
    val isJson: Boolean,
    val chunkedPayloads: List<Pair<Long, String>> = emptyList(),
    val headers: Map<String, String> = emptyMap()
)

private class MultiResponseSseServer(private val responses: List<SseResponse>) : AutoCloseable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val baseUrl: String = "http://127.0.0.1:${server.localPort}/v1"
    val recordedBodies = CopyOnWriteArrayList<String>()
    @Volatile var requestCount: Int = 0
        private set
    private val worker = thread(name = "multi-sse-test-server", isDaemon = true) {
        for (item in responses) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            socket.use { s ->
                requestCount++
                val input = BufferedInputStream(s.getInputStream())
                var contentLength = 0
                while (true) {
                    val line = readHttpHeaderLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = input.read(buf, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                    recordedBodies += String(buf, 0, read, Charsets.UTF_8)
                } else {
                    recordedBodies += ""
                }
                if (item.chunkedPayloads.isNotEmpty()) {
                    val headers = buildString {
                        append("HTTP/1.1 ${item.status}\r\n")
                        append("Content-Type: text/event-stream\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(Charsets.US_ASCII)
                    val out = s.getOutputStream()
                    out.write(headers)
                    out.flush()
                    for ((waitMs, payload) in item.chunkedPayloads) {
                        if (waitMs > 0L) Thread.sleep(waitMs)
                        out.write("data: $payload\n\n".toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                } else {
                    val bytes = item.body.toByteArray(Charsets.UTF_8)
                    val headers = buildString {
                        append("HTTP/1.1 ${item.status}\r\n")
                        append("Content-Type: ${if (item.isJson) "application/json" else "text/event-stream"}\r\n")
                        for ((k, v) in item.headers) append("$k: $v\r\n")
                        append("Content-Length: ${bytes.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(Charsets.US_ASCII)
                    s.getOutputStream().apply {
                        write(headers)
                        write(bytes)
                        flush()
                    }
                }
            }
        }
    }

    override fun close() {
        server.close()
        worker.join(1_000)
    }

    private fun readHttpHeaderLine(input: BufferedInputStream): String? {
        val bytes = ByteArrayOutputStream()
        var b = input.read()
        if (b < 0) return null
        while (b >= 0 && b != '\n'.code) {
            if (b != '\r'.code) bytes.write(b)
            b = input.read()
        }
        return bytes.toString(Charsets.UTF_8.name())
    }
}
