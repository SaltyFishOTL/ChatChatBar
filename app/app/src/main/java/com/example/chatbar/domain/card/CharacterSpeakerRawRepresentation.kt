package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.CharacterCard
import java.io.Reader
import java.io.Writer
import kotlinx.serialization.json.Json

/** Stream the original representation, replacing only direct characters[i].name values. */
internal object CharacterSpeakerRawRepresentation {
    fun copy(input: Reader, output: Writer, current: CharacterCard, planned: CharacterCard) {
        require(current.copy(characters = planned.characters) == planned)
        require(current.characters.size == planned.characters.size)
        require(current.characters.zip(planned.characters).all { (a, b) -> a.copy(name = b.name) == b })
        require(CharacterSpeakerNamePolicy.normalizeUnique(current.characters) == planned.characters)
        try {
            Copier(input, output, current, planned).copy()
        } catch (error: IllegalArgumentException) {
            // This refusal happens while staging, before any original row is published.
            throw SpeakerNameRewriteRefusedException(error)
        }
    }

    private class Copier(
        val input: Reader, val output: Writer, val current: CharacterCard, val planned: CharacterCard
    ) {
        var next = input.read()
        var foundCharacters = false
        fun take(): Int = next.also { next = input.read() }
        fun emit() { output.write(take()) }
        fun spaces() { while (next in listOf(32, 9, 10, 13)) emit() }
        fun expect(c: Char) { require(next == c.code) { "人物 JSON 结构已变化，原文件已保留" }; emit() }

        // Unowned strings are never decoded/re-encoded. Keys need only a bounded capture.
        fun string(capture: Boolean, write: Boolean = true, limit: Int = Int.MAX_VALUE): String? {
            require(next == '"'.code)
            var text: StringBuilder? = if (capture) StringBuilder() else null
            fun consume(): Int {
                val c = take(); require(c >= 0)
                if (write) output.write(c)
                text?.let { if (it.length < limit) it.append(c.toChar()) else text = null }
                return c
            }
            consume()
            while (true) {
                val c = consume()
                if (c == '\\'.code) consume()
                else if (c == '"'.code) break
            }
            return text?.toString()
        }
        fun key(): String? = string(capture = true, limit = 128)?.let { Json.decodeFromString<String>(it) }

        // The caller validates the DTO before/after. Scan unowned compounds without building a tree.
        fun value() {
            spaces()
            if (next == '"'.code) { string(false); return }
            if (next == '{'.code || next == '['.code) {
                var depth = 0
                do {
                    require(next >= 0)
                    if (next == '"'.code) string(false)
                    else {
                        if (next == '{'.code || next == '['.code) depth++
                        if (next == '}'.code || next == ']'.code) depth--
                        emit()
                    }
                } while (depth > 0)
            } else {
                var count = 0
                while (next >= 0 && next !in listOf(32, 9, 10, 13, ','.code, ']'.code, '}'.code)) {
                    emit(); count++
                }
                require(count > 0)
            }
        }
        fun character(index: Int) {
            require(index in current.characters.indices)
            expect('{'); spaces()
            var nameSeen = false
            if (next != '}'.code) while (true) {
                val field = key(); spaces(); expect(':'); spaces()
                if (field == "name") {
                    require(!nameSeen) { "人物名称重复，原文件已保留" }; nameSeen = true
                    val raw = requireNotNull(string(true, write = false))
                    require(Json.decodeFromString<String>(raw) == current.characters[index].name)
                    if (current.characters[index].name == planned.characters[index].name) output.write(raw)
                    else output.write(Json.encodeToString(planned.characters[index].name))
                } else value()
                spaces()
                if (next != ','.code) break
                emit(); spaces()
            }
            require(nameSeen)
            expect('}')
        }
        fun characters() {
            require(!foundCharacters) { "人物列表重复，原文件已保留" }; foundCharacters = true
            expect('['); spaces(); var count = 0
            if (next != ']'.code) while (true) {
                character(count++); spaces()
                if (next != ','.code) break
                emit(); spaces()
            }
            expect(']'); require(count == current.characters.size)
        }
        fun copy() {
            spaces(); expect('{'); spaces()
            if (next != '}'.code) while (true) {
                val field = key(); spaces(); expect(':'); spaces()
                if (field == "characters") characters() else value()
                spaces()
                if (next != ','.code) break
                emit(); spaces()
            }
            expect('}'); spaces(); require(next == -1 && foundCharacters)
            output.flush()
        }
    }
}

/** A readable legacy representation that cannot be safely rewritten without losing raw data. */
internal class SpeakerNameRewriteRefusedException(cause: IllegalArgumentException) :
    IllegalArgumentException("Speaker name rewrite refused; original card retained", cause)
