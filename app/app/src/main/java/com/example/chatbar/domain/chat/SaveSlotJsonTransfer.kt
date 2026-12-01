package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.SaveSlot
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

object SaveSlotJsonTransfer {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun write(slot: SaveSlot, output: OutputStream) {
        json.encodeToStream(SaveSlot.serializer(), slot, output)
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun read(input: InputStream): SaveSlot =
        json.decodeFromStream(SaveSlot.serializer(), input)

    internal fun restoredEntityId(sessionId: String, archivedId: String): String =
        UUID.nameUUIDFromBytes("$sessionId\u0000$archivedId".toByteArray(Charsets.UTF_8)).toString()

    /** Older inline import and export can write the destination ID into the archive header. */
    internal fun sourceSessionIdForRestore(slot: SaveSlot): String? {
        val snapshot = slot.memorySnapshot ?: return null
        val graphOwners = buildSet {
            snapshot.legacyCommit?.sessionId?.let(::add)
            snapshot.nodes.forEach { add(it.sessionId) }
        }
        return graphOwners.singleOrNull()?.takeIf(String::isNotBlank)
    }
}
