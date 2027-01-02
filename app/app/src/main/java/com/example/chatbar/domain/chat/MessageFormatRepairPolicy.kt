package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ActionOptionsFormat
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageFormatRepairNotice
import com.example.chatbar.data.local.entity.MessageFormatRepairNoticeKind
import com.example.chatbar.domain.prompt.AiTaskRefusalPolicy
import com.example.chatbar.domain.prompt.PromptTemplates

object MessageFormatRepairPolicy {
    private val leadingThinkingTagNames = listOf(
        "think", "thinking", "thought", "cot", "reasoning",
        "thought_process", "draft_notes", "draft", "思考", "推演"
    )
    private val leadingThinkingTagSet = leadingThinkingTagNames.toSet()
    private val tagOpenRegex = Regex("<([a-zA-Z_\\u4e00-\\u9fff]+)(?=[\\s>])")

    internal data class LeadingThinkingSplit(
        val visibleText: String,
        val holdingUncertainPrefix: Boolean,
        val visibleStartOffset: Int = 0,
        val sawThinkingContent: Boolean = false
    )

    /**
     * Collects thinking-like tag names already present in [originalContent] or [formatCard]
     * so legitimate authored/format-required blocks (such as `<draft>...</draft>` or `<think>`
     * examples) are never stripped during repair.
     */
    fun protectedThinkingTags(originalContent: String, formatCard: String? = null): Set<String> {
        val result = mutableSetOf<String>()
        val trimmedOriginal = originalContent.trimStart()
        if (trimmedOriginal.startsWith("<")) {
            tagOpenRegex.find(trimmedOriginal)?.takeIf { it.range.first == 0 }?.let { match ->
                val tag = match.groupValues[1].lowercase()
                if (tag in leadingThinkingTagSet) result += tag
            }
        }
        if (!formatCard.isNullOrBlank() && formatCard.contains('<')) {
            for (match in tagOpenRegex.findAll(formatCard)) {
                val tag = match.groupValues[1].lowercase()
                if (tag in leadingThinkingTagSet) result += tag
            }
        }
        return result
    }

    /**
     * Splits leading inline thinking blocks emitted at the start of a repair response while
     * leaving body content and code-fenced examples untouched. When [finished] is false, an
     * ambiguous tag prefix such as `<thi` is buffered instead of emitted prematurely.
     */
    internal fun splitLeadingThinkingStream(
        accumulated: String,
        protectedTags: Set<String> = emptySet(),
        finished: Boolean = false
    ): LeadingThinkingSplit {
        if (accumulated.isEmpty()) return LeadingThinkingSplit("", holdingUncertainPrefix = false)
        val len = accumulated.length
        var cursor = 0
        var strippedAny = false
        while (cursor < len) {
            while (cursor < len && accumulated[cursor].isWhitespace()) cursor++
            if (cursor >= len) {
                return if (strippedAny) {
                    LeadingThinkingSplit(
                        visibleText = "",
                        holdingUncertainPrefix = false,
                        visibleStartOffset = len,
                        sawThinkingContent = true
                    )
                } else {
                    LeadingThinkingSplit(
                        visibleText = if (finished) accumulated else "",
                        holdingUncertainPrefix = !finished,
                        visibleStartOffset = if (finished) 0 else len,
                        sawThinkingContent = false
                    )
                }
            }
            if (accumulated[cursor] != '<') {
                val visibleStart = if (strippedAny) cursor else 0
                return LeadingThinkingSplit(
                    visibleText = accumulated.substring(visibleStart),
                    holdingUncertainPrefix = false,
                    visibleStartOffset = visibleStart,
                    sawThinkingContent = strippedAny
                )
            }
            val closeAngle = accumulated.indexOf('>', cursor + 1)
            if (closeAngle < 0) {
                val partial = accumulated.substring(cursor + 1)
                val couldBeThinkingTag = partial.isEmpty() || leadingThinkingTagNames.any { tag ->
                    tag !in protectedTags && (
                        tag.startsWith(partial, ignoreCase = true) ||
                            (partial.length > tag.length &&
                                partial.startsWith(tag, ignoreCase = true) &&
                                partial[tag.length].isWhitespace())
                        )
                }
                return if (couldBeThinkingTag) {
                    LeadingThinkingSplit(
                        visibleText = "",
                        holdingUncertainPrefix = !finished,
                        visibleStartOffset = len,
                        sawThinkingContent = strippedAny
                    )
                } else {
                    val visibleStart = if (strippedAny) cursor else 0
                    LeadingThinkingSplit(
                        visibleText = accumulated.substring(visibleStart),
                        holdingUncertainPrefix = false,
                        visibleStartOffset = visibleStart,
                        sawThinkingContent = strippedAny
                    )
                }
            }
            val header = accumulated.substring(cursor + 1, closeAngle)
            val nameEnd = header.indexOfFirst { it.isWhitespace() }.let { if (it < 0) header.length else it }
            val tagName = header.substring(0, nameEnd)
            val normalizedTag = tagName.lowercase()
            if (normalizedTag !in leadingThinkingTagSet || normalizedTag in protectedTags) {
                val visibleStart = if (strippedAny) cursor else 0
                return LeadingThinkingSplit(
                    visibleText = accumulated.substring(visibleStart),
                    holdingUncertainPrefix = false,
                    visibleStartOffset = visibleStart,
                    sawThinkingContent = strippedAny
                )
            }
            val closeToken = "</$tagName>"
            val closeIdx = accumulated.indexOf(closeToken, startIndex = closeAngle + 1, ignoreCase = true)
            if (closeIdx < 0) {
                // Inside an unclosed leading model thinking block.
                return LeadingThinkingSplit(
                    visibleText = "",
                    holdingUncertainPrefix = !finished,
                    visibleStartOffset = len,
                    sawThinkingContent = true
                )
            }
            cursor = closeIdx + closeToken.length
            strippedAny = true
        }
        return LeadingThinkingSplit(
            visibleText = "",
            holdingUncertainPrefix = false,
            visibleStartOffset = len,
            sawThinkingContent = strippedAny
        )
    }

    /**
     * Adjusts experimental-mode `game_content` [partLengths] after stripping [strippedPrefixLength]
     * leading characters (such as a leading `<think>...</think>` block) from [rawText].
     */
    internal fun adjustPartLengthsForStrippedPrefix(
        rawText: String,
        partLengths: List<Int>,
        strippedPrefixLength: Int
    ): List<Int> {
        if (partLengths.size <= 1 || strippedPrefixLength <= 0) return partLengths
        if (strippedPrefixLength >= rawText.length) return emptyList()
        var offset = 0
        val separators = mutableListOf<Int>()
        for ((index, length) in partLengths.withIndex()) {
            if (length < 0 || length > rawText.length - offset) return emptyList()
            offset += length
            if (index == partLengths.lastIndex) {
                if (offset != rawText.length) return emptyList()
            } else {
                if (rawText.getOrNull(offset) != '\n') return emptyList()
                separators += offset++
            }
        }
        val visibleLength = rawText.length - strippedPrefixLength
        val mappedSeparators = separators
            .filter { it >= strippedPrefixLength }
            .map { it - strippedPrefixLength }
        if (mappedSeparators.isEmpty()) return emptyList()
        return (listOf(-1) + mappedSeparators + visibleLength).zipWithNext { start, end -> end - start - 1 }
    }

    /**
     * Strips leading thinking blocks from interrupted experimental-mode multipart tool outputs
     * while preserving part boundaries for downstream echo removal.
     */
    internal fun stripLeadingThinkingFromMultipartParts(
        parts: List<String>,
        protectedTags: Set<String> = emptySet()
    ): List<String> {
        if (parts.isEmpty()) return emptyList()
        val joined = parts.joinToString("\n")
        val split = splitLeadingThinkingStream(joined, protectedTags, finished = false)
        if (split.holdingUncertainPrefix || split.visibleText.isEmpty()) return emptyList()
        if (split.visibleStartOffset <= 0) return parts
        val adjustedLengths = adjustPartLengthsForStrippedPrefix(
            rawText = joined,
            partLengths = parts.map(String::length),
            strippedPrefixLength = split.visibleStartOffset
        )
        if (adjustedLengths.isEmpty()) return listOf(split.visibleText)
        val result = mutableListOf<String>()
        var cursor = 0
        for (length in adjustedLengths) {
            result += split.visibleText.substring(cursor, cursor + length)
            cursor += length + 1
        }
        return result
    }

    /**
     * Strips leading inline reasoning tags (`<think>`, `<thinking>`, `<thought>`, `<cot>`, etc.)
     * emitted at the start of `content` by thinking models while preserving body text, code fences,
     * and any tags already present in [protectedTags].
     */
    fun stripModelThinkingBlocks(output: String, protectedTags: Set<String> = emptySet()): String {
        if (!output.contains('<')) return output
        return splitLeadingThinkingStream(output, protectedTags, finished = true).visibleText
            .trimStart('\r', '\n')
    }

    fun progressiveOverlay(
        original: String,
        repairedPrefix: String,
        protectedTags: Set<String> = emptySet()
    ): String {
        val split = splitLeadingThinkingStream(repairedPrefix, protectedTags, finished = false)
        if (split.holdingUncertainPrefix) return original
        val visiblePrefix = split.visibleText
        if (isPossibleUnchangedMarkerPrefix(visiblePrefix)) return original
        if (visiblePrefix.isEmpty()) return original
        val prefixLength = visiblePrefix.codePointCount()
        val originalLength = original.codePointCount()
        if (prefixLength >= originalLength) return visiblePrefix
        val suffixStart = original.offsetByCodePoints(0, prefixLength)
        return visiblePrefix + original.substring(suffixStart)
    }

    fun isUnchangedResult(
        modelOutput: String,
        protectedTags: Set<String> = emptySet()
    ): Boolean =
        stripModelThinkingBlocks(modelOutput, protectedTags).trim() == PromptTemplates.MESSAGE_FORMAT_REPAIR_UNCHANGED_MARKER

    /**
     * Checks that format repair preserves existing action options without falsely rejecting
     * purely typographical paired Markdown/whitespace/punctuation formatting tweaks inside option
     * text (e.g. `1. **去图书馆**` <-> `1. 去图书馆`). When [originalActions] is empty (no menu
     * or no reliably identifiable options), any newly introduced menu is rejected so repairs never
     * invent or replace options. When [originalLabels] is non-null (the original message already
     * contained a valid menu), each block's option labels must also match case-insensitively so
     * repairs cannot rewrite numbered labels (`1./2.`) into letters (`A)/B)`) and break existing
     * user choice references. Any wording, negation, number, arithmetic operator (`2*100`),
     * count, or order change is rejected.
     */
    fun preservesActionOptions(
        originalActions: List<List<String>>,
        candidateActions: List<List<String>>,
        originalLabels: List<List<String>>? = null,
        candidateLabels: List<List<String>>? = null,
    ): Boolean {
        if (originalActions.isEmpty()) return candidateActions.isEmpty()
        if (candidateActions.size != originalActions.size) return false
        val textsMatch = originalActions.zip(candidateActions).all { (origBlock, candBlock) ->
            origBlock.size == candBlock.size &&
                origBlock.zip(candBlock).all { (origOpt, candOpt) ->
                    actionOptionsEquivalent(origOpt, candOpt)
                }
        }
        if (!textsMatch) return false
        if (originalLabels != null) {
            if (candidateLabels == null || candidateLabels.size != originalLabels.size) return false
            val labelsMatch = originalLabels.zip(candidateLabels).all { (origBlock, candBlock) ->
                origBlock.size == candBlock.size &&
                    origBlock.zip(candBlock).all { (origLabel, candLabel) ->
                        origLabel.equals(candLabel, ignoreCase = true)
                    }
            }
            if (!labelsMatch) return false
        }
        return true
    }

    internal fun resolveStoppedRepairMessage(
        message: ChatMessage,
        originalContent: String,
        optionsFormat: ActionOptionsFormat?,
        cleaned: String,
        protectedTags: Set<String>,
        originalActions: List<List<String>>,
        originalValidLabels: List<List<String>>?,
    ): ChatMessage {
        val cleanedVisible = stripModelThinkingBlocks(
            output = cleaned,
            protectedTags = protectedTags
        )
        val isStandaloneRefusal = AiTaskRefusalPolicy.failure(
            content = cleanedVisible,
            finishReason = null,
            refused = false
        ) != null
        val mixedContent = if (isStandaloneRefusal) originalContent else {
            progressiveOverlay(
                original = originalContent,
                repairedPrefix = cleaned,
                protectedTags = protectedTags
            )
        }
        val stoppedCompleted = RoleplayActionOptionsPolicy.completeTrailingBlock(mixedContent, optionsFormat)
        val stoppedValidBlocks = RoleplayActionOptionsPolicy.blocksBeforeRepair(stoppedCompleted, optionsFormat)
        val stoppedCandidateActions = stoppedValidBlocks
            .map { block -> block.options.map { it.text } }
            .ifEmpty { RoleplayActionOptionsPolicy.recoverableActionOptionBlocks(stoppedCompleted, optionsFormat) }
        val stoppedCandidateLabels = stoppedValidBlocks
            .takeIf { it.isNotEmpty() }
            ?.map { block -> block.options.map { it.label } }
        val safeContent = mixedContent.takeIf {
            preservesActionOptions(
                originalActions = originalActions,
                candidateActions = stoppedCandidateActions,
                originalLabels = originalValidLabels,
                candidateLabels = stoppedCandidateLabels
            )
        } ?: originalContent
        return afterStoppedRepair(message, safeContent)
    }

    internal fun resolveCompletedRepairMessage(
        message: ChatMessage,
        originalContent: String,
        repairInput: String,
        optionsFormat: ActionOptionsFormat?,
        cleanedOutput: String,
        protectedTags: Set<String>,
        originalActions: List<List<String>>,
        originalValidLabels: List<List<String>>?,
        sawDone: Boolean,
    ): Pair<ChatMessage, Boolean> {
        val repaired = stripModelThinkingBlocks(
            output = cleanedOutput,
            protectedTags = protectedTags
        )
        check(sawDone && repaired.isNotBlank()) { "格式修复模型返回空结果" }
        val isUnchanged = isUnchangedResult(repaired, protectedTags)
        if (!isUnchanged) {
            val refusalFailure = AiTaskRefusalPolicy.failure(
                content = repaired,
                finishReason = null,
                refused = false
            )
            check(refusalFailure == null) { refusalFailure?.message ?: "模型拒绝了格式修复请求" }
        }
        val candidate = if (isUnchanged) repairInput
            else RoleplayActionOptionsPolicy.completeTrailingBlock(repaired, optionsFormat)
        val candidateBlocks = RoleplayActionOptionsPolicy.blocks(candidate, optionsFormat)
        val candidateActions = candidateBlocks.map { block -> block.options.map { it.text } }
        val candidateLabels = candidateBlocks
            .takeIf { it.isNotEmpty() }
            ?.map { block -> block.options.map { it.label } }
        check(
            candidate == repairInput ||
                preservesActionOptions(
                    originalActions = originalActions,
                    candidateActions = candidateActions,
                    originalLabels = originalValidLabels,
                    candidateLabels = candidateLabels
                )
        ) {
            "修复结果改动了行动选项，已保留原文"
        }
        val unchanged = candidate == originalContent
        val updated = if (unchanged) {
            afterUnchangedRepair(message)
        } else {
            replaceCurrentDisplayContent(
                message = message,
                replacement = candidate,
                notice = completedRepairNotice(originalContent, candidate)
            )
        }
        return updated to unchanged
    }

    private val inlineCodeRegex = Regex("`([^`\\r\\n]+)`")
    private val boldItalicStarRegex = Regex("\\*\\*\\*(?!\\s)((?:(?!\\*\\*\\*)[^\\r\\n])+?)(?<!\\s)\\*\\*\\*")
    private val boldStarRegex = Regex("\\*\\*(?!\\s)((?:(?!\\*\\*)[^\\r\\n])+?)(?<!\\s)\\*\\*")
    private val boldUnderscoreRegex = Regex("(?<![\\p{L}\\p{N}_])__(?!\\s)((?:(?!__)[^\\r\\n])+?)(?<!\\s)__(?![\\p{L}\\p{N}_])")
    private val italicStarRegex = Regex("(?<!\\*|\\d)\\*(?!\\*|\\s)([^*\\r\\n]+?)(?<!\\*|\\s)\\*(?!\\*|\\d)")
    private val italicUnderscoreRegex = Regex("(?<![\\p{L}\\p{N}_])_(?!_|\\s)([^_\\r\\n]+?)(?<!_|\\s)_(?![\\p{L}\\p{N}_])")

    private fun stripPairedMarkdownEmphasis(text: String): String {
        var current = text
        repeat(4) {
            val next = current
                .replace(inlineCodeRegex, "$1")
                .replace(boldItalicStarRegex, "$1")
                .replace(boldStarRegex, "$1")
                .replace(boldUnderscoreRegex, "$1")
                .replace(italicStarRegex, "$1")
                .replace(italicUnderscoreRegex, "$1")
            if (next == current) return current
            current = next
        }
        return current
    }

    internal fun normalizeActionOptionForComparison(text: String): String = stripPairedMarkdownEmphasis(text)
        .replace('（', '(')
        .replace('）', ')')
        .replace('：', ':')
        .replace('，', ',')
        .replace('。', '.')
        .replace('！', '!')
        .replace('？', '?')
        .replace('“', '"')
        .replace('”', '"')
        .replace('‘', '\'')
        .replace('’', '\'')
        .replace('\u3000', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.', '!')

    private fun actionOptionsEquivalent(original: String, candidate: String): Boolean {
        val normOrig = normalizeActionOptionForComparison(original)
        val normCand = normalizeActionOptionForComparison(candidate)
        return normOrig == normCand
    }

    fun completedRepairNotice(original: String, repaired: String): MessageFormatRepairNotice =
        MessageFormatRepairNotice(
            kind = MessageFormatRepairNoticeKind.APPLIED,
            targetContent = repaired,
            originalContent = original
        )

    fun replaceCurrentDisplayContent(
        message: ChatMessage,
        replacement: String,
        notice: MessageFormatRepairNotice? = applicableNotice(message),
        updatedAt: Long = System.currentTimeMillis()
    ): ChatMessage {
        val identity = MessageAlternativeVersionPolicy.identity(message.id, message.alternatives.size,
            message.alternativeVersionIds, message.currentAlternativeIndex, message.currentAlternativeVersionId)
        val alternatives = message.alternatives
        val updatedAlternatives = if (
            alternatives.isNotEmpty() && message.currentAlternativeIndex in alternatives.indices
        ) {
            alternatives.toMutableList().also { it[message.currentAlternativeIndex] = replacement }
        } else {
            alternatives
        }
        val updated = message.copy(
            alternativeVersionIds = identity.alternativeVersionIds,
            currentAlternativeVersionId = identity.currentAlternativeVersionId,
            content = replacement,
            alternatives = updatedAlternatives,
            updatedAt = updatedAt
        )
        return updateNotice(message, updated, notice)
    }

    fun applicableNotice(message: ChatMessage): MessageFormatRepairNotice? {
        val notices = message.repairNotices()
        if (notices.isEmpty()) return null
        val active = MessageAlternativeVersionPolicy.activeVersion(message)
        val versions = MessageAlternativeVersionPolicy.versions(message)
        return notices.firstOrNull { it.owner(versions) == active }
    }

    internal fun retainVersionNotices(previous: ChatMessage, updated: ChatMessage): ChatMessage =
        updated.withNotices(validNoticesAfterChange(previous, updated))

    internal fun updateCurrentNotice(message: ChatMessage, notice: MessageFormatRepairNotice?): ChatMessage =
        updateNotice(message, message, notice)

    /** A successful no-op clears the current candidate's failure while retaining valid recovery data. */
    internal fun afterUnchangedRepair(message: ChatMessage): ChatMessage =
        updateCurrentNotice(message, applicableNotice(message)?.takeIf { it.originalContent != null }?.withoutAttemptError())

    internal fun afterStoppedRepair(message: ChatMessage, partialContent: String): ChatMessage {
        if (partialContent == message.displayContent) return message
        return replaceCurrentDisplayContent(
            message = message,
            replacement = partialContent,
            notice = MessageFormatRepairNotice(
                kind = MessageFormatRepairNoticeKind.STOPPED,
                originalContent = message.displayContent,
                targetContent = partialContent
            )
        )
    }

    private fun updateNotice(
        previous: ChatMessage,
        updated: ChatMessage,
        notice: MessageFormatRepairNotice?
    ): ChatMessage {
        val activeId = MessageAlternativeVersionPolicy.activeVersionId(updated)
        val otherNotices = validNoticesAfterChange(previous, updated).filterNot { it.versionId == activeId }
        return updated.withNotices(listOfNotNull(notice?.copy(versionId = activeId)) + otherNotices)
    }

    private fun validNoticesAfterChange(previous: ChatMessage, updated: ChatMessage): List<MessageFormatRepairNotice> {
        val notices = previous.repairNotices()
        if (notices.isEmpty()) return emptyList()
        val previousVersions = MessageAlternativeVersionPolicy.versions(previous)
        val updatedVersions = MessageAlternativeVersionPolicy.versions(updated).associateBy { it.id }
        return notices.mapNotNull { notice ->
            val owner = notice.owner(previousVersions) ?: return@mapNotNull null
            notice.copy(versionId = owner.id).takeIf { updatedVersions[owner.id]?.content == owner.content }
        }.distinctBy { it.versionId }
    }

    private fun ChatMessage.repairNotices(): List<MessageFormatRepairNotice> =
        listOfNotNull(formatRepairNotice) + otherFormatRepairNotices

    private fun ChatMessage.withNotices(notices: List<MessageFormatRepairNotice>): ChatMessage =
        copy(formatRepairNotice = notices.firstOrNull(), otherFormatRepairNotices = notices.drop(1))

    private fun MessageFormatRepairNotice.owner(versions: List<MessageVersionSnapshot>): MessageVersionSnapshot? {
        val checkpoint = if (restored) originalContent else targetContent
        return versions.singleOrNull { it.content == checkpoint && (versionId == null || it.id == versionId) }
    }

    internal fun inactiveRecoveryNotice(message: ChatMessage): MessageFormatRepairNotice? {
        val notices = message.repairNotices()
        if (notices.isEmpty()) return null
        val versions = MessageAlternativeVersionPolicy.versions(message)
        val activeId = MessageAlternativeVersionPolicy.activeVersionId(message)
        return notices.firstOrNull { notice ->
            notice.originalContent != null && notice.owner(versions)?.id?.let { it != activeId } == true
        }
    }

    /** Attach the latest request error without replacing the selected version's recovery pair. */
    fun failedAttemptNotice(message: ChatMessage, error: String): MessageFormatRepairNotice =
        applicableNotice(message)?.takeIf { it.originalContent != null }?.copy(errorMessage = error)
            ?: MessageFormatRepairNotice(
                kind = MessageFormatRepairNoticeKind.ERROR,
                targetContent = message.displayContent,
                errorMessage = error,
                versionId = MessageAlternativeVersionPolicy.activeVersionId(message)
            )

    private fun MessageFormatRepairNotice.withoutAttemptError(): MessageFormatRepairNotice = copy(
        kind = if (kind == MessageFormatRepairNoticeKind.ERROR) MessageFormatRepairNoticeKind.APPLIED else kind,
        errorMessage = null
    )

    fun recoverableNotice(message: ChatMessage): MessageFormatRepairNotice? =
        applicableNotice(message)?.takeIf { it.originalContent != null && !it.restored }

    fun restoreOriginal(message: ChatMessage, updatedAt: Long = System.currentTimeMillis()): ChatMessage? {
        val notice = recoverableNotice(message) ?: return null
        val original = checkNotNull(notice.originalContent)
        return replaceCurrentDisplayContent(
            message = message,
            replacement = original,
            notice = notice.withoutAttemptError().copy(restored = true),
            updatedAt = updatedAt
        )
    }

    fun redoRepair(message: ChatMessage, updatedAt: Long = System.currentTimeMillis()): ChatMessage? {
        val notice = applicableNotice(message)?.takeIf { it.restored } ?: return null
        return replaceCurrentDisplayContent(message, notice.targetContent, notice.withoutAttemptError().copy(restored = false), updatedAt)
    }

    private fun isPossibleUnchangedMarkerPrefix(outputPrefix: String): Boolean {
        val marker = PromptTemplates.MESSAGE_FORMAT_REPAIR_UNCHANGED_MARKER
        val trimmedStart = outputPrefix.trimStart()
        if (trimmedStart.isEmpty() || marker.startsWith(trimmedStart)) return true
        if (!trimmedStart.startsWith(marker)) return false
        return trimmedStart.removePrefix(marker).isBlank()
    }
}

private fun String.codePointCount(): Int = codePointCount(0, length)
