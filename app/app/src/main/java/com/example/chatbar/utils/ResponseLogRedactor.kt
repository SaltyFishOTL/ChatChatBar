package com.example.chatbar.utils

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Keeps undecided credential prefixes out of published diagnostic snapshots. */
internal class ResponseLogRedactor(
    private val secrets: List<String>,
    private val maxSseChars: Int,
    val buffersSse: Boolean
) {
    private val pattern = Regex(secrets.joinToString("|", transform = Regex::escape))
    private val frames = mutableListOf<String>()
    private var sseChars = 0
    var sseTruncated = false
        private set

    val content = Text()
    val reasoning = Text()

    inner class Text {
        var pending = ""
            private set

        fun append(delta: String): String {
            val text = pending + delta
            val safeEnd = endBeforeCredentialPrefix(text)
            pending = text.substring(safeEnd)
            return redact(text.substring(0, safeEnd))
        }
    }

    fun appendSse(frame: String) {
        if (frame.isEmpty() || sseTruncated) return
        if (frame.length >= maxSseChars - sseChars) {
            sseTruncated = true
            return
        }
        frames += frame
        sseChars += frame.length + 1
    }

    fun renderSse(complete: Boolean, scrubFrame: (String) -> String): String {
        val parsed = frames.map { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        val streams = mutableMapOf<List<String>, MutableList<String>>()
        parsed.forEach { event ->
            event?.mapFragments { path, value ->
                streams.getOrPut(path, ::mutableListOf).add(value)
                value
            }
        }
        val redacted = streams.mapValues { (_, parts) ->
            redactFragments(parts, complete && !sseTruncated).iterator()
        }
        return frames.indices.joinToString(separator = "") { index ->
            val event = parsed[index]
            val safe = event?.mapFragments { path, value -> redacted[path]?.next() ?: value }
            scrubFrame(if (safe != null && safe != event) safe.toString() else frames[index]) + "\n"
        }
    }

    private fun endBeforeCredentialPrefix(text: String): Int {
        val lastMatchEnd = pattern.findAll(text).lastOrNull()?.let { it.range.last + 1 } ?: 0
        var longest = 0
        for (secret in secrets) {
            var length = minOf(secret.length - 1, text.length - lastMatchEnd)
            while (length > longest && !text.regionMatches(text.length - length, secret, 0, length)) length--
            longest = maxOf(longest, length)
        }
        return text.length - longest
    }

    private fun redact(text: String): String = pattern.replace(text) { "<redacted>" }

    private fun redactFragments(parts: List<String>, complete: Boolean): List<String> {
        val text = parts.joinToString("")
        val limit = if (complete) text.length else endBeforeCredentialPrefix(text)
        val matches = pattern.findAll(text).iterator()
        var match = if (matches.hasNext()) matches.next().range else null
        var offset = 0
        return parts.map { part ->
            val end = minOf(offset + part.length, limit)
            val result = buildString {
                var cursor = offset
                while (true) {
                    val range = match ?: break
                    if (range.first >= end) break
                    if (range.first >= cursor) {
                        append(text, cursor, range.first)
                        append("<redacted>")
                    }
                    cursor = maxOf(cursor, range.last + 1)
                    if (cursor > end) break
                    match = if (matches.hasNext()) matches.next().range else null
                }
                if (cursor < end) append(text, cursor, end)
            }
            offset += part.length
            result
        }
    }

    // Choice and tool-call indices identify the same delta field across sparse events.
    private fun JsonElement.mapFragments(
        path: List<String> = emptyList(),
        transform: (List<String>, String) -> String
    ): JsonElement = when (this) {
        is JsonObject -> JsonObject(mapValues { (name, value) -> value.mapFragments(path + name, transform) })
        is JsonArray -> JsonArray(mapIndexed { index, value ->
            val streamIndex = ((value as? JsonObject)?.get("index") as? JsonPrimitive)?.intOrNull ?: index
            value.mapFragments(path + streamIndex.toString(), transform)
        })
        is JsonPrimitive -> if (isString && path.firstOrNull() == "choices" &&
            (path.getOrNull(2) == "delta" || path.size == 3 && path[2] == "text")
        ) JsonPrimitive(transform(path, content)) else this
    }
}
