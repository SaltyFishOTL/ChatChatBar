package com.example.chatbar.data.repository

import android.util.Log
import android.util.JsonReader
import android.util.JsonToken
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.local.entity.SaveSlotImagePolicy
import com.example.chatbar.data.local.entity.SaveSlotSummary
import com.example.chatbar.data.local.entity.toSummary
import com.example.chatbar.domain.chat.SaveSlotPackageStorage
import com.example.chatbar.domain.backup.LocalDataMaintenance
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * 存档槽位仓库
 */
class SaveSlotRepository(
    private val storage: JsonFileStorage,
    private val packageStorage: SaveSlotPackageStorage
) {

    companion object {
        private const val ENTITY_TYPE = "save_slots"
        private const val DELETIONS = "pending_save_slot_deletions"
    }

    private val _saveSlots = MutableStateFlow<List<SaveSlotSummary>>(emptyList())
    val saveSlots: Flow<List<SaveSlotSummary>> = _saveSlots.asStateFlow()

    private var initialized = false
    private val mutations = Mutex()

    suspend fun initialize() = mutations.withLock { initializeLocked() }

    private suspend fun initializeLocked() {
        if (initialized) return
        refreshCache()
        initialized = true
    }

    private suspend fun refreshCache() {
        _saveSlots.value = storage.mapRawFilesUncached(ENTITY_TYPE, transform = ::readSummary)
            .sortedByDescending { it.createdAt }
    }

    suspend fun getAll(): List<SaveSlotSummary> {
        initialize()
        return _saveSlots.value
    }

    /** 获取某会话的所有存档 */
    suspend fun getBySessionId(sessionId: String): List<SaveSlotSummary> {
        return getAll().filter { it.sessionId == sessionId }
    }

    suspend fun getSummaryById(id: String): SaveSlotSummary? =
        getAll().firstOrNull { it.id == id }

    fun observeBySessionId(sessionId: String): Flow<List<SaveSlotSummary>> {
        return _saveSlots.map { list ->
            list.filter { it.sessionId == sessionId }
                .sortedByDescending { it.createdAt }
        }
    }

    suspend fun getById(id: String): SaveSlot? {
        return storage.loadEntity(ENTITY_TYPE, id, SaveSlot.serializer())
    }

    suspend fun exportLegacyRaw(id: String, output: OutputStream) {
        storage.copyEntityRawUncached(ENTITY_TYPE, id, output)
    }

    suspend fun save(slot: SaveSlot) = LocalDataMaintenance.access { mutations.withLock {
        check(pendingDeletion(slot.id) == null) { "该存档正在删除" }
        try {
            storage.playerAvatarMedia.changing(null, slot.playerAvatar?.imagePath) {
                storage.saveEntityUncached(ENTITY_TYPE, slot.id, slot, SaveSlot.serializer())
                _saveSlots.value = (_saveSlots.value.filterNot { it.id == slot.id } + slot.toSummary())
                    .sortedByDescending { it.createdAt }
            }
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { storage.playerAvatarMedia.collectSafely() }
        }
    } }

    suspend fun delete(id: String) = LocalDataMaintenance.access { mutations.withLock {
        initializeLocked()
        val pending = pendingDeletion(id)
        val summary = _saveSlots.value.firstOrNull { it.id == id }
        if (pending != null) finishDeletion(pending)
        else if (summary != null) beginDeletion(summary)
    } }

    /** 删除某会话的所有存档 */
    suspend fun deleteBySessionId(sessionId: String) = LocalDataMaintenance.access { mutations.withLock {
        initializeLocked()
        val summaries = storage.mapRawFilesUncached(ENTITY_TYPE, requireComplete = true, transform = ::readSummary)
        pendingDeletions().filter { it.sessionId == sessionId }.forEach { finishDeletion(it) }
        summaries.filter { it.sessionId == sessionId }.forEach { beginDeletion(it) }
    } }

    internal suspend fun resumePendingDeletions() = LocalDataMaintenance.access { mutations.withLock {
        pendingDeletions().forEach { pending ->
            try {
                finishDeletion(pending)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("SaveSlotRepository", "Pending save-slot deletion failed", error)
            }
        }
    } }

    private suspend fun pendingDeletion(id: String): PendingDeletion? =
        storage.loadEntity(DELETIONS, id, PendingDeletion.serializer(), requireReadable = true)

    private suspend fun pendingDeletions(): List<PendingDeletion> =
        storage.loadAll(DELETIONS, PendingDeletion.serializer(), requireComplete = true)

    private suspend fun beginDeletion(summary: SaveSlotSummary) {
        val pending = PendingDeletion(summary.id, summary.sessionId)
        storage.saveEntity(DELETIONS, pending.id, pending, PendingDeletion.serializer())
        finishDeletion(pending)
    }

    private suspend fun finishDeletion(pending: PendingDeletion) {
        try {
            storage.deleteEntityUncached(ENTITY_TYPE, pending.id, requireSuccessfulDelete = true)
            _saveSlots.value = _saveSlots.value.filterNot { it.id == pending.id }
            check(packageStorage.deleteBySlotId(pending.id)) { "存档已移除，附件包清理将在重启时重试" }
            storage.deleteEntity<PendingDeletion>(DELETIONS, pending.id, requireSuccess = true)
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { storage.playerAvatarMedia.collectSafely() }
        }
    }

    @Serializable
    private data class PendingDeletion(val id: String, val sessionId: String)

    private fun readSummary(storageId: String, input: InputStream): SaveSlotSummary? {
        var id = storageId
        var sessionId = ""
        var name = ""
        var description: String? = null
        var chatBackground: String? = null
        var schemaVersion = 1
        var createdAt = 0L
        var inlineMessageCount = 0
        var inlineImageCount = 0
        var inlineAudioCount = 0
        var packageMessageCount: Int? = null
        var packageImageCount: Int? = null
        var packageAudioCount: Int? = null
        var imagePolicy = SaveSlotImagePolicy.ORIGINAL
        var includeAudio = true
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "id" -> id = reader.nextString()
                    "sessionId" -> sessionId = reader.nextString()
                    "name" -> name = reader.nextString()
                    "description" -> description = reader.nextNullableString()
                    "chatBackground" -> chatBackground = reader.nextNullableString()
                    "schemaVersion" -> schemaVersion = reader.nextInt()
                    "createdAt" -> createdAt = reader.nextLong()
                    "imagePolicy" -> imagePolicy = runCatching {
                        SaveSlotImagePolicy.valueOf(reader.nextString())
                    }.getOrDefault(SaveSlotImagePolicy.ORIGINAL)
                    "includeAudio" -> includeAudio = reader.nextBoolean()
                    "messages" -> inlineMessageCount = reader.countArrayValues()
                    "imageResources" -> inlineImageCount = reader.countObjectValues()
                    "audioResources" -> inlineAudioCount = reader.countObjectValues()
                    "packageRef" -> {
                        if (reader.peek() == JsonToken.NULL) {
                            reader.nextNull()
                        } else {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "messageCount" -> packageMessageCount = reader.nextInt()
                                    "imageCount" -> packageImageCount = reader.nextInt()
                                    "audioCount" -> packageAudioCount = reader.nextInt()
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        if (sessionId.isBlank() || name.isBlank()) return null
        return SaveSlotSummary(
            id = id,
            sessionId = sessionId,
            name = name,
            description = description,
            messageCount = packageMessageCount ?: inlineMessageCount,
            createdAt = createdAt,
            schemaVersion = schemaVersion,
            imagePolicy = imagePolicy,
            imageCount = packageImageCount ?: inlineImageCount,
            includeAudio = includeAudio,
            audioCount = packageAudioCount ?: inlineAudioCount,
            chatBackground = chatBackground
        )
    }
}

private fun JsonReader.nextNullableString(): String? = if (peek() == JsonToken.NULL) {
    nextNull()
    null
} else {
    nextString()
}

private fun JsonReader.countArrayValues(): Int {
    var count = 0
    beginArray()
    while (hasNext()) {
        skipValue()
        count++
    }
    endArray()
    return count
}

private fun JsonReader.countObjectValues(): Int {
    var count = 0
    beginObject()
    while (hasNext()) {
        nextName()
        skipValue()
        count++
    }
    endObject()
    return count
}
