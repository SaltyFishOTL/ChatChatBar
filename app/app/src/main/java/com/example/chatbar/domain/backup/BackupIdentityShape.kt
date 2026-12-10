package com.example.chatbar.domain.backup

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonNames

/** Positive structure evidence for the existing identity roles, not resource ownership.
 * Unknown JSON and free map values stay authored data. Stream paths are indivisible:
 * neither dots in keys nor array positions create a declared DTO path. */
@OptIn(ExperimentalSerializationApi::class)
internal object BackupIdentityShape {
    private data class Resolution(val descriptor: SerialDescriptor, val path: List<String>)

    private fun resolve(type: String, path: List<String>): Resolution? {
        var descriptor = BackupDataRegistry.entitySerializers[type]?.descriptor ?: return null
        val canonical = ArrayList<String>(path.size)
        for (part in path) {
            while (descriptor.kind == StructureKind.LIST) descriptor = descriptor.getElementDescriptor(0)
            if (descriptor.serialName.startsWith("kotlinx.serialization.json.")) return null
            if (descriptor.kind == StructureKind.MAP) {
                // Only a declared DTO value can contain further reference fields.
                // Map<String,String>, open JSON and source-turn lists are not roles.
                val value = descriptor.getElementDescriptor(1)
                if (value.kind != StructureKind.CLASS && value.kind != StructureKind.OBJECT ||
                    value.serialName.startsWith("kotlinx.serialization.json.")) return null
                descriptor = value
                canonical.add(part)
                continue
            }
            if (descriptor.kind != StructureKind.CLASS && descriptor.kind != StructureKind.OBJECT) return null
            val index = (0 until descriptor.elementsCount).firstOrNull {
                descriptor.getElementName(it) == part || descriptor.getElementAnnotations(it)
                    .filterIsInstance<JsonNames>().any { aliases -> part in aliases.names }
            } ?: return null
            canonical.add(descriptor.getElementName(index))
            descriptor = descriptor.getElementDescriptor(index)
        }
        return Resolution(descriptor, canonical)
    }

    fun referencePath(type: String, path: List<String>): List<String>? {
        val result = resolve(type, path) ?: return null
        var leaf = result.descriptor
        while (leaf.kind == StructureKind.LIST) leaf = leaf.getElementDescriptor(0)
        return result.path.takeIf { leaf.kind is kotlinx.serialization.descriptors.PrimitiveKind }
    }

    /** Decide whether a requested field needs a bounded value before reading it.
     * Enum discriminators are catalog inputs too; open JSON/map text is not. */
    fun captureField(type: String, path: List<String>): Boolean {
        if (csvReference(type, path)) return true
        var leaf = resolve(type, path)?.descriptor ?: return false
        while (leaf.kind == StructureKind.LIST) leaf = leaf.getElementDescriptor(0)
        return leaf.kind is kotlinx.serialization.descriptors.PrimitiveKind ||
            leaf.kind == kotlinx.serialization.descriptors.SerialKind.ENUM
    }

    fun csvReference(type: String, path: List<String>): Boolean =
        (type == "vector_chunks" && path.size == 2 && path.first() == "metadata" ||
            type == "save_slots" && path.size == 3 && path.take(2) == listOf("vectorChunks", "metadata")) &&
            path.lastOrNull() in setOf("messageIds", com.example.chatbar.domain.rag.ChatMemoryIndexPolicy.ACTION_CHOICE_SOURCE_IDS)

    fun declaredObject(type: String, path: List<String>, serialName: String): Boolean {
        var descriptor = resolve(type, path)?.descriptor ?: return false
        while (descriptor.kind == StructureKind.LIST) descriptor = descriptor.getElementDescriptor(0)
        return descriptor.serialName == serialName
    }

    fun mapPath(type: String, path: List<String>): List<String>? = resolve(type, path)?.let {
        it.path.takeIf { _ -> it.descriptor.kind == StructureKind.MAP &&
            !it.descriptor.serialName.startsWith("kotlinx.serialization.json.") }
    }
}
