package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.entity.SpeakerTagRename

enum class RoleplaySegmentKind {
    NARRATION,
    DIALOGUE,
    THOUGHT,
    STATUS
}

data class RoleplayTextSegment(
    val kind: RoleplaySegmentKind,
    val rawText: String,
    val displayText: String,
    val start: Int,
    val endExclusive: Int,
    val speakerName: String? = null,
    val statusDefaultExpanded: Boolean = false
)

data class RoleplaySegmentEditOutcome(
    val message: ChatMessage?,
    val deleteMemoryForMessage: Boolean
)

private class VisibleRoleplayText(
    val text: String,
    val rawIndexes: IntArray
) {
    val literalCode = NarrativeHistoryEcho.roleplayLiteralCodeRanges(text)
    val dashFenceText = if (literalCode.isEmpty()) text else {
        val masked = text.toCharArray()
        // Delimiter matching needs the original line boundaries and character offsets.
        for (range in literalCode) {
            for (index in range) {
                if (!masked[index].isWhitespace()) masked[index] = '\uFFFC'
            }
        }
        String(masked)
    }
    val longDashRanges by lazy(LazyThreadSafetyMode.NONE) {
        findLongDashWrappedRanges(dashFenceText, 0, dashFenceText.length)
    }
}

private data class VisibleRange(
    val start: Int,
    val endExclusive: Int
)

private data class RoleplaySpeakerPrefix(
    val start: Int,
    val speakerName: String?
)

internal val roleplayDialogueMarkerPattern =
    Regex("(?<![!！])[\\[［]([^\\]］]+)[\\]］](?:[(（]([^\\)）]*)[)）])?")
private val markdownCodeIndent = Regex(" {4}| {0,3}\t")

fun parseRoleplayTextSegments(content: String): List<RoleplayTextSegment> =
    parseRoleplayTextSegments(content, visibleRoleplayText(content))

private fun parseRoleplayTextSegments(content: String, visible: VisibleRoleplayText): List<RoleplayTextSegment> {
    if (visible.text.isBlank()) return emptyList()
    val segments = splitCodeFenceSegments(visible)
        .flatMap { segment ->
            if (segment.kind == RoleplaySegmentKind.STATUS) {
                listOf(segment)
            } else {
                splitDashFenceSegments(segment, visible)
            }
        }
        .flatMap { segment ->
            if (segment.kind == RoleplaySegmentKind.STATUS) {
                listOf(segment)
            } else {
                splitLongDashNarrationSegments(segment, visible)
            }
        }
        .flatMap { segment ->
            if (segment.kind == RoleplaySegmentKind.STATUS || isLongDashWrappedSegment(segment, visible)) {
                listOf(segment)
            } else {
                splitRoleplayMarkers(content, segment, visible)
            }
        }
        .filter { it.rawText.isNotBlank() || it.displayText.isNotBlank() }
    return attachRoleplaySpeakerPrefixes(content, segments, visible, visible.literalCode)
}

/** Raw boundaries reused by read-only action projections; never edit message storage here. */
fun roleplayLongDashRawRanges(content: String): List<IntRange> {
    val visible = visibleRoleplayText(content)
    return findLongDashWrappedRanges(visible.text, 0, visible.text.length).mapNotNull { range ->
        if (range.start >= range.endExclusive || range.endExclusive > visible.rawIndexes.size) null
        else visible.rawIndexes[range.start]..visible.rawIndexes[range.endExclusive - 1]
    }
}

fun stripRoleplaySpeakerMarkers(content: String): String =
    transformRoleplayProse(content) { roleplaySpeakerMarkerPattern.replace(it, "") }

internal inline fun transformRoleplayProse(content: String, transform: (String) -> String): String {
    val literalCode = NarrativeHistoryEcho.roleplayLiteralCodeRanges(content)
    if (literalCode.isEmpty()) return transform(content)
    return buildString(content.length) {
        var cursor = 0
        for (range in literalCode) {
            append(transform(content.substring(cursor, range.first)))
            append(content, range.first, range.last + 1)
            cursor = range.last + 1
        }
        append(transform(content.substring(cursor)))
    }
}

/** 移除状态栏与横线包裹的选项块，保留叙事、对白、心理和人物标记。 */
fun stripRoleplayStatusSegments(
    content: String,
    preserving: List<IntRange> = emptyList(),
    removing: List<IntRange> = emptyList(),
): String {
    val excludedRanges = historyRemovalRanges(
        excludedRoleplayRawRanges(content).map { it.start until it.endExclusive }, preserving, removing,
    )
    if (excludedRanges.isEmpty()) return content
    return excludedRanges
        .asReversed()
        .fold(content) { text, range ->
            text.removeRange(range.first, range.last + 1)
        }
        .let(::cleanupAfterRoleplayStatusDeletion)
}

fun renameRoleplaySpeakerMarkers(
    content: String,
    renames: List<SpeakerTagRename>
): String {
    if (renames.isEmpty() || content.isEmpty()) return content
    return roleplaySpeakerMarkerPattern.replace(content) { match ->
        val currentName = match.groupValues[1].trim()
        val rename = renames.firstOrNull { item ->
            item.oldName.trim().equals(currentName, ignoreCase = true)
        } ?: return@replace match.value
        "<n=\"${rename.newName.trim()}\"/>"
    }
}

fun roleplayImageBlockId(messageId: String, imageIndex: Int): String =
    "$messageId::image::$imageIndex"

fun roleplayTextBlockId(messageId: String, segmentIndex: Int): String =
    "$messageId::text::$segmentIndex"

fun roleplayLegacyTextBlockId(messageId: String): String =
    "$messageId::text::legacy"

fun roleplayVoiceBlockId(messageId: String, voiceId: String): String =
    "$messageId::voice::$voiceId"

fun roleplayBlockMessageId(blockId: String): String =
    blockId.substringBefore("::")

fun roleplayScreenshotBlockIds(
    message: ChatMessage,
    assistantSegmentedBubblesEnabled: Boolean = true,
    voiceIds: List<String> = emptyList()
): List<String> {
    if (message.role != MessageRole.USER && message.role != MessageRole.ASSISTANT) return emptyList()
    val ids = mutableListOf<String>()
    message.images.forEachIndexed { index, _ -> ids += roleplayImageBlockId(message.id, index) }
    if (message.role == MessageRole.ASSISTANT && assistantSegmentedBubblesEnabled) {
        parseRoleplayTextSegments(message.displayContent).forEachIndexed { index, _ ->
            ids += roleplayTextBlockId(message.id, index)
        }
    } else if (message.displayContent.isNotBlank()) {
        ids += roleplayLegacyTextBlockId(message.id)
    }
    voiceIds.forEach { voiceId -> ids += roleplayVoiceBlockId(message.id, voiceId) }
    return ids
}

fun roleplayMessageContainsBlock(
    message: ChatMessage,
    blockId: String,
    assistantSegmentedBubblesEnabled: Boolean = true,
    voiceIds: List<String> = emptyList()
): Boolean =
    blockId in roleplayScreenshotBlockIds(message, assistantSegmentedBubblesEnabled, voiceIds)

fun replaceRoleplaySegmentContent(
    content: String,
    start: Int,
    endExclusive: Int,
    replacement: String
): String {
    val safeStart = start.coerceIn(0, content.length)
    val safeEnd = endExclusive.coerceIn(safeStart, content.length)
    val updated = content.substring(0, safeStart) + replacement + content.substring(safeEnd)
    return if (replacement.isBlank()) cleanupAfterRoleplaySegmentDeletion(updated) else updated
}

fun cleanupAfterRoleplaySegmentDeletion(content: String): String =
    collapseRoleplayWhitespace(content).trim()

private fun collapseRoleplayWhitespace(content: String): String =
    content
        .replace(Regex("[ \t]+\n"), "\n")
        .replace(Regex("\n{3,}"), "\n\n")

private fun cleanupAfterRoleplayStatusDeletion(content: String): String {
    val literalCode = NarrativeHistoryEcho.roleplayLiteralCodeRanges(content)
    if (literalCode.isEmpty()) return cleanupAfterRoleplaySegmentDeletion(content)
    return buildString(content.length) {
        var cursor = 0
        for (range in literalCode) {
            val prose = collapseRoleplayWhitespace(content.substring(cursor, range.first))
            append(if (cursor == 0) prose.trimStart() else prose)
            append(content, range.first, range.last + 1)
            cursor = range.last + 1
        }
        append(collapseRoleplayWhitespace(content.substring(cursor)).trimEnd())
    }
}

fun editRoleplayMessageSegment(
    message: ChatMessage,
    start: Int,
    endExclusive: Int,
    replacement: String,
    updatedAt: Long = System.currentTimeMillis()
): RoleplaySegmentEditOutcome {
    val updatedContent = replaceRoleplaySegmentContent(
        content = message.displayContent,
        start = start,
        endExclusive = endExclusive,
        replacement = replacement
    )
    val hasImages = message.images.isNotEmpty() || message.generatedImageMetadata.isNotEmpty()
    if (updatedContent.isBlank() && !hasImages) {
        return RoleplaySegmentEditOutcome(
            message = MessageAlternativeVersionPolicy.remove(message, MessageAlternativeVersionPolicy.activeVersionId(message), updatedAt),
            deleteMemoryForMessage = false
        )
    }
    if (updatedContent.isBlank() && message.displayContent.isNotBlank() && message.role == MessageRole.ASSISTANT) {
        val retained = MessageAlternativeVersionPolicy.remove(message, MessageAlternativeVersionPolicy.activeVersionId(message), updatedAt)
        return RoleplaySegmentEditOutcome(
            message = retained ?: MessageAlternativeVersionPolicy.normalize(message).copy(
                content = "",
                alternatives = emptyList(),
                alternativeVersionIds = emptyList(),
                currentAlternativeIndex = 0,
                currentAlternativeVersionId = MessageAlternativeVersionPolicy.newVersionId(message),
                alternativeNarrativeModes = emptyList(),
                formatRepairNotice = null,
                otherFormatRepairNotices = emptyList(),
                updatedAt = updatedAt
            ),
            deleteMemoryForMessage = retained == null
        )
    }
    return RoleplaySegmentEditOutcome(
        message = MessageAlternativeVersionPolicy.editCurrentContent(
            message = message,
            content = updatedContent,
            updatedAt = updatedAt
        ),
        deleteMemoryForMessage = updatedContent.isBlank()
    )
}

internal fun stripRoleplayHiddenComments(content: String): String {
    if ("<!--" !in content) return content
    return buildString(content.length) {
        forEachVisibleRoleplayRange(content) { start, end -> append(content, start, end) }
    }
}

private fun visibleRoleplayText(content: String): VisibleRoleplayText {
    val result = StringBuilder(content.length)
    val indexes = mutableListOf<Int>()
    forEachVisibleRoleplayRange(content) { start, end ->
        for (index in start until end) {
            result.append(content[index])
            indexes += index
        }
    }
    return VisibleRoleplayText(result.toString(), indexes.toIntArray())
}

private inline fun forEachVisibleRoleplayRange(content: String, appendRange: (Int, Int) -> Unit) {
    var cursor = 0
    for (comment in NarrativeHistoryEcho.hiddenHtmlCommentRanges(content)) {
        val open = comment.first
        val closedAt = comment.last + 1
        val lineStart = content.lastIndexOf('\n', open - 1).let { if (it < 0) 0 else it + 1 }
        val openerStartsLine = content.substring(lineStart, open).all(::isHorizontalWhitespace)
        var afterCloseLineEnd = closedAt
        while (afterCloseLineEnd < content.length && isHorizontalWhitespace(content[afterCloseLineEnd])) {
            afterCloseLineEnd++
        }
        val closesLine = afterCloseLineEnd >= content.length || content[afterCloseLineEnd] == '\n'
        val standaloneBlock = openerStartsLine && closesLine

        appendRange(cursor, if (standaloneBlock) lineStart else open)
        cursor = when {
            !standaloneBlock || afterCloseLineEnd == content.length -> closedAt
            // A preceding paragraph would absorb this indented block if the separator vanished.
            markdownCodeIndent.matchAt(content, afterCloseLineEnd + 1) != null -> afterCloseLineEnd
            else -> afterCloseLineEnd + 1
        }
    }
    appendRange(cursor, content.length)
}

private fun splitCodeFenceSegments(visible: VisibleRoleplayText): List<RoleplayTextSegment> {
    val marker = "```"
    fun findMarker(start: Int): Int {
        var markerStart = visible.text.indexOf(marker, start)
        for (span in visible.literalCode) {
            if (markerStart < span.first) break
            if (markerStart in span) markerStart = visible.text.indexOf(marker, span.last + 1)
        }
        return markerStart
    }
    val segments = mutableListOf<RoleplayTextSegment>()
    var cursor = 0
    while (cursor < visible.text.length) {
        val open = findMarker(cursor)
        if (open < 0) {
            addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, cursor, visible.text.length)
            break
        }
        addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, cursor, open)
        val headerEnd = visible.text.indexOf('\n', open + marker.length)
        val bodyStart = if (headerEnd >= 0) headerEnd + 1 else open + marker.length
        val close = findMarker(bodyStart)
        if (close < 0) {
            addTextSegment(segments, visible, RoleplaySegmentKind.STATUS, open, visible.text.length)
            break
        }
        addStatusSegment(segments, visible, open, close + marker.length, bodyStart, close)
        cursor = close + marker.length
    }
    return segments
}

private val dashFencePattern = Regex("(?m)^[ \t]*---[ \t]*$")
private const val actionOptionsTitle = "**【行动选项】**"
private val actionOptionsHeading = Regex(" {0,3}${Regex.escape(actionOptionsTitle)}[ \\t]*")
private val numberedActionOption = Regex(" {0,3}([1-9][0-9]{0,8})\\.(?:[ \\t]+|(?=\\*\\*))\\S.*")
private val bulletedActionOption = Regex(" {0,3}([-+*])[ \\t]+\\S.*")
private val actionListBoundary = Regex("(?m)^ {0,3}([-—―─－]{3,})[ \\t]*$")

private fun matchesNumberedActionOption(line: String, ordinal: Int): Boolean =
    numberedActionOption.matchEntire(line)?.groupValues?.get(1) == ordinal.toString()

private fun String.isActionListDelimiter(): Boolean =
    this == "---" || isNotEmpty() && length >= minLongWrapperDashCount(first()) && all { it == first() }

private fun actionBullet(line: String): String? = bulletedActionOption.matchEntire(line)?.groupValues?.get(1)

private data class ActionListPrefix(val choices: Int, val consumed: Int)

private fun numberedActionPrefix(lines: List<String>, allowsContinuation: Boolean): ActionListPrefix {
    var count = 0
    var contentIndent = Int.MAX_VALUE
    for ((index, line) in lines.withIndex()) {
        if (matchesNumberedActionOption(line, count + 1)) {
            count++
            val afterPeriod = line.indexOf('.') + 1
            val padding = line.substring(afterPeriod).takeWhile { it == ' ' }
            contentIndent = if (padding.isEmpty()) Int.MAX_VALUE else afterPeriod + padding.length
        } else if (!allowsContinuation || line.takeWhile { it == ' ' }.length < contentIndent ||
            numberedActionOption.matches(line.trimStart())
        ) return ActionListPrefix(count, index)
    }
    return ActionListPrefix(count, lines.size)
}

/** Paired dashes need an actual choice list. Legacy long delimiters require ordered choices. */
internal fun roleplayListedActionRanges(text: String): Sequence<IntRange> =
    actionListBoundary.findAll(text)
        .filter { it.groupValues[1].isActionListDelimiter() }
        .zipWithNext()
        .mapNotNull { (opening, closing) ->
            val delimiter = opening.groupValues[1]
            if (delimiter != closing.groupValues[1]) return@mapNotNull null
            val lines = text.subSequence(opening.range.last + 1, closing.range.first)
                .lineSequence().filter { it.isNotBlank() }.toList()
            val hasHeading = lines.firstOrNull()?.let(actionOptionsHeading::matches) == true
            val options = if (hasHeading) lines.drop(1) else lines
            val minimumOptions = if (hasHeading) 1 else 2
            val bullet = options.firstOrNull()?.takeIf { delimiter == "---" }?.let(::actionBullet)
            val listed = if (bullet == null) {
                val prefix = numberedActionPrefix(options, allowsContinuation = hasHeading && delimiter == "---")
                prefix.consumed == options.size && prefix.choices >= minimumOptions
            } else {
                options.size >= minimumOptions && options.all { actionBullet(it) == bullet }
            }
            if (listed) opening.range.first..closing.range.last else null
        }

private fun splitDashFenceSegments(
    segment: RoleplayTextSegment,
    visible: VisibleRoleplayText
): List<RoleplayTextSegment> {
    val offset = segmentVisibleStart(segment, visible)
    val text = visible.dashFenceText.substring(offset, segmentVisibleEnd(segment, visible))
    val matches = dashFencePattern.findAll(text).toList()
    if (matches.size < 2) return listOf(segment)

    val segments = mutableListOf<RoleplayTextSegment>()
    var cursor = 0
    var index = 0
    while (index < matches.size) {
        val fence = matches[index]
        if (index % 2 == 0) {
            addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, offset + cursor, offset + fence.range.first)
            cursor = fence.range.last + 1
        } else {
            val bodyStart = offset + cursor
            val bodyEnd = offset + fence.range.first
            val blockStart = offset + matches[index - 1].range.first
            val blockEnd = offset + fence.range.last + 1
            addStatusSegment(
                segments = segments,
                visible = visible,
                blockStart = blockStart,
                blockEnd = blockEnd,
                bodyStart = bodyStart,
                bodyEnd = bodyEnd,
                defaultExpanded = true
            )
            cursor = fence.range.last + 1
        }
        index++
    }
    if (cursor < text.length) {
        if (matches.size % 2 == 1) {
            val blockStart = offset + matches.last().range.first
            addStatusSegment(
                segments = segments,
                visible = visible,
                blockStart = blockStart,
                blockEnd = offset + text.length,
                bodyStart = offset + cursor,
                bodyEnd = offset + text.length,
                defaultExpanded = true
            )
        } else {
            addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, offset + cursor, offset + text.length)
        }
    }
    return segments.ifEmpty { listOf(segment) }
}

private fun splitLongDashNarrationSegments(
    segment: RoleplayTextSegment,
    visible: VisibleRoleplayText
): List<RoleplayTextSegment> {
    val start = segmentVisibleStart(segment, visible)
    val end = segmentVisibleEnd(segment, visible)
    // 先按完整消息识别包裹区，再投影到当前片段。否则删除包裹区前一个片段后，
    // 上游分段边界变化可能让相同横线块失去保护，内部 Markdown 链接被拆成对白。
    val ranges = visible.longDashRanges.filter { range -> range.start >= start && range.endExclusive <= end }
    if (ranges.isEmpty()) return listOf(segment)

    val segments = mutableListOf<RoleplayTextSegment>()
    var cursor = start
    ranges.forEach { range ->
        addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, cursor, range.start)
        addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, range.start, range.endExclusive)
        cursor = range.endExclusive
    }
    addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, cursor, end)
    return segments.ifEmpty { listOf(segment) }
}

private fun excludedRoleplayRawRanges(content: String): List<VisibleRange> {
    if (content.isBlank()) return emptyList()
    val visible = visibleRoleplayText(content)
    val ranges = parseRoleplayTextSegments(content, visible)
        .asSequence()
        .filter { segment -> segment.kind == RoleplaySegmentKind.STATUS }
        .map { segment -> VisibleRange(segment.start, segment.endExclusive) }
        .toMutableList()
    visible.longDashRanges.forEach { range ->
        val rawStart = visible.rawIndexes.getOrNull(range.start) ?: return@forEach
        val rawEnd = (visible.rawIndexes.getOrNull(range.endExclusive - 1) ?: return@forEach) + 1
        ranges += VisibleRange(rawStart, rawEnd)
    }
    return mergeVisibleRanges(ranges)
}

private fun mergeVisibleRanges(ranges: List<VisibleRange>): List<VisibleRange> {
    if (ranges.isEmpty()) return emptyList()
    val merged = mutableListOf<VisibleRange>()
    ranges.sortedBy { range -> range.start }.forEach { range ->
        val previous = merged.lastOrNull()
        if (previous == null || range.start > previous.endExclusive) {
            merged += range
        } else {
            merged[merged.lastIndex] = VisibleRange(
                start = previous.start,
                endExclusive = maxOf(previous.endExclusive, range.endExclusive)
            )
        }
    }
    return merged
}

private const val annotatedActionLabel = "（横线为选项包裹格式，必须完整输出）"
private const val annotatedActionDashCount = 22
internal val annotatedRoleplayActionOpening = "—".repeat(annotatedActionDashCount) + annotatedActionLabel
private val annotatedActionBoundary = Regex(
    "(?m)^ {0,3}(—{$annotatedActionDashCount}$annotatedActionLabel|" +
        "$annotatedActionLabel—{$annotatedActionDashCount})[ \\t]*(?=\\r?\\n|\\z)",
)
private val annotatedActionBodyStart = Regex(
    "(?:[ \\t]*\\r?\\n)*${actionOptionsHeading.pattern}\\r?\\n" +
        "(?:[ \\t]*\\r?\\n)* {0,3}1\\.[ \\t]*\\S",
)

/** Match the partial opening only when the active format card established this option block. */
internal fun isPendingAnnotatedRoleplayActionOpening(text: String): Boolean {
    val line = text.lineSequence().first()
    val opening = line.trim()
    if (opening.isEmpty()) return false
    if (opening != annotatedRoleplayActionOpening) {
        return line.length == text.length && annotatedRoleplayActionOpening.startsWith(opening)
    }

    val heading = text.substring(line.length).trimStart().trimEnd(' ', '\t')
    return actionOptionsTitle.startsWith(heading)
}

/** Recognize a received option suffix before its closing delimiter arrives. */
internal fun isPendingRoleplayActionSuffix(text: String): Boolean {
    val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
    val opening = lines.firstOrNull() ?: return false
    val annotated = annotatedActionBoundary.matchEntire(opening)
        ?.groupValues?.get(1)?.startsWith('—') == true
    val delimiter = actionListBoundary.matchEntire(opening)?.groupValues?.get(1)
    if (!annotated && delimiter?.isActionListDelimiter() != true) return false
    val hasHeading = lines.getOrNull(1)?.let(actionOptionsHeading::matches) == true
    if (annotated && !hasHeading) return false

    // Without either the annotated delimiter or an exact heading, require two ordered choices.
    val minimumOptions = when {
        annotated -> 0
        hasHeading -> 1
        else -> 2
    }
    val options = lines.drop(if (hasHeading) 2 else 1)
    val bullet = options.firstOrNull()?.takeIf { delimiter == "---" }?.let(::actionBullet)
    val prefix = if (bullet == null) {
        numberedActionPrefix(options, allowsContinuation = hasHeading && delimiter == "---")
    } else {
        val count = options.takeWhile { actionBullet(it) == bullet }.size
        ActionListPrefix(count, count)
    }
    if (prefix.choices < minimumOptions) return false
    if (prefix.consumed == options.size) return true
    if (prefix.consumed != options.lastIndex) return false
    val lastCharacter = text.trimEnd(' ', '\t').lastOrNull()
    if (lastCharacter == '\n' || lastCharacter == '\r') return false

    val line = options.last()
    val content = line.trimStart(' ')
    if (line.length - content.length > 3) return false
    val closing = if (annotated) annotatedActionLabel + "—".repeat(annotatedActionDashCount) else requireNotNull(delimiter)
    if (closing.startsWith(content)) return true
    if (bullet != null) return content.trimEnd(' ', '\t') == bullet
    val ordinal = prefix.choices + 1
    val marker = "$ordinal."
    if (marker.startsWith(content)) return true
    if (!content.startsWith(marker)) return false
    val partialBody = content.substring(marker.length).trim(' ', '\t')
    return partialBody.length <= 2 && partialBody.all { it == '*' }
}

/** The labeled option block in the bundled roleplay preset has mirrored, exact delimiters. */
internal fun roleplayAnnotatedActionRanges(text: String): List<IntRange> {
    if (annotatedActionLabel !in text) return emptyList()
    return buildList {
        var opening: Int? = null
        for (boundary in annotatedActionBoundary.findAll(text)) {
            if (boundary.groupValues[1].startsWith('—')) {
                opening = null
                val lineEnd = boundary.range.last + 1
                val newline = if (text.getOrNull(lineEnd) == '\r') lineEnd + 1 else lineEnd
                if (text.getOrNull(newline) == '\n' && annotatedActionBodyStart.matchAt(text, newline + 1) != null) {
                    opening = boundary.range.first
                }
            } else {
                val start = opening ?: continue
                add(start..boundary.range.last)
                opening = null
            }
        }
    }
}

private fun findLongDashWrappedRanges(text: String, start: Int, end: Int): List<VisibleRange> {
    val ranges = mutableListOf<VisibleRange>()
    val annotatedActions = roleplayAnnotatedActionRanges(text)
        .filter { range -> range.first >= start && range.last < end }
        .associateBy { it.first }
    var lineStart = start
    while (lineStart < end) {
        val annotated = annotatedActions[lineStart]
        if (annotated != null) {
            val endExclusive = annotated.last + 1
            ranges += VisibleRange(annotated.first, endExclusive)
            lineStart = nextLineStart(endExclusive, end)
            continue
        }
        val lineEnd = text.indexOf('\n', lineStart).takeIf { it >= 0 && it < end } ?: end
        val sameLineRanges = findSameLineLongDashWrappedRanges(text, lineStart, lineEnd)
        if (sameLineRanges.isNotEmpty()) {
            ranges += sameLineRanges
            lineStart = nextLineStart(lineEnd, end)
            continue
        }

        val lineOnlyOpen = lineOnlyLongDashRun(text, lineStart, lineEnd)
        val openLine = lineOnlyOpen ?: trailingLongDashRun(text, lineStart, lineEnd)
        if (openLine != null) {
            val blockStart = if (lineOnlyOpen != null) lineStart else openLine.start
            var searchLineStart = nextLineStart(lineEnd, end)
            var foundClose = false
            while (searchLineStart < end) {
                val searchLineEnd = text.indexOf('\n', searchLineStart).takeIf { it >= 0 && it < end } ?: end
                val closeLine = lineOnlyLongDashRun(text, searchLineStart, searchLineEnd)
                if (closeLine != null && hasLongDashWrappedBody(text, lineEnd, searchLineStart)) {
                    ranges += VisibleRange(blockStart, searchLineEnd)
                    lineStart = nextLineStart(searchLineEnd, end)
                    foundClose = true
                    break
                }
                searchLineStart = nextLineStart(searchLineEnd, end)
            }
            if (foundClose) continue
            if (hasLongDashWrappedBody(text, lineEnd, end)) {
                ranges += VisibleRange(blockStart, end)
                lineStart = end
                continue
            }
        }

        lineStart = nextLineStart(lineEnd, end)
    }
    return ranges
}

private fun findSameLineLongDashWrappedRanges(
    text: String,
    lineStart: Int,
    lineEnd: Int
): List<VisibleRange> {
    val ranges = mutableListOf<VisibleRange>()
    var cursor = lineStart
    while (cursor < lineEnd) {
        val open = nextLongDashRun(text, cursor, lineEnd) ?: break
        var close = nextLongDashRun(text, open.endExclusive, lineEnd)
        var found = false
        while (close != null) {
            if (hasLongDashWrappedBody(text, open.endExclusive, close.start)) {
                ranges += VisibleRange(open.start, close.endExclusive)
                cursor = close.endExclusive
                found = true
                break
            }
            close = nextLongDashRun(text, close.endExclusive, lineEnd)
        }
        if (!found) cursor = open.endExclusive
    }
    return ranges
}

private fun lineOnlyLongDashRun(text: String, lineStart: Int, lineEnd: Int): VisibleRange? {
    var start = lineStart
    while (start < lineEnd && isHorizontalWhitespace(text[start])) {
        start++
    }
    var end = lineEnd
    while (end > start && isHorizontalWhitespace(text[end - 1])) {
        end--
    }
    val run = nextLongDashRun(text, start, end) ?: return null
    return if (run.start == start && run.endExclusive == end) run else null
}

private fun trailingLongDashRun(text: String, lineStart: Int, lineEnd: Int): VisibleRange? {
    var end = lineEnd
    while (end > lineStart && isHorizontalWhitespace(text[end - 1])) end--
    if (end <= lineStart || !isLongWrapperDash(text[end - 1])) return null
    var start = end - 1
    while (start > lineStart && isLongWrapperDash(text[start - 1])) start--
    return if (end - start >= minLongWrapperDashCount(text[start])) {
        VisibleRange(start, end)
    } else {
        null
    }
}

private fun nextLineStart(lineEnd: Int, end: Int): Int =
    if (lineEnd < end) lineEnd + 1 else end

private fun nextLongDashRun(text: String, start: Int, end: Int): VisibleRange? {
    var cursor = start
    while (cursor < end) {
        if (!isLongWrapperDash(text[cursor])) {
            cursor++
            continue
        }
        val runStart = cursor
        while (cursor < end && isLongWrapperDash(text[cursor])) {
            cursor++
        }
        if (cursor - runStart >= minLongWrapperDashCount(text[runStart])) {
            return VisibleRange(runStart, cursor)
        }
    }
    return null
}

private fun hasLongDashWrappedBody(text: String, start: Int, end: Int): Boolean {
    if (end <= start) return false
    return text.substring(start, end).any { !it.isWhitespace() && !isLongWrapperDash(it) }
}

private fun isLongDashWrappedSegment(segment: RoleplayTextSegment, visible: VisibleRoleplayText): Boolean {
    val trimmed = visible.dashFenceText.substring(
        segmentVisibleStart(segment, visible),
        segmentVisibleEnd(segment, visible)
    ).trim()
    val range = findLongDashWrappedRanges(trimmed, 0, trimmed.length).singleOrNull() ?: return false
    return range.start == 0 && range.endExclusive == trimmed.length
}

private fun splitRoleplayMarkers(
    content: String,
    segment: RoleplayTextSegment,
    visible: VisibleRoleplayText,
): List<RoleplayTextSegment> {
    val literalCode = visible.literalCode
    val start = segmentVisibleStart(segment, visible)
    val end = segmentVisibleEnd(segment, visible)
    val segments = mutableListOf<RoleplayTextSegment>()
    var cursor = start
    while (cursor < end) {
        val nextDialogue = findNextDialogueOpen(visible.text, cursor, end, literalCode)
        val thoughtSearchEnd = if (nextDialogue >= 0) nextDialogue else end
        val nextThought = findNextThoughtOpen(content, visible, cursor, thoughtSearchEnd)
        val next = if (nextThought >= 0) nextThought else nextDialogue
        if (next < 0) {
            addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, cursor, end)
            break
        }
        addTextSegment(segments, visible, RoleplaySegmentKind.NARRATION, cursor, next)
        if (next == nextDialogue) {
            val close = findDialogueClose(visible.text, next, end, literalCode)
            val segmentEnd = if (close >= 0) close else end
            addTextSegment(segments, visible, RoleplaySegmentKind.DIALOGUE, next, segmentEnd)
            cursor = segmentEnd
        } else {
            val segmentEnd = findThoughtClose(visible.text, next, end, literalCode)
            addTextSegment(segments, visible, RoleplaySegmentKind.THOUGHT, next, segmentEnd)
            cursor = segmentEnd
        }
    }
    return segments.ifEmpty { listOf(segment) }
}

private fun addTextSegment(
    segments: MutableList<RoleplayTextSegment>,
    visible: VisibleRoleplayText,
    kind: RoleplaySegmentKind,
    start: Int,
    endExclusive: Int
) {
    if (endExclusive <= start) return
    val rawStart = visible.rawIndexes.getOrNull(start) ?: return
    val rawEnd = (visible.rawIndexes.getOrNull(endExclusive - 1) ?: return) + 1
    val rawText = rawText(visible, start, endExclusive)
    if (rawText.isBlank()) return
    segments += RoleplayTextSegment(
        kind = kind,
        rawText = rawText,
        displayText = rawText,
        start = rawStart,
        endExclusive = rawEnd
    )
}

private fun addStatusSegment(
    segments: MutableList<RoleplayTextSegment>,
    visible: VisibleRoleplayText,
    blockStart: Int,
    blockEnd: Int,
    bodyStart: Int,
    bodyEnd: Int,
    defaultExpanded: Boolean = false
) {
    if (blockEnd <= blockStart) return
    val rawStart = visible.rawIndexes.getOrNull(blockStart) ?: return
    val rawEnd = (visible.rawIndexes.getOrNull(blockEnd - 1) ?: return) + 1
    val body = visible.text.substring(bodyStart.coerceAtMost(bodyEnd), bodyEnd.coerceAtLeast(bodyStart)).trim()
    val rawText = rawText(visible, blockStart, blockEnd)
    if (rawText.isBlank() && body.isBlank()) return
    segments += RoleplayTextSegment(
        kind = RoleplaySegmentKind.STATUS,
        rawText = rawText,
        displayText = body,
        start = rawStart,
        endExclusive = rawEnd,
        statusDefaultExpanded = defaultExpanded
    )
}

private fun rawText(visible: VisibleRoleplayText, start: Int, endExclusive: Int): String =
    visible.text.substring(start, endExclusive)

private fun segmentVisibleStart(segment: RoleplayTextSegment, visible: VisibleRoleplayText): Int =
    visible.rawIndexes.indexOf(segment.start).takeIf { it >= 0 } ?: 0

private fun segmentVisibleEnd(segment: RoleplayTextSegment, visible: VisibleRoleplayText): Int =
    visible.rawIndexes.indexOf(segment.endExclusive - 1).takeIf { it >= 0 }?.plus(1) ?: visible.text.length

internal fun roleplaySpokenDialogueRanges(
    text: String,
    nonProse: List<IntRange>,
    includeUnclosed: Boolean,
    historyClosingPositions: List<Int>,
    isEscaped: (Int) -> Boolean,
): List<IntRange> = buildList {
    var cursor = 0
    while (cursor < text.length) {
        val open = findNextDialogueOpen(text, cursor, text.length, nonProse, isEscaped)
        if (open < 0) break
        val lineStart = maxOf(text.lastIndexOf('\n', open - 1), text.lastIndexOf('\r', open - 1)) + 1
        val speaker = findRoleplaySpeakerPrefix(text, open, lineStart)?.takeIf { prefix ->
            !isEscaped(prefix.start) && nonProse.none { prefix.start in it }
        }
        val close = findDialogueClose(text, open, text.length, nonProse, isEscaped)
        val balanced = open until close
        if (close > 0 && (speaker != null || isDialogueParenthesisClose(text[close - 1]) ||
                historyClosingPositions.any { it in balanced })) {
            add(balanced)
            cursor = close
        } else if (close < 0 && speaker != null && includeUnclosed) {
            add(open until text.length)
            break
        } else {
            cursor = open + 1
        }
    }
}

private fun findNextDialogueOpen(
    text: String,
    start: Int,
    end: Int,
    literalCode: List<IntRange>,
    isEscaped: ((Int) -> Boolean)? = null,
): Int {
    var index = start
    while (index < end) {
        if (
            isDialogueBracketOpen(text[index]) &&
            (index == 0 || !isImageMarkerPrefix(text[index - 1])) && literalCode.none { index in it } &&
            isEscaped?.invoke(index) != true
        ) {
            return index
        }
        index++
    }
    return -1
}

private fun findDialogueClose(
    text: String,
    open: Int,
    end: Int,
    literalCode: List<IntRange>,
    isEscaped: ((Int) -> Boolean)? = null,
): Int {
    var bracketClose = open + 1
    while (bracketClose < end && (!isDialogueBracketClose(text[bracketClose]) ||
            literalCode.any { bracketClose in it } || isEscaped?.invoke(bracketClose) == true)
    ) {
        bracketClose++
    }
    if (bracketClose >= end) return -1
    if (bracketClose + 1 >= end || !isDialogueParenthesisOpen(text[bracketClose + 1])) {
        return bracketClose + 1
    }
    var parenthesisClose = bracketClose + 2
    while (parenthesisClose < end && (!isDialogueParenthesisClose(text[parenthesisClose]) ||
            literalCode.any { parenthesisClose in it } || isEscaped?.invoke(parenthesisClose) == true)
    ) {
        parenthesisClose++
    }
    return if (parenthesisClose < end) parenthesisClose + 1 else bracketClose + 1
}

private fun findNextThoughtOpen(content: String, visible: VisibleRoleplayText, start: Int, end: Int): Int {
    for (index in start until end) {
        val char = visible.text[index]
        if (!isThoughtBracketOpen(char) || visible.literalCode.any { index in it }) continue
        if (char == '『') return index

        // 「 和 ｢ 也用于普通引用，必须直接标注角色名，不能沿用上一段的角色。
        val prefix = findRoleplaySpeakerPrefix(content, visible.rawIndexes[index], visible.rawIndexes[start])
            ?: continue
        if (prefix.speakerName.isNullOrBlank()) continue
        val marker = visible.rawIndexes.binarySearch(prefix.start)
        if (marker >= 0 && visible.literalCode.none { marker in it }) return index
    }
    return -1
}

private fun findThoughtClose(text: String, open: Int, end: Int, literalCode: List<IntRange>): Int {
    var index = open + 1
    while (index < end) {
        if (isThoughtBracketClose(text[index]) && literalCode.none { index in it }) return index + 1
        index++
    }
    return end
}

private fun isDialogueBracketOpen(char: Char): Boolean =
    char == '[' || char == '［'

private fun isDialogueBracketClose(char: Char): Boolean =
    char == ']' || char == '］'

private fun isDialogueParenthesisOpen(char: Char): Boolean =
    char == '(' || char == '（'

private fun isDialogueParenthesisClose(char: Char): Boolean =
    char == ')' || char == '）'

private fun isImageMarkerPrefix(char: Char): Boolean =
    char == '!' || char == '！'

private fun isThoughtBracketOpen(char: Char): Boolean =
    char == '『' || char == '「' || char == '｢'

private fun isThoughtBracketClose(char: Char): Boolean =
    char == '』' || char == '」' || char == '｣'

private fun attachRoleplaySpeakerPrefixes(
    content: String,
    segments: List<RoleplayTextSegment>,
    visible: VisibleRoleplayText,
    literalCode: List<IntRange>,
): List<RoleplayTextSegment> {
    val result = mutableListOf<RoleplayTextSegment>()
    val eligibleRawIndexes = visible.rawIndexes.toHashSet()
    for (range in literalCode) {
        for (index in range) eligibleRawIndexes.remove(visible.rawIndexes[index])
    }
    var lastSpeakerName: String? = null
    var pendingSpeakerPrefix: RoleplaySpeakerPrefix? = null
    segments.forEach { segment ->
        if (segment.kind != RoleplaySegmentKind.DIALOGUE && segment.kind != RoleplaySegmentKind.THOUGHT) {
            result += segment
            if (segment.kind == RoleplaySegmentKind.NARRATION && !isLongDashWrappedSegment(segment, visible)) {
                findLastRoleplaySpeakerPrefix(
                    content = content,
                    start = segment.start,
                    endExclusive = segment.endExclusive,
                    eligibleRawIndexes = eligibleRawIndexes
                )?.let { prefix ->
                    pendingSpeakerPrefix?.let { pending ->
                        hideRoleplaySpeakerMarkerInNarration(result, pending)
                    }
                    pendingSpeakerPrefix = prefix
                }
            }
            return@forEach
        }

        val directPrefix = findRoleplaySpeakerPrefix(content, segment.start)?.takeIf { it.start in eligibleRawIndexes }
        val prefix = directPrefix ?: pendingSpeakerPrefix
        if (prefix == null) {
            result += segment.copy(speakerName = lastSpeakerName)
            return@forEach
        }

        if (directPrefix != null) {
            val previous = result.lastOrNull()
            if (previous?.kind == RoleplaySegmentKind.NARRATION && previous.endExclusive == segment.start) {
                val removedLength = segment.start - prefix.start
                val trimmedRaw = previous.rawText.dropLast(removedLength.coerceAtMost(previous.rawText.length))
                val trimmedDisplay = previous.displayText.dropLast(removedLength.coerceAtMost(previous.displayText.length))
                result.removeAt(result.lastIndex)
                if (trimmedRaw.isNotBlank() || trimmedDisplay.isNotBlank()) {
                    result += previous.copy(
                        rawText = trimmedRaw,
                        displayText = trimmedDisplay,
                        endExclusive = prefix.start
                    )
                }
            }
        } else {
            hideRoleplaySpeakerMarkerInNarration(result, prefix)
        }

        result += segment.copy(
            rawText = if (directPrefix != null) content.substring(prefix.start, segment.endExclusive) else segment.rawText,
            start = if (directPrefix != null) prefix.start else segment.start,
            speakerName = prefix.speakerName
        )
        prefix.speakerName
            ?.takeIf(String::isNotEmpty)
            ?.let { lastSpeakerName = it }
        pendingSpeakerPrefix = null
    }
    return result
}

private fun hideRoleplaySpeakerMarkerInNarration(
    segments: MutableList<RoleplayTextSegment>,
    prefix: RoleplaySpeakerPrefix
) {
    val index = segments.indexOfLast { segment ->
        segment.kind == RoleplaySegmentKind.NARRATION &&
            prefix.start in segment.start until segment.endExclusive
    }
    if (index < 0) return
    val segment = segments[index]
    segments[index] = segment.copy(displayText = stripRoleplaySpeakerMarkers(segment.displayText))
}

private fun findLastRoleplaySpeakerPrefix(
    content: String,
    start: Int,
    endExclusive: Int,
    eligibleRawIndexes: Set<Int>
): RoleplaySpeakerPrefix? {
    val safeStart = start.coerceIn(0, content.length)
    val safeEnd = endExclusive.coerceIn(safeStart, content.length)
    val match = roleplaySpeakerMarkerPattern
        .findAll(content.substring(safeStart, safeEnd))
        .lastOrNull { match -> safeStart + match.range.first in eligibleRawIndexes }
        ?: return null
    return RoleplaySpeakerPrefix(
        start = safeStart + match.range.first,
        speakerName = match.groupValues[1].trim()
    )
}

private fun findRoleplaySpeakerPrefix(content: String, segmentStart: Int, minimumStart: Int = 0): RoleplaySpeakerPrefix? {
    var markerEnd = segmentStart.coerceIn(0, content.length)
    while (markerEnd > minimumStart && content[markerEnd - 1].isWhitespace()) markerEnd--
    if (markerEnd <= minimumStart || content[markerEnd - 1] !in ">＞") return null

    val match = roleplaySpeakerMarkerPattern.findAll(content.substring(minimumStart, markerEnd)).lastOrNull()
        ?: return null
    if (match.range.last + 1 != markerEnd - minimumStart) return null
    return RoleplaySpeakerPrefix(
        start = minimumStart + match.range.first,
        speakerName = match.groupValues[1].trim()
    )
}

private fun isHorizontalWhitespace(char: Char): Boolean =
    char == ' ' || char == '\t' || char == '\r'

private fun isLongWrapperDash(char: Char): Boolean =
    char == '-' || char == '\u2014' || char == '\u2015' || char == '\u2500' || char == '\uFF0D'

private fun minLongWrapperDashCount(char: Char): Int =
    if (char == '-') LONG_WRAPPER_MIN_ASCII_DASHES else LONG_WRAPPER_MIN_WIDE_DASHES

private const val LONG_WRAPPER_MIN_ASCII_DASHES = 6
private const val LONG_WRAPPER_MIN_WIDE_DASHES = 4
private val roleplaySpeakerMarkerPattern = Regex(
    pattern = "[<＜]\\s*[nｎ]\\s*[=＝]\\s*[\"“”＂]([^\\r\\n\"“”＂]*?)[\"“”＂]\\s*[/／]?\\s*[>＞]",
    option = RegexOption.IGNORE_CASE
)
