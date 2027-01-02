package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ActionOptionLabels
import com.example.chatbar.data.local.entity.ActionOptionsFormat
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageRole

/** Derived projection only; original replies, versions, status and user text are unchanged. */
data class RoleplayActionOption(val ordinal: Int, val text: String, val label: String = ordinal.toString())
data class RoleplayActionOptionsBlock(val range: IntRange, val options: List<RoleplayActionOption>)
data class ConfirmedActionChoice(val replyId: String, val text: String)

object RoleplayActionOptionsPolicy {
    val defaultFormat = ActionOptionsFormat()
    private val numbered = Regex("^([1-9][0-9]?)[.、)）][ \\t]*(.+)$")
    private val relaxedNumbered = Regex("^([1-9][0-9]?)[.、)）:：][ \\t]*(.+)$")
    private val circled = Regex("^([①②③④⑤⑥⑦⑧⑨⑩])[.、)）:：\\s]*(.+)$")
    private val circledChars = "①②③④⑤⑥⑦⑧⑨⑩"
    private val lettered = Regex("^([A-Ta-t])[.、)）][ \\t]*(.+)$")
    private val relaxedLettered = Regex("^([A-Ta-t])[.、)）:：][ \\t]*(.+)$")
    private val xmlOptionsBlock = Regex("<(options|choices|w2g)\\b[^>]*>([\\s\\S]*?)</\\1>", RegexOption.IGNORE_CASE)
    private val xmlOptionsOpenTag = Regex("<(options|choices|w2g)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val xmlOptionsCloseTag = Regex("</(?:options|choices|w2g)\\s*>", RegexOption.IGNORE_CASE)
    private val bulletOption = Regex("^[-*•·][ \\t]+(.+)$")
    private val markdownLink = Regex("!?\\[[^]]*]\\s*\\(|https?://", RegexOption.IGNORE_CASE)

    private data class FenceMarker(val run: String, val info: String) {
        fun isClosedBy(other: FenceMarker?): Boolean =
            other != null && other.info.isEmpty() && other.run.first() == run.first() &&
                other.run.length >= run.length
    }

    private fun rule(line: String): Boolean = line.trim().let {
        it.length >= 3 && it.all { char -> char in "-─━—" }
    }
    private fun fencedHeading(line: String): Boolean = line.trim()
        .trim('#', '*', ' ', '[', ']', '【', '】', ':', '：').lowercase() in
        setOf("行动选项", "可选行动", "行动选择", "action choices", "action options")

    private fun heading(line: String): Boolean = line.trim()
        .trim('#', '*', ' ', '[', ']', '【', '】', ':', '：', '>').lowercase() in
        setOf(
            "行动选项", "可选行动", "行动选择", "行动建议", "可选操作", "下一步", "选项",
            "action choices", "action options", "next actions", "choices", "options"
        )

    fun validationError(format: ActionOptionsFormat): String? {
        val opening = format.opening.trim()
        val closing = format.closing.trim()
        val title = format.heading.trim()
        if (opening.isEmpty() || closing.isEmpty()) return "请填写区块开头和结尾"
        if (listOf(format.opening, format.closing, format.heading).any { line ->
            line.length > 80 || line.any(Char::isISOControl)
        }) return "每个标记须为单行，最多 80 个字符"
        if (opening.startsWith('>') || closing.startsWith('>')) return "不能用引用行作为区块标记"
        if (title == opening || title == closing || fenceMarker(title) != null) {
            return "区块标题不能同时作为围栏或开头、结尾标记"
        }
        if ("```" in title) return "区块标题不能包含反引号围栏"
        val startFence = fenceMarker(opening)
        val endFence = fenceMarker(closing)
        if (startFence != null || endFence != null) {
            if (startFence == null || !startFence.isClosedBy(endFence) ||
                (startFence.run.startsWith('`') && '`' in startFence.info)
            ) return "代码围栏须使用同一种符号，结尾不得带文字且不能比开头短"
            if ("```" in startFence.info) return "代码围栏名称不能包含另一个围栏"
            if (startFence.info.isEmpty() && title.isEmpty()) return "没有名称的代码围栏须填写区块标题"
        } else if ("```" in opening || "```" in closing) {
            // The existing message parser also treats embedded backtick runs as code.
            return "反引号围栏须独立成行，不能嵌入普通标记"
        }
        if ((rule(opening) || rule(closing)) && title.isEmpty()) return "使用横线作为标记时，请填写区块标题"
        return null
    }

    fun blocks(content: String, format: ActionOptionsFormat? = null): List<RoleplayActionOptionsBlock> =
        parseBlocks(content, format, allowHeadingTypo = false)

    /** Format repair may fix a typo in a declared title while retaining the existing items. */
    fun blocksBeforeRepair(content: String, format: ActionOptionsFormat?): List<RoleplayActionOptionsBlock> =
        parseBlocks(content, format, allowHeadingTypo = true)

    private fun parseBlocks(
        content: String,
        format: ActionOptionsFormat?,
        allowHeadingTypo: Boolean,
    ): List<RoleplayActionOptionsBlock> {
        if (format != null && validationError(format) != null) return emptyList()
        if (content.isBlank()) return emptyList()
        val containerLines = mutableSetOf<Int>()
        val indentedCodeRanges = mutableListOf<IntRange>()
        val markdownFences = MarkdownCodeFences.blocks(
            content = content,
            onLazyQuoteLine = null,
            onIndentedCodeLine = { indentedCodeRanges += it },
            onContainerLine = { containerLines += it }
        )
        val declaresFence = format != null && fenceMarker(format.opening.trim()) != null
        val fenced = if (format == null || declaresFence) {
            markdownFences.mapNotNull { fence ->
                if (fence.topLevel) fencedBlock(content, fence.range, format, allowHeadingTypo) else null
            }
        } else emptyList()
        if (declaresFence) return fenced
        val blockCodeRanges = parseRoleplayTextSegments(content).filter {
            it.kind == RoleplaySegmentKind.STATUS && it.rawText.trimStart().startsWith("```")
        }.map { it.start until it.endExclusive } + markdownFences.map { it.range } + indentedCodeRanges
        val codeRanges = blockCodeRanges + ChatHistoryPromptPolicy.findInlineCodeSpans(content, blockCodeRanges)

        val literal = format ?: defaultFormat
        val ranges = literalRanges(content, literal, codeRanges, containerLines)
        val legacy = if (format == null) roleplayLongDashRawRanges(content) else emptyList()
        val plain = (ranges + legacy).distinct().mapNotNull { range ->
            if (range.first in containerLines || content.lastIndexOf('\n', range.last) + 1 in containerLines) return@mapNotNull null
            if (codeRanges.any { it.overlaps(range) }) return@mapNotNull null
            val lines = content.substring(range).lineSequence().filter(String::isNotBlank).toList()
            if (lines.size < 4) return@mapNotNull null
            if (isCodeIndented(lines.first()) || isCodeIndented(lines.last())) return@mapNotNull null
            val literalBoundary = lines.first().trim() == literal.opening.trim() &&
                lines.last().trim() == literal.closing.trim()
            if (!literalBoundary && (format != null || !rule(lines.first()) || !rule(lines.last()))) {
                return@mapNotNull null
            }
            val hasHeading = literal.heading.isNotBlank()
            if (hasHeading && !(if (format == null) heading(lines[1])
                else matchesDeclaredHeading(lines[1], literal.heading, allowHeadingTypo))
            ) {
                return@mapNotNull null
            }
            parseBlockItems(lines.subList(if (hasHeading) 2 else 1, lines.lastIndex), format)
                ?.let { RoleplayActionOptionsBlock(range, it) }
        }
        val xmlBlocks = if (format == null && content.contains('<')) {
            xmlOptionsBlock.findAll(content).mapNotNull { match ->
                val startLine = content.lastIndexOf('\n', match.range.first) + 1
                val endLine = content.lastIndexOf('\n', match.range.last) + 1
                if (startLine in containerLines || endLine in containerLines) return@mapNotNull null
                if (codeRanges.any { it.overlaps(match.range) }) return@mapNotNull null
                var bodyLines = match.groupValues[2].lineSequence().map(String::trim).filter(String::isNotBlank).toList()
                if (bodyLines.firstOrNull()?.let(::heading) == true) bodyLines = bodyLines.drop(1)
                parseBlockItems(bodyLines, null)?.let { RoleplayActionOptionsBlock(match.range, it) }
            }.toList()
        } else emptyList()
        return (plain + fenced + xmlBlocks).sortedBy { it.range.first }
    }

    private fun fencedBlock(
        content: String,
        sourceRange: IntRange,
        format: ActionOptionsFormat?,
        allowHeadingTypo: Boolean,
    ): RoleplayActionOptionsBlock? {
        // Only inspect the full top-level fence reported by the Markdown walker. An action
        // example inside an ordinary code fence is never considered separately.
        val range = if (content[sourceRange.last] == '\r') sourceRange.first until sourceRange.last else sourceRange
        val lines = content.substring(range).lines()
        if (lines.size < 4) return null
        val opening = lines.first().trim()
        val closing = lines.last().trim()
        val first = fenceMarker(opening) ?: return null
        if (isCodeIndented(lines.first()) || isCodeIndented(lines.last()) || !first.isClosedBy(fenceMarker(closing))) {
            return null
        }

        var body = lines.subList(1, lines.lastIndex).filter(String::isNotBlank)
        if (format != null) {
            if (opening != format.opening.trim() || closing != format.closing.trim()) return null
            if (format.heading.isNotBlank()) {
                if (!matchesDeclaredHeading(body.firstOrNull().orEmpty(), format.heading, allowHeadingTypo)) return null
                body = body.drop(1)
            }
        } else {
            // Keep the pre-existing Desktop convention. Ordinary fence languages such as
            // text, markdown and python do not turn their contents into actions.
            if (!first.run.startsWith('`') || (first.info.isNotEmpty() && !fencedHeading(first.info))) return null
            if (body.firstOrNull()?.let(::fencedHeading) == true) body = body.drop(1)
            else if (first.info.isEmpty()) return null
        }

        // A second fence inside an option would also change legacy speech segmentation.
        if (body.any { "```" in it }) return null
        val options = parseBlockItems(body, format) ?: return null
        return RoleplayActionOptionsBlock(range, options)
    }

    private fun parseBlockItems(
        lines: List<String>,
        format: ActionOptionsFormat?
    ): List<RoleplayActionOption>? {
        val parsed = parseItems(lines, format?.labels ?: defaultFormat.labels, allowRelaxedSyntax = format == null)
            ?: (if (format == null) parseItems(lines, ActionOptionLabels.LETTERS, allowRelaxedSyntax = true) else null)
        return parsed?.takeIf { options ->
            format != null || (options.map { it.text }.distinct().size == options.size && options.none {
                markdownLink.containsMatchIn(it.text) || "```" in it.text || '<' in it.text || '>' in it.text
            })
        }
    }

    private fun matchesDeclaredHeading(actual: String, expected: String, allowTypo: Boolean): Boolean {
        val value = actual.trim()
        val title = expected.trim()
        if (value == title) return true
        if (!allowTypo || title.length < 3 || value.length != title.length) return false
        val differing = title.indices.filter { title[it] != value[it] }
        return differing.size == 1 || (differing.size == 2 && differing[1] == differing[0] + 1 &&
            title[differing[0]] == value[differing[1]] && title[differing[1]] == value[differing[0]])
    }

    private fun fenceMarker(line: String): FenceMarker? {
        val mark = line.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
        val run = line.takeWhile { it == mark }.takeIf { it.length >= 3 } ?: return null
        return FenceMarker(run, line.substring(run.length).trim())
    }

    fun withoutExplicitOptions(content: String, format: ActionOptionsFormat? = null): String =
        textOutsideBlocks(content, blocks(content, format))

    private val bareChoice = Regex("([A-T]|[1-9][0-9]?|[①②③④⑤⑥⑦⑧⑨⑩])[.。]?", RegexOption.IGNORE_CASE)
    private val englishChoice = Regex(
        "(?:(?:please\\s+)?(?:select|choose|pick)\\s+)?(?:option|choice)\\s+([A-T]|[1-9][0-9]?|[①②③④⑤⑥⑦⑧⑨⑩])[.。]?",
        RegexOption.IGNORE_CASE,
    )
    private val chineseChoice = Regex("(?:(?:请)?选(?:择)?\\s*)?(?:第\\s*)?([1-9][0-9]?|[①②③④⑤⑥⑦⑧⑨⑩])\\s*(?:项|号)[.。]?")
    private val circledChoice = Regex("(?:(?:请)?选(?:择)?\\s*)?([①②③④⑤⑥⑦⑧⑨⑩])[.。]?")

    private fun normalizeChoiceLabel(raw: String): String {
        if (raw.length == 1) {
            val circledIdx = circledChars.indexOf(raw[0])
            if (circledIdx >= 0) return (circledIdx + 1).toString()
        }
        return raw
    }

    private fun confirmedChoiceLabel(userText: String): String? {
        val input = userText.trim()
        val matched = (bareChoice.matchEntire(input)
            ?: englishChoice.matchEntire(input)
            ?: chineseChoice.matchEntire(input)
            ?: circledChoice.matchEntire(input))
            ?.groupValues?.get(1)
            ?: return null
        return normalizeChoiceLabel(matched)
    }

    fun confirmedChoice(reply: ChatMessage, userText: String): ConfirmedActionChoice? =
        confirmedChoiceLabel(userText)?.let { confirmedChoiceForLabel(reply, it) }

    private fun confirmedChoiceForLabel(reply: ChatMessage, label: String): ConfirmedActionChoice? =
        uniqueChoiceText(reply.displayContent, reply.displayActionOptionsFormat, label)
            ?.let { ConfirmedActionChoice(reply.id, it) }

    private fun uniqueChoiceText(content: String, format: ActionOptionsFormat?, label: String): String? =
        blocks(content, format).singleOrNull()?.options
            ?.singleOrNull { it.label.equals(label, ignoreCase = true) }?.text

    /** Stable consecutive turns prove adjacency even when an automatic index loads a sparse window. */
    fun confirmedMemoryChoice(user: ChatMessage, messages: List<ChatMessage>): ConfirmedActionChoice? {
        if (user.role != MessageRole.USER || user.images.isNotEmpty()) return null
        val label = confirmedChoiceLabel(user.displayContent) ?: return null
        val order = user.sourceTurnOrder?.takeIf { it > 0 } ?: return null
        val isFirstInSource = messages.none {
            it.sessionId == user.sessionId && it.sourceTurnOrder == order &&
                it.role != MessageRole.SYSTEM && !it.isGeneratedImageOnlyReply() &&
                ChatMessage.TimelineComparator.compare(it, user) < 0
        }
        if (!isFirstInSource) return null
        val reply = messages.asSequence()
            .filter {
                it.sessionId == user.sessionId && it.sourceTurnOrder == order - 1 &&
                    it.role != MessageRole.SYSTEM && !it.isGeneratedImageOnlyReply()
            }
            .maxWithOrNull(ChatMessage.TimelineComparator)
            ?.takeIf { it.role == MessageRole.ASSISTANT } ?: return null
        // A persisted bare label carries no record of the assistant version it originally followed.
        if (reply.updatedAt > user.createdAt ||
            (reply.updatedAt == user.createdAt && reply.updatedAt != reply.createdAt)
        ) return null
        val choice = confirmedChoiceForLabel(reply, label) ?: return null
        return choice.takeIf {
            MessageAlternativeVersionPolicy.versions(reply).all { version ->
                uniqueChoiceText(version.content, version.actionOptionsFormat, label) == choice.text
            }
        }
    }

    fun preserveConfirmedUserChoice(sourceText: String, choice: ConfirmedActionChoice?): String =
        if (choice == null) sourceText else "$sourceText\n${choice.text}"

    private val chineseImageChoice = Regex(
        "^(?:(?:请(?:帮我)?|帮我)\\s*)?(?:画|绘制|生成)\\s*" +
            "(?:第\\s*([1-9][0-9]?|[一二三四五六七八九十]+)\\s*(?:项|条|个选项|个行动选项)|" +
            "(?:行动选项|选项)\\s*([A-Ta-t]))(?=$|\\s|[，。,.！!：:])",
    )
    private val englishImageChoice = Regex(
        "^(?:please\\s+)?(?:draw|illustrate|depict)\\s+(?:the\\s+)?(?:option|choice)\\s+" +
            "([A-T]|[1-9][0-9]?)(?=$|\\s|[,.!:])", RegexOption.IGNORE_CASE,
    )
    private val chineseOrdinals = "一 二 三 四 五 六 七 八 九 十 十一 十二 十三 十四 十五 十六 十七 十八 十九 二十".split(' ')

    fun imageScene(content: String, format: ActionOptionsFormat?, hint: String): String {
        val blocks = blocks(content, format)
        val scene = textOutsideBlocks(content, blocks)
        val trimmedHint = hint.trim()
        val label = chineseImageChoice.find(trimmedHint)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            ?: englishImageChoice.find(trimmedHint)?.groupValues?.get(1)
            ?: return scene
        val ordinal = label.toIntOrNull() ?: (chineseOrdinals.indexOf(label) + 1).takeIf { it > 0 }
        val selected = blocks.singleOrNull()?.options?.singleOrNull { option ->
            if (ordinal != null) option.ordinal == ordinal else option.label.equals(label, ignoreCase = true)
        } ?: return scene
        return listOf(scene.trimEnd(), selected.text).filter(String::isNotBlank).joinToString("\n")
    }

    /** Slice a presentation or speech fragment using its original source coordinates. */
    fun textOutsideBlocks(
        content: String,
        blocks: List<RoleplayActionOptionsBlock>,
        start: Int = 0,
        endExclusive: Int = content.length
    ): String = buildString {
        var cursor = start
        for (block in blocks) {
            if (block.range.last < cursor || block.range.first >= endExclusive) continue
            if (cursor < block.range.first) append(content, cursor, block.range.first)
            cursor = (block.range.last + 1).coerceAtMost(endExclusive)
        }
        if (cursor < endExclusive) append(content, cursor, endExclusive)
    }

    /** Only restore a missing closing line when the declared opener and every option are present. */
    fun completeTrailingBlock(content: String, format: ActionOptionsFormat?): String {
        val closing = (format ?: defaultFormat).closing.trim()
        val last = content.trimEnd()
        val lastLine = last.substringAfterLast('\n')
        if (!isCodeIndented(lastLine) && lastLine.trim() == closing) return content
        val candidate = "$last\n$closing"
        val tail = blocks(candidate, format).lastOrNull()
        if (tail != null && tail.range.last == candidate.lastIndex) return candidate
        if (format == null && last.contains('<')) {
            val openMatch = xmlOptionsOpenTag.findAll(last).lastOrNull()
            if (openMatch != null) {
                val tag = openMatch.groupValues[1]
                val xmlClosing = "</$tag>"
                if (last.indexOf(xmlClosing, startIndex = openMatch.range.last + 1, ignoreCase = true) < 0) {
                    val xmlCandidate = "$last\n$xmlClosing"
                    val xmlTail = blocks(xmlCandidate, null).lastOrNull()
                    if (xmlTail != null && xmlTail.range.last == xmlCandidate.lastIndex) return xmlCandidate
                }
            }
        }
        return content
    }

    /**
     * Extracts recognizable option texts from malformed/unparsed action-options blocks (such as
     * skipped numbering `1. ... / 3. ...` or bulleted items under an explicit options header)
     * outside code and container blocks. Returns an empty list if no menu or no reliably
     * identifiable >=2-option block is present so format repair can preserve exact option wording,
     * count, and order rather than allowing arbitrary replacements.
     */
    fun recoverableActionOptionBlocks(content: String, format: ActionOptionsFormat?): List<List<String>> {
        if (format != null && validationError(format) != null) return emptyList()
        if (content.isBlank()) return emptyList()
        if (blocksBeforeRepair(content, format).isNotEmpty()) return emptyList()
        val containerLines = mutableSetOf<Int>()
        val indentedCodeRanges = mutableListOf<IntRange>()
        val markdownFences = MarkdownCodeFences.blocks(
            content = content,
            onLazyQuoteLine = null,
            onIndentedCodeLine = { indentedCodeRanges += it },
            onContainerLine = { containerLines += it }
        )
        val recovered = mutableListOf<Pair<Int, List<String>>>()
        // Check top-level fenced blocks that declare an action-options header with broken items.
        for (fence in markdownFences) {
            if (!fence.topLevel) continue
            val range = if (content[fence.range.last] == '\r') fence.range.first until fence.range.last else fence.range
            val lines = content.substring(range).lines()
            if (lines.size < 4) continue
            val opening = lines.first().trim()
            val marker = fenceMarker(opening) ?: continue
            var body = lines.subList(1, lines.lastIndex).filter(String::isNotBlank)
            val hasOptionsHeader = if (format != null) {
                opening == format.opening.trim() && (
                    format.heading.isBlank() ||
                        matchesDeclaredHeading(body.firstOrNull().orEmpty(), format.heading, allowTypo = true)
                    )
            } else {
                marker.run.startsWith('`') && (
                    fencedHeading(marker.info) || body.firstOrNull()?.let(::fencedHeading) == true
                    )
            }
            if (!hasOptionsHeader) continue
            if (format != null && format.heading.isNotBlank()) body = body.drop(1)
            else if (format == null && body.firstOrNull()?.let(::fencedHeading) == true) body = body.drop(1)
            if (body.any { "```" in it }) continue
            val items = extractRecoverableOptionTexts(body, format)
            if (items.size >= 2) recovered += fence.range.first to items
        }

        val blockCodeRanges = parseRoleplayTextSegments(content).filter {
            it.kind == RoleplaySegmentKind.STATUS && it.rawText.trimStart().startsWith("```")
        }.map { it.start until it.endExclusive } + markdownFences.map { it.range } + indentedCodeRanges
        val codeRanges = blockCodeRanges + ChatHistoryPromptPolicy.findInlineCodeSpans(content, blockCodeRanges)

        val rawLines = content.split('\n')
        var offset = 0
        var activeMarker = false
        var markerOffset = -1
        val currentItems = mutableListOf<String>()
        fun flushCurrent() {
            if (currentItems.size >= 2) {
                val valid = format != null || currentItems.none {
                    markdownLink.containsMatchIn(it) || "```" in it || '<' in it || '>' in it
                }
                if (valid) recovered += markerOffset to currentItems.toList()
            }
            activeMarker = false
            markerOffset = -1
            currentItems.clear()
        }
        for (rawLine in rawLines) {
            val lineStart = offset
            val line = rawLine.removeSuffix("\r")
            offset += rawLine.length + 1
            if (codeRanges.any { lineStart in it } || isCodeIndented(line)) {
                flushCurrent()
                continue
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val inContainer = lineStart in containerLines
            val startsMarker = !inContainer && if (format != null) {
                val matchesHeading = format.heading.isNotBlank() &&
                    matchesDeclaredHeading(trimmed, format.heading, allowTypo = true)
                val matchesOpening = trimmed == format.opening.trim() && !rule(trimmed)
                matchesHeading || matchesOpening
            } else {
                val openXml = xmlOptionsOpenTag.find(trimmed)
                val hasUnclosedXmlOnLine = openXml != null &&
                    trimmed.indexOf("</${openXml.groupValues[1]}>", startIndex = openXml.range.last + 1, ignoreCase = true) < 0
                heading(trimmed) || hasUnclosedXmlOnLine
            }
            if (startsMarker) {
                if (currentItems.isNotEmpty()) flushCurrent()
                activeMarker = true
                if (markerOffset < 0) markerOffset = lineStart
                continue
            }
            if (activeMarker) {
                val extracted = extractOptionLikeText(trimmed)
                if (extracted != null) {
                    currentItems += extracted
                } else if (currentItems.isNotEmpty() && (line.startsWith("  ") || line.startsWith("\t"))) {
                    val lastIdx = currentItems.lastIndex
                    currentItems[lastIdx] = currentItems[lastIdx] + "\n" + trimmed
                } else {
                    flushCurrent()
                }
            }
        }
        flushCurrent()
        return recovered.sortedBy { it.first }.map { it.second }
    }

    private fun extractRecoverableOptionTexts(lines: List<String>, format: ActionOptionsFormat?): List<String> {
        val items = mutableListOf<String>()
        for (line in lines) {
            val trimmed = line.trim()
            val extracted = extractOptionLikeText(trimmed)
            if (extracted != null) {
                items += extracted
            } else if (items.isNotEmpty() && (line.startsWith("  ") || line.startsWith("\t"))) {
                val lastIdx = items.lastIndex
                items[lastIdx] = items[lastIdx] + "\n" + trimmed
            } else {
                return emptyList()
            }
        }
        if (format == null && items.any { markdownLink.containsMatchIn(it) || "```" in it || '<' in it || '>' in it }) {
            return emptyList()
        }
        return items
    }

    private fun extractOptionLikeText(line: String): String? {
        val cleaned = normalizeOptionLinePrefix(line)
        relaxedNumbered.matchEntire(cleaned)?.let { return it.groupValues[2].trim().takeIf(String::isNotEmpty) }
        relaxedLettered.matchEntire(cleaned)?.let { return it.groupValues[2].trim().takeIf(String::isNotEmpty) }
        circled.matchEntire(cleaned)?.let { return it.groupValues[2].trim().takeIf(String::isNotEmpty) }
        bulletOption.matchEntire(cleaned)?.let { return it.groupValues[1].trim().takeIf(String::isNotEmpty) }
        return null
    }

    private fun literalRanges(
        content: String,
        format: ActionOptionsFormat,
        codeRanges: List<IntRange>,
        containerLines: Set<Int>,
    ): List<IntRange> {
        val opening = format.opening.trim()
        val closing = format.closing.trim()
        val ranges = mutableListOf<IntRange>()
        var offset = 0
        var start: Int? = null
        for (line in content.splitToSequence('\n')) {
            val lineStart = offset
            val lineEnd = offset + line.removeSuffix("\r").length
            offset += line.length + 1
            if (codeRanges.any { lineStart in it }) {
                start = null
                continue
            }
            if (isCodeIndented(line)) continue
            val marker = line.trim()
            if (lineStart in containerLines && (marker == opening || marker == closing)) continue
            val openStart = start
            when {
                openStart != null && marker == closing -> {
                    ranges += openStart until lineEnd
                    start = lineStart.takeIf { opening == closing }
                }
                marker == opening -> start = lineStart
            }
        }
        return ranges
    }

    private fun parseItems(
        lines: List<String>,
        labels: ActionOptionLabels,
        allowRelaxedSyntax: Boolean = false
    ): List<RoleplayActionOption>? {
        val options = mutableListOf<RoleplayActionOption>()
        val pattern = when {
            labels == ActionOptionLabels.NUMBERS && allowRelaxedSyntax -> relaxedNumbered
            labels == ActionOptionLabels.NUMBERS -> numbered
            allowRelaxedSyntax -> relaxedLettered
            else -> lettered
        }
        for (line in lines) {
            val cleaned = if (allowRelaxedSyntax) normalizeOptionLinePrefix(line) else line.trim()
            val match = pattern.matchEntire(cleaned)
            val circledMatch = if (match == null && allowRelaxedSyntax && labels == ActionOptionLabels.NUMBERS) {
                circled.matchEntire(cleaned)
            } else null
            if (match != null) {
                val label = match.groupValues[1]
                val ordinal = if (labels == ActionOptionLabels.NUMBERS) label.toInt()
                    else label.single().uppercaseChar() - 'A' + 1
                if (ordinal != options.size + 1 || ordinal > 20) return null
                options += RoleplayActionOption(ordinal, match.groupValues[2].trim(), label)
            } else if (circledMatch != null) {
                val idx = circledChars.indexOf(circledMatch.groupValues[1].single())
                val ordinal = idx + 1
                if (ordinal != options.size + 1) return null
                options += RoleplayActionOption(ordinal, circledMatch.groupValues[2].trim(), ordinal.toString())
            } else if (options.isNotEmpty() && (line.startsWith("  ") || line.startsWith("\t"))) {
                val previous = options.removeAt(options.lastIndex)
                options += previous.copy(text = previous.text + "\n" + line.trim())
            } else return null
        }
        return options.takeIf { it.size >= 2 }
    }

    private fun normalizeOptionLinePrefix(line: String): String {
        var s = line.trim()
        if (s.startsWith(">")) s = s.removePrefix(">").trimStart()
        // Handle bolded number/letter prefix like "**1.** text", "**A：** text", or "**A：text**"
        if (s.startsWith("**")) {
            val bolded = Regex("^\\*\\*([1-9][0-9]?[.、)）:：]|[A-Ta-t][.、)）:：]|[①②③④⑤⑥⑦⑧⑨⑩])\\*\\*\\s*(.+)$").matchEntire(s)
            if (bolded != null) return "${bolded.groupValues[1]} ${bolded.groupValues[2]}"
            if (s.endsWith("**") && s.length > 4) {
                val unwrapped = s.removePrefix("**").removeSuffix("**").trim()
                if (relaxedNumbered.matches(unwrapped) || relaxedLettered.matches(unwrapped) || circled.matches(unwrapped)) {
                    return unwrapped
                }
            }
        }
        return s
    }

    private fun IntRange.overlaps(other: IntRange): Boolean = first <= other.last && other.first <= last

    private fun isCodeIndented(line: String): Boolean {
        val prefix = line.takeWhile { it == ' ' || it == '\t' }
        return prefix.length >= 4 || '\t' in prefix
    }
}

internal fun ChatMessage.isGeneratedImageOnlyReply(): Boolean =
    role == MessageRole.ASSISTANT && displayContent.isBlank() && images.isNotEmpty() && generatedFromMessageId != null

data class ActionOptionInsertion(val text: String, val cursor: Int)

fun insertActionOption(text: String, selectionEnd: Int?, option: String): ActionOptionInsertion {
    val cursor = selectionEnd?.coerceIn(0, text.length) ?: text.length
    val before = text.substring(0, cursor)
    val after = text.substring(cursor)
    val prefix = if (before.isNotEmpty() && !before.endsWith('\n') && !before.last().isWhitespace()) "\n" else ""
    val suffix = if (after.isNotEmpty() && !after.first().isWhitespace()) "\n" else ""
    val inserted = before + prefix + option
    return ActionOptionInsertion(inserted + suffix + after, inserted.length)
}
