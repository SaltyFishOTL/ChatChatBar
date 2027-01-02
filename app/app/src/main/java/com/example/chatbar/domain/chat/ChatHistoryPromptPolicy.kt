package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.entity.ChatNarrativeMode
import com.example.chatbar.domain.prompt.PromptTemplates

internal enum class ChatHistoryPromptZone {
    EARLIER_HISTORY,
    PREVIOUS_TURN
}

object ChatHistoryPromptPolicy {
    internal data class RenderedHistory(val text: String, val retainsLegacyFraming: Boolean = false)
    internal data class NarrativeTailDispatch(
        val text: String,
        private val independentlyWitnessedPrevious: ChatNarrativeMode?,
    ) {
        fun record(cleanup: NarrativeHistoryEcho.RequestCleanup, userText: String?) {
            cleanup.recordNarrativePrompt(text, userText, independentlyWitnessedPrevious)
        }
    }

    fun renderedHistoryText(
        message: ChatMessage,
        renderedBody: String,
        narrativeModesEnabled: Boolean = true,
        legacyHistoryWrapperDeclaredAsOutput: Boolean = false
    ): String = renderedHistory(message, renderedBody, narrativeModesEnabled, legacyHistoryWrapperDeclaredAsOutput).text

    internal fun renderedHistory(
        message: ChatMessage,
        renderedBody: String,
        narrativeModesEnabled: Boolean,
        legacyHistoryWrapperDeclaredAsOutput: Boolean,
    ): RenderedHistory {
        val mode = MessageAlternativeVersionPolicy.activeVersion(message).narrativeMode
        if (!narrativeModesEnabled || mode == null ||
            message.role != MessageRole.ASSISTANT || renderedBody.isBlank()
        ) return RenderedHistory(renderedBody)
        // Retain the exact legacy projection without inserting a second structural wrapper.
        if (mode == ChatNarrativeMode.FOCUS && !legacyHistoryWrapperDeclaredAsOutput &&
            NarrativeHistoryEcho.isStandaloneLegacyHistoryWrapper(renderedBody) &&
            (message.displayContent == renderedBody ||
                NarrativeHistoryEcho.isStandaloneLegacyHistoryWrapper(message.displayContent))
        ) return RenderedHistory(renderedBody, retainsLegacyFraming = true)
        return RenderedHistory(PromptTemplates.narrativeModeHistoryReply(renderedBody, mode))
    }

    fun previousNarrativeMode(
        history: List<ChatMessage>,
        regenerationTarget: ChatMessage? = null
    ): ChatNarrativeMode? {
        val previous = regenerationTarget ?: lastNarrativeReply(history) ?: return ChatNarrativeMode.FOCUS
        return MessageAlternativeVersionPolicy.activeVersion(previous).narrativeMode
    }

    private fun lastNarrativeReply(history: List<ChatMessage>): ChatMessage? = history.lastOrNull {
        it.role == MessageRole.ASSISTANT && it.displayContent.isNotBlank() && it.generatedFromMessageId == null
    }

    internal fun narrativeTailDispatch(
        requestMode: ChatNarrativeMode?,
        history: List<ChatMessage>,
        regenerationTarget: ChatMessage?,
    ): NarrativeTailDispatch {
        val previous = previousNarrativeMode(history, regenerationTarget)
        val isActualRegeneration = regenerationTarget?.role == MessageRole.ASSISTANT &&
            regenerationTarget.displayContent.isNotBlank()
        val usesFirstReplyDefault = regenerationTarget == null && lastNarrativeReply(history) == null
        return NarrativeTailDispatch(
            PromptTemplates.narrativeModeTailSystemPrompt(requestMode, previous),
            previous.takeIf { isActualRegeneration || usesFirstReplyDefault },
        )
    }

    internal fun sourceText(
        message: ChatMessage,
        excludeAssistantStatusFromHistory: Boolean,
        zone: ChatHistoryPromptZone
    ): String {
        val shouldStripStatus =
            zone == ChatHistoryPromptZone.EARLIER_HISTORY &&
                excludeAssistantStatusFromHistory &&
                message.role == MessageRole.ASSISTANT
        return if (shouldStripStatus) {
            stripRoleplayStatusSegments(message.displayContent)
        } else {
            message.displayContent
        }
    }

    internal fun shouldIncludeFormatContinuityNotice(
        excludeAssistantStatusFromHistory: Boolean,
        formatCardContent: String?,
        earlierHistoryMessages: List<ChatMessage>
    ): Boolean =
        excludeAssistantStatusFromHistory &&
            !formatCardContent.isNullOrBlank() &&
            earlierHistoryMessages.any { it.role == MessageRole.ASSISTANT }

    fun payloadText(
        renderedBody: String,
        hasSupportedImage: Boolean
    ): String? {
        if (renderedBody.isBlank() && !hasSupportedImage) return null
        return renderedBody
    }

    private val historyThinkingBlockRegex = Regex(
        pattern = "<(think(?:_[^\\s>]+)?|thinking|thought|cot|reasoning|thought_process|draft_notes|draft|思考|推演)(?:\\s[^>]*)?>[\\s\\S]*?</\\1>",
        options = setOf(RegexOption.IGNORE_CASE)
    )
    private val excessBlankLinesRegex = Regex("\\n{3,}")

    /**
     * Strips closed inline thinking blocks (`<think>`, `<think_nya~>`, `<cot>`, `<draft_notes>`, etc.)
     * from historical assistant messages before sending them to the model, skipping fenced code blocks.
     * Falls back to the original text if stripping would leave the message completely blank.
     */
    fun stripHistoryThinkingBlocks(text: String): String {
        if (text.isBlank() || !text.contains('<')) return text
        val fences = MarkdownCodeFences.blocks(text).map { it.range }
        var matchedAny = false
        val cleaned = historyThinkingBlockRegex.replace(text) { match ->
            val insideFence = fences.any { fence ->
                match.range.first <= fence.last && fence.first <= match.range.last
            }
            if (insideFence) {
                match.value
            } else {
                matchedAny = true
                ""
            }
        }
        if (!matchedAny) return text
        val normalized = excessBlankLinesRegex.replace(cleaned, "\n\n").trim()
        return normalized.ifBlank { text }
    }

    fun requirePersistableAssistantBody(body: String): String {
        check(body.isNotBlank()) { "模型未返回可用正文" }
        return body
    }
}
