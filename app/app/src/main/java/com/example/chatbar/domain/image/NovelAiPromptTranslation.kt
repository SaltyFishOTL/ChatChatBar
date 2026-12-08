package com.example.chatbar.domain.image

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class NovelAiPromptTranslationSegmentKind {
    TAG,
    NATURAL_LANGUAGE
}

data class NovelAiPromptTranslationSegment(
    val start: Int,
    val end: Int,
    val source: String,
    val lookupText: String,
    val kind: NovelAiPromptTranslationSegmentKind
) {
    val cacheKey: String
        get() = when (kind) {
            NovelAiPromptTranslationSegmentKind.TAG -> {
                "tag:${lookupText.normalizedTagQuery().lowercase(Locale.ROOT)}"
            }
            NovelAiPromptTranslationSegmentKind.NATURAL_LANGUAGE -> {
                "text:${lookupText.normalizedTranslationText().lowercase(Locale.ROOT)}"
            }
        }
}

data class NovelAiPromptAnnotation(
    val start: Int,
    val end: Int,
    val source: String,
    val translation: String
)

data class NovelAiPromptTranslationResult(
    val annotations: List<NovelAiPromptAnnotation>,
    val translations: Map<String, String> = emptyMap(),
    val warning: String? = null
)

object NovelAiPromptTranslationParser {
    fun parse(
        text: String, naturalLanguage: Boolean, checkActive: () -> Unit = {}
    ): List<NovelAiPromptTranslationSegment> {
        if (text.isBlank()) return emptyList()
        return if (naturalLanguage) parseNaturalLanguage(text, checkActive) else parseTags(text, checkActive)
    }

    fun activeSegment(
        text: String,
        cursor: Int,
        naturalLanguage: Boolean
    ): NovelAiPromptTranslationSegment? {
        val segments = parse(text, naturalLanguage)
        if (segments.isEmpty()) return null
        val safeCursor = cursor.coerceIn(0, text.length)
        val candidate = segments.firstOrNull { segment -> safeCursor <= segment.end }
            ?: return null
        val gapEnd = candidate.start.coerceAtLeast(safeCursor)
        val crossesDelimiter = text.substring(safeCursor, gapEnd).any { char ->
            char == ',' || char == '，' || char == '\n'
        }
        return candidate.takeUnless { crossesDelimiter }
    }

    private fun parseNaturalLanguage(text: String, checkActive: () -> Unit): List<NovelAiPromptTranslationSegment> {
        val result = mutableListOf<NovelAiPromptTranslationSegment>()
        var start = 0
        for (index in 0..text.length) {
            if (index and 255 == 0) checkActive()
            if (index == text.length || text[index] == '\n') {
                parseSegment(text, start, index, NovelAiPromptTranslationSegmentKind.NATURAL_LANGUAGE)
                    ?.let(result::add)
                start = index + 1
            }
        }
        return result
    }

    private fun parseTags(text: String, checkActive: () -> Unit): List<NovelAiPromptTranslationSegment> {
        val result = mutableListOf<NovelAiPromptTranslationSegment>()
        var start = 0
        var quoteEnd: Char? = null
        var textBlock = startsWithTextPrefix(text, start)
        var index = 0
        var checkedAt = -256
        while (index <= text.length) {
            if (index - checkedAt >= 256) {
                checkActive()
                checkedAt = index
            }
            if (index == text.length) {
                parseSegment(text, start, index, segmentKind(textBlock))?.let(result::add)
                break
            }
            val char = text[index]
            val markerLength = if (quoteEnd == null && !textBlock) novelAiInteractionMarkerLength(text, index) else 0
            if (markerLength > 0) {
                parseSegment(text, start, index, segmentKind(textBlock))?.let(result::add)
                start = index + markerLength
                index = start
                continue
            }
            if (quoteEnd != null) {
                if (char == quoteEnd) quoteEnd = null
            } else {
                quoteEnd = when (char) {
                    '"' -> '"'
                    '“' -> '”'
                    else -> null
                }
                val delimiter = char == '\n' || (!textBlock && (char == ',' || char == '，'))
                if (delimiter) {
                    parseSegment(text, start, index, segmentKind(textBlock))?.let(result::add)
                    start = index + 1
                    textBlock = startsWithTextPrefix(text, start)
                }
            }
            index++
        }
        return result
    }

    private fun segmentKind(textBlock: Boolean): NovelAiPromptTranslationSegmentKind =
        if (textBlock) NovelAiPromptTranslationSegmentKind.NATURAL_LANGUAGE
        else NovelAiPromptTranslationSegmentKind.TAG

    private fun startsWithTextPrefix(text: String, start: Int): Boolean {
        var index = start.coerceAtLeast(0)
        while (index < text.length && (text[index].isWhitespace() || text[index] in OPENING_SYNTAX)) index++
        return text.regionMatches(index, "Text:", 0, 5, ignoreCase = true)
    }

    private fun parseSegment(
        text: String,
        rawStart: Int,
        rawEnd: Int,
        kind: NovelAiPromptTranslationSegmentKind
    ): NovelAiPromptTranslationSegment? {
        var start = rawStart.coerceIn(0, text.length)
        var end = rawEnd.coerceIn(start, text.length)
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (start >= end) return null

        var textBlock = false
        var textPrefixStart = start
        while (textPrefixStart < end && text[textPrefixStart] in OPENING_SYNTAX) textPrefixStart++
        if (text.regionMatches(textPrefixStart, "Text:", 0, 5, ignoreCase = true)) {
            start = textPrefixStart + 5
            textBlock = true
            while (start < end && text[start].isWhitespace()) start++
        }
        val annotationEnd = end
        var lookupStart = start
        var lookupEnd = end
        if (kind == NovelAiPromptTranslationSegmentKind.TAG) {
            while (lookupStart < lookupEnd && text[lookupStart] in OPENING_SYNTAX) lookupStart++
            while (lookupEnd > lookupStart && text[lookupEnd - 1] in CLOSING_SYNTAX) {
                val closing = text[lookupEnd - 1]
                val opening = when (closing) { ')' -> '('; ']' -> '['; else -> '{' }
                val body = text.substring(lookupStart, lookupEnd)
                if (body.count { it == closing } <= body.count { it == opening }) break
                lookupEnd--
            }
            while (true) {
                val prefix = WEIGHT_PREFIX.find(text.substring(lookupStart, lookupEnd)) ?: break
                lookupStart += prefix.value.length
            }
            while (lookupEnd - 2 >= lookupStart && text.regionMatches(lookupEnd - 2, "::", 0, 2)) {
                lookupEnd -= 2
            }
        } else if (textBlock) {
            while (lookupEnd > lookupStart && text[lookupEnd - 1] in CLOSING_SYNTAX) lookupEnd--
        }
        while (lookupStart < lookupEnd && text[lookupStart].isWhitespace()) lookupStart++
        while (lookupEnd > lookupStart && text[lookupEnd - 1].isWhitespace()) lookupEnd--
        if (lookupStart >= lookupEnd) return null

        var lookup = text.substring(lookupStart, lookupEnd).trim()
        var quotedText = false
        if (lookup.length >= 2 && (
            (lookup.startsWith('"') && lookup.endsWith('"')) ||
            (lookup.startsWith('“') && lookup.endsWith('”')))
        ) {
            lookup = lookup.substring(1, lookup.length - 1).trim()
            quotedText = true
        }
        if (!lookup.isEnglishOnly()) return null
        val effectiveKind = if (
            kind == NovelAiPromptTranslationSegmentKind.NATURAL_LANGUAGE ||
            quotedText
        ) NovelAiPromptTranslationSegmentKind.NATURAL_LANGUAGE
        else NovelAiPromptTranslationSegmentKind.TAG
        return NovelAiPromptTranslationSegment(
            start = lookupStart,
            end = annotationEnd,
            source = text.substring(lookupStart, annotationEnd),
            lookupText = lookup,
            kind = effectiveKind
        )
    }

    private fun String.isEnglishOnly(): Boolean {
        var hasAsciiLetter = false
        for (char in this) {
            if (char.isLetter()) {
                if (char !in 'A'..'Z' && char !in 'a'..'z') return false
                hasAsciiLetter = true
            }
        }
        return hasAsciiLetter
    }

    private val WEIGHT_PREFIX = Regex("^[+-]?(?:\\d+(?:\\.\\d+)?)?::")
    private val OPENING_SYNTAX = setOf('{', '[', '(')
    private val CLOSING_SYNTAX = setOf('}', ']', ')')
}

object NovelAiPromptWrapPolicy {
    data class Plan(
        val nonBreakingSpaceOffsets: IntArray,
        val breakableCommaOffsets: IntArray
    )

    fun plan(text: String): Plan {
        if (text.isEmpty()) return Plan(IntArray(0), IntArray(0))
        val spaceOffsets = mutableListOf<Int>()
        val commaOffsets = mutableListOf<Int>()
        var segmentStart = 0
        var quoteEnd: Char? = null
        var textBlock = startsWithTextPrefix(text, segmentStart)
        var index = 0
        while (index <= text.length) {
            if (index == text.length) {
                collectTagSpaces(text, segmentStart, index, textBlock, spaceOffsets)
                break
            }
            val char = text[index]
            if (quoteEnd != null) {
                if (char == quoteEnd) quoteEnd = null
            } else {
                quoteEnd = when (char) {
                    '"' -> '"'
                    '“' -> '”'
                    else -> null
                }
                val delimiter = char == '\n' || (!textBlock && (char == ',' || char == '，'))
                if (delimiter) {
                    collectTagSpaces(text, segmentStart, index, textBlock, spaceOffsets)
                    if (char == ',') commaOffsets += index
                    segmentStart = index + 1
                    textBlock = startsWithTextPrefix(text, segmentStart)
                }
            }
            index++
        }
        return Plan(spaceOffsets.toIntArray(), commaOffsets.toIntArray())
    }

    fun nonBreakingSpaceOffsets(text: String): IntArray = plan(text).nonBreakingSpaceOffsets

    private fun collectTagSpaces(
        text: String,
        rawStart: Int,
        rawEnd: Int,
        textBlock: Boolean,
        offsets: MutableList<Int>
    ) {
        if (textBlock) return
        var start = rawStart.coerceIn(0, text.length)
        var end = rawEnd.coerceIn(start, text.length)
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        for (index in start until end) {
            if (text[index] == ' ') offsets += index
        }
    }

    private fun startsWithTextPrefix(text: String, start: Int): Boolean {
        var index = start.coerceAtLeast(0)
        while (index < text.length && (text[index].isWhitespace() || text[index] in OPENING_SYNTAX)) index++
        return text.regionMatches(index, "Text:", 0, 5, ignoreCase = true)
    }

    private val OPENING_SYNTAX = setOf('{', '[', '(')
}

class NovelAiPromptTranslationService(
    private val wordDictionary: NovelAiPromptWordDictionary,
    private val tagLookup: NovelAiTagLookup
) {
    suspend fun dictionarySuggestions(query: String): List<NovelAiTagCandidate> =
        withContext(Dispatchers.IO) {
            wordDictionary.search(query)
        }

    suspend fun resolve(segments: List<NovelAiPromptTranslationSegment>): NovelAiPromptTranslationResult = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext NovelAiPromptTranslationResult(emptyList())
        val distinct = segments.distinctBy(NovelAiPromptTranslationSegment::cacheKey)
        val tagSegments = distinct.filter { segment ->
            segment.kind == NovelAiPromptTranslationSegmentKind.TAG
        }
        val lookupResult = runCatching {
            tagLookup.exactChineseTranslations(tagSegments.map { it.lookupText })
        }
        lookupResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val catalogTranslations = lookupResult.getOrDefault(emptyMap())
        val resolved = mutableMapOf<String, String>()
        val unresolved = distinct.filter { segment ->
            ensureActive()
            val normalizedName = segment.lookupText.normalizedTagQuery().lowercase(Locale.ROOT)
            val catalogTranslation = if (segment.kind == NovelAiPromptTranslationSegmentKind.TAG) {
                catalogTranslations[normalizedName]
                    ?.takeIf { it.isReliableChineseTranslationOf(segment.lookupText) }
            } else {
                null
            }
            if (catalogTranslation != null) resolved[segment.cacheKey] = catalogTranslation
            catalogTranslation == null
        }
        val whole = wordDictionary.annotationTranslations(unresolved.map { it.lookupText })
        val tokenized = unresolved.mapNotNull { segment ->
            ensureActive()
            val translation = whole[segment.lookupText]
                ?.takeIf { it.isReliableChineseTranslationOf(segment.lookupText) }
            if (translation != null) {
                resolved[segment.cacheKey] = translation
                null
            } else segment to wordDictionary.tokens(segment.lookupText).map { it.normalized }
        }
        val tokens = wordDictionary.annotationTranslations(tokenized.flatMap { it.second }.toSet())
        tokenized.forEach { (segment, words) ->
            ensureActive()
            if (words.any(tokens::containsKey)) {
                wordDictionary.compose(segment.lookupText, tokens)
                    .takeIf { it.isReliableChineseTranslationOf(segment.lookupText) }
                    ?.let { resolved[segment.cacheKey] = it }
            }
        }
        val warning = lookupResult.exceptionOrNull()?.let { error ->
            "Danbooru 词条库查询失败，已使用内置离线词典：${error.message ?: error::class.java.simpleName}"
        }
        NovelAiPromptTranslationResult(
            annotations = segments.mapNotNull { segment ->
                resolved[segment.cacheKey]?.let { translation ->
                    NovelAiPromptAnnotation(segment.start, segment.end, segment.source, translation)
                }
            },
            translations = resolved,
            warning = warning
        )
    }

}

internal fun String.normalizedTagQuery(): String =
    trim().replace(Regex("\\s+"), "_")

internal fun NovelAiTagSearchOutcome.exactChineseTranslation(query: String): String? {
    val normalizedQuery = query.lowercase(Locale.ROOT)
    return candidates.firstOrNull { candidate ->
        candidate.name.lowercase(Locale.ROOT) == normalizedQuery
    }?.translatedName
        ?.trim()
        ?.takeIf { it.isReliableChineseTranslationOf(query) }
}

private fun String.normalizedTranslationText(): String =
    replace(Regex("\\s+"), " ").trim()

private fun String.isReliableChineseTranslationOf(source: String): Boolean {
    if (isBlank() || equals(source, ignoreCase = true)) return false
    return any { char ->
        char.code in 0x3400..0x9FFF || char.code in 0xF900..0xFAFF
    }
}
