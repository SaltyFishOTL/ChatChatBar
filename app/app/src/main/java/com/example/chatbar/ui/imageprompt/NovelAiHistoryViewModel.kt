package com.example.chatbar.ui.imageprompt

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.repository.NovelAiHistorySummary
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiHistoryApplyMode
import com.example.chatbar.domain.image.NovelAiHistoryFoldType
import com.example.chatbar.domain.image.NovelAiHistoryFoldPreference
import com.example.chatbar.domain.image.NovelAiGenerationAction
import com.example.chatbar.domain.image.NovelAiGalleryConflictDecision
import com.example.chatbar.domain.image.NovelAiGalleryExportExecution
import com.example.chatbar.domain.image.NovelAiGalleryExportPlan
import com.example.chatbar.domain.image.NovelAiGalleryExportSource
import com.example.chatbar.domain.image.NovelAiHistoryGalleryExporter
import com.example.chatbar.domain.image.NovelAiHistoryImageSelection
import com.example.chatbar.domain.image.NovelAiImageGuidanceDraft
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiImageUseTarget
import com.example.chatbar.domain.image.NovelAiReferenceMode
import com.example.chatbar.domain.image.NovelAiVibeReferenceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

data class NovelAiHistoryUiState(
    val entries: List<NovelAiHistorySummary> = emptyList(),
    val historyRevision: Long = -1,
    val filtering: Boolean = true,
    val searchQuery: String = "",
    val dateFilter: NovelAiHistoryDateFilter? = null,
    val filteredImages: List<NovelAiHistoryImageItem> = emptyList(),
    val albums: List<NovelAiHistoryAlbum> = emptyList(),
    val level: NovelAiHistoryLevel = NovelAiHistoryLevel(),
    val parents: List<NovelAiHistoryLevel> = emptyList(),
    val foldPreferences: Map<Int, NovelAiHistoryFoldPreference> = emptyMap(),
    val foldPreferencesLoaded: Boolean = false,
    val studioModel: NovelAiImageModel = NovelAiImageModel.V4_5_FULL,
    val selectedImageKeys: List<String> = emptyList(),
    val rangeAnchorKey: String? = null,
    val batchTitle: String = "",
    val exportPlan: NovelAiGalleryExportPlan? = null,
    val exportConflictIndex: Int = 0,
    val exportDecisions: Map<String, NovelAiGalleryConflictDecision> = emptyMap(),
    val exportAuthorization: IntentSender? = null,
    val notice: String? = null,
    val applied: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null
) {
    val selectionMode: Boolean get() = selectedImageKeys.isNotEmpty()
    val currentExportConflict get() = exportPlan?.conflicts?.getOrNull(exportConflictIndex)
}

class NovelAiHistoryViewModel : ViewModel() {
    private val app = ChatBarApp.instance
    private val repository = app.novelAiStudioRepository
    private val guidanceAssets = app.novelAiStudioAssetStorage
    private val galleryExporter = NovelAiHistoryGalleryExporter(app)

    private val _uiState = MutableStateFlow(NovelAiHistoryUiState())
    val uiState: StateFlow<NovelAiHistoryUiState> = _uiState.asStateFlow()
    private var filterJob: Job? = null

    init {
        viewModelScope.launch {
            repository.historyWrites.collect { refreshFilters() }
        }
        viewModelScope.launch {
            try {
                val draft = repository.loadDraft()
                _uiState.update { it.copy(studioModel = draft.selectedModel) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reportError("读取生图草稿失败：${error.message}")
            }
        }
        viewModelScope.launch {
            runCatching { repository.loadHistoryFoldPreferences() }
                .onSuccess { preferences ->
                    _uiState.update { state ->
                        val root = preferences[0] ?: NovelAiHistoryFoldPreference()
                        state.copy(
                            foldPreferences = preferences,
                            foldPreferencesLoaded = true,
                            level = state.level.copy(foldEnabled = root.enabled, foldType = root.type)
                        )
                    }
                    refreshFilters()
                }.onFailure { error ->
                    _uiState.update { it.copy(error = "读取图片折叠设置失败：${error.message}") }
                }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        refreshFilters()
    }

    fun applyDateFilter(filter: NovelAiHistoryDateFilter?) {
        _uiState.update { it.copy(dateFilter = filter) }
        refreshFilters()
    }

    fun updateFolding(enabled: Boolean, type: NovelAiHistoryFoldType) {
        val state = _uiState.value
        if (state.busy || state.exportPlan != null || !state.foldPreferencesLoaded) return
        val preference = NovelAiHistoryFoldPreference(state.parents.size, enabled, type)
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                // Finish this small atomic write even if navigation disposes the ViewModel.
                withContext(NonCancellable) { repository.saveHistoryFoldPreference(preference) }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        busy = false,
                        foldPreferences = it.foldPreferences + (preference.depth to preference),
                        level = it.level.copy(foldEnabled = enabled, foldType = type)
                    )
                }
                refreshFilters()
            }.onFailure { error ->
                _uiState.update { it.copy(busy = false, error = "保存图片折叠设置失败：${error.message}") }
            }
        }
    }

    fun openAlbum(album: NovelAiHistoryAlbum) {
        val state = _uiState.value
        val preference = state.foldPreferences[state.parents.size + 1] ?: NovelAiHistoryFoldPreference()
        if (state.filtering || state.busy || state.selectionMode || state.exportPlan != null || album.images.size < 2) return
        _uiState.value = state.resetBatchSelection().copy(
            parents = state.parents + state.level,
            level = NovelAiHistoryLevel(
                scope = album.images.map { it.key }.toSet(), label = album.label,
                foldEnabled = preference.enabled, foldType = preference.type
            ),
            searchQuery = "",
            dateFilter = null
        )
        refreshFilters()
    }

    fun backLevel() {
        val state = _uiState.value
        val parent = state.parents.lastOrNull() ?: return
        if (state.busy || state.exportPlan != null) return
        _uiState.value = state.resetBatchSelection().copy(
            parents = state.parents.dropLast(1), level = parent,
            searchQuery = parent.searchQuery, dateFilter = parent.dateFilter
        )
        refreshFilters()
    }

    fun selectVisibleImages() = _uiState.update { state ->
        if (state.filtering || state.busy || state.exportPlan != null) state else
            state.copy(selectedImageKeys = state.filteredImages.map { it.key }, rangeAnchorKey = null)
    }

    fun selectAlbum(album: NovelAiHistoryAlbum, longPress: Boolean) = _uiState.update { state ->
        if (state.filtering || state.busy || state.exportPlan != null) state else {
            val selection = NovelAiHistorySelectionPolicy.selectAlbum(
                NovelAiHistorySelection(state.selectedImageKeys, state.rangeAnchorKey),
                state.albums,
                album.key,
                longPress
            )
            if (selection.keys.isEmpty()) state.resetBatchSelection() else state.copy(
                selectedImageKeys = selection.keys,
                rangeAnchorKey = selection.rangeAnchorKey
            )
        }
    }

    fun clearSelection() = _uiState.update { state ->
        if (state.busy || state.exportPlan != null) state else state.resetBatchSelection()
    }

    fun updateBatchTitle(title: String) = _uiState.update { state ->
        state.copy(batchTitle = title)
    }

    fun prepareBatchExport() {
        val snapshot = _uiState.value
        if (snapshot.busy || snapshot.exportPlan != null || snapshot.selectedImageKeys.isEmpty()) return
        val selectedItems = snapshot.selectedItems()
        if (selectedItems.any { it.image.path.startsWith(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX) }) {
            _uiState.update { it.copy(error = "选择中包含仅元数据记录，没有原图可保存；请取消这些记录后重试") }
            return
        }
        if (selectedItems.size != snapshot.selectedImageKeys.size) {
            _uiState.update { it.copy(error = "部分历史图片已发生变化，请重新选择") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, error = null, notice = null) }
            runCatching {
                val currentEntries = withContext(Dispatchers.Default) {
                    selectedItems.groupBy { it.entry.id }.mapValues { (id, images) ->
                        ensureActive()
                        val current = repository.loadHistory(id) ?: error("部分历史记录已删除，请重新选择")
                        val paths = current.images.mapTo(hashSetOf()) { it.path }
                        check(images.all { it.image.path in paths }) { "部分历史图片已发生变化，请重新选择" }
                        current.createdAt
                    }
                }
                galleryExporter.prepare(
                    sources = selectedItems.mapIndexed { index, item ->
                        NovelAiGalleryExportSource(
                            key = item.key,
                            path = item.image.path,
                            createdAt = currentEntries.getValue(item.entry.id),
                            selectionIndex = index + 1
                        )
                    },
                    customTitle = snapshot.batchTitle
                )
            }.onSuccess { plan ->
                if (plan.conflicts.isEmpty()) {
                    executeBatchExport(plan, emptyMap())
                } else {
                    _uiState.update {
                        it.copy(
                            busy = false,
                            exportPlan = plan,
                            exportConflictIndex = 0,
                            exportDecisions = emptyMap()
                        )
                    }
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(busy = false, error = "批量保存准备失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun resolveExportConflict(
        decision: NovelAiGalleryConflictDecision?,
        applyToRemaining: Boolean
    ) {
        val state = _uiState.value
        val plan = state.exportPlan ?: return
        val current = state.currentExportConflict ?: return
        if (decision == null) {
            _uiState.update {
                it.copy(
                    exportPlan = null,
                    exportConflictIndex = 0,
                    exportDecisions = emptyMap(),
                    notice = "已停止批量保存"
                )
            }
            return
        }
        val decisions = state.exportDecisions.toMutableMap().apply {
            put(current.key, decision)
            if (applyToRemaining) {
                plan.conflicts.drop(state.exportConflictIndex + 1).forEach { conflict ->
                    put(conflict.key, decision)
                }
            }
        }
        val nextIndex = plan.conflicts.indexOfFirst { it.key !in decisions }
        if (nextIndex < 0) {
            executeBatchExport(plan, decisions)
        } else {
            _uiState.update {
                it.copy(exportConflictIndex = nextIndex, exportDecisions = decisions)
            }
        }
    }

    fun markExportAuthorizationLaunched() = _uiState.update {
        it.copy(exportAuthorization = null)
    }

    fun resumeBatchExportAfterAuthorization(granted: Boolean) {
        val state = _uiState.value
        val plan = state.exportPlan ?: return
        if (!granted) {
            _uiState.update {
                it.copy(
                    exportPlan = null,
                    exportConflictIndex = 0,
                    exportDecisions = emptyMap(),
                    error = "未授予图库覆盖权限，批量保存已停止"
                )
            }
            return
        }
        executeBatchExport(plan, state.exportDecisions, authorizationGranted = true)
    }

    fun deleteSelectedImages() {
        val snapshot = _uiState.value
        if (snapshot.busy || snapshot.selectedImageKeys.isEmpty()) return
        val selectedItems = snapshot.selectedItems()
        if (selectedItems.size != snapshot.selectedImageKeys.size) {
            _uiState.update { it.copy(error = "部分历史图片已发生变化，请重新选择") }
            return
        }
        _uiState.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            runCatching {
                repository.deleteHistoryImages(
                    selectedItems.map { item ->
                        NovelAiHistoryImageSelection(item.entry.id, item.image.path)
                    }
                )
            }.onSuccess { result ->
                _uiState.update {
                    it.resetBatchSelection().copy(
                        busy = false,
                        notice = buildString {
                            append("已删除 ${result.deletedCount} 张历史图片")
                            if (result.cleanupFailureCount > 0) {
                                append("；${result.cleanupFailureCount} 个暂存文件稍后清理")
                            }
                        }
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(busy = false, error = error.message ?: "批量删除失败")
                }
            }
        }
    }

    suspend fun loadDetail(id: String): NovelAiGenerationHistoryEntry? = repository.loadHistory(id)

    fun apply(entry: NovelAiHistorySummary, image: NovelAiGenerationHistoryImage, mode: NovelAiHistoryApplyMode) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            runCatching {
                val record = repository.loadHistory(entry.id) ?: error("历史记录已删除")
                val currentImage = record.images.firstOrNull { it.path == image.path } ?: error("历史图片已删除")
                repository.applyHistory(record, currentImage, mode)
            }.onSuccess {
                _uiState.update { it.copy(busy = false, applied = true) }
            }.onFailure { error ->
                _uiState.update { it.copy(busy = false, error = "应用历史失败：${error.message ?: "未知错误"}") }
            }
        }
    }

    fun useImage(item: NovelAiHistoryImageItem, target: NovelAiImageUseTarget) {
        if (_uiState.value.busy) return
        if (item.image.path.startsWith(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX)) {
            reportError("此历史记录导出时未包含原图，无法用作图像引导")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            runCatching {
                val current = repository.loadDraft()
                if (!target.isAvailableFor(current.selectedModel)) error("V5 Full 暂不支持氛围参考")
                if (target == NovelAiImageUseTarget.VIBE_REFERENCE &&
                    current.imageGuidance.vibes.size >= NovelAiImageGuidanceDraft.MAX_VIBES
                ) error("氛围参考已满；请回工作室管理")
                val fit = target == NovelAiImageUseTarget.IMAGE_TO_IMAGE || target == NovelAiImageUseTarget.INPAINT
                val asset = withContext(Dispatchers.IO) {
                    guidanceAssets.copyExisting(item.image.path, current.activeSettings.sizeTier, fit)
                }
                val mask = if (target == NovelAiImageUseTarget.INPAINT) {
                    withContext(Dispatchers.IO) { guidanceAssets.createEmptyMask(asset.width, asset.height) }
                } else null
                val guidance = when (target) {
                    NovelAiImageUseTarget.IMAGE_TO_IMAGE -> current.imageGuidance.copy(
                        action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
                        baseImage = asset,
                        maskImage = null,
                        focusedInpaintRegion = null,
                        inpaintMaskBounds = null
                    )
                    NovelAiImageUseTarget.INPAINT -> current.imageGuidance.copy(
                        action = NovelAiGenerationAction.INPAINT,
                        baseImage = asset,
                        maskImage = mask,
                        focusedInpaintRegion = null,
                        inpaintMaskBounds = null
                    )
                    NovelAiImageUseTarget.PRECISE_REFERENCE -> current.imageGuidance.copy(
                        referenceMode = NovelAiReferenceMode.PRECISE,
                        preciseReference = current.imageGuidance.preciseReference.copy(asset = asset)
                    )
                    NovelAiImageUseTarget.VIBE_REFERENCE -> current.imageGuidance.copy(
                        referenceMode = NovelAiReferenceMode.VIBE,
                        vibes = current.imageGuidance.vibes + NovelAiVibeReferenceDraft(asset = asset)
                    )
                }
                repository.saveUndoDraft(current)
                repository.updateDraft { latest -> latest.copy(imageGuidance = guidance) }
                repository.clearGuidanceCheckpoint()
                repository.requestGuidanceEditor(target)
            }.onSuccess {
                _uiState.update { it.copy(busy = false, applied = true) }
            }.onFailure { error ->
                _uiState.update { it.copy(busy = false, error = "用作图像引导失败：${error.message ?: "未知错误"}") }
            }
        }
    }

    fun delete(entry: NovelAiHistorySummary) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            runCatching {
                check(repository.deleteHistoryBatches(listOf(entry.id)) == 0) { "历史已删除，但暂存图片清理失败" }
            }.onSuccess {
                _uiState.update { it.copy(busy = false) }
            }.onFailure { error ->
                _uiState.update { it.copy(busy = false, error = error.message ?: "删除失败") }
            }
        }
    }

    fun clearAll() {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            runCatching {
                val failures = repository.deleteHistoryBatches(null)
                check(failures == 0) { "记录已清空，$failures 个暂存图片目录清理失败" }
            }.onSuccess {
                _uiState.update { it.copy(busy = false) }
            }.onFailure { error ->
                _uiState.update { it.copy(busy = false, error = error.message ?: "清空失败") }
            }
        }
    }

    fun dismissError() = _uiState.update { it.copy(error = null) }

    fun reportError(message: String) = _uiState.update { it.copy(error = message) }

    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    fun consumeApplied() = _uiState.update { it.copy(applied = false) }

    private fun refreshFilters() {
        filterJob?.cancel()
        _uiState.update { state ->
            state.copy(
                filtering = true, rangeAnchorKey = null,
                level = state.level.copy(searchQuery = state.searchQuery, dateFilter = state.dateFilter)
            )
        }
        val snapshot = _uiState.value
        val revision = repository.historyWrites.value.revision
        filterJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    val type = snapshot.level.foldType.takeIf { snapshot.level.foldEnabled }
                    val textFold = type?.takeIf { it < NovelAiHistoryFoldType.DAY }
                    val all = if (snapshot.historyRevision == revision) snapshot.entries
                        else repository.queryHistory().entries
                    val queried = if (snapshot.searchQuery.isNotBlank() || textFold != null) {
                        repository.queryHistory(snapshot.searchQuery, textFold)
                    } else null
                    val images = NovelAiHistoryFilterPolicy.filterSummaries(
                        queried?.entries ?: all, snapshot.dateFilter, snapshot.level.scope, checkActive = { ensureActive() }
                    )
                    val albums = foldHistoryImages(images, type, queried?.fingerprints.orEmpty()) { ensureActive() }
                    FilterResult(all, images, albums, images.mapTo(hashSetOf()) { it.key })
                }
                if (repository.historyWrites.value.revision != revision) return@launch
                _uiState.update { state ->
                    val retained = NovelAiHistorySelectionPolicy.retain(state.selectedImageKeys, result.keys)
                    state.copy(
                        filtering = false,
                        entries = result.entries,
                        historyRevision = revision,
                        filteredImages = result.images,
                        albums = result.albums,
                        selectedImageKeys = retained,
                        batchTitle = state.batchTitle.takeIf { retained.isNotEmpty() }.orEmpty()
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.update { it.copy(filtering = false, error = "读取图片历史失败：${error.message}") }
            }
        }
    }

    private data class FilterResult(
        val entries: List<NovelAiHistorySummary>,
        val images: List<NovelAiHistoryImageItem>,
        val albums: List<NovelAiHistoryAlbum>,
        val keys: Set<String>
    )

    private fun NovelAiHistoryUiState.selectedItems(): List<NovelAiHistoryImageItem> {
        val byKey = filteredImages.associateBy(NovelAiHistoryImageItem::key)
        return selectedImageKeys.mapNotNull(byKey::get)
    }

    private fun NovelAiHistoryUiState.resetBatchSelection(): NovelAiHistoryUiState = copy(
        selectedImageKeys = emptyList(),
        rangeAnchorKey = null,
        batchTitle = "",
        exportPlan = null,
        exportConflictIndex = 0,
        exportDecisions = emptyMap(),
        exportAuthorization = null
    )

    private fun executeBatchExport(
        plan: NovelAiGalleryExportPlan,
        decisions: Map<String, NovelAiGalleryConflictDecision>,
        authorizationGranted: Boolean = false
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    exportPlan = plan,
                    exportDecisions = decisions,
                    error = null,
                    notice = null
                )
            }
            runCatching {
                galleryExporter.execute(plan, decisions, authorizationGranted)
            }.onSuccess { execution ->
                when (execution) {
                    is NovelAiGalleryExportExecution.AuthorizationRequired -> {
                        _uiState.update {
                            it.copy(busy = false, exportAuthorization = execution.intentSender)
                        }
                    }
                    is NovelAiGalleryExportExecution.Completed -> {
                        val result = execution.result
                        _uiState.update {
                            it.resetBatchSelection().copy(
                                busy = false,
                                notice = buildString {
                                    append("已保存 ${result.savedCount} 张")
                                    if (result.skippedCount > 0) append("，跳过 ${result.skippedCount} 张")
                                    if (result.remainingDuplicateCount > 0) {
                                        append("；图库仍有 ${result.remainingDuplicateCount} 个旧同名副本")
                                    }
                                }
                            )
                        }
                    }
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        busy = false,
                        exportPlan = null,
                        exportConflictIndex = 0,
                        exportDecisions = emptyMap(),
                        error = "批量保存失败：${error.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

}
