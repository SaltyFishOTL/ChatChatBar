package com.example.chatbar.domain.image

import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.FileOutputStream
import java.io.Reader
import java.io.Writer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString

/** Large Vibe payloads live once on disk, not in every draft, undo and history object. */
class NovelAiInlinePayloadStore(filesDir: File) {
    private val root = File(filesDir, "novelai-vibe-payloads")

    fun cleanStaleTemporaryFiles(now: Long = System.currentTimeMillis()) {
        root.listFiles()?.forEach { file ->
            if (file.isFile && file.extension == "tmp" &&
                (file.name.startsWith("json-") || file.name.startsWith("payload-")) &&
                file.lastModified() < now - 24 * 60 * 60 * 1000L
            ) file.delete()
        }
    }

    private fun temporary(kind: String): File {
        root.mkdirs()
        return File.createTempFile(kind, ".tmp", root)
    }

    fun resolve(value: String): String {
        if (!value.startsWith(PREFIX)) return value
        val hash = value.removePrefix(PREFIX)
        require(hash.matches(Regex("[a-f0-9]{64}"))) { "氛围编码引用无效" }
        val file = File(root, hash)
        require(file.isFile) { "氛围编码文件缺失，请重新导入参考图" }
        return file.readText(Charsets.UTF_8)
    }

    fun retain(value: String): String {
        return com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            if (value.startsWith(PREFIX) || value.length < INLINE_LIMIT) return value
            val temporary = temporary("payload-")
            return try {
                temporary.writeText(value, Charsets.UTF_8)
                commit(temporary)
            } finally { temporary.delete() }
        }
    }

    private fun commit(temporary: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        temporary.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val target = File(root, hash)
        if (!target.isFile) {
            FileOutputStream(temporary, true).use { it.fd.sync() }
            check(temporary.renameTo(target) || target.isFile) { "氛围编码保存失败" }
        }
        return PREFIX + hash
    }

    /** Regular JSON goes directly to the decoder. Only legacy inline payloads need a temporary stream. */
    fun openCompactJson(file: File): InputStream {
        if (file.length() <= SCAN_THRESHOLD || !containsInlinePayload(file)) {
            return Files.newInputStream(file.toPath()).buffered()
        }
        return com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val source = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
            val compact = temporary("json-")
            try {
                file.reader(Charsets.UTF_8).buffered().use { raw ->
                    val input = raw
                    compact.writer(Charsets.UTF_8).buffered().use { output ->
                        var payloadKey = false
                        while (true) {
                            val c = input.read()
                            if (c < 0) break
                            if (c != '"'.code) {
                                output.write(c)
                                if (!c.toChar().isWhitespace() && c != ':'.code) payloadKey = false
                                continue
                            }
                            if (payloadKey) {
                                    val payload = temporary("payload-")
                                try {
                                    payload.writer(Charsets.UTF_8).buffered().use { sink -> copyString(input, sink, decode = true) }
                                    val value = if (payload.length() < INLINE_LIMIT) payload.readText(Charsets.UTF_8) else commit(payload)
                                    output.write(Json.encodeToString(value))
                                } finally { payload.delete() }
                                payloadKey = false
                            } else {
                                output.write('"'.code)
                                val token = copyString(input, output, decode = false)
                                output.write('"'.code)
                                payloadKey = token == "encodedVibe"
                            }
                        }
                    }
                }
                CompactInput(compact, file, source)
            } catch (error: Throwable) { compact.delete(); throw error }
        }
    }

    // Scan in blocks and count decoded string units. Short values and external references
    // finish below INLINE_LIMIT, without allocating strings or touching the payload directory.
    private fun containsInlinePayload(file: File): Boolean {
        file.reader(Charsets.UTF_8).use { input ->
            val buffer = CharArray(8192)
            var inString = false
            var escaped = false
            var unicode = 0
            var unit = 0
            var keyCandidate = false
            var expectingPayload = false
            var colon = false
            var payload = false
            var length = 0
            var keyMatches = false
            fun accept(char: Char) {
                if (keyMatches && ENCODED_VIBE.getOrNull(length) != char) keyMatches = false
                length++
            }
            while (true) {
                val count = input.read(buffer)
                if (count < 0) return false
                for (index in 0 until count) {
                    val char = buffer[index]
                    if (inString) {
                        when {
                            unicode > 0 -> {
                                unit = unit * 16 + (char.digitToIntOrNull(16) ?: return false)
                                if (--unicode == 0) accept(unit.toChar())
                            }
                            escaped -> {
                                escaped = false
                                if (char == 'u') {
                                    unicode = 4
                                    unit = 0
                                } else accept(char)
                            }
                            char == '\\' -> escaped = true
                            char == '"' -> {
                                inString = false
                                keyCandidate = keyMatches && length == ENCODED_VIBE.length
                                expectingPayload = false
                            }
                            else -> accept(char)
                        }
                        if (payload && length >= INLINE_LIMIT) return true
                    } else when {
                        char == '"' -> {
                            inString = true
                            payload = expectingPayload && colon
                            length = 0
                            keyMatches = true
                        }
                        char == ':' && keyCandidate -> {
                            expectingPayload = true
                            colon = true
                            keyCandidate = false
                        }
                        !char.isWhitespace() -> {
                            keyCandidate = false
                            expectingPayload = false
                            colon = false
                        }
                    }
                }
            }
        }
    }

    internal class CompactInput(
        private val compact: File,
        private val original: File,
        private val source: BasicFileAttributes
    ) : FilterInputStream(compact.inputStream().buffered()) {
        /** Called only after typed decoding succeeds, while the entity write lock is held. */
        fun install() {
            val current = Files.readAttributes(original.toPath(), BasicFileAttributes::class.java)
            if (current.size() != source.size() || current.lastModifiedTime() != source.lastModifiedTime() ||
                current.fileKey() != source.fileKey()
            ) return
            super.close()
            FileOutputStream(compact, true).use { it.fd.sync() }
            Files.move(compact.toPath(), original.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }

        override fun close() {
            try { super.close() } finally { compact.delete() }
        }
    }

    private fun copyString(input: Reader, output: Writer, decode: Boolean): String {
        val token = StringBuilder()
        while (true) {
            val c = input.read()
            require(c >= 0) { "JSON 字符串未结束" }
            if (c == '"'.code) return token.toString()
            if (c == '\\'.code) {
                val escaped = input.read()
                require(escaped >= 0) { "JSON 转义未结束" }
                if (!decode) { output.write(c); output.write(escaped) }
                val unit = when (escaped.toChar()) {
                    '"', '\\', '/' -> escaped
                    'b' -> 8
                    'f' -> 12
                    'n' -> 10
                    'r' -> 13
                    't' -> 9
                    'u' -> {
                        val digits = CharArray(4) { input.read().also { require(it >= 0) }.toChar() }
                        if (!decode) output.write(digits)
                        String(digits).toInt(16)
                    }
                    else -> throw IllegalArgumentException("JSON 转义无效")
                }
                if (decode) output.write(unit)
                else if (token.length < 32) token.append(unit.toChar())
            } else {
                require(c >= 32) { "JSON 字符串包含控制字符" }
                output.write(c)
                if (!decode && token.length < 32) token.append(c.toChar())
            }
        }
    }

    companion object {
        const val PREFIX = "chatbar-vibe-file:"
        private const val ENCODED_VIBE = "encodedVibe"
        private const val INLINE_LIMIT = 4096
        private const val SCAN_THRESHOLD = 16 * 1024
    }
}
