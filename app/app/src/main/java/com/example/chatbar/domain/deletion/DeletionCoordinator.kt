package com.example.chatbar.domain.deletion

import com.example.chatbar.domain.chat.StoryOutlineCoordinator
import com.example.chatbar.domain.draft.EditorDraftAssetService
import com.example.chatbar.data.repository.EditorDraftRepository

import android.util.Log
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.ChunkSourceType
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.MomentRepository
import com.example.chatbar.data.repository.MemoryRepository
import com.example.chatbar.data.repository.SaveSlotRepository
import com.example.chatbar.data.repository.VoiceMessageRepository
import com.example.chatbar.domain.rag.RagRepository
import com.example.chatbar.domain.image.NovelAiImageStorage
import com.example.chatbar.domain.memory.LongTermMemoryAutoMaintenanceCoordinator
import com.example.chatbar.domain.card.CharacterMediaCleanup
import com.example.chatbar.domain.card.assetPaths
import com.example.chatbar.domain.voice.FishAudioStorage
import com.example.chatbar.domain.voice.FishAudioGenerationCoordinator
import com.example.chatbar.domain.voice.VoicePlaybackController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import java.security.MessageDigest

class DeletionCoordinator(
    private val storage: JsonFileStorage,
    private val characterRepository: CharacterRepository,
    private val chatRepository: ChatRepository,
    private val saveSlotRepository: SaveSlotRepository,
    private val ragRepository: RagRepository,
    private val memoryRepository: MemoryRepository,
    private val momentRepository: MomentRepository,
    private val imageStorage: NovelAiImageStorage,
    private val voiceRepository: VoiceMessageRepository,
    private val voiceStorage: FishAudioStorage,
    private val voicePlayback: VoicePlaybackController,
    private val voiceGeneration: FishAudioGenerationCoordinator,
    private val memoryMaintenance: LongTermMemoryAutoMaintenanceCoordinator,
    private val storyOutlines: StoryOutlineCoordinator,
    private val draftAssets: EditorDraftAssetService? = null,
    private val draftRepository: EditorDraftRepository? = null,
) {
    private val cleanupMutex = Mutex()

    suspend fun deleteCharacter(id: String) = com.example.chatbar.domain.backup.LocalDataMaintenance.access {
        cleanupMutex.withLock {
            val card = characterRepository.getById(id, requireReadable = true) ?: return@withLock
            submit(PendingDeletion.forCharacter(card, fingerprint(CharacterCard.serializer(), card)))
        }
    }

    suspend fun deleteSession(id: String) = com.example.chatbar.domain.backup.LocalDataMaintenance.access {
        cleanupMutex.withLock {
            memoryMaintenance.cancelAndJoinForSession(id)
            voiceGeneration.cancelAndJoinForSession(id)
            storyOutlines.cancelAndJoinForDeletion(id)
            val session = chatRepository.getSessionForDeletion(id) ?: return@withLock
            submit(PendingDeletion.forSession(id, fingerprint(ChatSession.serializer(), session)))
        }
    }

    suspend fun resumePending() {
        drainPending()
        try {
            draftRepository?.withDraftsForAssetCleanup { remaining -> draftAssets?.resumeRetirements(remaining) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Log.e(TAG, "Draft resource cleanup awaits retry", error) }
    }

    private suspend fun submit(task: PendingDeletion) {
        val prepared = prepareDraftRetirement(task)
        storage.saveEntity(TASK_TYPE, prepared.id, prepared, PendingDeletion.serializer())
        check(complete(prepared)) { "记录已更新，请重新确认删除" }
    }

    private suspend fun drainPending() = com.example.chatbar.domain.backup.LocalDataMaintenance.access {
        cleanupMutex.withLock {
            storage.loadAll(TASK_TYPE, PendingDeletion.serializer())
                .sortedBy { it.createdAt }
                .forEach { task ->
                    try {
                        complete(task)
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        Log.e(TAG, "Pending deletion cleanup failed: ${task.id}", error)
                    }
                }
        }
    }

    private fun retirementOrigin(task: PendingDeletion) = "${task.id}:${task.ownerFingerprint}"

    private suspend fun prepareDraftRetirement(task: PendingDeletion): PendingDeletion {
        if (task.type != PendingDeletionType.CHARACTER || task.draftRetirementId != null || draftAssets == null) return task
        // An old task without a frozen candidate must not snapshot replacement bytes
        // after its original owner has disappeared or changed.
        val current = characterRepository.getById(task.ownerId, requireReadable = true) ?: return task
        if (task.ownerFingerprint != fingerprint(CharacterCard.serializer(), current)) return task
        // Only a confirmed card's declared paths gain URI/root-relative resolution.
        // The draft service's raw files parameter remains absolute-path only.
        val paths = task.filePaths.mapNotNull(storage::canonicalMediaPath).toSet()
        return task.copy(draftRetirementId = draftAssets.prepareRetirement(
            // This parent task must remain pending on a physical cleanup failure.
            files = paths, requireFileDeletion = true, originKey = retirementOrigin(task)))
    }

    private suspend fun complete(task: PendingDeletion): Boolean {
        val prepared = prepareDraftRetirement(task)
        if (prepared != task) storage.saveEntity(TASK_TYPE, prepared.id, prepared, PendingDeletion.serializer())
        val removed = process(prepared)
        if (!removed) prepared.draftRetirementId?.let { draftAssets?.cancelRetirement(it) }
        storage.deleteUncachedIfUnchanged(TASK_TYPE, prepared.id, prepared, PendingDeletion.serializer())
        return removed
    }

    private suspend fun process(task: PendingDeletion): Boolean {
        when (task.type) {
            PendingDeletionType.CHARACTER -> {
                if (!characterRepository.deleteWhen(task.ownerId) {
                        task.ownerFingerprint == fingerprint(CharacterCard.serializer(), it)
                    }) return false
                // Historical posts own their saved author identity and media independently of the card.
                CharacterMediaCleanup.deleteUnreferenced(storage, task.filePaths)
                task.draftRetirementId?.let { retirement ->
                    draftRepository?.withDraftsForAssetCleanup { remaining ->
                        draftAssets?.completeRetirement(retirement, remaining, retirementOrigin(task))
                    }
                }
                ragRepository.deleteChunksBySource(ChunkSourceType.DOCUMENT, task.ownerId, requireSuccessfulDelete = true)
                momentRepository.deletePendingTasksForCharacter(task.ownerId)
            }

            PendingDeletionType.SESSION -> {
                memoryMaintenance.cancelAndJoinForSession(task.ownerId)
                voiceGeneration.cancelAndJoinForSession(task.ownerId)
                storyOutlines.cancelAndJoinForDeletion(task.ownerId)
                if (!chatRepository.deleteSessionRecordWhen(task.ownerId) {
                        task.ownerFingerprint == fingerprint(ChatSession.serializer(), it)
                    }) return false
                chatRepository.deleteMessagesForSession(task.ownerId)
                saveSlotRepository.deleteBySessionId(task.ownerId)
                ragRepository.deleteChunksBySource(ChunkSourceType.CHAT_MEMORY, task.ownerId, requireSuccessfulDelete = true)
                memoryRepository.deleteForSession(task.ownerId)
                check(imageStorage.deleteSession(task.ownerId)) { "无法清理会话生成图片: ${task.ownerId}" }
                val removedVoices = voiceRepository.deleteForSession(task.ownerId)
                if (removedVoices.any { it.id == voicePlayback.state.value.currentVoiceId }) {
                    voicePlayback.stop()
                }
                check(voiceStorage.deleteSession(task.ownerId)) { "无法清理会话语音: ${task.ownerId}" }
            }
        }
        return true
    }

    private fun <T> fingerprint(serializer: KSerializer<T>, value: T): String =
        MessageDigest.getInstance("SHA-256")
            .digest(storage.json.encodeToString(serializer, value).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "DeletionCoordinator"
        const val TASK_TYPE = "pending_deletions"
    }
}

@Serializable
private data class PendingDeletion(
    val id: String,
    val type: PendingDeletionType,
    val ownerId: String,
    val filePaths: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val ownerFingerprint: String? = null,
    val draftRetirementId: String? = null,
) {
    companion object {
        fun forCharacter(card: CharacterCard, fingerprint: String) = PendingDeletion(
            id = "character_${card.id}",
            type = PendingDeletionType.CHARACTER,
            ownerId = card.id,
            filePaths = card.assetPaths(),
            ownerFingerprint = fingerprint
        )

        fun forSession(id: String, fingerprint: String) = PendingDeletion(
            id = "session_$id",
            type = PendingDeletionType.SESSION,
            ownerId = id,
            ownerFingerprint = fingerprint
        )
    }
}

@Serializable
private enum class PendingDeletionType {
    CHARACTER,
    SESSION
}
