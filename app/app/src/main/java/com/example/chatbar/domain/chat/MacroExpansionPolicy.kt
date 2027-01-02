package com.example.chatbar.domain.chat

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * SillyTavern-compatible lightweight macro expander:
 * - `{{// comment}}` / `{{trim}}` (stripped cleanly to avoid wasting tokens)
 * - `{{random::A::B::C}}` or `{{random:A,B,C}}`
 * - `{{roll:1d100}}` / `{{roll:d20}}`
 * - `{{time}}` / `{{date}}` / `{{weekday}}`
 *
 * When [stableSeed] is provided (for cacheable prompt prefixes), random/roll macros expand
 * deterministically per session and time/date macros use [nowMillis], preventing prefix-cache
 * invalidation on every turn.
 */
object MacroExpansionPolicy {
    private val commentMacroRegex = Regex("\\{\\{//[\\s\\S]*?\\}\\}")
    private val trimMacroRegex = Regex("[ \\t]*\\{\\{\\s*trim\\s*\\}\\}[ \\t]*", RegexOption.IGNORE_CASE)
    private val randomDoubleColonRegex = Regex("\\{\\{random::([\\s\\S]*?)\\}\\}", RegexOption.IGNORE_CASE)
    private val randomCommaRegex = Regex("\\{\\{random:([^:}][^}]*)\\}\\}", RegexOption.IGNORE_CASE)
    private val rollRegex = Regex("\\{\\{roll:(\\d*)d(\\d+)([+-]\\d+)?\\}\\}", RegexOption.IGNORE_CASE)
    private val timeRegex = Regex("\\{\\{time\\}\\}", RegexOption.IGNORE_CASE)
    private val dateRegex = Regex("\\{\\{date\\}\\}", RegexOption.IGNORE_CASE)
    private val weekdayRegex = Regex("\\{\\{weekday\\}\\}", RegexOption.IGNORE_CASE)
    private val excessBlankLinesRegex = Regex("\\n{3,}")

    fun expand(
        text: String,
        random: Random = Random.Default,
        nowMillis: Long = System.currentTimeMillis(),
        stableSeed: Long? = null
    ): String {
        if (!text.contains("{{")) return text
        val effectiveRandom = stableSeed?.let { Random(it) } ?: random
        var result = text
        var strippedCommentOrTrim = false
        if (result.contains("{{//")) {
            val cleaned = commentMacroRegex.replace(result, "")
            if (cleaned != result) {
                result = cleaned
                strippedCommentOrTrim = true
            }
        }
        if (result.contains("trim", ignoreCase = true)) {
            val cleaned = trimMacroRegex.replace(result, "")
            if (cleaned != result) {
                result = cleaned
                strippedCommentOrTrim = true
            }
        }
        if (strippedCommentOrTrim) {
            result = excessBlankLinesRegex.replace(result, "\n\n").trim()
        }
        result = randomDoubleColonRegex.replace(result) { match ->
            val options = match.groupValues[1].split("::").map(String::trim).filter(String::isNotEmpty)
            if (options.isEmpty()) "" else options[effectiveRandom.nextInt(options.size)]
        }
        result = randomCommaRegex.replace(result) { match ->
            val options = match.groupValues[1].split(",").map(String::trim).filter(String::isNotEmpty)
            if (options.isEmpty()) "" else options[effectiveRandom.nextInt(options.size)]
        }
        result = rollRegex.replace(result) { match ->
            val count = (match.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 100)
            val sides = (match.groupValues[2].toIntOrNull() ?: 6).coerceIn(1, 100_000)
            val modifier = match.groupValues[3].toIntOrNull() ?: 0
            var total = modifier
            repeat(count) { total += effectiveRandom.nextInt(1, sides + 1) }
            total.toString()
        }
        val date = Date(nowMillis)
        if (timeRegex.containsMatchIn(result)) {
            val formatted = SimpleDateFormat("HH:mm", Locale.CHINA).format(date)
            result = timeRegex.replace(result, formatted)
        }
        if (dateRegex.containsMatchIn(result)) {
            val formatted = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(date)
            result = dateRegex.replace(result, formatted)
        }
        if (weekdayRegex.containsMatchIn(result)) {
            val formatted = SimpleDateFormat("EEEE", Locale.CHINA).format(date)
            result = weekdayRegex.replace(result, formatted)
        }
        return result
    }
}
