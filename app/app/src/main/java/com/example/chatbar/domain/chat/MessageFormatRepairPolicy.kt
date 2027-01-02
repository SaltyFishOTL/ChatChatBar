package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageFormatRepairNotice
import com.example.chatbar.data.local.entity.MessageFormatRepairNoticeKind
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
        val holdingUncertainPrefix: Boolean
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
                    LeadingThinkingSplit("", holdingUncertainPrefix = false)
                } else {
                    LeadingThinkingSplit(
                        visibleText = if (finished) accumulated else "",
                        holdingUncertainPrefix = !finished
                    )
                }
            }
            if (accumulated[cursor] != '<') {
                val visibleStart = if (strippedAny) cursor else 0
                return LeadingThinkingSplit(
                    visibleText = accumulated.substring(visibleStart),
                    holdingUncertainPrefix = false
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
                return if (couldBeThinkingTag && !finished) {
                    LeadingThinkingSplit("", holdingUncertainPrefix = true)
                } else {
                    val visibleStart = if (strippedAny) cursor else 0
                    LeadingThinkingSplit(accumulated.substring(visibleStart), holdingUncertainPrefix = false)
                }
            }
            val header = accumulated.substring(cursor + 1, closeAngle)
            val nameEnd = header.indexOfFirst { it.isWhitespace() }.let { if (it < 0) header.length else it }
            val tagName = header.substring(0, nameEnd)
            val normalizedTag = tagName.lowercase()
            if (normalizedTag !in leadingThinkingTagSet || normalizedTag in protectedTags) {
                val visibleStart = if (strippedAny) cursor else 0
                return LeadingThinkingSplit(accumulated.substring(visibleStart), holdingUncertainPrefix = false)
            }
            val closeToken = "</$tagName>"
            val closeIdx = accumulated.indexOf(closeToken, startIndex = closeAngle + 1, ignoreCase = true)
            if (closeIdx < 0) {
                // Inside an unclosed leading model thinking block.
                return LeadingThinkingSplit("", holdingUncertainPrefix = !finished)
            }
            cursor = closeIdx + closeToken.length
            strippedAny = true
        }
        return LeadingThinkingSplit("", holdingUncertainPrefix = false)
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
     * Checks that format repair preserves existing action options without falsely rejecting:
     * 1. Repairs that fix a previously malformed/unparseable action-options block (`originalActions` empty).
     * 2. Purely typographical Markdown/whitespace/punctuation formatting tweaks inside option text
     *    (e.g. `1. **去图书馆**` <-> `1. 去图书馆`). Any wording, negation, number, or order change
     *    is rejected.
     */
    fun preservesActionOptions(
        originalActions: List<List<String>>,
        candidateActions: List<List<String>>
    ): Boolean {
        if (originalActions.isEmpty()) return true
        if (candidateActions.size != originalActions.size) return false
        return originalActions.zip(candidateActions).all { (origBlock, candBlock) ->
            origBlock.size == candBlock.size &&
                origBlock.zip(candBlock).all { (origOpt, candOpt) ->
                    actionOptionsEquivalent(origOpt, candOpt)
                }
        }
    }

    internal fun normalizeActionOptionForComparison(text: String): String = text
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .replace("*", "")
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
