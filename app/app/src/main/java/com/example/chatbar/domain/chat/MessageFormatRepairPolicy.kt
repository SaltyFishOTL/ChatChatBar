package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageFormatRepairNotice
import com.example.chatbar.data.local.entity.MessageFormatRepairNoticeKind
import com.example.chatbar.domain.prompt.PromptTemplates

object MessageFormatRepairPolicy {
    private val closedThinkingBlockRegex = Regex(
        pattern = "<(think|thinking|thought|cot|reasoning|thought_process|draft_notes|draft|思考|推演)>([\\s\\S]*?)</\\1>",
        options = setOf(RegexOption.IGNORE_CASE)
    )
    private val unclosedLeadingThinkingRegex = Regex(
        pattern = "^\\s*<(think|thinking|thought|cot|reasoning|thought_process|draft_notes|draft|思考|推演)>([\\s\\S]*)$",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    /**
     * Strips inline reasoning tags (`<think>`, `<thinking>`, `<thought>`, `<cot>`, etc.) emitted
     * inside `content` by some thinking models so they never pollute repaired text or break
     * unchanged-marker checks.
     */
    fun stripModelThinkingBlocks(output: String): String {
        if (!output.contains('<')) return output
        val withoutClosed = closedThinkingBlockRegex.replace(output, "")
        val withoutUnclosed = unclosedLeadingThinkingRegex.replace(withoutClosed, "")
        return withoutUnclosed.trimStart('\r', '\n')
    }

    fun progressiveOverlay(original: String, repairedPrefix: String): String {
        val visiblePrefix = stripModelThinkingBlocks(repairedPrefix)
        if (isPossibleUnchangedMarkerPrefix(visiblePrefix)) return original
        if (visiblePrefix.isEmpty()) return original
        val prefixLength = visiblePrefix.codePointCount()
        val originalLength = original.codePointCount()
        if (prefixLength >= originalLength) return visiblePrefix
        val suffixStart = original.offsetByCodePoints(0, prefixLength)
        return visiblePrefix + original.substring(suffixStart)
    }

    fun isUnchangedResult(modelOutput: String): Boolean =
        stripModelThinkingBlocks(modelOutput).trim() == PromptTemplates.MESSAGE_FORMAT_REPAIR_UNCHANGED_MARKER

    /**
     * Checks that format repair preserves existing action options without falsely rejecting:
     * 1. Repairs that fix a previously malformed/unparseable action-options block (`originalActions` empty).
     * 2. Harmless Markdown/whitespace/punctuation formatting tweaks inside option text
     *    (e.g. `1. **去图书馆**` <-> `1. 去图书馆`) or minor character-level wording polish.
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
        if (normOrig == normCand) return true
        if (normOrig.isEmpty() || normCand.isEmpty()) return false
        val lcs = longestCommonSubsequenceLength(normOrig, normCand)
        return (2.0 * lcs) / (normOrig.length + normCand.length) >= ACTION_OPTION_SIMILARITY_THRESHOLD
    }

    private fun longestCommonSubsequenceLength(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        var prev = IntArray(b.length + 1)
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            val ai = a[i - 1]
            for (j in 1..b.length) {
                curr[j] = if (ai == b[j - 1]) prev[j - 1] + 1 else maxOf(prev[j], curr[j - 1])
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    private const val ACTION_OPTION_SIMILARITY_THRESHOLD = 0.70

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
