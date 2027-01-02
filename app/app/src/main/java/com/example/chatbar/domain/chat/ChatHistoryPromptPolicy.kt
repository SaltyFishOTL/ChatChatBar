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

    private val historyThinkingOpenTagRegex = Regex(
        pattern = "<(think(?:_[^\\s>]+)?|thinking|thought|cot|reasoning|thought_process|draft_notes|draft|思考|推演)(?=[\\s>])",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    private val historyThinkingBlockRegex = Regex(
        pattern = "<(think(?:_[^\\s>]+)?|thinking|thought|cot|reasoning|thought_process|draft_notes|draft|思考|推演)(?:\\s[^>]*)?>[\\s\\S]*?</\\1>",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    /**
     * Collects thinking-like tag names explicitly declared by the active format card (e.g. `<draft>`)
     * so historical assistant replies keep required format sections while still stripping extra
     * model thinking blocks.
     */
    fun protectedThinkingTags(formatCardContent: String?): Set<String> {
        if (formatCardContent.isNullOrBlank() || !formatCardContent.contains('<')) return emptySet()
        return historyThinkingOpenTagRegex.findAll(formatCardContent)
            .map { it.groupValues[1].lowercase() }
            .toSet()
    }

    /**
     * Strips closed inline thinking blocks (`<think>`, `<think_nya~>`, `<cot>`, `<draft_notes>`, etc.)
     * from historical assistant messages before sending them to the model, skipping fenced code
     * blocks, 4-space indented Markdown code blocks, inline backtick code spans, and any tags
     * explicitly protected via [protectedTags]. Blank-line normalization is restricted strictly to
     * deletion seams so untouched code blocks and prose keep their original whitespace verbatim.
     */
    fun stripHistoryThinkingBlocks(
        text: String,
        protectedTags: Set<String> = emptySet()
    ): String {
        if (text.isBlank() || !text.contains('<')) return text
        val normalizedProtected = if (protectedTags.isEmpty()) {
            emptySet()
        } else {
            protectedTags.mapTo(HashSet(protectedTags.size)) { it.lowercase() }
        }
        val indentedCodeRanges = mutableListOf<IntRange>()
        val fences = MarkdownCodeFences.blocks(
            content = text,
            onLazyQuoteLine = null,
            onIndentedCodeLine = { indentedCodeRanges += it }
        ).map { it.range }
        val blockCodeRanges = fences + indentedCodeRanges
        val inlineCodeRanges = findInlineCodeSpans(text, blockCodeRanges)
        val protectedRanges = blockCodeRanges + inlineCodeRanges

        val removals = historyThinkingBlockRegex.findAll(text)
            .filter { match -> match.groupValues[1].lowercase() !in normalizedProtected }
            .map { it.range }
            .filter { matchRange ->
                protectedRanges.none { code -> matchRange.first <= code.last && code.first <= matchRange.last }
            }
            .toList()
        if (removals.isEmpty()) return text

        val result = StringBuilder(text.length)
        var cursor = 0
        var lastRemovalEnd = -1
        for (removal in removals) {
            appendKeptSegment(result, text, cursor, removal.first, afterRemoval = lastRemovalEnd >= 0)
            cursor = removal.last + 1
            lastRemovalEnd = cursor
        }
        appendKeptSegment(result, text, cursor, text.length, afterRemoval = true)
        if (lastRemovalEnd == text.length || text.substring(lastRemovalEnd).isBlank()) {
            trimTrailingSeamBlankLines(result)
        }
        val cleaned = result.toString()
        return if (cleaned.isBlank()) text else cleaned
    }

    private fun appendKeptSegment(
        target: StringBuilder,
        source: String,
        start: Int,
        end: Int,
        afterRemoval: Boolean
    ) {
        if (start >= end) return
        if (!afterRemoval) {
            target.append(source, start, end)
            return
        }
        var sliceStart = start
        if (target.isEmpty() || target.toString().isBlank()) {
            // Leading thinking block(s) removed: drop trailing horizontal space on the tag's own
            // line and any following whitespace-only lines without stripping indentation on the
            // first surviving non-blank line (e.g. 4-space indented Markdown code).
            target.setLength(0)
            while (sliceStart < end && (source[sliceStart] == ' ' || source[sliceStart] == '\t')) {
                sliceStart++
            }
            while (sliceStart < end) {
                val nlIdx = source.indexOf('\n', sliceStart).let { if (it < 0 || it >= end) end else it }
                val lineBlank = (sliceStart until nlIdx).all { source[it] == ' ' || source[it] == '\t' || source[it] == '\r' }
                if (lineBlank && nlIdx < end) {
                    sliceStart = nlIdx + 1
                } else {
                    break
                }
            }
            target.append(source, sliceStart, end)
            return
        }
        // Only normalize newlines strictly across the deletion seam without touching internal whitespace.
        var trailingNl = 0
        var scanBack = target.length - 1
        while (scanBack >= 0 && (target[scanBack] == ' ' || target[scanBack] == '\t' || target[scanBack] == '\r' || target[scanBack] == '\n')) {
            if (target[scanBack] == '\n') trailingNl++
            scanBack--
        }
        val trailingBlankStart = scanBack + 1

        var leadingNl = 0
        var scanFwd = sliceStart
        var lastConsumedNlEnd = sliceStart
        while (scanFwd < end) {
            val ch = source[scanFwd]
            if (ch == '\n') {
                leadingNl++
                scanFwd++
                lastConsumedNlEnd = scanFwd
            } else if (ch == ' ' || ch == '\t' || ch == '\r') {
                scanFwd++
            } else {
                break
            }
        }
        val totalNl = trailingNl + leadingNl
        if (totalNl > 2 && lastConsumedNlEnd > sliceStart) {
            target.setLength(trailingBlankStart)
            target.append("\n\n")
            target.append(source, lastConsumedNlEnd, end)
        } else if (totalNl > 2) {
            target.setLength(trailingBlankStart)
            target.append("\n\n")
            target.append(source, sliceStart, end)
        } else {
            target.append(source, sliceStart, end)
        }
    }

    private fun trimTrailingSeamBlankLines(target: StringBuilder) {
        var idx = target.length - 1
        while (idx >= 0 && (target[idx] == '\n' || target[idx] == '\r' || target[idx] == ' ' || target[idx] == '\t')) {
            idx--
        }
        target.setLength(idx + 1)
    }

    internal fun findInlineCodeSpans(text: String, blockCodeRanges: List<IntRange>): List<IntRange> {
        if (!text.contains('`')) return emptyList()
        val spans = mutableListOf<IntRange>()
        var i = 0
        val n = text.length
        while (i < n) {
            val block = blockCodeRanges.firstOrNull { i in it }
            if (block != null) {
                i = block.last + 1
                continue
            }
            if (text[i] != '`') {
                i++
                continue
            }
            val openStart = i
            while (i < n && text[i] == '`') i++
            val tickCount = i - openStart
            var j = i
            var matchedEnd = -1
            while (j < n) {
                val innerBlock = blockCodeRanges.firstOrNull { j in it }
                if (innerBlock != null) break
                // CommonMark inline code spans cannot cross a blank line (paragraph break).
                if (text[j] == '\n') {
                    var k = j + 1
                    while (k < n && (text[k] == ' ' || text[k] == '\t' || text[k] == '\r')) k++
                    if (k < n && text[k] == '\n') break
                }
                if (text[j] == '`') {
                    val closeStart = j
                    while (j < n && text[j] == '`') j++
                    if (j - closeStart == tickCount) {
                        matchedEnd = j - 1
                        break
                    }
                } else {
                    j++
                }
            }
            if (matchedEnd >= 0) {
                spans += openStart..matchedEnd
                i = matchedEnd + 1
            }
        }
        return spans
    }

    fun requirePersistableAssistantBody(body: String): String {
        check(body.isNotBlank()) { "模型未返回可用正文" }
        return body
    }
}
