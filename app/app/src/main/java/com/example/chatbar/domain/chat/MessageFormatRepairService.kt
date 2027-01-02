package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.domain.prompt.AiTaskContext
import com.example.chatbar.domain.prompt.AiTaskFailureKind
import com.example.chatbar.domain.prompt.AiTaskKind
import com.example.chatbar.domain.prompt.AiTaskStage
import com.example.chatbar.domain.prompt.PromptTemplates
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow

class MessageFormatRepairService(
    private val streamingChatService: StreamingChatService
) {
    internal class PreparedRequest(
        val originalContent: String,
        renderedFormatCard: String?,
        renderedSegmentedBubbleFormat: String?,
    ) {
        val formatCard = renderedFormatCard?.trim()?.takeIf(String::isNotEmpty)
        private val segmentedBubbleFormat = renderedSegmentedBubbleFormat?.trim()?.takeIf(String::isNotEmpty)
        val protectedThinkingTags: Set<String> =
            MessageFormatRepairPolicy.protectedThinkingTags(originalContent, formatCard)
        val systemPrompt = PromptTemplates.MESSAGE_FORMAT_REPAIR_SYSTEM_PROMPT.trim()
        val userPrompt = PromptTemplates.messageFormatRepairUserPrompt(formatCard, segmentedBubbleFormat, originalContent)

        fun historyCleanup(): NarrativeHistoryEcho.RequestCleanup =
            NarrativeHistoryEcho.forFormatRepair(formatCard, originalContent, dispatchEvidence())

        private fun dispatchEvidence(): NarrativeHistoryEcho.RepairDispatch {
            val authoredSections = listOfNotNull(formatCard, segmentedBubbleFormat, originalContent)
            val generatedBoundaries = mutableListOf<String>()
            var start = 0
            for ((index, authoredContent) in authoredSections.withIndex()) {
                val boundaryEnd = userPrompt.indexOf('\n', start)
                if (boundaryEnd <= start) return NarrativeHistoryEcho.RepairDispatch()
                val contentStart = boundaryEnd + 1
                val contentEnd = contentStart + authoredContent.length
                if (!userPrompt.regionMatches(contentStart, authoredContent, 0, authoredContent.length)) {
                    return NarrativeHistoryEcho.RepairDispatch()
                }
                val isMessageBoundary = index == authoredSections.lastIndex
                if (isMessageBoundary && contentEnd != userPrompt.length ||
                    !isMessageBoundary && !userPrompt.startsWith("\n\n", contentEnd)
                ) return NarrativeHistoryEcho.RepairDispatch()
                generatedBoundaries += userPrompt.substring(start, boundaryEnd)
                start = contentEnd + 2
            }
            val boundaries = generatedBoundaries.filter { boundary -> authoredSections.none { boundary in it } }
            val messageBoundary = generatedBoundaries.last().takeIf { it in boundaries }
            val preamble = systemPrompt.lineSequence().first()
            val sentenceEnd = preamble.indexOfFirst { it in ".。!?！？" }
            val firstSentence = if (sentenceEnd < 0) preamble else preamble.take(sentenceEnd + 1)
            val hasAuthoredIntroduction = authoredSections.any { firstSentence in it }
            val hasAuthoredSystemBlock = hasAuthoredIntroduction &&
                NarrativeHistoryEcho.isAuthoredRepairSystemText(authoredSections, systemPrompt)
            val continuations = if (messageBoundary != null && !hasAuthoredIntroduction) {
                mapOf(messageBoundary to setOf(listOf(firstSentence), listOf(preamble)))
            } else emptyMap()
            val fullUnlabelledIntroduction = preamble.takeIf { it != firstSentence && !hasAuthoredIntroduction }
            return NarrativeHistoryEcho.RepairDispatch(
                boundaries, authoredSections, continuations, fullUnlabelledIntroduction,
                unlabelledSystemBlock = systemPrompt.takeUnless { hasAuthoredSystemBlock },
                userPromptBlock = userPrompt.takeIf {
                    generatedBoundaries.size >= 2 && !NarrativeHistoryEcho.isAuthoredRepairSystemText(authoredSections, it)
                },
            )
        }
    }

    fun streamRepair(
        originalContent: String,
        formatCard: String?,
        segmentedBubbleFormat: String?,
        modelConfig: ModelConfig,
        onToolReplyPrefixReader: ((() -> List<String>) -> Unit)? = null,
    ): Flow<StreamEvent> = streamRepair(
        PreparedRequest(originalContent, formatCard, segmentedBubbleFormat),
        modelConfig,
        onToolReplyPrefixReader,
    )

    internal fun streamRepair(
        request: PreparedRequest,
        modelConfig: ModelConfig,
        onToolReplyPrefixReader: ((() -> List<String>) -> Unit)? = null,
    ): Flow<StreamEvent> = channelFlow {
        val primaryFailure = collectRepairAttempt(
            request = request,
            modelConfig = modelConfig,
            disableThinking = false,
            onToolReplyPrefixReader = onToolReplyPrefixReader,
        ) ?: return@channelFlow
        if (!primaryFailure.shouldRetryWithoutThinking) {
            send(primaryFailure.event)
            return@channelFlow
        }
        // When a thinking model returns reasoning-only empty/truncated output with no visible body,
        // retry once with thinking disabled and no output token cap so the repair text is emitted directly.
        val retryFailure = collectRepairAttempt(
            request = request,
            modelConfig = modelConfig.withoutOutputTokenLimit(),
            disableThinking = true,
            onToolReplyPrefixReader = onToolReplyPrefixReader,
        )
        if (retryFailure != null) {
            send(retryFailure.event)
        }
    }

    private data class AttemptFailure(
        val event: StreamEvent.Error,
        val shouldRetryWithoutThinking: Boolean,
    )

    private suspend fun ProducerScope<StreamEvent>.collectRepairAttempt(
        request: PreparedRequest,
        modelConfig: ModelConfig,
        disableThinking: Boolean,
        onToolReplyPrefixReader: ((() -> List<String>) -> Unit)?,
    ): AttemptFailure? {
        val protectedTags = request.protectedThinkingTags
        val accumulated = StringBuilder()
        var emittedVisible = ""
        var pendingError: AttemptFailure? = null
        var sawDone = false

        streamingChatService.streamText(
            taskContext = AiTaskContext(AiTaskKind.FORMAT_REPAIR, AiTaskStage.REPAIR),
            messages = listOf(
                ChatApiMessage.text(
                    role = "system",
                    content = request.systemPrompt,
                ),
                ChatApiMessage.text(
                    role = "user",
                    content = request.userPrompt,
                )
            ),
            modelConfig = modelConfig,
            disableThinking = disableThinking,
            readTimeoutSeconds = FORMAT_REPAIR_READ_TIMEOUT_SECONDS,
            emitOrdinaryPreview = true,
            onToolReplyPrefixReader = onToolReplyPrefixReader,
        ).collect { event ->
            when (event) {
                is StreamEvent.Delta -> {
                    accumulated.append(event.text)
                    val split = MessageFormatRepairPolicy.splitLeadingThinkingStream(
                        accumulated = accumulated.toString(),
                        protectedTags = protectedTags,
                        finished = false
                    )
                    if (!split.holdingUncertainPrefix) {
                        val visibleNow = split.visibleText
                        if (visibleNow.length > emittedVisible.length && visibleNow.startsWith(emittedVisible)) {
                            val delta = visibleNow.substring(emittedVisible.length)
                            emittedVisible = visibleNow
                            send(event.copy(text = delta))
                        } else if (visibleNow.isNotEmpty() && emittedVisible.isEmpty()) {
                            emittedVisible = visibleNow
                            send(event.copy(text = visibleNow))
                        }
                    }
                }
                is StreamEvent.ContentPreview -> {
                    if (event.text.isEmpty()) {
                        send(event)
                    } else {
                        val split = MessageFormatRepairPolicy.splitLeadingThinkingStream(
                            accumulated = event.text,
                            protectedTags = protectedTags,
                            finished = false
                        )
                        if (!split.holdingUncertainPrefix && split.visibleText.isNotEmpty()) {
                            send(event.copy(text = split.visibleText))
                        }
                    }
                }
                is StreamEvent.ReasoningDelta,
                is StreamEvent.Usage -> send(event)
                StreamEvent.Done -> {
                    val visibleBody = MessageFormatRepairPolicy.stripModelThinkingBlocks(
                        output = accumulated.toString(),
                        protectedTags = protectedTags
                    )
                    if (visibleBody.isBlank()) {
                        pendingError = AttemptFailure(
                            event = StreamEvent.Error(
                                message = "AI 仅返回思考内容，没有任务结果",
                                failureKind = AiTaskFailureKind.EMPTY,
                            ),
                            shouldRetryWithoutThinking = !disableThinking,
                        )
                    } else {
                        if (visibleBody.length > emittedVisible.length && visibleBody.startsWith(emittedVisible)) {
                            send(StreamEvent.Delta(visibleBody.substring(emittedVisible.length)))
                            emittedVisible = visibleBody
                        } else if (emittedVisible.isEmpty()) {
                            send(StreamEvent.Delta(visibleBody))
                            emittedVisible = visibleBody
                        }
                        sawDone = true
                        send(StreamEvent.Done)
                    }
                }
                is StreamEvent.Error -> {
                    val visibleBody = MessageFormatRepairPolicy.stripModelThinkingBlocks(
                        output = accumulated.toString(),
                        protectedTags = protectedTags
                    )
                    val retryableThinkingEmpty = !disableThinking &&
                        visibleBody.isBlank() &&
                        (event.failureKind == AiTaskFailureKind.EMPTY ||
                            event.failureKind == AiTaskFailureKind.TRUNCATED)
                    pendingError = AttemptFailure(
                        event = event,
                        shouldRetryWithoutThinking = retryableThinkingEmpty,
                    )
                }
            }
        }

        if (sawDone) return null
        return pendingError
    }

    companion object {
        internal const val FORMAT_REPAIR_READ_TIMEOUT_SECONDS = 10L * 60L
    }
}
