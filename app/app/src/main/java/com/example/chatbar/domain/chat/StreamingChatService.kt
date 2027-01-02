package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.ParamValue
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.prompt.AiTaskContext
import com.example.chatbar.domain.prompt.AiTaskKind
import com.example.chatbar.domain.prompt.AiTaskStage
import com.example.chatbar.domain.prompt.AiTaskFailureKind
import com.example.chatbar.domain.prompt.AiTaskMessageAssembler
import com.example.chatbar.domain.prompt.AiTaskRefusalPolicy
import com.example.chatbar.domain.prompt.AiTaskEmptyResponseException
import com.example.chatbar.domain.prompt.AiTaskRefusalException
import com.example.chatbar.domain.prompt.aiTaskFailureKind
import com.example.chatbar.utils.DebugLogManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import com.example.chatbar.domain.ProxyAwareClient
import com.example.chatbar.domain.addModelApiAuthorization
import com.example.chatbar.domain.model.GeminiOpenAiEndpoint
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val PARAM_ENABLE_THINKING = "enable_thinking"
private const val PARAM_THINKING_BUDGET = "thinking_budget"
private const val PARAM_MAX_THINKING_TOKENS = "max_thinking_tokens"
private const val PARAM_REASONING_EFFORT = "reasoning_effort"
private const val PARAM_THINKING_LEVEL = "thinking_level"
private const val MAX_RETRY_AFTER_MILLIS = 10_000L
private const val COMMAND_CODE_SESSION_HEADER = "CommandCode-Session-Id"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

// ========================= 数据模型 =========================

/**
 * SSE 流事件
 */
sealed class StreamEvent {
    /** Validated tool-part lengths accompany the delta that completes the joined body. */
    data class Delta(val text: String, val toolReplyPartLengths: List<Int> = emptyList()) : StreamEvent()

    /** Main-chat preview snapshot; canonical Delta output may replace it after tool selection. */
    data class ContentPreview(val text: String) : StreamEvent()

    /** 增量思维链片段 */
    data class ReasoningDelta(val text: String) : StreamEvent()

    /** 供应商在流结束前返回的真实输入与提示词缓存计量。 */
    data class Usage(val usage: PromptCacheUsage) : StreamEvent()

    /** 错误 */
    data class Error(
        val message: String,
        val failureKind: AiTaskFailureKind? = null,
        val cause: Throwable? = null
    ) : StreamEvent() {
        fun asException(): Throwable = cause ?: IllegalStateException(message)
    }

    /** 流结束 */
    data object Done : StreamEvent()
}

data class PromptCacheUsage(
    val promptTokens: Int? = null,
    val cachedTokens: Int? = null,
    val cacheWriteTokens: Int? = null,
    val cacheMissTokens: Int? = null,
    val completionTokens: Int? = null
)

/**
 * 发送给 API 的消息格式
 *
 * [content] 为 JsonElement 类型以支持多模态：
 * - 纯文本: JsonPrimitive("text")
 * - 多模态: JsonArray of content parts
 */
@Serializable
data class ChatApiMessage(
    val role: String,
    val content: JsonElement
) {
    companion object {
        /** 创建纯文本消息 */
        fun text(role: String, content: String) = ChatApiMessage(
            role = role,
            content = JsonPrimitive(content)
        )

        /** 创建带图片的多模态消息 */
        fun withImage(role: String, text: String, imageBase64: String) = ChatApiMessage(
            role = role,
            content = multimodalContent(text, listOf(imageBase64))
        )

        fun withImages(role: String, text: String, imageBase64s: List<String>) = ChatApiMessage(
            role = role,
            content = multimodalContent(text, imageBase64s)
        )

        private fun multimodalContent(text: String, imageBase64s: List<String>) =
            buildJsonArray {
                text.takeIf(String::isNotBlank)?.let { nonBlankText ->
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", nonBlankText)
                    })
                }
                imageBase64s.forEach { imageBase64 ->
                    if (imageBase64.isNotBlank()) {
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject {
                                put("url", "data:image/jpeg;base64,$imageBase64")
                            })
                        })
                    }
                }
            }
    }
}

// ========================= 服务 =========================

/**
 * 流式聊天服务 — 通过 OkHttp SSE 与 OpenAI 兼容 API 通信
 *
 * 请求格式:
 * POST {baseUrl}/chat/completions
 * {"model": "...", "messages": [...], "stream": true, ...customParams}
 *
 * SSE 响应:
 * data: {"choices": [{"delta": {"content": "..."}}]}
 * data: [DONE]
 */
class StreamingChatService(
    private val experimentalApiModeEnabled: () -> Boolean = { false },
    private val allowCleartextHttp: () -> Boolean = { false }
) {
    internal var chatInactivityTimeoutMillis: Long = TimeUnit.SECONDS.toMillis(READ_TIMEOUT)

    companion object {
        private const val CONNECT_TIMEOUT = 30L
        private const val READ_TIMEOUT = 120L // SSE 需要较长读取超时
        private const val FINISH_REASON_GRACE_MILLIS = 250L
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val client = ProxyAwareClient.modelApiBuilder(allowCleartextHttp)
        .connectTimeout(CONNECT_TIMEOUT, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT, TimeUnit.SECONDS)
        .writeTimeout(CONNECT_TIMEOUT, TimeUnit.SECONDS)
        .build()
    private val scopedEndpointClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private fun requestClient(model: ModelConfig, request: Request, readTimeoutSeconds: Long? = null): OkHttpClient {
        // OkHttp would otherwise forward custom session headers on cross-host redirects.
        val scoped = model.llmAccountId != null || model.requiresExplicitApiKey ||
            request.header(COMMAND_CODE_SESSION_HEADER) != null
        val selected = if (scoped) scopedEndpointClient else client
        return readTimeoutSeconds?.let { selected.newBuilder().readTimeout(it, TimeUnit.SECONDS).build() } ?: selected
    }

    /**
     * 流式聊天补全
     *
     * @param sessionId    会话 ID
     * @param messages    消息列表
     * @param modelConfig 模型配置
     * @param systemPrompt 组装后的 System Prompt
     * @param ragChunks    RAG 召回的知识块列表
     * @return 包含 [StreamEvent] 的 Flow
     */
    fun streamChat(
        sessionId: String,
        messages: List<ChatApiMessage>,
        modelConfig: ModelConfig,
        systemPrompt: String = "",
        ragChunks: List<String> = emptyList(),
        promptCacheKey: String? = null,
        maxTokens: Int? = null,
        onToolReplyPrefixReader: ((() -> List<String>) -> Unit)? = null,
        onReplyCompletion: (ChatReplyCompletion) -> Unit = {},
        storyOutlineRequest: Boolean = false,
        thinkingOverride: String? = null
    ): Flow<StreamEvent> = callbackFlow {
        val maxRetries = 2
        val captureProviderText = modelConfig.apiKey.isBlank()
        var retryCount = 0
        var shouldStop = false

        val url = modelConfig.chatCompletionsUrl()
        val supportsOpenAiCacheInstrumentation = modelConfig.supportsOpenAiPromptCacheInstrumentation()
        val experimentalApiMode = experimentalApiModeEnabled()
        var currentIncludeStreamUsage = true
        var omitThinkingOverride = false
        val sessionThinking = resolveSessionThinkingOverride(modelConfig, thinkingOverride)

        fun buildCurrentBody(): String = buildRequestBody(
            messages = messages,
            modelConfig = modelConfig,
            stream = true,
            maxTokens = maxTokens,
            enableThinkingOverride = sessionThinking.enableThinkingOverride,
            reasoningEffortOverride = sessionThinking.reasoningEffortOverride,
            disableThinking = sessionThinking.disableThinking,
            omitThinkingOverride = omitThinkingOverride,
            promptCacheKey = promptCacheKey.takeIf { supportsOpenAiCacheInstrumentation },
            includeStreamUsage = currentIncludeStreamUsage,
            experimentalApiMode = experimentalApiMode,
            storyOutlineRequest = storyOutlineRequest
        )
        var requestBody = buildCurrentBody()

        suspend fun startStreamDebugLog(bodyJson: String): String =
            com.example.chatbar.utils.DebugLogManager.startRequest(
                sessionId = sessionId,
                modelName = modelConfig.displayName,
                apiUrl = url,
                requestBodyJson = bodyJson,
                systemPrompt = systemPrompt,
                ragChunks = ragChunks,
                taskContext = if (storyOutlineRequest) AiTaskContext(AiTaskKind.STORY_OUTLINE).forRequest() else null,
                secrets = listOf(modelConfig.apiKey),
                streamingResponse = true
            )

        // 写入 Debug 日志开始记录（参数降级改写请求体时再另起一条，便于对比首次与重试请求体）
        var mainLogId = startStreamDebugLog(requestBody)
        var needsFreshDebugLog = false

        while (!shouldStop && retryCount <= maxRetries) {
            if (needsFreshDebugLog) {
                mainLogId = startStreamDebugLog(requestBody)
                needsFreshDebugLog = false
            }
            var retrying = false
            var retryDelayMillis = 0L
            val request = buildChatRequest(url, modelConfig.apiKey, sessionId, requestBody, stream = true)

            suspendCancellableCoroutine { continuation ->
                val resumed = AtomicBoolean(false)
                val terminalDelivered = AtomicBoolean(false)
                val finishReasonObserved = AtomicBoolean(false)
                val receivedAnyOutput = AtomicBoolean(false)
                val nonStreamFallbackApplied = AtomicBoolean(false)
                val replyCompletion = AtomicReference(ChatReplyCompletion())
                val toolDecoder = if (experimentalApiMode && !storyOutlineRequest) ExperimentalToolReplyDecoder() else null
                if (toolDecoder != null && onToolReplyPrefixReader != null) {
                    onToolReplyPrefixReader {
                        if (replyCompletion.get().refused) emptyList() else toolDecoder.interruptedMultipartPrefix()
                    }
                }
                var previewedOrdinaryText = false
                var finishReasonCompletionJob: Job? = null
                var inactivityJob: Job? = null
                val lastMeaningfulEvent = AtomicLong(System.nanoTime())
                val receivedRawContent = StringBuilder()
                val receivedRawReasoning = StringBuilder()

                fun resumeAttempt() {
                    if (resumed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(Unit)
                    }
                }

                fun abandonAttemptForRetry(eventSource: EventSource, prepareRetry: () -> Unit) {
                    if (!terminalDelivered.compareAndSet(false, true)) return
                    inactivityJob?.cancel()
                    finishReasonCompletionJob?.cancel()
                    prepareRetry()
                    eventSource.cancel()
                    resumeAttempt()
                }

                fun deliverTerminal(
                    eventSource: EventSource,
                    event: StreamEvent,
                    completed: Boolean
                ) {
                    if (!terminalDelivered.compareAndSet(false, true)) return
                    inactivityJob?.cancel()
                    finishReasonCompletionJob?.cancel()
                    var finalEvent = event
                    var finalCompleted = completed
                    if (toolDecoder != null && !nonStreamFallbackApplied.get()) {
                        try {
                            val evidence = replyCompletion.get()
                            val decoded = toolDecoder.finish(
                                validate = completed && !evidence.refused && evidence.finishReason != "length",
                                retainCompletePrefix = completed && !evidence.refused && evidence.finishReason == "length",
                            )
                            if (decoded.remainingText.isNotEmpty()) {
                                DebugLogManager.appendResponseChunk(mainLogId, "", decoded.remainingText)
                                trySend(StreamEvent.Delta(decoded.remainingText, decoded.partLengths))
                            }
                            if (decoded.toolReplyCompleted || decoded.partLengths.isNotEmpty()) {
                                replyCompletion.updateAndGet {
                                    it.copy(
                                        toolReplyCompleted = decoded.toolReplyCompleted,
                                        toolReplyPartLengths = decoded.partLengths,
                                    )
                                }
                            } else if (completed && !toolDecoder.hasToolCalls) {
                                DebugLogManager.appendResponseChunk(mainLogId, "[实验模式] 模型返回普通文本，未调用 game_content")
                            }
                        } catch (error: Exception) {
                            finalEvent = if (captureProviderText) {
                                StreamEvent.Error(error.message ?: "实验模式工具回复解析失败", cause = error)
                            } else {
                                StreamEvent.Error("实验模式工具回复解析失败", AiTaskFailureKind.FORMAT)
                            }
                            finalCompleted = false
                            replyCompletion.updateAndGet { it.copy(transportFailed = true) }
                        }
                    }
                    shouldStop = true
                    onReplyCompletion(replyCompletion.get())
                    DebugLogManager.recordCompletion(
                        mainLogId, replyCompletion.get().finishReason.forModelLog(captureProviderText), replyCompletion.get().refused
                    )
                    if (finalCompleted) {
                        com.example.chatbar.utils.DebugLogManager.completeRequest(mainLogId)
                    } else if (finalEvent is StreamEvent.Error) {
                        DebugLogManager.logError(mainLogId, finalEvent.message, finalEvent.failureKind)
                    }
                    trySend(finalEvent)
                    resumeAttempt()
                    eventSource.cancel()
                }

                val listener = object : EventSourceListener() {
                    override fun onEvent(
                        eventSource: EventSource,
                        id: String?,
                        type: String?,
                        data: String
                    ) {
                        if (terminalDelivered.get()) return
                        if (data.isBlank()) return
                        if (data.trim() == "[DONE]") {
                            finishReasonCompletionJob?.cancel()
                            DebugLogManager.appendResponseChunk(mainLogId, data)
                            deliverTerminal(eventSource, StreamEvent.Done, completed = true)
                            return
                        }

                        try {
                            val parsedDelta = parseDelta(data)
                            val effectiveRawContent = resolveStreamSnapshotIncrement(
                                emittedSoFar = receivedRawContent.toString(),
                                incoming = parsedDelta.content,
                                isFullMessageSnapshot = parsedDelta.isContentSnapshot
                            )
                            val effectiveReasoning = resolveStreamSnapshotIncrement(
                                emittedSoFar = receivedRawReasoning.toString(),
                                incoming = parsedDelta.reasoningContent,
                                isFullMessageSnapshot = parsedDelta.isReasoningSnapshot
                            )
                            if (!effectiveRawContent.isNullOrEmpty()) receivedRawContent.append(effectiveRawContent)
                            if (!effectiveReasoning.isNullOrEmpty()) receivedRawReasoning.append(effectiveReasoning)
                            val rawDelta = parsedDelta.copy(
                                content = effectiveRawContent,
                                reasoningContent = effectiveReasoning
                            )
                            if (!rawDelta.content.isNullOrEmpty() || !rawDelta.reasoningContent.isNullOrEmpty() ||
                                !rawDelta.toolCalls.isNullOrEmpty() || rawDelta.finishReason != null
                            ) {
                                receivedAnyOutput.set(true)
                            }
                            if (!rawDelta.content.isNullOrBlank() || !rawDelta.reasoningContent.isNullOrBlank() ||
                                !rawDelta.toolCalls.isNullOrEmpty() || rawDelta.finishReason != null
                            ) {
                                lastMeaningfulEvent.set(System.nanoTime())
                            }
                            val delta = if (toolDecoder == null) rawDelta else rawDelta.copy(
                                content = toolDecoder.append(
                                    rawDelta.content,
                                    rawDelta.toolCalls,
                                    isFullSnapshot = parsedDelta.isToolCallsSnapshot
                                )
                            )
                            if (toolDecoder != null) {
                                if (!toolDecoder.hasToolCalls && !rawDelta.content.isNullOrEmpty()) {
                                    previewedOrdinaryText = true
                                    trySend(StreamEvent.ContentPreview(toolDecoder.ordinaryContent))
                                } else if (toolDecoder.hasToolCalls && previewedOrdinaryText) {
                                    previewedOrdinaryText = false
                                    trySend(StreamEvent.ContentPreview(""))
                                }
                            }
                            replyCompletion.updateAndGet { previous ->
                                previous.copy(
                                    finishReason = delta.finishReason ?: previous.finishReason,
                                    refused = previous.refused || delta.refused
                                )
                            }
                            DebugLogManager.appendResponseChunk(
                                sessionId = mainLogId,
                                chunkData = data,
                                deltaText = delta.content,
                                reasoningText = delta.reasoningContent
                            )

                            if (delta.reasoningContent != null) {
                                trySend(StreamEvent.ReasoningDelta(delta.reasoningContent))
                            }
                            if (delta.content != null) {
                                trySend(StreamEvent.Delta(delta.content))
                            }
                            parsePromptCacheUsage(data)?.let { usage ->
                                com.example.chatbar.utils.DebugLogManager.recordPromptCacheUsage(mainLogId, usage)
                                trySend(StreamEvent.Usage(usage))
                            }
                            if (delta.finishReason == "error") {
                                deliverTerminal(
                                    eventSource,
                                    StreamEvent.Error(
                                        "模型服务返回异常结束 (finish_reason=error)，请重试或检查模型服务状态",
                                        AiTaskFailureKind.REQUEST
                                    ),
                                    completed = false
                                )
                                return
                            }
                            if (
                                delta.finishReason != null &&
                                finishReasonObserved.compareAndSet(false, true)
                            ) {
                                finishReasonCompletionJob = launch {
                                    delay(FINISH_REASON_GRACE_MILLIS)
                                    deliverTerminal(eventSource, StreamEvent.Done, completed = true)
                                }
                            }
                        } catch (e: Exception) {
                            if (captureProviderText) DebugLogManager.appendResponseChunk(mainLogId, data)
                            deliverTerminal(
                                eventSource,
                                StreamEvent.Error(
                                    if (captureProviderText) "解析 SSE 数据失败: ${e.message}" else "模型返回的流式数据格式不兼容",
                                    AiTaskFailureKind.FORMAT
                                ),
                                completed = false
                            )
                        }
                    }

                    override fun onFailure(
                        eventSource: EventSource,
                        t: Throwable?,
                        response: Response?
                    ) {
                        if (terminalDelivered.get()) {
                            resumeAttempt()
                            return
                        }
                        if (finishReasonObserved.get()) {
                            finishReasonCompletionJob?.cancel()
                            replyCompletion.updateAndGet { it.copy(transportFailed = true) }
                            deliverTerminal(eventSource, StreamEvent.Done, completed = true)
                            return
                        }
                        val body = if (
                            captureProviderText ||
                            response?.code == 400 ||
                            (response?.isSuccessful == true && !response.isEventStream())
                        ) {
                            runCatching { response?.body?.string() }.getOrNull()
                        } else null

                        // 兼容部分中转站忽略 stream=true 直接返回 HTTP 200 非流式 JSON 补全
                        if (response?.isSuccessful == true && !response.isEventStream() && body != null) {
                            val fallback = try {
                                tryParseNonStreamFallback(body, experimentalApiMode && !storyOutlineRequest)
                            } catch (error: Exception) {
                                nonStreamFallbackApplied.set(true)
                                replyCompletion.updateAndGet { it.copy(transportFailed = true) }
                                deliverTerminal(
                                    eventSource,
                                    if (captureProviderText) {
                                        StreamEvent.Error(error.message ?: "实验模式工具回复解析失败", cause = error)
                                    } else {
                                        StreamEvent.Error("实验模式工具回复解析失败", AiTaskFailureKind.FORMAT)
                                    },
                                    completed = false
                                )
                                return
                            }
                            if (fallback != null) {
                                nonStreamFallbackApplied.set(true)
                                receivedAnyOutput.set(true)
                                replyCompletion.updateAndGet { previous ->
                                    previous.copy(
                                        finishReason = fallback.finishReason ?: previous.finishReason,
                                        refused = previous.refused || fallback.refused,
                                        toolReplyCompleted = previous.toolReplyCompleted || fallback.toolReplyCompleted,
                                        toolReplyPartLengths = fallback.toolReplyPartLengths.ifEmpty { previous.toolReplyPartLengths }
                                    )
                                }
                                DebugLogManager.appendResponseChunk(
                                    sessionId = mainLogId,
                                    chunkData = body,
                                    deltaText = fallback.content,
                                    reasoningText = fallback.reasoningContent
                                )
                                if (experimentalApiMode && !storyOutlineRequest && !fallback.hasToolCalls && fallback.finishReason != "error") {
                                    DebugLogManager.appendResponseChunk(mainLogId, "[实验模式] 模型返回普通文本，未调用 game_content")
                                }
                                fallback.reasoningContent?.takeIf(String::isNotEmpty)?.let {
                                    trySend(StreamEvent.ReasoningDelta(it))
                                }
                                fallback.content?.takeIf(String::isNotEmpty)?.let {
                                    trySend(StreamEvent.Delta(it, fallback.toolReplyPartLengths))
                                }
                                fallback.usage?.let { usage ->
                                    DebugLogManager.recordPromptCacheUsage(mainLogId, usage)
                                    trySend(StreamEvent.Usage(usage))
                                }
                                if (fallback.finishReason == "error") {
                                    deliverTerminal(
                                        eventSource,
                                        StreamEvent.Error(
                                            "模型服务返回异常结束 (finish_reason=error)，请重试或检查模型服务状态",
                                            AiTaskFailureKind.REQUEST
                                        ),
                                        completed = false
                                    )
                                } else {
                                    deliverTerminal(eventSource, StreamEvent.Done, completed = true)
                                }
                                return
                            }
                        }

                        // 0 输出阶段遇 HTTP 400 且网关不支持 stream_options / include_usage 时，自动去掉该字段静默重试一次
                        if (retryCount < maxRetries && !receivedAnyOutput.get() &&
                            currentIncludeStreamUsage && response?.code == 400 && isStreamOptionsUnsupportedError(body)
                        ) {
                            abandonAttemptForRetry(eventSource) {
                                currentIncludeStreamUsage = false
                                requestBody = buildCurrentBody()
                                retrying = true
                                retryCount++
                                retryDelayMillis = 150L
                                com.example.chatbar.utils.DebugLogManager.logError(
                                    mainLogId,
                                    "[RETRY #$retryCount] 服务端不支持 stream_options.include_usage，自动降级后重试",
                                    AiTaskFailureKind.REQUEST
                                )
                                needsFreshDebugLog = true
                            }
                            return
                        }

                        // 0 输出阶段遇 HTTP 400 且发送了会话级思考覆盖时，自动剥离覆盖字段重试一次
                        if (retryCount < maxRetries && !receivedAnyOutput.get() &&
                            !omitThinkingOverride && thinkingOverride != null &&
                            response?.code == 400 &&
                            isThinkingParameterUnsupportedError(body, extractSentThinkingParameterKeys(requestBody))
                        ) {
                            abandonAttemptForRetry(eventSource) {
                                omitThinkingOverride = true
                                requestBody = buildCurrentBody()
                                retrying = true
                                retryCount++
                                retryDelayMillis = 150L
                                com.example.chatbar.utils.DebugLogManager.logError(
                                    mainLogId,
                                    "[RETRY #$retryCount] 服务端不识别思考覆盖参数，剥离后重试",
                                    AiTaskFailureKind.REQUEST
                                )
                                needsFreshDebugLog = true
                            }
                            return
                        }

                        // 仅在尚未收到任何输出前，对安全可重试的瞬时网络/网关故障自动退避重试，避免重复输出与重复计费。
                        // 若服务端通过 Retry-After 明确要求等待超过本地上限，则直接返回带重试时间的限流错误，不提前重复请求。
                        val serverRetryAfterMillis = response?.header("Retry-After")?.toRetryAfterMillis()
                        val retryAfterWithinLimit = serverRetryAfterMillis == null || serverRetryAfterMillis <= MAX_RETRY_AFTER_MILLIS
                        if (retryCount < maxRetries && !receivedAnyOutput.get() && retryAfterWithinLimit &&
                            isRetryablePreOutputFailure(response, body, t)
                        ) {
                            abandonAttemptForRetry(eventSource) {
                                retrying = true
                                retryCount++
                                retryDelayMillis = serverRetryAfterMillis?.coerceAtLeast(500L)
                                    ?: (retryCount * 1000L)
                                val reason = response?.code?.let { "HTTP $it" } ?: (t?.javaClass?.simpleName ?: "网络瞬断")
                                com.example.chatbar.utils.DebugLogManager.appendResponseChunk(
                                    mainLogId,
                                    "[RETRY #$retryCount] 零输出阶段遇到瞬时异常 ($reason)，${retryDelayMillis}ms 后重试..."
                                )
                            }
                            return
                        }

                        val error = modelConfig.providerFailure("流式请求失败", response, body, t)
                        val suffix = if (retryCount > 0) " (已重试${retryCount}次)" else ""
                        deliverTerminal(
                            eventSource,
                            StreamEvent.Error(error.message.orEmpty() + suffix, error.aiTaskFailureKind(), error),
                            completed = false
                        )
                    }

                    override fun onClosed(eventSource: EventSource) {
                        if (retrying || terminalDelivered.get()) {
                            resumeAttempt()
                            return
                        }
                        finishReasonCompletionJob?.cancel()
                        if (finishReasonObserved.get()) {
                            deliverTerminal(eventSource, StreamEvent.Done, completed = true)
                        } else {
                            deliverTerminal(
                                eventSource,
                                StreamEvent.Error("流式连接已关闭，但未收到 finish_reason 或 [DONE]"),
                                completed = false
                            )
                        }
                    }
                }

                val eventSource = EventSources.createFactory(requestClient(modelConfig, request))
                    .newEventSource(request, listener)

                // 心跳注释或空 data 行不应无限续命，避免中转站挂起导致对话永远卡在生成中
                val pollIntervalMillis = minOf(500L, (chatInactivityTimeoutMillis / 4L).coerceAtLeast(25L))
                inactivityJob = launch {
                    while (!terminalDelivered.get()) {
                        delay(pollIntervalMillis)
                        if (!terminalDelivered.get() &&
                            System.nanoTime() - lastMeaningfulEvent.get() >= TimeUnit.MILLISECONDS.toNanos(chatInactivityTimeoutMillis)
                        ) {
                            val timeoutSeconds = TimeUnit.MILLISECONDS.toSeconds(chatInactivityTimeoutMillis).coerceAtLeast(1L)
                            deliverTerminal(
                                eventSource,
                                StreamEvent.Error(
                                    "AI 已 ${timeoutSeconds} 秒未返回正文或思考内容，请重试或切换模型",
                                    AiTaskFailureKind.REQUEST
                                ),
                                completed = false
                            )
                        }
                    }
                }

                continuation.invokeOnCancellation {
                    inactivityJob.cancel()
                    finishReasonCompletionJob?.cancel()
                    DebugLogManager.logError(mainLogId, "请求已取消", AiTaskFailureKind.CANCELLED)
                    eventSource.cancel()
                }
            }

            if (!shouldStop) {
                delay(retryDelayMillis.takeIf { it > 0L } ?: (retryCount * 1000L))
            }
        }

        close()
    }.buffer(Channel.UNLIMITED)

    internal suspend fun completeStoryOutline(
        sessionId: String,
        messages: List<ChatApiMessage>,
        modelConfig: ModelConfig,
        promptCacheKey: String?,
        ragChunks: List<String>
    ): String {
        val body = StringBuilder()
        var completion: ChatReplyCompletion? = null
        streamChat(
            sessionId = sessionId,
            messages = messages,
            modelConfig = modelConfig,
            promptCacheKey = promptCacheKey,
            ragChunks = ragChunks,
            onReplyCompletion = { completion = it },
            storyOutlineRequest = true
        ).collect { event ->
            when (event) {
                is StreamEvent.Delta -> body.append(event.text)
                is StreamEvent.Error -> throw event.asException()
                else -> Unit
            }
        }
        check(completion?.let { !it.refused && !it.transportFailed && it.finishReason != "content_filter" } == true) {
            "推演回复未完整结束"
        }
        return body.toString()
    }

    /** One HTTP request per collection. Task confirmation is assembled only at this boundary. */
    fun streamText(
        messages: List<ChatApiMessage>,
        modelConfig: ModelConfig,
        maxTokens: Int? = null,
        enableThinking: Boolean? = null,
        maxThinkingTokens: Int? = null,
        thinkingBudget: Int? = null,
        disableThinking: Boolean = false,
        readTimeoutSeconds: Long? = null,
        taskContext: AiTaskContext? = null,
        reasoningEffort: String? = null,
        isolatedTaskParameters: Boolean = false,
        responseFormatJson: Boolean = false,
        emitOrdinaryPreview: Boolean = false,
        acceptFilteredDraft: ((String) -> Boolean)? = null,
        onToolReplyPrefixReader: ((() -> List<String>) -> Unit)? = null,
    ): Flow<StreamEvent> = callbackFlow {
        val captureProviderText = modelConfig.apiKey.isBlank()
        val context = taskContext?.forRequest()
        val actualMessages = context?.let { AiTaskMessageAssembler.assemble(messages, it) } ?: messages
        val experimentalApiMode = experimentalApiModeEnabled()
        val toolDecoder = if (experimentalApiMode) ExperimentalToolReplyDecoder() else null
        val url = modelConfig.chatCompletionsUrl()
        val requestBody = buildRequestBody(
            messages = actualMessages,
            modelConfig = modelConfig,
            stream = true,
            maxTokens = maxTokens,
            enableThinkingOverride = enableThinking,
            maxThinkingTokens = maxThinkingTokens,
            thinkingBudget = thinkingBudget,
            disableThinking = disableThinking,
            reasoningEffortOverride = reasoningEffort,
            isolatedTaskParameters = isolatedTaskParameters,
            responseFormatJson = responseFormatJson,
            includeStreamUsage = modelConfig.supportsOpenAiPromptCacheInstrumentation(),
            experimentalApiMode = experimentalApiMode,
            taskContext = context,
        )
        val sessionId = context?.taskId ?: UUID.randomUUID().toString()
        val logId = DebugLogManager.startRequest(
            sessionId = sessionId,
            modelName = modelConfig.displayName, apiUrl = url, requestBodyJson = requestBody,
            systemPrompt = "", ragChunks = emptyList(), taskContext = context,
            confirmationText = context?.let { AiTaskMessageAssembler.addedText(messages, it) }.orEmpty(),
            secrets = listOf(modelConfig.apiKey),
            streamingResponse = true
        )
        val request = buildChatRequest(url, modelConfig.apiKey, sessionId, requestBody, stream = true)
        val lock = Any()
        val progress = currentCoroutineContext()[AiStreamProgress]
        progress?.start(logId, context, modelConfig.displayName.ifBlank { modelConfig.modelName })
        val closed = AtomicBoolean(false)
        val text = StringBuilder()
        val receivedRawContent = StringBuilder()
        val receivedRawReasoning = StringBuilder()
        var finishReason: String? = null
        var refused = false
        var explicitRefusal = false
        var receivedReasoning = false
        var previewedOrdinaryText = false
        var nonStreamFallbackApplied = false
        var graceJob: Job? = null
        var inactivityJob: Job? = null
        var lastMeaningfulEvent = System.nanoTime()
        if (toolDecoder != null && onToolReplyPrefixReader != null) {
            onToolReplyPrefixReader {
                synchronized(lock) {
                    if (refused) emptyList() else toolDecoder.interruptedMultipartPrefix()
                }
            }
        }

        fun fail(eventSource: EventSource, error: Throwable) {
            if (!closed.compareAndSet(false, true)) return
            graceJob?.cancel()
            inactivityJob?.cancel()
            progress?.finish(logId, error.message ?: "请求失败")
            DebugLogManager.logError(logId, error.message ?: error::class.java.simpleName, error.aiTaskFailureKind())
            trySend(StreamEvent.Error(error.message ?: "AI 请求失败", error.aiTaskFailureKind(), error))
            close()
            eventSource.cancel()
        }

        fun complete(eventSource: EventSource) {
            synchronized(lock) {
                if (closed.get()) return
                val validateDraft = acceptFilteredDraft?.takeIf {
                    finishReason == "content_filter" && !explicitRefusal &&
                        context?.kind == AiTaskKind.CHARACTER_FILL &&
                        (context.stage == AiTaskStage.GENERATE || context.stage == AiTaskStage.REPAIR)
                }
                if (toolDecoder != null && !nonStreamFallbackApplied) {
                    val emptyReasoningOnlyNoTools =
                        !toolDecoder.hasToolCalls && toolDecoder.ordinaryContent.isBlank() &&
                            receivedReasoning && !refused && finishReason != "length" && finishReason != "error"
                    try {
                        val decoded = toolDecoder.finish(
                            validate = !emptyReasoningOnlyNoTools &&
                                finishReason != "length" && finishReason != "error" && (!refused || validateDraft != null)
                        )
                        if (previewedOrdinaryText) {
                            progress?.replaceContent(logId, text.toString())
                            previewedOrdinaryText = false
                        }
                        if (decoded.remainingText.isNotEmpty()) {
                            text.append(decoded.remainingText)
                            progress?.append(logId, null, decoded.remainingText)
                            DebugLogManager.appendResponseChunk(logId, "", decoded.remainingText)
                            trySend(StreamEvent.Delta(decoded.remainingText, decoded.partLengths))
                        }
                        if (!toolDecoder.hasToolCalls) {
                            DebugLogManager.appendResponseChunk(logId, "[实验模式] 模型返回普通文本，未调用 game_content")
                        }
                    } catch (error: Exception) {
                        val failure = when {
                            validateDraft != null -> AiTaskRefusalException(AiTaskFailureKind.CONTENT_FILTER, finishReason)
                            captureProviderText -> error
                            else -> IllegalArgumentException("实验模式工具回复解析失败")
                        }
                        fail(eventSource, failure)
                        return
                    }
                }
                val content = text.toString()
                val rejection = AiTaskRefusalPolicy.failure(content, finishReason.forModelLog(captureProviderText), refused)
                if (rejection != null && validateDraft?.invoke(content) != true) {
                    fail(eventSource, rejection)
                    return
                }
                if (finishReason == "error") {
                    fail(eventSource, ModelRequestException("模型服务返回异常结束 (finish_reason=error)，请重试或检查模型服务状态"))
                    return
                }
                if (finishReason == "length") {
                    fail(eventSource, ModelResponseTruncatedException())
                    return
                }
                if (content.isBlank()) {
                    fail(eventSource, AiTaskEmptyResponseException(receivedReasoning))
                    return
                }
                if (!closed.compareAndSet(false, true)) return
                graceJob?.cancel()
                inactivityJob?.cancel()
                progress?.finish(logId, "输出完成")
                DebugLogManager.completeRequest(logId)
                trySend(StreamEvent.Done)
                close()
                eventSource.cancel()
            }
        }

        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                synchronized(lock) {
                    if (closed.get()) return
                    if (data.isBlank()) return
                    if (data.trim() == "[DONE]") {
                        complete(eventSource)
                        return
                    }
                    val delta = try {
                        val parsedDelta = parseDelta(data)
                        val effectiveContent = resolveStreamSnapshotIncrement(
                            emittedSoFar = receivedRawContent.toString(),
                            incoming = parsedDelta.content,
                            isFullMessageSnapshot = parsedDelta.isContentSnapshot
                        )
                        val effectiveReasoning = resolveStreamSnapshotIncrement(
                            emittedSoFar = receivedRawReasoning.toString(),
                            incoming = parsedDelta.reasoningContent,
                            isFullMessageSnapshot = parsedDelta.isReasoningSnapshot
                        )
                        if (!effectiveContent.isNullOrEmpty()) receivedRawContent.append(effectiveContent)
                        if (!effectiveReasoning.isNullOrEmpty()) receivedRawReasoning.append(effectiveReasoning)
                        val rawDelta = parsedDelta.copy(
                            content = effectiveContent,
                            reasoningContent = effectiveReasoning
                        )
                        if (!rawDelta.content.isNullOrBlank()) lastMeaningfulEvent = System.nanoTime()
                        if (toolDecoder == null) rawDelta else {
                            val decodedContent = toolDecoder.append(
                                rawDelta.content,
                                rawDelta.toolCalls,
                                isFullSnapshot = parsedDelta.isToolCallsSnapshot
                            )
                            if (!toolDecoder.hasToolCalls && !rawDelta.content.isNullOrEmpty()) {
                                previewedOrdinaryText = true
                                progress?.replaceContent(logId, toolDecoder.ordinaryContent)
                                if (emitOrdinaryPreview) trySend(StreamEvent.ContentPreview(toolDecoder.ordinaryContent))
                            } else if (toolDecoder.hasToolCalls && previewedOrdinaryText) {
                                previewedOrdinaryText = false
                                progress?.replaceContent(logId, text.toString())
                                if (emitOrdinaryPreview) trySend(StreamEvent.ContentPreview(""))
                            }
                            rawDelta.copy(content = decodedContent)
                        }
                    } catch (error: Exception) {
                        if (captureProviderText) DebugLogManager.appendResponseChunk(logId, data)
                        val failure = if (captureProviderText) IllegalArgumentException(
                            "解析 SSE 数据失败: ${error.message}\n原始数据: ${data.take(2000)}", error
                        ) else IllegalArgumentException("模型返回的流式数据格式不兼容")
                        fail(eventSource, failure)
                        return
                    }
                    finishReason = delta.finishReason ?: finishReason
                    refused = refused || delta.refused
                    explicitRefusal = explicitRefusal || delta.explicitRefusal
                    if (!delta.content.isNullOrBlank() || !delta.reasoningContent.isNullOrBlank() ||
                        !delta.toolCalls.isNullOrEmpty() || delta.finishReason != null) {
                        lastMeaningfulEvent = System.nanoTime()
                    }
                    progress?.append(logId, delta.reasoningContent, delta.content)
                    DebugLogManager.appendResponseChunk(logId, data, delta.content, delta.reasoningContent)
                    DebugLogManager.recordCompletion(logId, finishReason.forModelLog(captureProviderText), refused)
                    parsePromptCacheUsage(data)?.let {
                        DebugLogManager.recordPromptCacheUsage(logId, it)
                        trySend(StreamEvent.Usage(it))
                    }
                    delta.reasoningContent?.takeIf(String::isNotBlank)?.let {
                        receivedReasoning = true
                        trySend(StreamEvent.ReasoningDelta(it))
                    }
                    delta.content?.takeIf(String::isNotEmpty)?.let {
                        text.append(it)
                        trySend(StreamEvent.Delta(it))
                    }
                    if (delta.finishReason == "error") {
                        complete(eventSource)
                        return
                    }
                    if (delta.finishReason != null && graceJob == null) {
                        // Some providers send usage after finish_reason. No extra request or retry.
                        graceJob = launch {
                            delay(FINISH_REASON_GRACE_MILLIS)
                            complete(eventSource)
                        }
                    }
                    // Explicit refusals without a finish reason are terminal as well.
                    if (refused && finishReason == null) complete(eventSource)
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                synchronized(lock) {
                    if (closed.get()) return
                    val body = if (
                        captureProviderText ||
                        (response?.isSuccessful == true && !response.isEventStream())
                    ) {
                        runCatching { response?.body?.string() }.getOrNull()
                    } else null
                    if (response?.isSuccessful == true && !response.isEventStream() && body != null) {
                        val allowFilteredDraftCandidate = acceptFilteredDraft != null &&
                            context?.kind == AiTaskKind.CHARACTER_FILL &&
                            (context.stage == AiTaskStage.GENERATE || context.stage == AiTaskStage.REPAIR)
                        val fallback = try {
                            tryParseNonStreamFallback(
                                body = body,
                                experimentalApiMode = experimentalApiMode,
                                validateFilteredDraft = allowFilteredDraftCandidate
                            )
                        } catch (error: AiTaskRefusalException) {
                            finishReason = error.finishReason ?: finishReason
                            refused = true
                            DebugLogManager.appendResponseChunk(logId, body)
                            DebugLogManager.recordCompletion(logId, finishReason.forModelLog(captureProviderText), true)
                            fail(eventSource, error)
                            return
                        } catch (error: Exception) {
                            fail(
                                eventSource,
                                if (captureProviderText) error else IllegalArgumentException("实验模式工具回复解析失败")
                            )
                            return
                        }
                        if (fallback != null) {
                            nonStreamFallbackApplied = true
                            finishReason = fallback.finishReason ?: finishReason
                            refused = refused || fallback.refused
                            explicitRefusal = explicitRefusal || fallback.explicitRefusal
                            progress?.append(logId, fallback.reasoningContent, fallback.content)
                            DebugLogManager.appendResponseChunk(logId, body, fallback.content, fallback.reasoningContent)
                            if (experimentalApiMode && !fallback.hasToolCalls && fallback.finishReason != "error") {
                                DebugLogManager.appendResponseChunk(logId, "[实验模式] 模型返回普通文本，未调用 game_content")
                            }
                            DebugLogManager.recordCompletion(logId, finishReason.forModelLog(captureProviderText), refused)
                            fallback.usage?.let {
                                DebugLogManager.recordPromptCacheUsage(logId, it)
                                trySend(StreamEvent.Usage(it))
                            }
                            fallback.reasoningContent?.takeIf(String::isNotBlank)?.let {
                                receivedReasoning = true
                                trySend(StreamEvent.ReasoningDelta(it))
                            }
                            fallback.content?.takeIf(String::isNotEmpty)?.let {
                                text.append(it)
                                trySend(StreamEvent.Delta(it, fallback.toolReplyPartLengths))
                            }
                            complete(eventSource)
                            return
                        }
                    }
                    val rejection = AiTaskRefusalPolicy.failure(text.toString(), finishReason.forModelLog(captureProviderText), refused)
                    fail(eventSource, rejection ?: modelConfig.providerFailure("流式文本补全失败", response, body, t))
                }
            }

            override fun onClosed(eventSource: EventSource) {
                synchronized(lock) {
                    if (closed.get()) return
                    if (finishReason != null) complete(eventSource)
                    else fail(eventSource, ModelRequestException("流式文本补全连接已关闭，但未收到 finish_reason 或 [DONE]"))
                }
            }
        }
        val requestClient = requestClient(modelConfig, request, readTimeoutSeconds)
        val eventSource = EventSources.createFactory(requestClient).newEventSource(request, listener)
        // Heartbeats/comments keep socket reads alive without advancing the model output.
        val inactivitySeconds = readTimeoutSeconds ?: READ_TIMEOUT
        inactivityJob = launch {
            while (!closed.get()) {
                delay(200)
                progress?.flush()
                synchronized(lock) {
                    if (!closed.get() && System.nanoTime() - lastMeaningfulEvent >= TimeUnit.SECONDS.toNanos(inactivitySeconds)) {
                        fail(eventSource, ModelRequestException("AI 已 ${inactivitySeconds} 秒未返回正文或思考内容，请重试或切换模型"))
                    }
                }
            }
        }
        awaitClose {
            graceJob?.cancel()
            inactivityJob.cancel()
            if (closed.compareAndSet(false, true)) {
                progress?.finish(logId, "已取消")
                DebugLogManager.logError(logId, "请求已取消", AiTaskFailureKind.CANCELLED)
            }
            eventSource.cancel()
        }
    }.buffer(Channel.UNLIMITED)

    suspend fun describeImage(imageBase64: String, modelConfig: ModelConfig): String =
        compactImageDescription(completeText(
            messages = listOf(
                ChatApiMessage.text("system", PromptTemplates.IMAGE_DESCRIPTION_PROMPT),
                ChatApiMessage.withImage("user", "", imageBase64)
            ),
            modelConfig = modelConfig.forImageDescriptionRequest(),
            taskContext = AiTaskContext(AiTaskKind.IMAGE_DESCRIPTION)
        ))

    suspend fun describeImageStreaming(
        imageBase64: String,
        modelConfig: ModelConfig,
        onDelta: (String) -> Unit = {}
    ): String = compactImageDescription(completeTextStreaming(
        messages = listOf(
            ChatApiMessage.text("system", PromptTemplates.IMAGE_DESCRIPTION_PROMPT),
            ChatApiMessage.withImage("user", "", imageBase64)
        ),
        modelConfig = modelConfig.forImageDescriptionRequest(),
        onDelta = onDelta,
        taskContext = AiTaskContext(AiTaskKind.IMAGE_DESCRIPTION)
    ))

    suspend fun completeText(
        messages: List<ChatApiMessage>,
        modelConfig: ModelConfig,
        maxTokens: Int? = null,
        thinkingBudget: Int? = null,
        disableThinking: Boolean = false,
        isolatedTaskParameters: Boolean = false,
        responseFormatJson: Boolean = false,
        readTimeoutSeconds: Long? = null,
        taskContext: AiTaskContext? = null
    ): String {
        val captureProviderText = modelConfig.apiKey.isBlank()
        val context = taskContext?.forRequest()
        val actualMessages = context?.let { AiTaskMessageAssembler.assemble(messages, it) } ?: messages
        val experimentalApiMode = experimentalApiModeEnabled()
        val url = modelConfig.chatCompletionsUrl()
        val requestBody = buildRequestBody(
            messages = actualMessages, modelConfig = modelConfig, stream = false,
            maxTokens = maxTokens, thinkingBudget = thinkingBudget, disableThinking = disableThinking,
            isolatedTaskParameters = isolatedTaskParameters, responseFormatJson = responseFormatJson,
            experimentalApiMode = experimentalApiMode, taskContext = context,
        )
        val sessionId = context?.taskId ?: UUID.randomUUID().toString()
        val logId = DebugLogManager.startRequest(
            sessionId = sessionId,
            modelName = modelConfig.displayName, apiUrl = url, requestBodyJson = requestBody,
            systemPrompt = "", ragChunks = emptyList(), taskContext = context,
            confirmationText = context?.let { AiTaskMessageAssembler.addedText(messages, it) }.orEmpty(),
            secrets = listOf(modelConfig.apiKey)
        )
        try {
            val body = suspendCancellableCoroutine<String> { continuation ->
                val request = buildChatRequest(url, modelConfig.apiKey, sessionId, requestBody, stream = false)
                val requestClient = requestClient(modelConfig, request, readTimeoutSeconds)
                val call = requestClient.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(
                            modelConfig.providerFailure("文本补全请求失败", cause = e)
                        )
                    }
                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            try {
                                if (!continuation.isActive) return
                                if (!response.isSuccessful) {
                                    val raw = if (captureProviderText) response.body?.string() else null
                                    continuation.resumeWithException(modelConfig.providerFailure("文本补全失败", response, raw))
                                } else continuation.resume(response.body?.string().orEmpty())
                            } catch (error: IOException) {
                                if (continuation.isActive) continuation.resumeWithException(
                                    modelConfig.providerFailure("读取文本补全响应失败", cause = error)
                                )
                            }
                        }
                    }
                })
            }
            DebugLogManager.appendResponseChunk(logId, body)
            val finishReason = parseFinishReason(body).forModelLog(captureProviderText)
            val refused = AiTaskRefusalPolicy.responseRefused(body)
            DebugLogManager.recordCompletion(logId, finishReason, refused)
            parsePromptCacheUsage(body)?.let { DebugLogManager.recordPromptCacheUsage(logId, it) }
            AiTaskRefusalPolicy.failure("", finishReason, refused)?.let { throw it }
            if (finishReason == "error") {
                throw ModelRequestException("模型服务返回异常结束 (finish_reason=error)，请重试或检查模型服务状态")
            }
            if (finishReason == "length") throw ModelResponseTruncatedException()
            val content = parseNonStreamResponse(body, experimentalApiMode)
            if (experimentalApiMode) {
                val responseMessage = (json.parseToJsonElement(body) as? JsonObject)?.get("choices")
                    ?.let { it as? JsonArray }?.firstOrNull()?.let { it as? JsonObject }?.get("message") as? JsonObject
                if (responseMessage?.get("tool_calls") == null && responseMessage?.get("function_call") == null) {
                    DebugLogManager.appendResponseChunk(logId, "[实验模式] 模型返回普通文本，未调用 game_content")
                }
            }
            DebugLogManager.appendResponseChunk(logId, "", content)
            AiTaskRefusalPolicy.failure(content, finishReason, refused)?.let { throw it }
            if (content.isBlank()) throw AiTaskEmptyResponseException(false)
            DebugLogManager.completeRequest(logId)
            return content
        } catch (error: Throwable) {
            val safeError = when {
                captureProviderText -> error
                error is CancellationException || error is ModelRequestException || error is ModelResponseTruncatedException ||
                    error is AiTaskRefusalException || error is AiTaskEmptyResponseException -> error
                else -> IllegalArgumentException("模型返回的数据格式不兼容")
            }
            DebugLogManager.logError(logId, safeError.message ?: safeError::class.java.simpleName, error.aiTaskFailureKind())
            throw safeError
        }
    }

    suspend fun completeTextStreaming(
        messages: List<ChatApiMessage>,
        modelConfig: ModelConfig,
        maxTokens: Int? = null,
        enableThinking: Boolean? = null,
        maxThinkingTokens: Int? = null,
        thinkingBudget: Int? = null,
        reasoningEffort: String? = null,
        onDelta: (String) -> Unit = {},
        onReasoningDelta: (String) -> Unit = {},
        disableThinking: Boolean = false,
        isolatedTaskParameters: Boolean = false,
        responseFormatJson: Boolean = false,
        readTimeoutSeconds: Long? = null,
        taskContext: AiTaskContext? = null
    ): String {
        val text = StringBuilder()
        var completed = false
        streamText(
            messages = messages, modelConfig = modelConfig, maxTokens = maxTokens,
            enableThinking = enableThinking, maxThinkingTokens = maxThinkingTokens,
            thinkingBudget = thinkingBudget, disableThinking = disableThinking,
            readTimeoutSeconds = readTimeoutSeconds, taskContext = taskContext,
            reasoningEffort = reasoningEffort, isolatedTaskParameters = isolatedTaskParameters,
            responseFormatJson = responseFormatJson
        ).collect { event ->
            when (event) {
                is StreamEvent.Delta -> { text.append(event.text); onDelta(event.text) }
                is StreamEvent.ReasoningDelta -> onReasoningDelta(event.text)
                is StreamEvent.Error -> throw event.asException()
                StreamEvent.Done -> completed = true
                is StreamEvent.Usage -> Unit
                is StreamEvent.ContentPreview -> Unit
            }
        }
        check(completed) { "流式文本补全未正常完成" }
        return text.toString()
    }

    // ========================= 内部方法 =========================

    /** 构建请求 JSON body */
    internal fun buildRequestBody(
        messages: List<ChatApiMessage>,
        modelConfig: ModelConfig,
        stream: Boolean,
        maxTokens: Int? = null,
        enableThinkingOverride: Boolean? = null,
        maxThinkingTokens: Int? = null,
        thinkingBudget: Int? = null,
        reasoningEffortOverride: String? = null,
        promptCacheKey: String? = null,
        includeStreamUsage: Boolean = false,
        disableThinking: Boolean = false,
        omitThinkingOverride: Boolean = false,
        isolatedTaskParameters: Boolean = false,
        responseFormatJson: Boolean = false,
        experimentalApiMode: Boolean = experimentalApiModeEnabled(),
        storyOutlineRequest: Boolean = false,
        taskContext: AiTaskContext? = null,
    ): String {
        val legacyThinking = ThinkingRequestPolicy.usesLegacyControls(modelConfig)
        val taskEffort = ThinkingRequestPolicy.taskEffort(
            disableThinking, enableThinkingOverride, thinkingBudget, maxThinkingTokens,
            reasoningEffortOverride
        )
        val isOfficialGeminiEndpoint = GeminiOpenAiEndpoint.resolve(modelConfig.baseUrl) != null
        val useGeminiCompatibility = isOfficialGeminiEndpoint ||
            modelConfig.modelName.contains("gemini", ignoreCase = true)
        val useExperimentalTools = experimentalApiMode && !storyOutlineRequest
        val requestMessages = when {
            useExperimentalTools -> messages
            useGeminiCompatibility -> GeminiChatTemplatePolicy.adaptMessages(messages)
            else -> CleartextHttpChatTemplatePolicy.adaptMessages(
                messages = messages,
                allowCleartextHttp = allowCleartextHttp(),
                baseUrl = modelConfig.baseUrl
            )
        }
        val messagesArray = buildJsonArray {
            for (msg in requestMessages) {
                add(buildJsonObject {
                    put("role", msg.role)
                    put("content", msg.content)
                })
            }
        }

        val bodyObj = buildJsonObject {
            val modelId = if (isOfficialGeminiEndpoint) {
                GeminiOpenAiEndpoint.modelId(modelConfig.modelName)
            } else {
                modelConfig.modelName
            }
            put("model", modelId)
            put("messages", messagesArray)
            put("stream", stream)
            promptCacheKey?.takeIf(String::isNotBlank)?.let { put("prompt_cache_key", it) }
            if (stream && includeStreamUsage) {
                put("stream_options", buildJsonObject { put("include_usage", true) })
            }

            val outputTokenLimit = maxTokens ?: modelConfig.maxOutputTokens.takeUnless { isolatedTaskParameters }
            val hasBothCustomTokenAliases =
                outputTokenLimit == null &&
                    !isolatedTaskParameters &&
                    "max_tokens" in modelConfig.customParams &&
                    "max_completion_tokens" in modelConfig.customParams
            val preferredCustomTokenKey = when (modelConfig.outputTokenParameter) {
                com.example.chatbar.data.local.entity.OutputTokenParameter.MAX_TOKENS -> "max_tokens"
                com.example.chatbar.data.local.entity.OutputTokenParameter.MAX_COMPLETION_TOKENS -> "max_completion_tokens"
            }
            val explicitlyDisabledThinking =
                !disableThinking &&
                    taskEffort == null &&
                    enableThinkingOverride != true &&
                    ThinkingRequestPolicy.isExplicitlyDisabled(modelConfig)

            // 追加自定义参数
            for ((key, value) in modelConfig.customParams) {
                if (omitThinkingOverride && key in THINKING_PARAMETER_KEYS) continue
                if (taskEffort != null && !legacyThinking && key in THINKING_PARAMETER_KEYS) continue
                if (taskEffort != null && legacyThinking && key == PARAM_REASONING_EFFORT) continue
                if (disableThinking && key in THINKING_PARAMETER_KEYS) continue
                if (explicitlyDisabledThinking && key in THINKING_CONFLICT_WHEN_DISABLED_KEYS) continue
                if (isolatedTaskParameters && key in ISOLATED_TASK_PARAMETER_KEYS) continue
                if (outputTokenLimit != null && key in OUTPUT_TOKEN_PARAMETER_KEYS) continue
                if (hasBothCustomTokenAliases && key in OUTPUT_TOKEN_PARAMETER_KEYS && key != preferredCustomTokenKey) continue
                when (value) {
                    is ParamValue.NumberValue -> {
                        val d = value.value
                        if (d % 1.0 == 0.0) {
                            put(key, d.toLong())
                        } else {
                            put(key, d)
                        }
                    }
                    is ParamValue.BooleanValue -> put(key, value.value)
                    is ParamValue.StringValue -> put(key, value.value)
                }
            }
            if (outputTokenLimit != null) {
                when (modelConfig.outputTokenParameter) {
                    com.example.chatbar.data.local.entity.OutputTokenParameter.MAX_TOKENS ->
                        put("max_tokens", outputTokenLimit)
                    com.example.chatbar.data.local.entity.OutputTokenParameter.MAX_COMPLETION_TOKENS ->
                        put("max_completion_tokens", outputTokenLimit)
                }
            }
            if (omitThinkingOverride) {
                // 400 降级路径：已剥离模型原有思考参数，且不再注入 reasoning_effort / enable_thinking
            } else if (taskEffort != null && !legacyThinking) {
                put(PARAM_REASONING_EFFORT, taskEffort)
            } else if (disableThinking) {
                put(PARAM_ENABLE_THINKING, false)
            } else {
                (reasoningEffortOverride ?: modelConfig.reasoningEffort)
                    .takeIf { taskEffort == null && !explicitlyDisabledThinking }
                    ?.takeIf { it.isNotBlank() }
                    ?.let { put(PARAM_REASONING_EFFORT, it) }
                (enableThinkingOverride ?: modelConfig.enableThinking)?.let { put(PARAM_ENABLE_THINKING, it) }
                maxThinkingTokens?.let { put(PARAM_MAX_THINKING_TOKENS, it) }
                thinkingBudget?.let { put(PARAM_THINKING_BUDGET, it) }
            }
            if (responseFormatJson) {
                put("response_format", buildJsonObject { put("type", "json_object") })
            }
        }

        val transportBody = if (useExperimentalTools) {
            ExperimentalToolChatPolicy.wrap(
                bodyObj, requestMessages, keepFinalUserInput = taskContext?.requiresFinalUserInput == true,
            )
        } else {
            bodyObj
        }
        return SiliconFlowChatTemplatePolicy.adaptRequest(transportBody, modelConfig).toString()
    }

    private fun compactImageDescription(text: String): String {
        return text
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    data class DeltaResult(
        val content: String?,
        val reasoningContent: String?,
        val finishReason: String? = null,
        val explicitRefusal: Boolean = false,
        val toolCalls: JsonArray? = null,
        val isContentSnapshot: Boolean = false,
        val isReasoningSnapshot: Boolean = false,
        val isToolCallsSnapshot: Boolean = false,
    ) {
        val refused: Boolean get() = explicitRefusal || finishReason == "content_filter"
    }

    private data class NonStreamFallbackResult(
        val content: String?,
        val reasoningContent: String?,
        val finishReason: String?,
        val explicitRefusal: Boolean,
        val usage: PromptCacheUsage?,
        val toolReplyCompleted: Boolean = false,
        val toolReplyPartLengths: List<Int> = emptyList(),
        val hasToolCalls: Boolean = false
    ) {
        val refused: Boolean get() = explicitRefusal || finishReason == "content_filter"
    }

    /** 兼容部分中转站在 stream=true 时仍返回 HTTP 200 非流式补全 JSON 的情况；若为错误体或无法解析则返回 null。 */
    private fun tryParseNonStreamFallback(
        body: String,
        experimentalApiMode: Boolean,
        validateFilteredDraft: Boolean = false
    ): NonStreamFallbackResult? {
        val obj = runCatching { json.decodeFromString<JsonObject>(body) }.getOrNull() ?: return null
        if (obj["error"] != null && obj["error"] !is kotlinx.serialization.json.JsonNull) return null
        val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val message = choice["message"] as? JsonObject
        val finishReason = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        val explicitRefusal = hasExplicitRefusalSignal(message)
        val refused = explicitRefusal || finishReason == "content_filter"
        val shouldValidateFilteredDraft =
            validateFilteredDraft && finishReason == "content_filter" && !explicitRefusal
        val decodedTool = if (experimentalApiMode && message != null) {
            try {
                ExperimentalToolReplyDecoder.decodeMessageResult(
                    message = message,
                    validate = (!refused || shouldValidateFilteredDraft) && finishReason != "length" && finishReason != "error",
                    retainCompletePrefix = !refused && finishReason == "length"
                )
            } catch (error: Exception) {
                if (shouldValidateFilteredDraft) {
                    throw AiTaskRefusalException(AiTaskFailureKind.CONTENT_FILTER, finishReason)
                }
                throw error
            }
        } else null
        val (partContent, embeddedReasoning) = extractContentParts(message?.get("content"))
        val content = decodedTool?.text
            ?: partContent
            ?: (choice["text"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["output_text"] as? JsonPrimitive)?.contentOrNull
        val reasoning = joinNonBlank(extractReasoningFromObject(message), embeddedReasoning)
        if (content == null && reasoning == null && finishReason == null && !explicitRefusal && decodedTool == null) return null
        return NonStreamFallbackResult(
            content = content,
            reasoningContent = reasoning,
            finishReason = finishReason,
            explicitRefusal = explicitRefusal,
            usage = parsePromptCacheUsage(body),
            toolReplyCompleted = decodedTool?.toolReplyCompleted == true,
            toolReplyPartLengths = decodedTool?.partLengths.orEmpty(),
            hasToolCalls = decodedTool != null
        )
    }

    /** 从 SSE data 行解析增量文本和思维链；解析失败或遇到服务端错误体时抛出异常，由调用方转成显式错误。 */
    private fun parseDelta(data: String): DeltaResult {
        val obj = try {
            json.decodeFromString<JsonObject>(data)
        } catch (e: Exception) {
            throw IllegalArgumentException("无效的 SSE 数据: ${e.message}", e)
        }
        obj["error"]?.let { errorElement ->
            val errorText = when (errorElement) {
                is JsonObject -> buildString {
                    append((errorElement["message"] as? JsonPrimitive)?.contentOrNull ?: "未知错误")
                    (errorElement["code"] as? JsonPrimitive)?.contentOrNull
                        ?.takeIf(String::isNotBlank)
                        ?.let { append(" (code=$it)") }
                }
                is JsonPrimitive -> errorElement.contentOrNull ?: "未知错误"
                else -> "未知错误"
            }
            throw IllegalArgumentException("服务端返回错误: $errorText")
        }
        val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val rawDeltaObj = choice?.get("delta") as? JsonObject
        val rawMessageObj = choice?.get("message") as? JsonObject

        val (deltaPartContent, deltaEmbeddedReasoning) = extractContentParts(rawDeltaObj?.get("content"))
        val deltaReasoning = joinNonBlank(extractReasoningFromObject(rawDeltaObj), deltaEmbeddedReasoning)
        val deltaToolCalls = extractToolCallsArray(rawDeltaObj)
        val deltaExplicitRefusal = hasExplicitRefusalSignal(rawDeltaObj)

        val (msgPartContent, msgEmbeddedReasoning) = extractContentParts(rawMessageObj?.get("content"))
        val msgReasoning = joinNonBlank(extractReasoningFromObject(rawMessageObj), msgEmbeddedReasoning)
        val msgToolCalls = extractToolCallsArray(rawMessageObj)
        val msgExplicitRefusal = hasExplicitRefusalSignal(rawMessageObj)

        val useMsgContent = deltaPartContent.isNullOrEmpty() && !msgPartContent.isNullOrEmpty()
        val useMsgReasoning = deltaReasoning.isNullOrEmpty() && !msgReasoning.isNullOrEmpty()
        val useMsgToolCalls = deltaToolCalls == null && msgToolCalls != null

        val content = if (useMsgContent) msgPartContent else deltaPartContent
        val reasoning = if (useMsgReasoning) msgReasoning else deltaReasoning
        val toolCalls = if (useMsgToolCalls) msgToolCalls else deltaToolCalls
        val explicitRefusal = deltaExplicitRefusal || msgExplicitRefusal
        val finishReason = (choice?.get("finish_reason") as? JsonPrimitive)?.contentOrNull
            ?.takeIf(String::isNotBlank)

        return DeltaResult(
            content = content,
            reasoningContent = reasoning,
            finishReason = finishReason,
            explicitRefusal = explicitRefusal,
            toolCalls = toolCalls,
            isContentSnapshot = useMsgContent,
            isReasoningSnapshot = useMsgReasoning,
            isToolCallsSnapshot = useMsgToolCalls,
        )
    }

    private fun hasToolCallPayload(item: JsonElement): Boolean {
        val obj = item as? JsonObject ?: return true
        val fn = obj["function"] as? JsonObject ?: return false
        val name = (fn["name"] as? JsonPrimitive)?.contentOrNull
        val args = (fn["arguments"] as? JsonPrimitive)?.contentOrNull
        return !name.isNullOrEmpty() || !args.isNullOrEmpty()
    }

    private fun extractToolCallsArray(container: JsonObject?): JsonArray? =
        (container?.get("tool_calls") as? JsonArray)
            ?.takeIf { arr -> arr.isNotEmpty() && arr.any(::hasToolCallPayload) }
            ?: (container?.get("function_call") as? JsonObject)
                ?.takeIf { fn ->
                    val name = (fn["name"] as? JsonPrimitive)?.contentOrNull
                    val args = (fn["arguments"] as? JsonPrimitive)?.contentOrNull
                    !name.isNullOrEmpty() || !args.isNullOrEmpty()
                }
                ?.let { function ->
                    buildJsonArray {
                        add(buildJsonObject {
                            put("index", 0)
                            put("function", function)
                        })
                    }
                }

    private fun hasExplicitRefusalSignal(container: JsonObject?): Boolean {
        val refusal = container?.get("refusal")?.let(::extractRefusalText)
        val hasArrayRefusal = (container?.get("content") as? JsonArray)?.any { part ->
            ((part as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull.equals("refusal", ignoreCase = true)
        } == true
        return !refusal.isNullOrBlank() || hasArrayRefusal
    }

    private fun extractRefusalText(element: JsonElement?): String? = when (element) {
        null, is kotlinx.serialization.json.JsonNull -> null
        is JsonPrimitive -> element.contentOrNull?.takeIf(String::isNotBlank)
        is JsonObject -> {
            val text = (element["refusal"] as? JsonPrimitive)?.contentOrNull
                ?: (element["text"] as? JsonPrimitive)?.contentOrNull
                ?: (element["content"] as? JsonPrimitive)?.contentOrNull
                ?: (element["message"] as? JsonPrimitive)?.contentOrNull
            text?.takeIf(String::isNotBlank)
                ?: (element["type"] as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.equals("refusal", ignoreCase = true) }
        }
        is JsonArray -> element.mapNotNull(::extractRefusalText).joinToString("").takeIf(String::isNotBlank)
    }

    private fun extractReasoningFromObject(container: JsonObject?): String? {
        if (container == null) return null
        return container["reasoning_content"]?.let(::deltaReasoningText)
            ?: container["reasoning"]?.let(::deltaReasoningText)
            ?: container["thinking"]?.let(::deltaReasoningText)
            ?: container["thought"]?.let(::deltaReasoningText)
            ?: container["reasoning_details"]?.let(::deltaReasoningText)
    }

    /** 拆分数组型 content 中的可见正文与内嵌思考段（如 Gemini/Anthropic 中转的 type=thinking/thought/reasoning 块）。 */
    private fun extractContentParts(content: JsonElement?): Pair<String?, String?> = when (content) {
        is JsonPrimitive -> content.contentOrNull to null
        is JsonArray -> {
            val visible = StringBuilder()
            val reasoning = StringBuilder()
            for (part in content) {
                when (part) {
                    is JsonObject -> {
                        val partType = (part["type"] as? JsonPrimitive)?.contentOrNull?.lowercase()
                        when (partType) {
                            "thinking", "thought", "reasoning", "reasoning_text", "reasoning.text", "reasoning.summary" -> {
                                val text = (part["thinking"] as? JsonPrimitive)?.contentOrNull
                                    ?: (part["thought"] as? JsonPrimitive)?.contentOrNull
                                    ?: (part["text"] as? JsonPrimitive)?.contentOrNull
                                    ?: (part["summary"] as? JsonPrimitive)?.contentOrNull
                                    ?: (part["content"] as? JsonPrimitive)?.contentOrNull
                                if (!text.isNullOrEmpty()) reasoning.append(text)
                            }
                            "refusal" -> Unit
                            else -> {
                                val text = (part["text"] as? JsonPrimitive)?.contentOrNull
                                    ?: (part["content"] as? JsonPrimitive)?.contentOrNull
                                if (!text.isNullOrEmpty()) visible.append(text)
                            }
                        }
                    }
                    is JsonPrimitive -> part.contentOrNull?.let { visible.append(it) }
                    else -> Unit
                }
            }
            visible.toString().takeIf(String::isNotEmpty) to reasoning.toString().takeIf(String::isNotEmpty)
        }
        else -> null to null
    }

    private fun joinNonBlank(first: String?, second: String?): String? = when {
        first.isNullOrEmpty() -> second
        second.isNullOrEmpty() -> first
        else -> first + second
    }

    /** 容忍 content 为字符串或文本分段数组（如 [{"type":"text","text":"..."}]）的增量。 */
    private fun deltaContentText(content: JsonElement): String? = extractContentParts(content).first

    /** 容忍思考字段为字符串、文本数组或包含 text/content/summary/thinking 的对象，避免非标准中转站触发解析崩溃。 */
    private fun deltaReasoningText(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is JsonArray -> element.joinToString("") { part ->
            when (part) {
                is JsonObject -> (part["text"] as? JsonPrimitive)?.contentOrNull
                    ?: (part["summary"] as? JsonPrimitive)?.contentOrNull
                    ?: (part["content"] as? JsonPrimitive)?.contentOrNull
                    ?: (part["thinking"] as? JsonPrimitive)?.contentOrNull
                    ?: (part["thought"] as? JsonPrimitive)?.contentOrNull
                    ?: ""
                is JsonPrimitive -> part.contentOrNull ?: ""
                else -> ""
            }
        }.takeIf(String::isNotEmpty)
        is JsonObject -> (element["text"] as? JsonPrimitive)?.contentOrNull
            ?: (element["summary"] as? JsonPrimitive)?.contentOrNull
            ?: (element["content"] as? JsonPrimitive)?.contentOrNull
            ?: (element["thinking"] as? JsonPrimitive)?.contentOrNull
            ?: (element["thought"] as? JsonPrimitive)?.contentOrNull
    }

    /** 从非流式响应解析完整回复内容 */
    private fun parseNonStreamResponse(body: String, experimentalApiMode: Boolean): String {
        val obj = json.decodeFromString<JsonObject>(body)
        val message = obj["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")
            ?.jsonObject
        if (experimentalApiMode && message != null) {
            ExperimentalToolReplyDecoder.decodeMessage(message)?.let { return it }
        }
        val (partContent, embeddedReasoning) = extractContentParts(message?.get("content"))
        if (partContent != null) return partContent

        val reasoningContent = joinNonBlank(extractReasoningFromObject(message), embeddedReasoning)
        if (reasoningContent != null) throw AiTaskEmptyResponseException(true)

        val legacyText = obj["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("text")
            ?.jsonPrimitive?.contentOrNull
        if (legacyText != null) return legacyText

        val outputText = obj["output_text"]?.jsonPrimitive?.contentOrNull
        if (outputText != null) return outputText

        throw RuntimeException("无法解析响应内容。Raw body: ${body.take(2000)}")
    }

    private fun parseFinishReason(body: String): String? = runCatching {
        json.decodeFromString<JsonObject>(body)["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("finish_reason")?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun parsePromptCacheUsage(data: String): PromptCacheUsage? = runCatching {
        val usage = (json.decodeFromString<JsonObject>(data)["usage"] as? JsonObject) ?: return@runCatching null
        val promptTokens = (usage["prompt_tokens"] as? JsonPrimitive)?.intOrNull
        val details = usage["prompt_tokens_details"] as? JsonObject
        val cachedTokens = (details?.get("cached_tokens") as? JsonPrimitive)?.intOrNull
            ?: (usage["prompt_cache_hit_tokens"] as? JsonPrimitive)?.intOrNull
            ?: (usage["cached_tokens"] as? JsonPrimitive)?.intOrNull
            ?: (usage["cache_read_input_tokens"] as? JsonPrimitive)?.intOrNull
        val cacheWriteTokens = (details?.get("cache_write_tokens") as? JsonPrimitive)?.intOrNull
            ?: (usage["cache_creation_input_tokens"] as? JsonPrimitive)?.intOrNull
        val cacheMissTokens = (usage["prompt_cache_miss_tokens"] as? JsonPrimitive)?.intOrNull
        PromptCacheUsage(
            promptTokens = promptTokens,
            cachedTokens = cachedTokens,
            cacheWriteTokens = cacheWriteTokens,
            cacheMissTokens = cacheMissTokens,
            completionTokens = (usage["completion_tokens"] as? JsonPrimitive)?.intOrNull
        ).takeIf {
            it.promptTokens != null || it.cachedTokens != null ||
                it.cacheWriteTokens != null || it.cacheMissTokens != null || it.completionTokens != null
        }
    }.getOrNull()
}

class ModelRequestException(
    message: String,
    val httpStatus: Int? = null,
    val traceId: String? = null,
    val retryAfterMillis: Long? = null,
    cause: Throwable? = null
) : RuntimeException(message, cause) {
    val isAuthenticationFailure: Boolean get() = httpStatus == 401 || httpStatus == 403
    val isRetryable: Boolean get() = httpStatus == null || httpStatus in setOf(408, 425, 429) ||
        (httpStatus != null && httpStatus in 500..599)
}

private fun ModelConfig.providerFailure(
    summary: String,
    response: Response? = null,
    body: String? = null,
    cause: Throwable? = null
): ModelRequestException {
    val captureProviderText = apiKey.isBlank()
    val status = response?.code
    val retryAfterMillis = response?.header("Retry-After")?.toRetryAfterMillis()
    val retryAfterSeconds = retryAfterMillis?.takeIf { it > 0L }?.let { (it + 999L) / 1000L }
    val detail = if (captureProviderText) {
        val base = (body?.takeIf { it.isNotBlank() } ?: cause?.message)?.take(2000)
        if (retryAfterSeconds != null) {
            listOfNotNull(base, "请在约 ${retryAfterSeconds} 秒后重试").joinToString("；")
        } else {
            base
        }
    } else when (status) {
        401, 403 -> "请检查模型使用的 API Key 和访问权限"
        404 -> "请检查模型的 API 地址和模型标识"
        429 -> if (retryAfterSeconds != null) {
            "服务限制了请求频率，请在约 ${retryAfterSeconds} 秒后重试"
        } else {
            "服务限制了请求频率，请稍后再试"
        }
        null -> "请检查网络、代理及模型的 API 地址"
        else -> when {
            status in 300..399 -> "请填写服务商最终使用的 API 地址"
            retryAfterSeconds != null -> "服务暂时限制了请求，请在约 ${retryAfterSeconds} 秒后重试"
            else -> null
        }
    }
    return ModelRequestException(
        message = summary + status?.let { " (HTTP $it)" }.orEmpty() + detail?.let { "：$it" }.orEmpty(),
        httpStatus = status,
        traceId = if (captureProviderText) response?.header("x-request-id") ?: response?.header("x-trace-id") else null,
        retryAfterMillis = retryAfterMillis,
        cause = cause.takeIf { captureProviderText }
    )
}

private fun String?.forModelLog(captureProviderText: Boolean): String? =
    takeIf { captureProviderText || it in setOf("stop", "length", "content_filter", "tool_calls", "function_call", "error") }

internal const val MODEL_OUTPUT_TRUNCATED_MESSAGE =
    "模型服务返回输出截断（finish_reason=length），本次内容未完整生成"

class ModelResponseTruncatedException : RuntimeException(MODEL_OUTPUT_TRUNCATED_MESSAGE)

private fun String.toRetryAfterMillis(nowMillis: Long = System.currentTimeMillis()): Long? {
    val trimmed = trim()
    if (trimmed.isEmpty()) return null
    val seconds = trimmed.toLongOrNull()
    if (seconds != null) {
        if (seconds < 0L) return null
        return if (seconds > Long.MAX_VALUE / 1000L) Long.MAX_VALUE else seconds * 1000L
    }
    val parsedMillis = runCatching {
        java.time.ZonedDateTime.parse(trimmed, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant()
            .toEpochMilli()
    }.getOrNull() ?: return null
    return (parsedMillis - nowMillis).coerceAtLeast(0L)
}

private val THINKING_CONFLICT_WHEN_DISABLED_KEYS = setOf(
    PARAM_THINKING_BUDGET,
    PARAM_MAX_THINKING_TOKENS,
    PARAM_REASONING_EFFORT,
    PARAM_THINKING_LEVEL
)

private val THINKING_PARAMETER_KEYS = setOf(
    PARAM_ENABLE_THINKING,
    PARAM_THINKING_BUDGET,
    PARAM_MAX_THINKING_TOKENS,
    PARAM_REASONING_EFFORT,
    PARAM_THINKING_LEVEL
)

private val RETRYABLE_TRANSIENT_HTTP_CODES = setOf(
    408, 425, 429, 502, 503, 504, 520, 521, 522, 523, 524
)

private fun isStreamOptionsUnsupportedError(body: String?): Boolean {
    val lower = body?.lowercase() ?: return false
    return lower.contains("stream_options") || lower.contains("include_usage")
}

internal fun extractSentThinkingParameterKeys(requestBodyJson: String): Set<String> {
    val obj = runCatching { Json.parseToJsonElement(requestBodyJson) as? JsonObject }.getOrNull()
        ?: return emptySet()
    return obj.keys.filterTo(LinkedHashSet()) { it in THINKING_PARAMETER_KEYS }
}

internal fun isThinkingParameterUnsupportedError(
    body: String?,
    sentThinkingKeys: Set<String>
): Boolean {
    if (sentThinkingKeys.isEmpty()) return false
    val lower = body?.lowercase() ?: return false
    return sentThinkingKeys.any { key ->
        val lowerKey = key.lowercase()
        val spaced = lowerKey.replace('_', ' ')
        Regex("(?<![a-z0-9_])${Regex.escape(lowerKey)}(?![a-z0-9_])").containsMatchIn(lower) ||
            (spaced != lowerKey && Regex("(?<![a-z0-9_])${Regex.escape(spaced)}(?![a-z0-9_])").containsMatchIn(lower))
    }
}

private fun isRetryablePreOutputFailure(response: Response?, body: String?, cause: Throwable?): Boolean {
    if (response != null) {
        if (response.code in RETRYABLE_TRANSIENT_HTTP_CODES) return true
        if (response.code == 400 && body?.contains("20015") == true) return true
        return false
    }
    if (cause !is IOException) return false
    if (cause is javax.net.ssl.SSLException) return false
    if (cause.message?.contains("明文 HTTP 模型 API 已禁用") == true) return false
    return true
}

internal data class SessionThinkingOverride(
    val enableThinkingOverride: Boolean? = null,
    val reasoningEffortOverride: String? = null,
    val disableThinking: Boolean = false
)

internal fun resolveSessionThinkingOverride(
    modelConfig: ModelConfig,
    thinkingOverride: String?
): SessionThinkingOverride = when (thinkingOverride) {
    "off" -> SessionThinkingOverride(disableThinking = true)
    "on" -> {
        if (ThinkingRequestPolicy.usesLegacyControls(modelConfig)) {
            SessionThinkingOverride(enableThinkingOverride = true)
        } else {
            val configuredEffort = modelConfig.reasoningEffort?.trim()?.takeIf(String::isNotEmpty)
                ?: (modelConfig.customParams[PARAM_REASONING_EFFORT] as? ParamValue.StringValue)
                    ?.value?.trim()?.takeIf(String::isNotEmpty)
            val isExplicitlyOff = configuredEffort?.lowercase() in setOf("none", "off", "disabled")
            SessionThinkingOverride(
                reasoningEffortOverride = if (configuredEffort == null || isExplicitlyOff) "medium" else null
            )
        }
    }
    else -> SessionThinkingOverride()
}

internal fun resolveStreamSnapshotIncrement(
    emittedSoFar: String,
    incoming: String?,
    isFullMessageSnapshot: Boolean
): String? {
    if (incoming.isNullOrEmpty()) return null
    if (!isFullMessageSnapshot || emittedSoFar.isEmpty()) return incoming
    if (incoming == emittedSoFar) return null
    if (incoming.startsWith(emittedSoFar)) {
        return incoming.substring(emittedSoFar.length).takeIf(String::isNotEmpty)
    }
    return incoming
}

private val OUTPUT_TOKEN_PARAMETER_KEYS = setOf(
    "max_tokens",
    "max_completion_tokens"
)

private val ISOLATED_TASK_PARAMETER_KEYS = THINKING_PARAMETER_KEYS + OUTPUT_TOKEN_PARAMETER_KEYS + setOf(
    "temperature",
    "top_p",
    "top_k",
    "min_p",
    "stop",
    "presence_penalty",
    "frequency_penalty",
    "repetition_penalty",
    "seed"
)

internal fun buildChatRequest(
    url: String,
    apiKey: String,
    sessionId: String,
    requestBody: String,
    stream: Boolean
): Request {
    val endpoint = url.toHttpUrl()
    val builder = Request.Builder().url(endpoint)
        .addModelApiAuthorization(apiKey)
        .addHeader("Content-Type", "application/json")
        .post(requestBody.toRequestBody(JSON_MEDIA_TYPE))
    if (stream) builder.header("Accept", "text/event-stream")
    if (endpoint.isHttps && endpoint.host == "api.commandcode.ai" && endpoint.port == 443) {
        // Keep imported IDs stable without sending arbitrary local text in HTTP headers.
        val id = if (sessionId.isBlank()) {
            UUID.randomUUID()
        } else {
            UUID.nameUUIDFromBytes("chatbar:commandcode:$sessionId".toByteArray())
        }
        builder.header(COMMAND_CODE_SESSION_HEADER, id.toString())
    }
    return builder.build()
}

internal fun ModelConfig.chatCompletionsUrl(): String {
    val requestBaseUrl = GeminiOpenAiEndpoint.resolve(baseUrl) ?: baseUrl.trimEnd('/')
    return "$requestBaseUrl/chat/completions"
}

private fun Response.isEventStream(): Boolean =
    header("Content-Type")?.contains("text/event-stream", ignoreCase = true) == true

private fun ModelConfig.supportsOpenAiPromptCacheInstrumentation(): Boolean {
    val host = runCatching { java.net.URI(baseUrl).host }.getOrNull()
    return host.equals("api.openai.com", ignoreCase = true)
}

internal fun ModelConfig.forImageDescriptionRequest(): ModelConfig {
    return this
}
