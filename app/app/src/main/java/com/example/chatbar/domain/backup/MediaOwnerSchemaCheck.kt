package com.example.chatbar.domain.backup

import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.GeneratedVoiceMessage
import com.example.chatbar.data.local.entity.SaveSlotAudioResource
import com.example.chatbar.data.local.entity.SaveSlotImageResource
import com.example.chatbar.data.local.entity.VectorChunk
import com.example.chatbar.domain.image.NovelAiDesignTurn
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.decodeFromStream

/** A syntactically valid, unreadable owner cannot prove that its media is orphaned. */
internal object MediaOwnerSchemaCheck {
    private val json = Json { ignoreUnknownKeys = true }

    @OptIn(ExperimentalSerializationApi::class)
    private fun knownPath(root: SerialDescriptor, fields: List<String>): Boolean {
        var descriptor = root
        for (field in fields) {
            while (descriptor.kind == StructureKind.LIST) descriptor = descriptor.getElementDescriptor(0)
            descriptor = when (descriptor.kind) {
                StructureKind.MAP -> descriptor.getElementDescriptor(1)
                StructureKind.CLASS, StructureKind.OBJECT -> {
                    val primary = descriptor.getElementIndex(field)
                    val index = if (primary != CompositeDecoder.UNKNOWN_NAME) primary else {
                        (0 until descriptor.elementsCount).firstOrNull { candidate ->
                            descriptor.getElementAnnotations(candidate).filterIsInstance<JsonNames>()
                                .any { field in it.names }
                        } ?: return false
                    }
                    descriptor.getElementDescriptor(index)
                }
                // Let the actual polymorphic serializer decide its discriminator.
                is PolymorphicKind -> return true
                else -> return false
            }
        }
        return true
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun validate(
        file: File,
        serializer: KSerializer<*>,
        editorDraft: Boolean,
        checkActive: () -> Unit
    ) {
        // Spool the existing bounded-text validation projection rather than retaining
        // complete message bodies or inline archive media in memory. Hidden non-JSON
        // staging is excluded from registered stores and archive selection.
        val scratch = Files.createTempFile(file.parentFile.toPath(), ".media-owner-", ".tmp")
        var failure: Throwable? = null
        try {
            file.strictUtf8Reader().use { input ->
                Files.newBufferedWriter(scratch).use { output ->
                    BackupJsonStream(
                        input, output, validationSkeleton = true, editorDraft = editorDraft,
                        checkActive = checkActive,
                        // Unknown fields are opaque to this DTO. Skip them only in
                        // this disposable projection, never in the raw owner or
                        // in the separate original resource-reference scan.
                        replaceValue = { fields ->
                            if (knownPath(serializer.descriptor, fields)) null else "null"
                        },
                        validateRecord = { collection, record ->
                            if (serializer.descriptor.getElementIndex(collection) != CompositeDecoder.UNKNOWN_NAME) when (collection) {
                                "messages" -> json.decodeFromString(ChatMessage.serializer(), record)
                                "vectorChunks" -> json.decodeFromString(VectorChunk.serializer(), record)
                                "voiceMessages" -> json.decodeFromString(GeneratedVoiceMessage.serializer(), record)
                                "imageResources" -> json.decodeFromString(SaveSlotImageResource.serializer(), record)
                                "audioResources" -> json.decodeFromString(SaveSlotAudioResource.serializer(), record)
                                "turns" -> json.decodeFromString(NovelAiDesignTurn.serializer(), record)
                            }
                        }
                    ) { value, _ -> value }.copy()
                }
            }
            checkActive()
            Files.newInputStream(scratch).buffered().use { json.decodeFromStream(serializer, it) }
            checkActive()
        } catch (error: Throwable) {
            val reported = if (error is CancellationException || error !is Exception) error
                else IOException("无法确认素材归属：${file.name}", error)
            failure = reported
            throw reported
        } finally {
            try {
                Files.deleteIfExists(scratch)
            } catch (cleanup: Exception) {
                if (failure != null) failure.addSuppressed(cleanup) else throw cleanup
            }
        }
    }
}
