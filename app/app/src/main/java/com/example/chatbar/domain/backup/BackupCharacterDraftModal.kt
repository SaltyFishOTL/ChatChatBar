package com.example.chatbar.domain.backup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The character editor persists the modal as a JSON string. Preserve that wire format. */
internal fun mapEditorDraftModal(
    text: String,
    mapPath: (String, List<String>) -> String,
    mapId: (String, List<String>) -> String
): String {
    val modal = try {
        backupJson.parseToJsonElement(text) as? JsonObject ?: return text
    } catch (_: SerializationException) {
        return text
    }
    val kind = (modal["kind"] as? JsonPrimitive)?.content
    val mapped = when (kind) {
        "CHARACTER" -> {
            val character = modal["character"] as? JsonObject ?: return text
            val fields = listOf("openModalState", "character")
            val remapped = character.mapText("appearanceImage") { mapPath(it, fields + "appearanceImage") }
                .mapText("id") { mapId(it, fields + "id") }
            JsonObject(modal + ("character" to remapped))
        }
        "EDIT_DOCUMENT" -> modal.mapText("documentId") { mapId(it, listOf("openModalState", "documentId")) }
        else -> return text
    }
    return if (mapped == modal) text else mapped.toString()
}

private fun JsonObject.mapText(key: String, transform: (String) -> String): JsonObject {
    val text = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return this
    return JsonObject(this + (key to JsonPrimitive(transform(text))))
}
