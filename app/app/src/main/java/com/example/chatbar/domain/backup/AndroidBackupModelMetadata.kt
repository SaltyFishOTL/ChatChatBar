package com.example.chatbar.domain.backup

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Keeps stable IDs and unknown configuration fields in platform backups. */
internal object AndroidBackupModelMetadata {
    const val SNAPSHOT_NAME = "chatbar-model-metadata-backup.json"
    private val collections = listOf("model_configs", "retrieval_model_config")

    fun contains(relative: String): Boolean {
        val parts = relative.split('/')
        if (parts.first() != "entities") return false
        return when (parts.size) {
            2 -> parts[1] == "app_settings.json" || collections.any { parts[1] == "$it.json" }
            3 -> parts[1] in collections && parts[2].endsWith(".json") &&
                !parts[2].startsWith('.') && '\\' !in parts[2] && ':' !in parts[2]
            else -> false
        }
    }

    fun capture(root: File): Map<String, JsonObject> =
        BackupDataRegistry.entityFiles(root, (collections + "app_settings").toSet()).associate { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            relative to redact(relative, Json.parseToJsonElement(file.readText()).jsonObject)
        }

    fun legacyPath(root: File, destination: File): String? {
        val base = root.canonicalFile.toPath()
        val target = destination.canonicalFile.toPath()
        if (!target.startsWith(base)) return null
        return base.relativize(target).toString().replace(File.separatorChar, '/').takeIf(::contains)
    }

    fun restoreSnapshot(root: File, syncDirectory: (File) -> Unit) {
        val snapshot = File(root, SNAPSHOT_NAME)
        if (!snapshot.isFile) return
        val records = Json.decodeFromString<Map<String, JsonObject>>(snapshot.readText())
        require(records.keys.all(::contains)) { "无效的模型配置备份路径" }
        for ((relative, record) in records) restoreRecord(root, relative, record, syncDirectory)
        Files.delete(snapshot.toPath())
    }

    fun restoreRecord(root: File, relative: String, record: JsonObject, syncDirectory: (File) -> Unit) {
        val parentRoot = root.canonicalFile
        val file = BackupDataRegistry.target(parentRoot, relative)
        val content = redact(relative, record).toString().encodeToByteArray()
        val directory = file.parentFile!!
        Files.createDirectories(directory.toPath())
        val staging = Files.createTempFile(directory.toPath(), ".model-restore-", ".tmp").toFile()
        try {
            staging.outputStream().use { output ->
                output.write(content)
                output.fd.sync()
            }
            Files.move(
                staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
            generateSequence(directory) { if (it == parentRoot) null else it.parentFile }
                .forEach(syncDirectory)
        } finally {
            staging.delete()
        }
    }

    fun redact(relative: String, record: JsonObject): JsonObject {
        require(contains(relative)) { "无效的模型配置备份路径" }
        return JsonObject(record.mapValues { (field, value) ->
            if (llmCredentialRedaction(relative, listOf(field)) != null) JsonPrimitive("") else value
        })
    }
}
