package com.example.chatbar.domain.image

import java.util.Calendar
import java.util.TimeZone
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
data class NovelAiHistoryFoldPreference(
    val depth: Int = 0,
    val enabled: Boolean = false,
    val type: NovelAiHistoryFoldType = NovelAiHistoryFoldType.FULL
)

@Serializable
enum class NovelAiHistoryFoldType(val label: String, val description: String) {
    FULL("完整", "比较画风、基础、额外及有序角色正负面；忽略权重、标点和空白，字符差异小于15%"),
    BASE("基础", "仅比较基础 Prompt；忽略权重、标点和空白，字符差异小于15%"),
    CONTENT("内容", "比较画风外的基础、额外及有序角色正负面；忽略权重、标点和空白，字符差异小于15%"),
    STYLE("画风", "仅比较画风 Prompt；忽略权重、标点和空白，字符差异小于15%"),
    DAY("日", "同一天生成的图片"),
    MONTH("月", "同一个月生成的图片"),
    YEAR("年", "同一年生成的图片")
}

/** Comparison-only keys preserve field boundaries and role order; stored prompts stay untouched. */
object NovelAiHistoryFolding {
    private fun normalize(text: String): String = buildString {
        var start = 0
        var colon = text.indexOf("::")
        while (colon >= 0) {
            var end = colon
            while (end > start && text[end - 1] in " \t\n\r\u000B\u000C") end--
            var weight = end
            while (weight > start && text[weight - 1] in '0'..'9') weight--
            var digits = end - weight
            if (weight > start && text[weight - 1] == '.') {
                val decimal = --weight
                while (weight > start && text[weight - 1] in '0'..'9') weight--
                digits += decimal - weight
            }
            if (digits == 0) weight = colon
            else if (weight > start && text[weight - 1] in "+-") weight--
            for (index in start until weight) if (text[index].isLetterOrDigit()) append(text[index])
            start = colon + 2
            colon = text.indexOf("::", start)
        }
        for (index in start until text.length) if (text[index].isLetterOrDigit()) append(text[index])
    }

    internal const val MAX_EDIT_DISTANCE_LENGTH = 4_000

    @Serializable
    data class Fingerprint(
        val hash: String,
        val length: Int,
        val fieldCount: Int,
        val editFields: List<String>?,
        val grams: List<Int>
    )

    internal fun fingerprint(fields: List<String>): Fingerprint {
        val hash = MessageDigest.getInstance("SHA-256")
        val grams = IntArray(64)
        var length = 0
        fields.forEachIndexed { field, text ->
            length += text.length
            // Normalized fields contain only letters and digits, so a zero byte separates fields.
            hash.update(text.toByteArray(Charsets.UTF_8))
            hash.update(0)
            text.forEachIndexed { index, char ->
                val previous = if (index > 0) text[index - 1].code else 0
                val pair = (previous * 65599 + char.code) xor (field * 0x9e3779b9.toInt())
                val bucket = (pair xor (pair ushr 16)) and (grams.size - 1)
                grams[bucket]++
            }
        }
        return Fingerprint(
            java.util.Base64.getEncoder().encodeToString(hash.digest()),
            length, fields.size, fields.takeIf { length <= MAX_EDIT_DISTANCE_LENGTH }, grams.toList()
        )
    }

    internal fun matches(left: Fingerprint, right: Fingerprint, checkActive: () -> Unit): Boolean {
        if (left.hash == right.hash) return true
        if (left.fieldCount != right.fieldCount) return false
        val length = maxOf(left.length, right.length)
        val limit = ((length.toLong() * 15 - 1) / 100).toInt()
        if (abs(left.length - right.length) > limit) return false
        val gramDifference = left.grams.indices.sumOf { abs(left.grams[it] - right.grams[it]).toLong() }
        val leftFields = left.editFields
        val rightFields = right.editFields
        return if (leftFields == null || rightFields == null) {
            // A bounded multiset comparison for long prompts, independent of input size.
            gramDifference * 100 < length.toLong() * 30
        } else {
            // One character edit can change at most two adjacent pairs.
            gramDifference <= limit * 4L && matchesText(leftFields, rightFields, limit, checkActive)
        }
    }

    /** Sum field-local edit distances, relative to the longer structured prompt. */
    fun matches(left: List<String>, right: List<String>, type: NovelAiHistoryFoldType): Boolean {
        if (left == right) return true
        if (type in listOf(NovelAiHistoryFoldType.DAY, NovelAiHistoryFoldType.MONTH, NovelAiHistoryFoldType.YEAR)) return false
        if (left.size != right.size) return false
        val length = maxOf(left.sumOf { it.length }, right.sumOf { it.length })
        if (length > MAX_EDIT_DISTANCE_LENGTH) return matches(fingerprint(left), fingerprint(right)) {}
        return matchesText(left, right, ((length.toLong() * 15 - 1) / 100).toInt()) {}
    }

    private fun matchesText(
        left: List<String>, right: List<String>, limit: Int, checkActive: () -> Unit
    ): Boolean {
        var remaining = limit
        for (index in left.indices) {
            remaining -= distance(left[index], right[index], remaining, checkActive)
            if (remaining < 0) return false
        }
        return true
    }

    // Banded Levenshtein avoids quadratic work for clearly unrelated long prompts.
    private fun distance(a: String, b: String, limit: Int, checkActive: () -> Unit): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        val unreachable = limit + 1
        var previous = IntArray(b.length + 1) { if (it <= limit) it else unreachable }
        var current = IntArray(b.length + 1) { unreachable }
        for (i in 1..a.length) {
            if (i and 31 == 0) checkActive()
            val start = maxOf(1, i - limit)
            val end = minOf(b.length, i + limit)
            current[0] = if (i <= limit) i else unreachable
            if (start > 1) current[start - 1] = unreachable
            var minimum = current[0]
            for (j in start..end) {
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1,
                    previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                minimum = minOf(minimum, current[j])
            }
            if (end < b.length) current[end + 1] = unreachable
            if (minimum > limit) return unreachable
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    fun key(
        entry: NovelAiGenerationHistoryEntry,
        type: NovelAiHistoryFoldType,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<String> = with(entry.recipe) {
        when (type) {
            NovelAiHistoryFoldType.FULL -> (listOf(stylePrompt) + contentKey(this)).map(::normalize)
            NovelAiHistoryFoldType.BASE -> listOf(normalize(basePrompt))
            NovelAiHistoryFoldType.CONTENT -> contentKey(this).map(::normalize)
            NovelAiHistoryFoldType.STYLE -> listOf(normalize(stylePrompt))
            else -> dateKey(entry.createdAt, type, timeZone)
        }
    }

    internal fun dateKey(timestamp: Long, type: NovelAiHistoryFoldType, timeZone: TimeZone): List<String> =
        Calendar.getInstance(timeZone).run {
                timeInMillis = timestamp
                val year = get(Calendar.YEAR).toString()
                val month = (get(Calendar.MONTH) + 1).toString()
                val day = get(Calendar.DAY_OF_MONTH).toString()
                buildList {
                    add(year)
                    if (type != NovelAiHistoryFoldType.YEAR) add(month)
                    if (type == NovelAiHistoryFoldType.DAY) add(day)
                }
        }

    internal fun fingerprints(entry: NovelAiGenerationHistoryEntry): List<Fingerprint> {
        val style = listOf(normalize(entry.recipe.stylePrompt))
        val content = contentKey(entry.recipe).map(::normalize)
        return listOf(fingerprint(style + content), fingerprint(content.take(1)), fingerprint(content), fingerprint(style))
    }

    private fun contentKey(recipe: NovelAiGenerationRecipe): List<String> =
        listOf(recipe.basePrompt, recipe.extraPrompt, recipe.negativePrompt) +
            recipe.characters.flatMap { listOf(it.prompt, it.negativePrompt) }
}
