package com.example.chatbar.domain.backup

import java.io.File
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

    fun capture(root: File): Map<String, JsonObject> = buildMap {
        val entities = File(root, "entities")
        val singletons = (collections + "app_settings").map { File(entities, "$it.json") }
        val records = collections.flatMap { type ->
            val directory = File(entities, type)
            if (directory.exists()) {
                requireNotNull(directory.listFiles()) { "无法读取模型配置备份目录" }.asList()
            } else emptyList()
        }
        for (file in singletons + records) {
            val relative = file.relativeTo(root).invariantSeparatorsPath
            if (!AndroidBackupModelMetadata.contains(relative) || !file.exists()) continue
            val source = BackupDataRegistry.target(root, relative)
            put(relative, redact(relative, Json.parseToJsonElement(source.readText()).jsonObject))
        }
    }

    fun redact(relative: String, record: JsonObject): JsonObject {
        require(contains(relative)) { "无效的模型配置备份路径" }
        return JsonObject(record.mapValues { (field, value) ->
            if (llmCredentialRedaction(relative, listOf(field)) != null) JsonPrimitive("") else value
        })
    }
}
