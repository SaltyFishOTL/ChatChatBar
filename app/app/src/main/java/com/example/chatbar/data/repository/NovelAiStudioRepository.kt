package com.example.chatbar.data.repository

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.domain.backup.LocalDataMaintenance
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiHistoryApplyMode
import com.example.chatbar.domain.image.NovelAiHistoryFoldPreference
import com.example.chatbar.domain.image.NovelAiHistoryImageDeleteResult
import com.example.chatbar.domain.image.NovelAiHistoryImageSelection
import com.example.chatbar.domain.image.NovelAiHistoryDeletionPolicy
import com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX
import com.example.chatbar.domain.image.NovelAiImageStorage
import com.example.chatbar.domain.image.NovelAiImageUseTarget
import com.example.chatbar.domain.image.NovelAiStudioDraft
import com.example.chatbar.domain.image.NovelAiStudioUndoDraft
import com.example.chatbar.domain.image.NovelAiGuidanceEditorCheckpoint
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiGenerationSettings
import com.example.chatbar.domain.image.NovelAiPromptPlan
import com.example.chatbar.domain.image.NovelAiHistoryFoldType
import com.example.chatbar.domain.image.NovelAiImageGuidanceDraft
import com.example.chatbar.domain.image.applyDesignedPromptPlan
import com.example.chatbar.domain.image.applyReversePromptPlan
import com.example.chatbar.domain.image.applyHistoryRecipe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.chatbar.domain.image.studioPerf
import android.database.sqlite.SQLiteDatabaseCorruptException
import kotlinx.serialization.SerializationException
import java.io.File

class NovelAiStudioRepository(
    private val storage: JsonFileStorage,
    private val imageStorage: NovelAiImageStorage,
    historyIndexFile: File,
    legacyHistoryIndexFile: File? = null
) {
    private val _draft = MutableStateFlow<NovelAiStudioDraft?>(null)
    val draft: StateFlow<NovelAiStudioDraft?> = _draft.asStateFlow()
    private val _pendingGuidanceEditorTarget = MutableStateFlow<NovelAiImageUseTarget?>(null)
    val pendingGuidanceEditorTarget: StateFlow<NovelAiImageUseTarget?> =
        _pendingGuidanceEditorTarget.asStateFlow()
    private val draftMutex = Mutex()
    private val draftStateLock = Any()
    private val undoMutex = Mutex()
    private val checkpointMutex = Mutex()
    private val historyMutex = Mutex()
    private val indexMutex = Mutex()
    private val index = NovelAiHistoryIndexStore(historyIndexFile, legacyHistoryIndexFile)
    private val detailMutex = Mutex()
    private val details = LinkedHashMap<String, NovelAiGenerationHistoryEntry>(8, 0.75f, true)
    private var detailRevision: JsonFileStorage.EntityWriteSignal? = null
    @Volatile private var indexedRevision: JsonFileStorage.EntityWriteSignal? = null
    private val _hasHistoryUndo = MutableStateFlow(false)
    val hasHistoryUndo = _hasHistoryUndo.asStateFlow()
    private val _guidanceCheckpoint = MutableStateFlow<NovelAiImageGuidanceDraft?>(null)
    val guidanceCheckpoint = _guidanceCheckpoint.asStateFlow()
    private var undoInitialized = false
    private var checkpointLoaded = false
    internal val historyWrites = storage.observeEntityWriteRevision(HISTORY_ENTITY)

    private val _cachedRecentHistory = MutableStateFlow<List<NovelAiHistorySummary>?>(null)
    val cachedRecentHistory: StateFlow<List<NovelAiHistorySummary>?> = _cachedRecentHistory.asStateFlow()
    @Volatile private var cachedRecovery = 0L
    private var handledRecovery = 0L
    private val reconcileMutex = Mutex()
    @Volatile private var detailIndexGeneration = 0L
    private var loadedDetailGeneration = 0L

    suspend fun warmRecentFromExistingIndex() = studioPerf("recent_cache_ms") {
        withContext(Dispatchers.IO) {
            indexMutex.withLock {
                val revision = historyWrites.value
                if (_cachedRecentHistory.value != null || revision.revision != 0L) return@withLock
                try {
                    index.migrateLegacy()
                    val recent = index.existingRecent(RECENT_HISTORY_LIMIT)
                    if (!recent.isNullOrEmpty() && historyWrites.value == revision) {
                        _cachedRecentHistory.value = recent
                    }
                } catch (error: Exception) {
                    if (error !is SQLiteDatabaseCorruptException && error !is SerializationException) throw error
                    System.err.println("Studio history index warmup: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    fun observeRecentHistory(limit: Int): Flow<List<NovelAiHistorySummary>> = channelFlow {
        if (limit <= 0) {
            send(emptyList())
            return@channelFlow
        }
        if (limit > RECENT_HISTORY_LIMIT) {
            historyWrites.collect { send(withHistoryIndex { recent(limit) }) }
            return@channelFlow
        }
        launch {
            val continueAfter = System.nanoTime() + RECENT_RECONCILE_DELAY_MS * 1_000_000
            warmRecentFromExistingIndex()
            if (!cachedRecentHistory.value.isNullOrEmpty()) {
                delay(((continueAfter - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
            }
            var verifyDirectory = true
            historyWrites.collect {
                refreshHistoryIndex(verifyDirectory, continueAfter)
                verifyDirectory = false
            }
        }
        combine(cachedRecentHistory, historyWrites) { entries, revision ->
            entries?.takeIf { cachedRecovery == revision.recovery }
        }.filterNotNull().collect { send(it.take(limit)) }
    }.distinctUntilChanged()

    internal suspend fun queryHistory(search: String = "", fold: NovelAiHistoryFoldType? = null) =
        withHistoryIndex { query(search, fold) }

    private suspend fun <T : Any> withHistoryIndex(query: suspend NovelAiHistoryIndexStore.() -> T): T =
        withContext(Dispatchers.IO) {
            while (true) {
                refreshHistoryIndex()
                val result = indexMutex.withLock {
                    val revision = historyWrites.value
                    if (indexedRevision == revision) query(index) else null
                }
                if (result != null) return@withContext result
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

    /** Returns whether this refresh needed per-record stat calls. */
    internal suspend fun refreshHistoryIndex(
        verifyDirectory: Boolean = false, continueAfter: Long = 0L
    ): Boolean = withContext(Dispatchers.IO) {
        reconcileMutex.withLock {
            val revision = historyWrites.value
            if (!verifyDirectory && indexedRevision == revision && index.exists()) return@withLock false
            studioPerf("recent_reconcile_ms") {
                try {
                    reconcileHistory(verifyDirectory, continueAfter)
                } catch (error: Exception) {
                    if (error !is SQLiteDatabaseCorruptException && error !is SerializationException) throw error
                    System.err.println("Rebuilding Studio history index: ${error.javaClass.simpleName}")
                    indexMutex.withLock { resetHistoryIndex() }
                    reconcileHistory(verifyDirectory = true, continueAfter)
                }
            }
        }
    }

    private suspend fun reconcileHistory(verifyDirectory: Boolean, continueAfter: Long): Boolean {
        var scanned = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val revision = historyWrites.value
            val previous = indexMutex.withLock {
                if (handledRecovery != revision.recovery || indexedRevision != null && !index.exists()) {
                    resetHistoryIndex()
                    handledRecovery = revision.recovery
                }
                index.migrateLegacy()
                indexedRevision
            }
            val changed = revision.changedIds
            if (!verifyDirectory && previous != null && revision.follows(previous) &&
                changed != null && changed.size <= INDEX_DELTA_LIMIT
            ) {
                val records = changed.associateWith { id -> readIndexRecord(id) }
                indexMutex.withLock {
                    if (historyWrites.value == revision) {
                        index.writeFingerprint(null)
                        records.forEach { (id, record) ->
                            if (record == null) index.remove(id) else index.upsert(id, record.first, record.second)
                        }
                        indexedRevision = revision
                        publishRecent(revision)
                    }
                }
            } else {
                val directory = storage.entityDirectorySnapshot(HISTORY_ENTITY)
                val canReuse = (previous == null && revision.revision == 0L || previous == revision) &&
                    indexMutex.withLock { index.fingerprint() == directory.fingerprint }
                if (!canReuse) {
                    scanned = true
                    indexedRevision = null
                    val files = storage.entityFileStamps(HISTORY_ENTITY, directory.ids)
                    index.reconcile(
                        files, indexMutex,
                        onPriorityIndexed = {
                            indexMutex.withLock { publishRecent(revision) }
                            if (continueAfter != 0L) {
                                delay(((continueAfter - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
                            }
                        },
                        read = ::readIndexRecord
                    )
                    val after = storage.entityDirectorySnapshot(HISTORY_ENTITY)
                    if (after.fingerprint != directory.fingerprint || historyWrites.value != revision) {
                        // A partial rebuild must be compared from the authoritative directory again.
                        continue
                    }
                    detailIndexGeneration++
                }
                indexMutex.withLock {
                    if (historyWrites.value == revision) {
                        if (!canReuse) index.writeFingerprint(directory.fingerprint)
                        indexedRevision = revision
                        publishRecent(revision)
                    }
                }
            }
            if (historyWrites.value == revision) return scanned
        }
    }

    private suspend fun publishRecent(revision: JsonFileStorage.EntityWriteSignal) {
        val entries = index.recent(RECENT_HISTORY_LIMIT)
        if (historyWrites.value == revision) {
            cachedRecovery = revision.recovery
            _cachedRecentHistory.value = entries
        }
    }

    private fun resetHistoryIndex() {
        index.reset()
        indexedRevision = null
        _cachedRecentHistory.value = null
    }

    private fun JsonFileStorage.EntityWriteSignal.follows(previous: JsonFileStorage.EntityWriteSignal): Boolean =
        recovery == previous.recovery && revision == previous.revision + 1

    private suspend fun readIndexRecord(id: String) = try {
        storage.loadEntityWithStamp(HISTORY_ENTITY, id, NovelAiGenerationHistoryEntry.serializer())
    } catch (error: IllegalArgumentException) {
        System.err.println("Studio history record $id: ${error.javaClass.simpleName}")
        null
    }

    internal suspend fun invalidateHistoryIndex() = withContext(Dispatchers.IO) {
        reconcileMutex.withLock {
            indexMutex.withLock {
                storage.invalidateRecoveredEntities(setOf(HISTORY_ENTITY))
                resetHistoryIndex()
                handledRecovery = historyWrites.value.recovery
            }
        }
    }

    suspend fun loadHistory(id: String): NovelAiGenerationHistoryEntry? = detailMutex.withLock {
        val revision = historyWrites.value
        if (detailRevision != revision || loadedDetailGeneration != detailIndexGeneration) {
            detailRevision = revision
            loadedDetailGeneration = detailIndexGeneration
            details.clear()
        }
        details[id] ?: storage.loadEntity(HISTORY_ENTITY, id, NovelAiGenerationHistoryEntry.serializer(), requireReadable = true)
            ?.also { entry ->
                details[id] = entry
                if (details.size > 8) details.remove(details.keys.first())
            }
    }

    private suspend fun updateIndexAfterWrite(
        before: JsonFileStorage.EntityWriteSignal,
        update: suspend NovelAiHistoryIndexStore.() -> Unit
    ) = withContext(Dispatchers.IO + NonCancellable) {
        // A cold index will reconcile lazily. An ongoing scan sees the write revision afterwards.
        if (!reconcileMutex.tryLock()) return@withContext
        try {
            val after = historyWrites.value
            if (indexedRevision == before && after.follows(before) &&
                (after.changedIds?.size ?: Int.MAX_VALUE) <= INDEX_DELTA_LIMIT
            ) {
                indexMutex.withLock {
                    try {
                        index.writeFingerprint(null)
                        index.update()
                        indexedRevision = after
                        publishRecent(after)
                    } catch (error: Exception) {
                        // The JSON commit owns success, even if the derived cache needs rebuilding.
                        indexedRevision = null
                        System.err.println("Studio history index update: ${error.javaClass.simpleName}")
                    }
                }
            }
        } finally {
            reconcileMutex.unlock()
        }
    }

    suspend fun loadHistoryFoldPreferences(): Map<Int, NovelAiHistoryFoldPreference> =
        storage.loadAll(HISTORY_FOLD_ENTITY, NovelAiHistoryFoldPreference.serializer())
            .associateBy { it.depth }

    suspend fun saveHistoryFoldPreference(preference: NovelAiHistoryFoldPreference) {
        require(preference.depth >= 0)
        storage.saveEntity(
            HISTORY_FOLD_ENTITY,
            preference.depth.toString(),
            preference,
            NovelAiHistoryFoldPreference.serializer()
        )
    }

    suspend fun loadDraft(): NovelAiStudioDraft {
        synchronized(draftStateLock) {
            _draft.value?.let { return it }
        }
        return draftMutex.withLock {
            synchronized(draftStateLock) {
                _draft.value?.let { return@withLock it }
            }
            val loaded = studioPerf("draft_ms") { storage.loadSingleton(DRAFT_ENTITY, NovelAiStudioDraft.serializer()) }
                ?: NovelAiStudioDraft(
                    followDefaultNovelAiImageModel = true,
                    v45Settings = NovelAiGenerationSettings(
                        model = NovelAiImageModel.V4_5_FULL
                    ).withDefaultSampling(),
                    v5Settings = NovelAiGenerationSettings(
                        model = NovelAiImageModel.V5_FULL
                    ).withDefaultSampling()
                )
            synchronized(draftStateLock) {
                _draft.value ?: loaded.also { _draft.value = it }
            }
        }
    }

    fun stageDraft(
        resetPromptEditors: Boolean = false,
        transform: (NovelAiStudioDraft) -> NovelAiStudioDraft
    ): NovelAiStudioDraft = synchronized(draftStateLock) {
        val current = checkNotNull(_draft.value) { "NovelAI Studio draft is not loaded" }
        val transformed = transform(current)
        if (transformed == current) return@synchronized current
        val revision = current.contentRevision + 1L
        transformed.copy(
            contentRevision = revision,
            promptContentRevision = if (resetPromptEditors) {
                revision
            } else {
                current.promptContentRevision
            },
            updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1L)
        ).also { _draft.value = it }
    }

    suspend fun flushLatestDraft(): NovelAiStudioDraft {
        if (_draft.value == null) loadDraft()
        return draftMutex.withLock {
            while (true) {
                val snapshot = synchronized(draftStateLock) {
                    checkNotNull(_draft.value) { "NovelAI Studio draft is not loaded" }
                }
                storage.saveSingleton(DRAFT_ENTITY, snapshot, NovelAiStudioDraft.serializer())
                val latest = synchronized(draftStateLock) {
                    checkNotNull(_draft.value)
                }
                if (latest.contentRevision == snapshot.contentRevision) return@withLock latest
            }
            error("unreachable")
        }
    }

    suspend fun updateDraft(
        resetPromptEditors: Boolean = false,
        transform: (NovelAiStudioDraft) -> NovelAiStudioDraft
    ): NovelAiStudioDraft {
        val before = synchronized(draftStateLock) {
            checkNotNull(_draft.value) { "NovelAI Studio draft is not loaded" }
        }
        val next = stageDraft(resetPromptEditors, transform)
        return try {
            flushLatestDraft()
            next
        } catch (error: Throwable) {
            synchronized(draftStateLock) {
                if (_draft.value?.contentRevision == next.contentRevision) {
                    _draft.value = before
                }
            }
            throw error
        }
    }

    suspend fun applyDesignedPrompt(
        plan: NovelAiPromptPlan,
        targetImageModel: NovelAiImageModel
    ): NovelAiStudioDraft = updateDraft(resetPromptEditors = true) { current ->
        current.applyDesignedPromptPlan(plan, targetImageModel)
    }

    suspend fun applyReversePrompt(
        plan: NovelAiPromptPlan,
        targetImageModel: com.example.chatbar.domain.image.NovelAiImageModel? = null
    ): NovelAiStudioDraft = updateDraft(resetPromptEditors = true) { current ->
        current.applyReversePromptPlan(plan, targetImageModel)
    }

    suspend fun saveUndoDraft(draft: NovelAiStudioDraft) = undoMutex.withLock {
        withContext(NonCancellable) {
            storage.saveSingleton(UNDO_ENTITY, NovelAiStudioUndoDraft(draft), NovelAiStudioUndoDraft.serializer())
            undoInitialized = true
            _hasHistoryUndo.value = true
        }
    }

    suspend fun loadUndoDraft(): NovelAiStudioDraft? = undoMutex.withLock {
        readUndoDraft()
    }

    suspend fun initializeHistoryUndo() = undoMutex.withLock {
        if (!undoInitialized) readUndoDraft()
    }

    private suspend fun readUndoDraft(): NovelAiStudioDraft? =
        storage.loadSingleton(UNDO_ENTITY, NovelAiStudioUndoDraft.serializer())?.draft.also {
            undoInitialized = true
            _hasHistoryUndo.value = it != null
        }

    suspend fun clearUndoDraft() = undoMutex.withLock {
        withContext(NonCancellable) {
            storage.saveSingleton(UNDO_ENTITY, NovelAiStudioUndoDraft(), NovelAiStudioUndoDraft.serializer())
            undoInitialized = true
            _hasHistoryUndo.value = false
        }
    }

    suspend fun saveGuidanceCheckpoint(guidance: NovelAiImageGuidanceDraft) {
        writeGuidanceCheckpoint(guidance)
    }

    suspend fun loadGuidanceCheckpoint(): NovelAiImageGuidanceDraft? = checkpointMutex.withLock {
        if (!checkpointLoaded) {
            _guidanceCheckpoint.value = storage.loadSingleton(
                GUIDANCE_CHECKPOINT_ENTITY, NovelAiGuidanceEditorCheckpoint.serializer()
            )?.guidance
            checkpointLoaded = true
        }
        _guidanceCheckpoint.value
    }

    suspend fun clearGuidanceCheckpoint() = writeGuidanceCheckpoint(null)

    private suspend fun writeGuidanceCheckpoint(guidance: NovelAiImageGuidanceDraft?) = checkpointMutex.withLock {
        withContext(NonCancellable) {
            storage.saveSingleton(
                GUIDANCE_CHECKPOINT_ENTITY, NovelAiGuidanceEditorCheckpoint(guidance),
                NovelAiGuidanceEditorCheckpoint.serializer()
            )
            checkpointLoaded = true
            _guidanceCheckpoint.value = guidance
        }
    }

    fun requestGuidanceEditor(target: NovelAiImageUseTarget) {
        _pendingGuidanceEditorTarget.value = target
    }

    fun consumeGuidanceEditorRequest() {
        _pendingGuidanceEditorTarget.value = null
    }

    suspend fun applyHistory(
        entry: NovelAiGenerationHistoryEntry,
        image: NovelAiGenerationHistoryImage,
        mode: NovelAiHistoryApplyMode
    ): NovelAiStudioDraft {
        val current = loadDraft()
        saveUndoDraft(current)
        return try {
            updateDraft(resetPromptEditors = true) { latest ->
                latest.applyHistoryRecipe(entry.recipe, image.seed, mode)
            }.also {
                clearGuidanceCheckpoint()
            }
        } catch (error: Throwable) {
            clearUndoDraft()
            throw error
        }
    }

    suspend fun saveHistory(entry: NovelAiGenerationHistoryEntry) = historyMutex.withLock {
        val before = historyWrites.value
        storage.saveEntityUncached(HISTORY_ENTITY, entry.id, entry, NovelAiGenerationHistoryEntry.serializer())
        updateIndexAfterWrite(before) {
            storage.entityFileStamp(HISTORY_ENTITY, entry.id)?.let { upsert(entry.id, entry, it) }
        }
    }

    suspend fun deleteHistory(id: String) = historyMutex.withLock {
        val before = historyWrites.value
        storage.deleteEntityUncached(HISTORY_ENTITY, id, requireSuccessfulDelete = true)
        updateIndexAfterWrite(before) { remove(id) }
    }

    suspend fun clearHistory() = historyMutex.withLock {
        val before = historyWrites.value
        val ids = storage.listEntityIdsUncached(HISTORY_ENTITY)
        storage.applyEntityChanges(
            HISTORY_ENTITY, ids.associateWith { null }, NovelAiGenerationHistoryEntry.serializer(), cache = false
        )
        updateIndexAfterWrite(before) { clear() }
    }

    suspend fun deleteHistoryBatches(ids: List<String>?): Int = LocalDataMaintenance.access {
        historyMutex.withLock {
            withContext(Dispatchers.IO + NonCancellable) {
                val selected = ids ?: storage.listEntityIdsUncached(HISTORY_ENTITY)
                val before = historyWrites.value
                val staged = mutableListOf<com.example.chatbar.domain.image.NovelAiStagedSessionDeletion>()
                try {
                    selected.forEach { id -> imageStorage.stageSessionDelete(id)?.let(staged::add) }
                    storage.applyEntityChanges(
                        HISTORY_ENTITY, selected.associateWith { null },
                        NovelAiGenerationHistoryEntry.serializer(), cache = false
                    )
                } catch (error: Throwable) {
                    staged.asReversed().forEach { deletion ->
                        runCatching { check(imageStorage.restoreStagedSession(deletion)) { "历史图片目录恢复失败" } }
                            .exceptionOrNull()?.let(error::addSuppressed)
                    }
                    if (error.suppressed.isNotEmpty()) {
                        throw IllegalStateException("历史删除失败，部分回滚未完成；暂存原文件已保留", error)
                    }
                    throw error
                }
                updateIndexAfterWrite(before) {
                    if (ids == null) clear() else selected.forEach(::remove)
                }
                staged.count { !imageStorage.commitStagedSessionDelete(it) }
            }
        }
    }

    suspend fun deleteHistoryImages(
        selections: List<NovelAiHistoryImageSelection>
    ): NovelAiHistoryImageDeleteResult = LocalDataMaintenance.access {
        historyMutex.withLock {
            val uniqueSelections = selections.distinctBy { it.entryId to it.imagePath }
            require(uniqueSelections.isNotEmpty()) { "未选择历史图片" }
            val byEntry = uniqueSelections.groupBy(NovelAiHistoryImageSelection::entryId)

            // Once files move, finish commit or rollback even when this screen is disposed.
            withContext(Dispatchers.IO + NonCancellable) {
                val staged = mutableListOf<com.example.chatbar.domain.image.NovelAiStagedImageDeletion>()
                val before = historyWrites.value
                try {
                    storage.transformEntitiesStreamingUncached(
                        HISTORY_ENTITY, byEntry.keys, NovelAiGenerationHistoryEntry.serializer()
                    ) { id, original ->
                        val selectionsForEntry = byEntry.getValue(id)
                        val survivor = NovelAiHistoryDeletionPolicy.apply(listOfNotNull(original), selectionsForEntry).getValue(id)
                        selectionsForEntry.forEach { selection ->
                            if (!selection.imagePath.startsWith(OMITTED_SAVE_SLOT_IMAGE_PREFIX)) {
                                imageStorage.stageImageDelete(selection.imagePath)?.let(staged::add)
                            }
                        }
                        survivor
                    }
                } catch (error: Throwable) {
                    staged.asReversed().forEach { deletion ->
                        runCatching {
                            check(imageStorage.restoreStagedImage(deletion)) {
                                "图片恢复失败：${deletion.original.name}"
                            }
                        }.exceptionOrNull()?.let(error::addSuppressed)
                    }
                    if (error.suppressed.isNotEmpty()) {
                        throw IllegalStateException("历史删除失败，部分回滚未完成；暂存原文件已保留", error)
                    }
                    throw error
                }
                updateIndexAfterWrite(before) {
                    byEntry.keys.forEach { id ->
                        val record = storage.loadEntityWithStamp(HISTORY_ENTITY, id, NovelAiGenerationHistoryEntry.serializer())
                        if (record == null) remove(id) else upsert(id, record.first, record.second)
                    }
                }
                NovelAiHistoryImageDeleteResult(
                    deletedCount = uniqueSelections.size,
                    cleanupFailureCount = imageStorage.commitStagedImageDeletes(staged)
                )
            }
        }
    }

    companion object {
        const val RECENT_HISTORY_LIMIT = 12
        private const val RECENT_RECONCILE_DELAY_MS = 350L
        private const val INDEX_DELTA_LIMIT = 20
        private const val DRAFT_ENTITY = "novelai_studio_draft"
        private const val UNDO_ENTITY = "novelai_studio_history_undo"
        private const val GUIDANCE_CHECKPOINT_ENTITY = "novelai_studio_guidance_checkpoint"
        private const val HISTORY_ENTITY = "novelai_generation_history"
        private const val HISTORY_FOLD_ENTITY = "novelai_history_fold_preferences"
    }
}
