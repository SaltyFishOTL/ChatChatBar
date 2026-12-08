package com.example.chatbar.ui.imageprompt

import com.example.chatbar.data.repository.NovelAiStudioRepository

import com.example.chatbar.domain.image.NovelAiPostProcessState
import com.example.chatbar.domain.image.NovelAiImageSize
import com.example.chatbar.domain.image.NovelAiPostProcessTab
import com.example.chatbar.domain.image.NovelAiPostProcessPolicy
import com.example.chatbar.domain.image.NovelAiPostProcessResult
import com.example.chatbar.domain.image.NovelAiEnhanceOptions
import com.example.chatbar.domain.image.NovelAiEnhanceScale
import com.example.chatbar.domain.image.NovelAiEnhanceRequestOptions
import com.example.chatbar.domain.image.NovelAiUpscaleService
import com.example.chatbar.domain.image.NovelAiPostProcessFiles
import com.example.chatbar.domain.image.ProcessImageKind
import com.example.chatbar.domain.image.GlobalImageGenerationConcurrencyGate

import com.example.chatbar.domain.image.toPromptPlan
import com.example.chatbar.domain.image.DesignedCharacterCenter
import com.example.chatbar.domain.image.NovelAiCharacterPositionPolicy
import com.example.chatbar.domain.image.effectiveBasePrompt

import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.NovelAiPromptTranslationConsent
import com.example.chatbar.domain.image.NovelAiCharacterCaption
import com.example.chatbar.domain.image.NovelAiCharacterPromptDraft
import com.example.chatbar.domain.image.NovelAiCharacterPromptSource
import com.example.chatbar.domain.image.NovelAiAccountUsage
import com.example.chatbar.domain.image.NovelAiAspectRatio
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiGenerationCost
import com.example.chatbar.domain.image.NovelAiGenerationSettings
import com.example.chatbar.domain.image.NovelAiHistoryApplyMode
import com.example.chatbar.domain.image.ImageProcessingService
import com.example.chatbar.domain.image.ImportedProcessImage
import com.example.chatbar.domain.image.ImageFileEncoder
import com.example.chatbar.domain.image.NovelAiImageEvent
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiImageModelResolution
import com.example.chatbar.domain.image.NovelAiImageCostEstimator
import com.example.chatbar.domain.image.NovelAiGenerationAction
import com.example.chatbar.domain.image.NovelAiImageGuidanceDraft
import com.example.chatbar.domain.image.NovelAiImageUseTarget
import com.example.chatbar.domain.image.NovelAiInpaintMode
import com.example.chatbar.domain.image.NovelAiInpaintPlan
import com.example.chatbar.domain.image.NovelAiInpaintProcessor
import com.example.chatbar.domain.image.NovelAiInpaintResultComposer
import com.example.chatbar.domain.image.NovelAiPreparedImageGuidance
import com.example.chatbar.domain.image.NovelAiPreparedPreciseReference
import com.example.chatbar.domain.image.NovelAiPreparedVibeReference
import com.example.chatbar.domain.image.NovelAiReferenceMode
import com.example.chatbar.domain.image.NovelAiStudioAssetRef
import com.example.chatbar.domain.image.NovelAiVibeReferenceDraft
import com.example.chatbar.domain.image.NovelAiImageSizePreset
import com.example.chatbar.domain.image.NovelAiPromptDesigner
import com.example.chatbar.domain.image.NovelAiPromptPlan
import com.example.chatbar.domain.image.NovelAiPromptAnnotation
import com.example.chatbar.domain.image.NovelAiPromptTranslationParser
import com.example.chatbar.domain.image.LARGE_PROMPT_TEXT_THRESHOLD
import com.example.chatbar.domain.image.promptTextLength
import com.example.chatbar.domain.image.sameTokenInputs
import com.example.chatbar.domain.image.trimStudioDraftHistory
import com.example.chatbar.domain.image.NovelAiSeedMode
import com.example.chatbar.domain.image.NovelAiStudioDraft
import com.example.chatbar.domain.image.NovelAiStudioMetadataSelection
import com.example.chatbar.domain.image.NovelAiStudioPngMetadata
import com.example.chatbar.domain.image.NovelAiTagCandidate
import com.example.chatbar.domain.image.NovelAiTagCompletion
import com.example.chatbar.domain.image.copyPositivePrompt
import com.example.chatbar.domain.image.clearPrompts
import com.example.chatbar.domain.image.NovelAiStudioPromptClipboard
import com.example.chatbar.domain.image.applyImportedMetadata
import com.example.chatbar.domain.image.novelAiHistoryImages
import com.example.chatbar.domain.image.ownedAssetPaths
import com.example.chatbar.domain.image.NovelAiPngMetadataReader
import com.example.chatbar.domain.image.toRecipe
import com.example.chatbar.domain.image.withSharedImageSources
import com.example.chatbar.domain.model.hasConfiguredAuthentication
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.service.AiBackgroundWorkManager
import java.util.UUID
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PreparedImageGuidanceResult(
    val guidance: NovelAiPreparedImageGuidance,
    val updatedDraft: NovelAiImageGuidanceDraft,
    val inpaintPlan: NovelAiInpaintPlan? = null,
    val inpaintBlendMask: ByteArray? = null
)

enum class ImagePromptToolPhase {
    IDLE, DESIGNING, APPLYING_PROMPT, READY, GENERATING, STREAMING, SAVING, CANCELLING,
    FINISHED, FAILED, CANCELLED
}

internal fun ImagePromptToolPhase.afterDraftSync(basePromptIsBlank: Boolean): ImagePromptToolPhase =
    when (this) {
        ImagePromptToolPhase.DESIGNING,
        ImagePromptToolPhase.APPLYING_PROMPT,
        ImagePromptToolPhase.GENERATING,
        ImagePromptToolPhase.STREAMING,
        ImagePromptToolPhase.SAVING,
        ImagePromptToolPhase.CANCELLING -> this
        else -> if (basePromptIsBlank) ImagePromptToolPhase.IDLE else ImagePromptToolPhase.READY
    }

data class NovelAiPromptFieldKey(val kind: String, val characterId: String? = null)

data class NovelAiTagSuggestionState(
    val requestRevision: Long = 0,
    val field: NovelAiPromptFieldKey? = null,
    val candidates: List<NovelAiTagCandidate> = emptyList(),
    val error: String? = null,
    val loading: Boolean = false
)

private data class NovelAiPromptTranslationInput(
    val field: NovelAiPromptFieldKey,
    val text: String,
    val naturalLanguage: Boolean
)

data class NovelAiRecentHistoryItem(
    val entry: com.example.chatbar.data.repository.NovelAiHistorySummary,
    val image: NovelAiGenerationHistoryImage
)

data class NovelAiPromptTokenState(
    val positive: Int? = null,
    val negative: Int? = null,
    val limit: Int = NovelAiImageModel.V4_5_FULL.promptTokenLimit,
    val loading: Boolean = true,
    val error: String? = null
)

data class NovelAiAccountUiState(
    val usage: NovelAiAccountUsage? = null,
    val loading: Boolean = true,
    val error: String? = null
) {
    val displayAnlas: Long?
        get() = usage?.anlas

    val approximateV5Images: Int?
        get() = usage?.approximateV5Images
}

data class NovelAiStudioImageImportUiState(
    val loading: Boolean = false,
    val source: ImportedProcessImage? = null,
    val metadata: NovelAiStudioPngMetadata? = null
)

data class ImagePromptToolUiState(
    val draft: NovelAiStudioDraft = NovelAiStudioDraft(),
    val autoRunTarget: Int = 0,
    val autoCompletedCount: Int = 0,
    val rateLimitStatus: String? = null,
    val completionNotice: String? = null,
    val draftLoaded: Boolean = false,
    val promptEditorRevision: Long = 0L,
    val canUndoDraft: Boolean = false,
    val canRedoDraft: Boolean = false,
    val hasHistoryUndo: Boolean = false,
    val characterCards: List<CharacterCard> = emptyList(),
    val selectedCharacterCardId: String? = null,
    val models: List<ModelConfig> = emptyList(),
    val selectedModelId: String? = null,
    val modelErrors: List<String> = emptyList(),
    val modelUsable: Boolean = false,
    val phase: ImagePromptToolPhase = ImagePromptToolPhase.IDLE,
    val designStatus: String = "",
    val reasoningStream: String = "",
    val resultStream: String = "",
    val reversePromptReply: String = "",
    val reverseSceneDescription: String? = null,
    val reversePromptTargetModel: NovelAiImageModel? = null,
    val reversePromptCandidate: NovelAiPromptPlan? = null,
    val reversePromptStopping: Boolean = false,
    val imagePreview: ByteArray? = null,
    val completedPreviews: List<ByteArray> = emptyList(),
    val imagePaths: List<String> = emptyList(),
    val recentHistoryItems: List<NovelAiRecentHistoryItem> = emptyList(),
    val selectedOutputPath: String? = null,
    val selectedOutputIndex: Int = 0,
    val imageProgress: Float = 0f,
    val applyingHistory: Boolean = false,
    val tagSuggestions: NovelAiTagSuggestionState = NovelAiTagSuggestionState(),
    val promptAnnotations: Map<NovelAiPromptFieldKey, List<NovelAiPromptAnnotation>> = emptyMap(),
    val promptTranslationConsent: NovelAiPromptTranslationConsent = NovelAiPromptTranslationConsent.DISABLED,
    val promptTranslationPreferenceLoaded: Boolean = false,
    val promptTranslationNotice: String? = null,
    val promptTokens: NovelAiPromptTokenState = NovelAiPromptTokenState(),
    val account: NovelAiAccountUiState = NovelAiAccountUiState(),
    val imageImport: NovelAiStudioImageImportUiState = NovelAiStudioImageImportUiState(),
    val postProcess: NovelAiPostProcessState = NovelAiPostProcessState(),
    val guidanceCheckpoint: NovelAiImageGuidanceDraft? = null,
    val guidanceBusy: Boolean = false,
    val guidanceEditorRequest: NovelAiImageUseTarget? = null,
    val vibeCacheMisses: Int = 0,
    val error: String? = null
) {
    val autoModeEnabled: Boolean get() = draft.continuousModeEnabled
    val autoTargetCount: Int get() = draft.continuousTargetCount.coerceAtLeast(1)
    val isDesigning: Boolean get() = phase == ImagePromptToolPhase.DESIGNING
    val isGeneratingImage: Boolean get() = phase in setOf(
        ImagePromptToolPhase.GENERATING,
        ImagePromptToolPhase.STREAMING,
        ImagePromptToolPhase.SAVING,
        ImagePromptToolPhase.CANCELLING
    )
    val isBusy: Boolean get() = isDesigning || phase == ImagePromptToolPhase.APPLYING_PROMPT ||
        isGeneratingImage || imageImport.loading || guidanceBusy || postProcess.busy
    val selectedRecentHistoryItem: NovelAiRecentHistoryItem?
        get() = recentHistoryItems.firstOrNull { it.image.path == selectedOutputPath }
    val canImportCharacterCard: Boolean get() = draftLoaded && !isBusy && !applyingHistory
    val canGenerate: Boolean get() = !isBusy && !applyingHistory && draft.basePrompt.isNotBlank() &&
        draft.activeSettings.sizeValidationError() == null &&
        draft.imageGuidance.validationError(draft.activeSettings) == null
    val generationCost: NovelAiGenerationCost
        get() = NovelAiImageCostEstimator.estimate(
            draft.activeSettings,
            account.usage,
            draft.imageGuidance,
            vibeCacheMisses
        )
}

class ImagePromptToolViewModel : ViewModel() {
    private val app = ChatBarApp.instance
    private val repository = app.novelAiStudioRepository
    private val settingsRepository = app.settingsRepository
    private val characterRepository = app.characterRepository
    private val modelResolver = app.effectiveModelResolver
    private val promptDesigner = app.novelAiPromptDesigner
    private val credentials = app.novelAiCredentialStore
    private val imageService = app.novelAiImageService
    private val accountService = app.novelAiAccountService
    private val imageStorage = app.novelAiImageStorage
    private val danbooruTagCatalog = app.novelAiDanbooruTagCatalog
    private val promptTranslationService = app.novelAiPromptTranslationService
    private val promptTokenCounter = app.novelAiPromptTokenCounter
    private val guidanceAssets = app.novelAiStudioAssetStorage
    private val vibeEncoder = app.novelAiVibeEncodingService
    private val imageProcessingService = ImageProcessingService(app)
    private val postProcessFiles = NovelAiPostProcessFiles(app)
    private val upscaleService = NovelAiUpscaleService()
    private var postProcessJob: Job? = null

    private val enteredAt = System.nanoTime()
    private val _uiState = MutableStateFlow(initialState())
    val uiState: StateFlow<ImagePromptToolUiState> = _uiState.asStateFlow()
    val novelAiConfigured: StateFlow<Boolean> = credentials.configured

    private var designJob: Job? = null
    private var imageJob: Job? = null
    private var draftSaveJob: Job? = null
    private var tagJob: Job? = null
    private var tagSuggestionRevision = 0L
    private var lastTagSuggestionKey: Pair<NovelAiPromptFieldKey, String>? = null
    private var promptTranslationJob: Job? = null
    private var tokenCountJob: Job? = null
    private var accountJob: Job? = null
    private var imageImportJob: Job? = null
    private var guidanceCheckpointJob: Job? = null
    private var guidanceEditorActive = false
    private val draftUndo = mutableListOf<NovelAiStudioDraft>()
    private val draftRedo = mutableListOf<NovelAiStudioDraft>()
    private var lastDraftHistoryKey: String? = null
    private var lastDraftHistoryAt = 0L
    private var tokenCountRevision = 0L
    private var promptTranslationRevision = 0L
    private var promptTranslationFailureShown = false
    private var lastTokenCountDraft: NovelAiStudioDraft? = null
    private var translatedFields = emptyMap<NovelAiPromptFieldKey, NovelAiPromptTranslationInput>()
    private var requestedTranslations = emptyMap<NovelAiPromptFieldKey, NovelAiPromptTranslationInput>()
    private var fullscreenTranslationInput: NovelAiPromptTranslationInput? = null

    init {
        viewModelScope.launch {
            delay(STUDIO_WARMUP_DELAY_MS)
            app.novelAiTagSuggestionService.warmUp()
        }
        viewModelScope.launch {
            app.streamingStopRequested.collect { stop ->
                if (stop && (_uiState.value.isGeneratingImage || _uiState.value.postProcess.busy)) cancelActiveTask()
            }
        }
        viewModelScope.launch {
            repository.loadDraft()
            combine(
                repository.draft, repository.hasHistoryUndo, repository.guidanceCheckpoint,
                characterRepository.characters
            ) { draft, undo, checkpoint, cards -> StudioEditorInputs(draft, undo, checkpoint, cards) }
                .collect { (draft, undo, checkpoint, cards) ->
                    draft ?: return@collect
                    val state = _uiState.value
                    if (state.draftLoaded && state.promptEditorRevision != draft.promptContentRevision) {
                        draftSaveJob?.cancel()
                        resetDraftCoalescing()
                        clearTagSuggestions()
                    }
                    _uiState.update {
                        it.copy(
                            draft = draft,
                            draftLoaded = true,
                            promptEditorRevision = draft.promptContentRevision,
                            selectedCharacterCardId = draft.importedCharacterCardId,
                            phase = it.phase.afterDraftSync(draft.basePrompt.isBlank()),
                            hasHistoryUndo = undo,
                            guidanceCheckpoint = checkpoint,
                            characterCards = cards
                        )
                    }
                    scheduleTokenCount(draft)
                }
        }
        viewModelScope.launch {
            repository.draft
                .map { draft -> draft?.let { it.selectedModel to it.imageGuidance } }
                .distinctUntilChanged()
                .collect { input ->
                    if (input == null) return@collect
                    val draft = repository.draft.value ?: return@collect
                    val misses = withContext(Dispatchers.IO) { countVibeCacheMisses(draft) }
                    _uiState.update { it.copy(vibeCacheMisses = misses) }
                }
        }
        viewModelScope.launch {
            runCatching { repository.loadGuidanceCheckpoint() }.onFailure { error ->
                if (error is CancellationException) throw error
                _uiState.update { it.copy(error = "读取引导编辑进度失败：${error.message}") }
            }
        }
        viewModelScope.launch {
            runCatching { repository.initializeHistoryUndo() }.onFailure { error ->
                if (error is CancellationException) throw error
                _uiState.update { it.copy(error = "读取历史撤销失败：${error.message}") }
            }
        }
        viewModelScope.launch {
            combine(settingsRepository.appSettings, settingsRepository.isInitialized) { settings, loaded ->
                settings.novelAiPromptTranslationConsent to loaded
            }.distinctUntilChanged().collect { (consent, loaded) ->
                _uiState.update {
                    it.copy(promptTranslationConsent = consent, promptTranslationPreferenceLoaded = loaded)
                }
            }
        }
        observeModelConfiguration()
        observeRecentImages()
        observeAccountUsage()
        viewModelScope.launch {
            _uiState
                .map { state ->
                    Triple(
                        state.draft,
                        state.promptTranslationConsent,
                        state.draftLoaded && state.promptTranslationPreferenceLoaded
                    )
                }
                .distinctUntilChanged()
                .collect { (draft, consent, ready) ->
                    if (ready && consent == NovelAiPromptTranslationConsent.ENABLED) {
                        schedulePromptAnnotations(draft)
                    } else {
                        cancelPromptAnnotations(clear = true)
                    }
                }
        }
        viewModelScope.launch {
            repository.pendingGuidanceEditorTarget.collect { target ->
                _uiState.update { it.copy(guidanceEditorRequest = target) }
            }
        }
    }

    fun updateDraft(
        historyKey: String? = null,
        resetPromptEditors: Boolean = false,
        transform: (NovelAiStudioDraft) -> NovelAiStudioDraft
    ) {
        val state = _uiState.value
        if (!state.draftLoaded || state.applyingHistory || state.isBusy && !state.isGeneratingImage) return
        val current = repository.draft.value ?: state.draft
        val transformed = transform(current)
        if (transformed == current) return
        if (resetPromptEditors) clearTagSuggestions()
        recordDraftChange(current, historyKey)
        val next = repository.stageDraft(resetPromptEditors) { transformed }
        _uiState.update {
            it.copy(
                draft = next,
                promptEditorRevision = next.promptContentRevision,
                canUndoDraft = draftUndo.isNotEmpty(),
                canRedoDraft = draftRedo.isNotEmpty(),
                phase = if (state.isGeneratingImage) state.phase
                else if (next.basePrompt.isBlank()) ImagePromptToolPhase.IDLE
                else ImagePromptToolPhase.READY,
                tagSuggestions = if (resetPromptEditors) NovelAiTagSuggestionState() else it.tagSuggestions,
                error = null
            )
        }
        scheduleDraftSave()
    }

    fun updatePromptDraft(
        expectedEditorRevision: Long,
        historyKey: String,
        transform: (NovelAiStudioDraft) -> NovelAiStudioDraft
    ) {
        if (_uiState.value.promptEditorRevision != expectedEditorRevision) return
        updateDraft(historyKey, transform = transform)
    }

    fun undoDraftChange() {
        val state = _uiState.value
        if (state.applyingHistory || state.isBusy && !state.isGeneratingImage || draftUndo.isEmpty()) return
        val previous = draftUndo.removeAt(draftUndo.lastIndex)
        draftRedo += state.draft
        trimDraftHistory(draftRedo)
        resetDraftCoalescing()
        applyDraftHistoryState(previous)
    }

    fun redoDraftChange() {
        val state = _uiState.value
        if (state.applyingHistory || state.isBusy && !state.isGeneratingImage || draftRedo.isEmpty()) return
        val next = draftRedo.removeAt(draftRedo.lastIndex)
        draftUndo += state.draft
        trimDraftHistory(draftUndo)
        resetDraftCoalescing()
        applyDraftHistoryState(next)
    }

    fun importImage(uri: Uri) {
        launchImageImport(import = { imageProcessingService.importImage(uri) })
    }

    fun importSharedImage(path: String, displayName: String, onResult: (Result<Unit>) -> Unit) {
        launchImageImport(
            import = { imageProcessingService.importFile(path, displayName) },
            onResult = onResult,
            showError = false
        )
    }

    private fun launchImageImport(
        import: suspend () -> ImportedProcessImage,
        onResult: (Result<Unit>) -> Unit = {},
        showError: Boolean = true
    ) {
        if (_uiState.value.isBusy || _uiState.value.applyingHistory) {
            onResult(Result.failure(IllegalStateException("生图工作室正忙，请稍后重试")))
            return
        }
        imageImportJob?.cancel()
        imageImportJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    imageImport = NovelAiStudioImageImportUiState(loading = true),
                    reverseSceneDescription = null,
                    reversePromptTargetModel = null,
                    postProcess = NovelAiPostProcessState(),
                    designStatus = "",
                    reasoningStream = "",
                    resultStream = "",
                    reversePromptReply = "",
                    reversePromptCandidate = null,
                    reversePromptStopping = false,
                    error = null
                )
            }
            try {
                val (source, metadata, postProcess) = withContext(Dispatchers.IO) {
                    val imported = postProcessFiles.orientedDimensions(import())
                    Triple(imported, NovelAiPngMetadataReader.readStudio(imported.path), initialPostProcess(imported))
                }
                _uiState.update {
                    it.copy(
                        imageImport = NovelAiStudioImageImportUiState(
                            source = source,
                            metadata = metadata
                        ),
                        postProcess = postProcess
                    )
                }
                onResult(Result.success(Unit))
            } catch (error: CancellationException) {
                _uiState.update { it.copy(imageImport = NovelAiStudioImageImportUiState()) }
                onResult(Result.failure(error))
                throw error
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(
                        imageImport = NovelAiStudioImageImportUiState(),
                        error = if (showError) "导入图片失败：${error.message ?: "未知错误"}" else null
                    )
                }
                onResult(Result.failure(error))
            }
        }.also { job -> job.invokeOnCompletion { imageImportJob = null } }
    }

    private fun initialPostProcess(source: ImportedProcessImage): NovelAiPostProcessState {
        if (source.kind != ProcessImageKind.STATIC) return NovelAiPostProcessState(
            sourcePath = source.path, enhanceUnavailable = "GIF/APNG 不支持直接处理；伪装图片请先还原"
        )
        val parsed = runCatching { NovelAiPngMetadataReader.readEnhance(source.path) }
        val enhance = parsed.getOrNull()
        val scales = enhance?.let { NovelAiPostProcessPolicy.scales(source.width, source.height, it.settings.model) }.orEmpty()
        return NovelAiPostProcessState(
            sourcePath = source.path,
            enhanceSource = enhance,
            enhanceUnavailable = parsed.exceptionOrNull()?.message
                ?: if (scales.isEmpty()) "当前尺寸没有可用的 Enhance 倍率，请使用 Upscale" else null,
            tab = if (enhance != null && scales.isNotEmpty()) NovelAiPostProcessTab.ENHANCE else NovelAiPostProcessTab.UPSCALE,
            options = NovelAiEnhanceOptions(scale = scales.firstOrNull() ?: NovelAiEnhanceScale.ORIGINAL)
        )
    }

    fun selectPostProcessTab(tab: NovelAiPostProcessTab) {
        _uiState.update { state ->
            if (state.postProcess.busy) state else state.copy(postProcess = state.postProcess.copy(tab = tab, error = null, status = null))
        }
    }

    fun updateEnhanceOptions(options: NovelAiEnhanceOptions) {
        _uiState.update { state ->
            if (state.postProcess.busy) state else state.copy(postProcess = state.postProcess.copy(
                options = options.copy(strength = options.strength.coerceIn(0.01f, 0.99f), noise = options.noise.coerceIn(0f, 0.99f)),
                error = null
            ))
        }
    }

    fun cancelPostProcess() {
        if (!_uiState.value.postProcess.busy) return
        _uiState.update { it.copy(postProcess = it.postProcess.copy(cancelling = true, status = "正在取消…")) }
        postProcessJob?.cancel(CancellationException("用户取消图片处理"))
    }

    fun usePostProcessResult() {
        val snapshot = _uiState.value
        if (snapshot.isBusy) return
        val result = snapshot.postProcess.result ?: return
        // Reuse the already validated owned PNG, including outputs larger than the APNG editor limit.
        launchImageImport(import = { result.image })
    }

    fun startPostProcess() {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.applyingHistory || postProcessJob != null) return
        val source = snapshot.imageImport.source ?: return
        val operation = snapshot.postProcess
        if (operation.sourcePath != source.path) return
        val validation = when {
            source.kind != ProcessImageKind.STATIC -> "GIF/APNG 不支持直接处理；伪装图片请先还原"
            operation.tab == NovelAiPostProcessTab.UPSCALE && NovelAiPostProcessPolicy.upscaleCost(source.width, source.height) == null ->
                "Upscale 输入最多 3,145,728 像素，不会自动缩图"
            operation.tab == NovelAiPostProcessTab.ENHANCE -> operation.enhanceUnavailable ?: when {
                operation.enhanceSource == null -> "缺少可用生成元数据，请使用 Upscale"
                operation.options.scale !in NovelAiPostProcessPolicy.scales(source.width, source.height, operation.enhanceSource.settings.model) ->
                    "当前尺寸不支持所选增强倍率"
                NovelAiPostProcessPolicy.enhanceCost(operation.enhanceSource, source.width, source.height, operation.options, snapshot.account.usage).anlas > 140 ->
                    "本次增强预计超过 140 Anlas，请降低增强强度或倍率"
                else -> null
            }
            else -> null
        }
        if (validation != null) {
            _uiState.update { it.copy(postProcess = it.postProcess.copy(error = validation)) }
            return
        }
        _uiState.update { it.copy(postProcess = it.postProcess.copy(busy = true, cancelling = false, status = "正在准备图片…", error = null)) }
        app.streamingStopRequested.value = false
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var pendingFile: java.io.File? = null
            try {
                AiBackgroundWorkManager.run {
                    GlobalImageGenerationConcurrencyGate.instance.run {
                        val token = withContext(Dispatchers.IO) { credentials.load() } ?: error("缺少 NovelAI Token，请先在设置中配置")
                        val enhance = operation.enhanceSource
                        val requestSize = if (operation.tab == NovelAiPostProcessTab.ENHANCE) {
                            NovelAiPostProcessPolicy.requestSize(source.width, source.height, operation.options.scale)
                        } else null
                        val encoded = withContext(Dispatchers.IO) {
                            postProcessFiles.encode(source, requestSize, operation.tab == NovelAiPostProcessTab.ENHANCE &&
                                enhance?.settings?.model == NovelAiImageModel.V4_5_FULL)
                        }
                        currentCoroutineContext().ensureActive()
                        _uiState.update { it.copy(postProcess = it.postProcess.copy(status = "正在请求 ${operation.tab.label}…")) }
                        val events = if (operation.tab == NovelAiPostProcessTab.UPSCALE) upscaleService.upscale(token, encoded)
                        else {
                            val recipe = requireNotNull(enhance)
                            imageService.generate(
                                token = token,
                                prompt = recipe.prompt,
                                imageSize = requireNotNull(requestSize),
                                settings = recipe.settings.copy(seed = Random.nextLong(0, 4_294_967_296L), seedMode = NovelAiSeedMode.FIXED),
                                imageGuidance = NovelAiPreparedImageGuidance(
                                    action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
                                    imageBase64 = encoded,
                                    imageToImageStrength = operation.options.strength,
                                    imageToImageNoise = operation.options.noise
                                ),
                                maxRateLimitRetries = 0,
                                enhance = NovelAiEnhanceRequestOptions(operation.options.scale == NovelAiEnhanceScale.MAX, recipe.parameters)
                            )
                        }
                        var resultBytes: ByteArray? = null
                        events.collect { event ->
                            when (event) {
                                is NovelAiImageEvent.Error -> error(event.message)
                                is NovelAiImageEvent.Final -> {
                                    check(resultBytes == null) { "返回图片数量异常" }
                                    resultBytes = event.image
                                }
                                is NovelAiImageEvent.Intermediate -> _uiState.update {
                                    if (it.postProcess.cancelling) it else it.copy(postProcess = it.postProcess.copy(status = "正在增强 · ${(event.progress * 100).toInt()}%"))
                                }
                            }
                        }
                        val bytes = requireNotNull(resultBytes) { "处理结束但未收到完整图片" }
                        val expected = if (operation.tab == NovelAiPostProcessTab.UPSCALE) {
                            NovelAiImageSize(source.width * 2, source.height * 2, "Upscale")
                        } else requestSize.takeUnless { operation.options.scale == NovelAiEnhanceScale.MAX }
                        val image = withContext(Dispatchers.IO) {
                            postProcessFiles.save(bytes, operation.tab, expected).also { pendingFile = java.io.File(it.path) }
                        }
                        currentCoroutineContext().ensureActive()
                        check(_uiState.value.imageImport.source?.path == source.path) { "输入图片已更换" }
                        val result = NovelAiPostProcessResult(image, operation.options.takeIf { operation.tab == NovelAiPostProcessTab.ENHANCE })
                        _uiState.update { state -> state.copy(postProcess = state.postProcess.let {
                            if (operation.tab == NovelAiPostProcessTab.ENHANCE) it.copy(enhanceResult = result, status = "处理完成")
                            else it.copy(upscaleResult = result, status = "处理完成")
                        }) }
                        pendingFile = null
                    }
                }
            } catch (error: CancellationException) {
                _uiState.update { it.copy(postProcess = it.postProcess.copy(status = "已取消", error = error.message.takeUnless { message -> message == "用户取消图片处理" })) }
                throw error
            } catch (error: Exception) {
                _uiState.update { it.copy(postProcess = it.postProcess.copy(error = error.message ?: "图片处理失败", status = null)) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    pendingFile?.let { file ->
                        if (file.exists() && !file.delete()) _uiState.update {
                            it.copy(postProcess = it.postProcess.copy(error = listOfNotNull(it.postProcess.error, "未完成图片清理失败").joinToString("\n")))
                        }
                    }
                }
            }
        }
        postProcessJob = job
        job.invokeOnCompletion { completionError ->
            if (postProcessJob === job) {
                postProcessJob = null
                _uiState.update { it.copy(postProcess = it.postProcess.copy(
                    busy = false, cancelling = false,
                    status = if (completionError is CancellationException && it.postProcess.cancelling) "已取消" else it.postProcess.status
                )) }
                refreshAccountUsage()
            }
        }
        job.start()
    }

    fun applyImportedMetadata(selection: NovelAiStudioMetadataSelection, onApplied: () -> Unit = {}) {
        val state = _uiState.value
        val metadata = state.imageImport.metadata ?: return
        if (!state.draftLoaded || state.isBusy || state.applyingHistory) {
            _uiState.update { it.copy(error = "工作室正在处理其他操作，请稍后重试填入元数据") }
            return
        }
        val embedded = metadata.imageGuidance
        val importEmbeddedImages = selection.imageGuidance && listOf(
                embedded.baseImageBase64,
                embedded.maskBase64,
                embedded.preciseImageBase64
            ).any { !it.isNullOrBlank() }
        val current = repository.draft.value ?: state.draft
        _uiState.update { it.copy(guidanceBusy = true, error = null) }
        viewModelScope.launch {
            val importedAssets = mutableListOf<NovelAiStudioAssetRef>()
            var draftSaved = false
            try {
                var applied = current.applyImportedMetadata(metadata, selection)
                if (importEmbeddedImages) {
                    val tier = applied.activeSettings.sizeTier
                    suspend fun importImage(image: String, asCanvas: Boolean): NovelAiStudioAssetRef =
                        withContext(Dispatchers.IO) {
                            guidanceAssets.importBase64(image, tier, asCanvas).also(importedAssets::add)
                        }
                    val base = embedded.baseImageBase64?.let { encoded ->
                        importImage(encoded, true)
                    }
                    val mask = embedded.maskBase64?.let { encoded ->
                        importImage(encoded, true).copy(containsPaint = true)
                    }
                    val precise = embedded.preciseImageBase64?.let { encoded ->
                        importImage(encoded, false)
                    }
                    val sourceModel = metadata.settings.model ?: applied.selectedModel
                    val additional = if (sourceModel == NovelAiImageModel.V5_FULL && precise != null) {
                        embedded.additionalPreciseReferences.map { reference ->
                            reference.settings.copy(asset = importImage(reference.imageBase64, false))
                        }
                    } else applied.imageGuidance.additionalPreciseReferences
                    applied = applied.copy(
                        imageGuidance = applied.imageGuidance.copy(
                            baseImage = base,
                            maskImage = mask,
                            focusedInpaintRegion = null,
                            inpaintMaskBounds = null,
                            action = embedded.action.takeIf {
                                base != null && (it != NovelAiGenerationAction.INPAINT || mask != null)
                            } ?: NovelAiGenerationAction.TEXT_TO_IMAGE,
                            preciseReference = applied.imageGuidance.preciseReference.copy(asset = precise),
                            additionalPreciseReferences = additional,
                            referenceMode = when {
                                precise != null -> NovelAiReferenceMode.PRECISE
                                applied.imageGuidance.vibes.isNotEmpty() -> NovelAiReferenceMode.VIBE
                                else -> NovelAiReferenceMode.NONE
                            }
                        )
                    )
                }
                val saved = repository.updateDraft(resetPromptEditors = true) { applied }
                draftSaved = true
                if (importEmbeddedImages) repository.clearGuidanceCheckpoint()
                if (saved != current) recordDraftChange(current, null)
                resetDraftCoalescing()
                if (importEmbeddedImages) cleanupGuidanceAssets(saved)
                _uiState.update {
                    it.copy(
                        draft = saved,
                        promptEditorRevision = saved.promptContentRevision,
                        canUndoDraft = draftUndo.isNotEmpty(),
                        canRedoDraft = draftRedo.isNotEmpty(),
                        guidanceCheckpoint = if (importEmbeddedImages) null else it.guidanceCheckpoint,
                        guidanceBusy = false,
                        phase = if (saved.basePrompt.isBlank()) ImagePromptToolPhase.IDLE else ImagePromptToolPhase.READY,
                        tagSuggestions = NovelAiTagSuggestionState(),
                        vibeCacheMisses = countVibeCacheMisses(saved),
                        imageImport = NovelAiStudioImageImportUiState()
                    )
                }
                clearImportedImage()
                onApplied()
            } catch (error: CancellationException) {
                if (!draftSaved) discardGuidanceAssets(*importedAssets.toTypedArray())
                _uiState.update { it.copy(guidanceBusy = false) }
                throw error
            } catch (error: Throwable) {
                if (!draftSaved) discardGuidanceAssets(*importedAssets.toTypedArray())
                _uiState.update {
                    it.copy(guidanceBusy = false, error = "元数据填入失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun clearImportedImage() {
        if (_uiState.value.postProcess.busy) return
        cancelReversePrompt()
        imageImportJob?.cancel()
        _uiState.update {
            it.copy(
                imageImport = NovelAiStudioImageImportUiState(),
                postProcess = NovelAiPostProcessState(),
                designStatus = "",
                reasoningStream = "",
                resultStream = "",
                reversePromptReply = "",
                reverseSceneDescription = null,
                reversePromptTargetModel = null,
                reversePromptCandidate = null,
                reversePromptStopping = false
            )
        }
    }

    fun reverseImportedPrompt() = runReversePrompt(null)

    fun updateReverseSceneDescription(text: String) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(reverseSceneDescription = text, reversePromptCandidate = null, reversePromptReply = "") }
    }

    fun confirmReverseSceneDescription() {
        val scene = _uiState.value.reverseSceneDescription?.takeIf(String::isNotBlank) ?: return
        runReversePrompt(scene)
    }

    private fun runReversePrompt(confirmedScene: String?) {
        val snapshot = _uiState.value
        val source = snapshot.imageImport.source ?: return
        if (snapshot.isBusy) return
        val draft = repository.draft.value ?: snapshot.draft
        val targetModel = novelAiDesignTargetModel(draft)
        designJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    phase = ImagePromptToolPhase.DESIGNING,
                    designStatus = if (confirmedScene == null) "正在识别图片场景" else "正在反推 NovelAI 提示词",
                    reasoningStream = "",
                    resultStream = if (confirmedScene == null) "【准备图片】\n正在读取并转换图片…" else "正在准备已确认的场景…",
                    reversePromptStopping = false,
                    reverseSceneDescription = confirmedScene ?: snapshot.reverseSceneDescription,
                    error = null
                )
            }
            try {
                // Resolve at operation start as well: UI collection can lag a completed save.
                val configuration = modelResolver.configuration()
                val model = configuration.imageDesignModel(draft.aiDesignModelId)
                    ?: error("Prompt 设计模型不可用，请在 AI 设计设置中重新选择")
                require(model.hasConfiguredAuthentication(configuration.settings)) { "生图辅助模型/API Key 未配置" }
                val playerName = settingsRepository.getPlayerSetting().playerName
                if (confirmedScene == null) {
                    val imageBase64 = withContext(Dispatchers.IO) { ImageFileEncoder.encodeToJpegBase64(source.path) }
                    val scene = promptDesigner.describeReferenceImage(
                        imageBase64 = imageBase64,
                        model = model,
                        targetImageModel = targetModel,
                        characterImagePrompts = draft.importedCharacterPromptSources.map { it.name to it.prompt },
                        playerName = playerName,
                        onContentDelta = { text -> _uiState.update { it.copy(resultStream = text) } }
                    )
                    coroutineContext.ensureActive()
                    check(_uiState.value.imageImport.source?.path == source.path) { "输入图片已更换" }
                    _uiState.update { it.copy(
                        phase = ImagePromptToolPhase.READY,
                        reverseSceneDescription = scene,
                        reversePromptCandidate = null,
                        reversePromptReply = "",
                        designStatus = "请确认或修改场景描述，再继续反推",
                        resultStream = ""
                    ) }
                    return@launch
                }
                val preparationProgress = "【场景已确认】\n依据确认后的描述检索并生成 Prompt"
                val result = promptDesigner.designForPromptToolDetailed(
                    imageDescription = "",
                    characterPrompt = "",
                    characterImagePrompts = draft.importedCharacterPromptSources.map { it.name to it.prompt },
                    confirmedSceneDescription = confirmedScene,
                    referenceImageProvided = true,
                    model = model,
                    playerName = playerName,
                    finalPromptRequirement = draft.extraRequirement,
                    targetImageModel = targetModel,
                    naturalLanguageMode = draft.aiDesignNaturalLanguageMode,
                    referenceImageInstruction = PromptTemplates.novelAiImageReversePromptUser(targetModel.displayName),
                    excludeStyle = false,
                    onContentDelta = { text ->
                        _uiState.update {
                            it.copy(resultStream = listOf(preparationProgress, text.trim())
                                .filter(String::isNotBlank)
                                .joinToString("\n\n"))
                        }
                    },
                    onReasoningDelta = { text -> _uiState.update { it.copy(reasoningStream = text) } }
                )
                coroutineContext.ensureActive()
                check(_uiState.value.imageImport.source?.path == source.path) { "输入图片已更换" }
                _uiState.update {
                    it.copy(
                        phase = if (it.draft.basePrompt.isBlank()) {
                            ImagePromptToolPhase.IDLE
                        } else {
                            ImagePromptToolPhase.READY
                        },
                        designStatus = "反推完成，等待确认",
                        reversePromptReply = result.rawResponse,
                        reversePromptCandidate = result.plan,
                        reversePromptTargetModel = targetModel,
                        reversePromptStopping = false,
                        error = null
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) {
                    _uiState.update {
                        it.copy(
                            phase = ImagePromptToolPhase.CANCELLED,
                            designStatus = if (it.reversePromptCandidate == null) {
                                "反推已取消，可重试"
                            } else {
                                "反推已取消；已保留上次结果"
                            },
                            reversePromptStopping = false
                        )
                    }
                    throw error
                }
                _uiState.update {
                    it.copy(
                        phase = ImagePromptToolPhase.FAILED,
                        designStatus = if (it.reversePromptCandidate == null) {
                            "反推失败，可重试"
                        } else {
                            "反推失败；已保留上次结果"
                        },
                        reversePromptStopping = false,
                        error = "提示词反推失败：${error.message ?: "未知错误"}"
                    )
                }
            }
        }.also { job -> job.invokeOnCompletion { designJob = null } }
    }

    fun cancelReversePrompt() {
        val job = designJob?.takeIf { it.isActive } ?: return
        _uiState.update {
            it.copy(
                designStatus = "正在停止反推…",
                reversePromptStopping = true
            )
        }
        job.cancel(CancellationException("用户取消反推"))
    }

    fun applyReversePromptCandidate(onApplied: () -> Unit = {}) {
        val state = _uiState.value
        val candidate = state.reversePromptCandidate ?: return
        if (state.isBusy || state.applyingHistory) return
        val before = state.draft
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    phase = ImagePromptToolPhase.APPLYING_PROMPT,
                    designStatus = "正在应用反推结果…",
                    error = null
                )
            }
            runCatching {
                repository.applyReversePrompt(candidate, state.reversePromptTargetModel)
            }.onSuccess { applied ->
                if (applied != before) recordDraftChange(before, null)
                resetDraftCoalescing()
                _uiState.update {
                    it.copy(
                        draft = applied,
                        promptEditorRevision = applied.promptContentRevision,
                        phase = if (applied.basePrompt.isBlank()) {
                            ImagePromptToolPhase.IDLE
                        } else {
                            ImagePromptToolPhase.READY
                        },
                        canUndoDraft = draftUndo.isNotEmpty(),
                        canRedoDraft = draftRedo.isNotEmpty(),
                        designStatus = "反推结果已应用",
                        reverseSceneDescription = null,
                        reversePromptTargetModel = null,
                        reasoningStream = "",
                        resultStream = "",
                        reversePromptReply = "",
                        reversePromptCandidate = null,
                        reversePromptStopping = false,
                        tagSuggestions = NovelAiTagSuggestionState(),
                        error = null
                    )
                }
                clearTagSuggestions()
                onApplied()
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        phase = if (it.draft.basePrompt.isBlank()) {
                            ImagePromptToolPhase.IDLE
                        } else {
                            ImagePromptToolPhase.READY
                        },
                        designStatus = "应用失败，可重试",
                        error = "应用反推结果失败：${error.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun selectImageModel(model: NovelAiImageModel?) {
        val state = _uiState.value
        val draft = repository.draft.value ?: state.draft
        val characterDefault = state.characterCards
            .firstOrNull { it.id == draft.importedCharacterCardId }
            ?.defaultNovelAiImageModel
        val effective = NovelAiImageModelResolution.resolve(
            explicitOverride = model,
            characterDefault = characterDefault,
            globalDefault = settingsRepository.currentAppSettings.novelAiImageModel
        )
        updateDraft { current ->
            current.copy(
                followDefaultNovelAiImageModel = model == null,
                selectedModel = effective
            )
        }
    }

    fun updateImageGuidance(transform: (NovelAiImageGuidanceDraft) -> NovelAiImageGuidanceDraft) {
        updateDraft { draft -> draft.copy(imageGuidance = transform(draft.imageGuidance)) }
    }

    fun importGuidanceImage(uri: Uri, target: NovelAiImageUseTarget) {
        launchGuidanceImport(
            target = target,
            copy = { tier, fit -> guidanceAssets.importUri(uri, tier, fit) }
        )
    }

    fun useImage(path: String, target: NovelAiImageUseTarget) {
        launchGuidanceImport(
            target = target,
            copy = { tier, fit -> guidanceAssets.copyExisting(path, tier, fit) }
        )
    }

    fun useSharedImage(
        path: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        launchGuidanceImport(
            target = NovelAiImageUseTarget.IMAGE_TO_IMAGE,
            copy = { tier, fit -> guidanceAssets.copyExisting(path, tier, fit) },
            onResult = onResult,
            showError = false,
            populateReferenceSources = true
        )
    }

    fun consumeGuidanceEditorRequest() = repository.consumeGuidanceEditorRequest()

    fun stageGuidanceImage(
        uri: Uri,
        target: NovelAiImageUseTarget,
        onResult: (NovelAiStudioAssetRef, NovelAiStudioAssetRef?) -> Unit
    ) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.applyingHistory) return
        viewModelScope.launch {
            _uiState.update { it.copy(guidanceBusy = true, error = null) }
            try {
                val fit = target == NovelAiImageUseTarget.IMAGE_TO_IMAGE || target == NovelAiImageUseTarget.INPAINT
                val asset = withContext(Dispatchers.IO) {
                    guidanceAssets.importUri(uri, snapshot.draft.activeSettings.sizeTier, fit)
                }
                val mask = if (target == NovelAiImageUseTarget.INPAINT) {
                    withContext(Dispatchers.IO) { guidanceAssets.createEmptyMask(asset.width, asset.height) }
                } else null
                _uiState.update { it.copy(guidanceBusy = false) }
                onResult(asset, mask)
            } catch (error: CancellationException) {
                _uiState.update { it.copy(guidanceBusy = false) }
                throw error
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(guidanceBusy = false, error = "图像引导导入失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun commitImageGuidance(guidance: NovelAiImageGuidanceDraft) {
        guidanceEditorActive = false
        guidanceCheckpointJob?.cancel()
        val current = _uiState.value.draft
        var next = current.copy(imageGuidance = guidance, updatedAt = System.currentTimeMillis())
        guidance.baseImage?.takeIf(NovelAiStudioAssetRef::isUsable)?.let { asset ->
            next = next.withActiveSettings(matchSettingsToAsset(next.activeSettings, asset))
        }
        viewModelScope.launch {
            val saved = repository.updateDraft { next }
            repository.clearGuidanceCheckpoint()
            if (saved != current) recordDraftChange(current, null)
            cleanupGuidanceAssets(saved)
            _uiState.update {
                it.copy(
                    draft = saved,
                    canUndoDraft = draftUndo.isNotEmpty(),
                    canRedoDraft = draftRedo.isNotEmpty(),
                    guidanceCheckpoint = null,
                    vibeCacheMisses = countVibeCacheMisses(saved),
                    error = null
                )
            }
        }
    }

    fun saveEditedGuidanceBitmap(
        bitmap: android.graphics.Bitmap,
        isMask: Boolean,
        onResult: (NovelAiStudioAssetRef) -> Unit
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(guidanceBusy = true, error = null) }
            try {
                val asset = withContext(Dispatchers.IO) {
                    guidanceAssets.saveBitmap(bitmap, if (isMask) "mask-edited" else "canvas-edited")
                        .copy(containsPaint = if (isMask) true else bitmap.width > 0)
                }
                _uiState.update { it.copy(guidanceBusy = false) }
                onResult(asset)
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(guidanceBusy = false, error = "画布保存失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun saveGuidanceCheckpoint(guidance: NovelAiImageGuidanceDraft) {
        if (!guidanceEditorActive) return
        guidanceCheckpointJob?.cancel()
        guidanceCheckpointJob = viewModelScope.launch {
            delay(350)
            if (!guidanceEditorActive) return@launch
            repository.saveGuidanceCheckpoint(guidance)
            _uiState.update { it.copy(guidanceCheckpoint = guidance) }
        }
    }

    fun clearGuidanceCheckpoint() {
        guidanceEditorActive = false
        guidanceCheckpointJob?.cancel()
        _uiState.update { it.copy(guidanceCheckpoint = null) }
        viewModelScope.launch {
            repository.clearGuidanceCheckpoint()
            cleanupGuidanceAssets(_uiState.value.draft)
        }
    }

    fun beginGuidanceEditor() {
        guidanceEditorActive = true
    }

    private fun launchGuidanceImport(
        target: NovelAiImageUseTarget,
        copy: (com.example.chatbar.domain.image.NovelAiSizeTier, Boolean) -> NovelAiStudioAssetRef,
        onResult: (Result<Unit>) -> Unit = {},
        showError: Boolean = true,
        populateReferenceSources: Boolean = false
    ) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.applyingHistory) {
            onResult(Result.failure(IllegalStateException("生图工作室正忙，请稍后重试")))
            return
        }
        if (!target.isAvailableFor(snapshot.draft.selectedModel)) {
            val message = "V5 Full 暂不支持氛围参考"
            _uiState.update {
                it.copy(error = if (showError) message else null)
            }
            onResult(Result.failure(IllegalArgumentException(message)))
            return
        }
        if (target == NovelAiImageUseTarget.VIBE_REFERENCE &&
            snapshot.draft.imageGuidance.vibes.size >= NovelAiImageGuidanceDraft.MAX_VIBES
        ) {
            _uiState.update {
                it.copy(error = if (showError) "氛围参考已满；请进入图像引导管理" else null)
            }
            onResult(Result.failure(IllegalStateException("氛围参考已满；请进入图像引导管理")))
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(guidanceBusy = true, error = null) }
            var primaryAsset: NovelAiStudioAssetRef? = null
            var referenceAsset: NovelAiStudioAssetRef? = null
            var draftSaved = false
            try {
                val fit = target == NovelAiImageUseTarget.IMAGE_TO_IMAGE || target == NovelAiImageUseTarget.INPAINT
                val asset = withContext(Dispatchers.IO) { copy(snapshot.draft.activeSettings.sizeTier, fit) }
                    .also { primaryAsset = it }
                referenceAsset = if (populateReferenceSources) {
                    withContext(Dispatchers.IO) { copy(snapshot.draft.activeSettings.sizeTier, false) }
                } else {
                    null
                }
                val mask = if (target == NovelAiImageUseTarget.INPAINT) {
                    withContext(Dispatchers.IO) { guidanceAssets.createEmptyMask(asset.width, asset.height) }
                } else null
                val nextGuidance = if (referenceAsset != null) {
                    snapshot.draft.imageGuidance.withSharedImageSources(asset, requireNotNull(referenceAsset))
                } else when (target) {
                    NovelAiImageUseTarget.IMAGE_TO_IMAGE -> snapshot.draft.imageGuidance.copy(
                        action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
                        baseImage = asset,
                        maskImage = null,
                        focusedInpaintRegion = null,
                        inpaintMaskBounds = null
                    )
                    NovelAiImageUseTarget.INPAINT -> snapshot.draft.imageGuidance.copy(
                        action = NovelAiGenerationAction.INPAINT,
                        baseImage = asset,
                        maskImage = mask,
                        focusedInpaintRegion = null,
                        inpaintMaskBounds = null
                    )
                    NovelAiImageUseTarget.PRECISE_REFERENCE -> snapshot.draft.imageGuidance.copy(
                        referenceMode = NovelAiReferenceMode.PRECISE,
                        preciseReference = snapshot.draft.imageGuidance.preciseReference.copy(asset = asset)
                    )
                    NovelAiImageUseTarget.VIBE_REFERENCE -> snapshot.draft.imageGuidance.copy(
                        referenceMode = NovelAiReferenceMode.VIBE,
                        vibes = snapshot.draft.imageGuidance.vibes + NovelAiVibeReferenceDraft(asset = asset)
                    )
                }
                var nextDraft = snapshot.draft.copy(imageGuidance = nextGuidance, updatedAt = System.currentTimeMillis())
                if (fit) nextDraft = nextDraft.withActiveSettings(matchSettingsToAsset(nextDraft.activeSettings, asset))
                val saved = repository.updateDraft { nextDraft }
                draftSaved = true
                repository.clearGuidanceCheckpoint()
                if (saved != snapshot.draft) recordDraftChange(snapshot.draft, null)
                cleanupGuidanceAssets(saved)
                repository.requestGuidanceEditor(target)
                _uiState.update {
                    it.copy(
                        draft = saved,
                        canUndoDraft = draftUndo.isNotEmpty(),
                        canRedoDraft = draftRedo.isNotEmpty(),
                        guidanceCheckpoint = null,
                        guidanceBusy = false,
                        vibeCacheMisses = countVibeCacheMisses(saved),
                        error = null
                    )
                }
                onResult(Result.success(Unit))
            } catch (error: CancellationException) {
                if (!draftSaved) discardGuidanceAssets(primaryAsset, referenceAsset)
                _uiState.update { it.copy(guidanceBusy = false) }
                onResult(Result.failure(error))
                throw error
            } catch (error: Throwable) {
                if (!draftSaved) discardGuidanceAssets(primaryAsset, referenceAsset)
                _uiState.update {
                    it.copy(
                        guidanceBusy = false,
                        error = if (showError) "图像引导导入失败：${error.message ?: "未知错误"}" else null
                    )
                }
                onResult(Result.failure(error))
            }
        }
    }

    private suspend fun discardGuidanceAssets(vararg assets: NovelAiStudioAssetRef?) {
        withContext(NonCancellable + Dispatchers.IO) {
            assets.filterNotNull().distinctBy(NovelAiStudioAssetRef::path).forEach(guidanceAssets::deleteIfOwned)
        }
    }

    fun toggleOutputExpanded() {
        updateDraft { it.copy(outputExpanded = !it.outputExpanded) }
    }

    fun updateGenerationSettings(
        historyKey: String? = null,
        transform: (NovelAiGenerationSettings) -> NovelAiGenerationSettings
    ) {
        updateDraft(historyKey) { draft ->
            draft.withActiveSettings(transform(draft.activeSettings).copy(model = draft.selectedModel).normalized())
        }
    }

    fun addCharacter() {
        val draft = _uiState.value.draft
        if (draft.activeCharacters.size >= draft.selectedModel.maxCharacters) {
            _uiState.update { it.copy(error = "${draft.selectedModel.displayName} 最多支持 ${draft.selectedModel.maxCharacters} 个角色") }
            return
        }
        updateDraft { it.copy(characters = it.characters + NovelAiCharacterPromptDraft()) }
    }

    fun updateCharacter(
        id: String,
        historyKey: String? = null,
        transform: (NovelAiCharacterPromptDraft) -> NovelAiCharacterPromptDraft
    ) =
        updateDraft(historyKey) { draft ->
            draft.copy(characters = draft.characters.map { if (it.id == id) transform(it) else it })
        }

    fun updateCharacterPrompt(
        id: String,
        expectedEditorRevision: Long,
        historyKey: String,
        transform: (NovelAiCharacterPromptDraft) -> NovelAiCharacterPromptDraft
    ) {
        if (_uiState.value.promptEditorRevision != expectedEditorRevision) return
        updateCharacter(id, historyKey, transform)
    }

    fun toggleCharacterEnabled(id: String) = updateDraft(resetPromptEditors = true) { draft ->
        draft.copy(characters = draft.characters.map {
            if (it.id == id) it.copy(enabled = !it.enabled) else it
        })
    }

    fun removeCharacter(id: String) = updateDraft { draft ->
        draft.copy(characters = draft.characters.filterNot { it.id == id })
    }

    fun moveCharacter(id: String, delta: Int) = updateDraft { draft ->
        val source = draft.characters.indexOfFirst { it.id == id }
        val target = source + delta
        if (source < 0 || target !in draft.characters.indices) return@updateDraft draft
        val reordered = draft.characters.toMutableList()
        val item = reordered.removeAt(source)
        reordered.add(target, item)
        draft.copy(characters = reordered)
    }

    fun importCharacterCardPrompts(cardId: String) {
        if (!_uiState.value.canImportCharacterCard) return
        val card = _uiState.value.characterCards.firstOrNull { it.id == cardId } ?: return
        val sources = card.characters.mapIndexedNotNull { index, character ->
            character.imagePrompt.trim().takeIf(String::isNotBlank)?.let { prompt ->
                NovelAiCharacterPromptSource(
                    name = character.name.trim().ifBlank { "角色 ${index + 1}" },
                    prompt = prompt
                )
            }
        }
        updateDraft(resetPromptEditors = true) { draft ->
            val imported = draft.importCharacterCardPromptSources(
                cardId = cardId,
                cardStylePrompt = card.defaultImagePrompt,
                cardNegativePrompt = card.defaultImageNegativePrompt,
                sources = sources
            )
            val configured = if (card.defaultNovelAiImageModel != null) {
                imported.copy(selectedModel = card.defaultNovelAiImageModel, followDefaultNovelAiImageModel = false)
            } else if (draft.followDefaultNovelAiImageModel) {
                imported.copy(
                    selectedModel = card.defaultNovelAiImageModel
                        ?: settingsRepository.currentAppSettings.novelAiImageModel
                )
            } else {
                imported
            }
            card.defaultImageGenerationSettings?.let { configured.withActiveSettings(it.applyTo(configured.activeSettings)) } ?: configured
        }
        _uiState.update { it.copy(selectedCharacterCardId = cardId) }
    }

    fun setAutoMode(enabled: Boolean) {
        if (_uiState.value.isBusy || !_uiState.value.draftLoaded) return
        updateDraft { it.copy(continuousModeEnabled = enabled) }
        _uiState.update { it.copy(autoRunTarget = 0) }
        persistDraftNow()
    }

    fun setAutoTargetCount(count: Int) {
        if (_uiState.value.isBusy || !_uiState.value.draftLoaded || count <= 0) return
        updateDraft("settings:continuousCount") { it.copy(continuousTargetCount = count) }
        _uiState.update { it.copy(autoRunTarget = 0) }
        persistDraftNow()
    }

    fun consumeCompletionNotice() = _uiState.update { it.copy(completionNotice = null) }

    fun generateImage() {
        if (_uiState.value.isBusy || imageJob?.isActive == true) return
        val draft = repository.draft.value ?: _uiState.value.draft
        val configured = draft.activeSettings
        val automatic = _uiState.value.autoModeEnabled
        val target = if (automatic) _uiState.value.autoTargetCount else configured.count
        configured.validationError(draft.activeCharacters.size)?.let { message ->
            _uiState.update { it.copy(error = message) }
            return
        }
        draft.imageGuidance.validationError(configured)?.let { message ->
            _uiState.update { it.copy(error = message) }
            return
        }
        if (draft.basePrompt.isBlank() || draft.activeCharacters.any { it.prompt.isBlank() }) {
            _uiState.update { it.copy(error = "基础 Prompt 与已添加角色 Prompt 不能为空") }
            return
        }
        _uiState.update {
            it.copy(
                phase = ImagePromptToolPhase.GENERATING,
                autoRunTarget = if (automatic) target else 0,
                autoCompletedCount = 0,
                rateLimitStatus = null,
                completionNotice = null,
                completedPreviews = emptyList(),
                imageProgress = 0f,
                error = null
            )
        }
        app.streamingStopRequested.value = false
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var pendingHistoryId: String? = null
            try {
                AiBackgroundWorkManager.run {
                    val token = withContext(Dispatchers.IO) { credentials.load() }
                    if (token == null) {
                        _uiState.update { it.copy(phase = ImagePromptToolPhase.FAILED, rateLimitStatus = null, error = "缺少 NovelAI Token") }
                        return@run
                    }
                    var completed = 0
                    var generationSource = draft
                    while (completed < target) {
                        currentCoroutineContext().ensureActive()
                        val batchSettings = configured.copy(count = minOf(configured.count, target - completed))
                        _uiState.update { it.copy(phase = ImagePromptToolPhase.GENERATING,
                            completedPreviews = emptyList(), imageProgress = 0f, rateLimitStatus = null) }
                        val seed = if (configured.seedMode == NovelAiSeedMode.RANDOM) {
                            Random.nextLong(NovelAiGenerationSettings.MIN_SEED, batchSettings.maxAllowedBaseSeed + 1)
                        } else configured.seed
                        val requestSettings = batchSettings.copy(seed = seed, seedMode = NovelAiSeedMode.FIXED)
                        val plan = draft.toPromptPlan()
                        val historyId = UUID.randomUUID().toString()
                        pendingHistoryId = historyId
                        val preparedResult = prepareImageGuidance(token, generationSource, requestSettings)
                        val preparedGuidance = preparedResult.guidance
                        val generationDraft = draft.copy(imageGuidance = preparedResult.updatedDraft)
                        generationSource = generationDraft
                        val requestImageSize = preparedResult.inpaintPlan?.requestSize
                            ?: requestSettings.imageSize()
                        val images = mutableListOf<ByteArray>()
                        var streamError: String? = null
                        imageService.generate(
                            token,
                            plan,
                            requestImageSize,
                            requestSettings,
                            preparedGuidance,
                            retryRateLimitsUntilCancelled = automatic,
                            onRateLimitRetry = { attempt, delayMs ->
                                _uiState.update { it.copy(rateLimitStatus =
                                    "HTTP 429 · 第 $attempt 次限流，${delayMs / 1000} 秒后自动重试") }
                            },
                            onRequestStatus = { status ->
                                _uiState.update { state ->
                                    if (state.phase == ImagePromptToolPhase.CANCELLING) state
                                    else state.copy(rateLimitStatus = status)
                                }
                            },
                            readTimeoutSeconds = if (automatic) 120L else 600L
                        ).collect { event ->
                            when (event) {
                                is NovelAiImageEvent.Intermediate -> _uiState.update {
                                    it.copy(
                                        rateLimitStatus = null,
                                        phase = ImagePromptToolPhase.STREAMING,
                                        imagePreview = event.image,
                                        imagePaths = emptyList(),
                                        selectedOutputPath = null,
                                        selectedOutputIndex = 0,
                                        imageProgress = ((images.size + event.progress) / requestSettings.count).coerceIn(0f, 1f)
                                    )
                                }
                                is NovelAiImageEvent.Final -> {
                                    val finalImage = if (preparedResult.inpaintPlan != null) {
                                        withContext(Dispatchers.Default) {
                                            NovelAiInpaintResultComposer.compose(
                                                generatedPng = event.image,
                                                baseImage = requireNotNull(generationDraft.imageGuidance.baseImage),
                                                focusedPlan = preparedResult.inpaintPlan,
                                                blendMaskAlpha = requireNotNull(preparedResult.inpaintBlendMask)
                                            )
                                        }
                                    } else {
                                        event.image
                                    }
                                    images += finalImage
                                    _uiState.update {
                                        it.copy(
                                            rateLimitStatus = null,
                                            phase = ImagePromptToolPhase.STREAMING,
                                            imagePreview = finalImage,
                                            completedPreviews = images.toList(),
                                            imagePaths = emptyList(),
                                            selectedOutputPath = null,
                                            selectedOutputIndex = images.lastIndex,
                                            imageProgress = images.size / requestSettings.count.toFloat()
                                        )
                                    }
                                }
                                is NovelAiImageEvent.Error -> streamError = event.message
                            }
                        }
                        check(streamError == null) { streamError.orEmpty() }
                        check(images.size == requestSettings.count) {
                            "批量返回数量异常：请求 ${requestSettings.count}，收到 ${images.size}"
                        }
                        _uiState.update { it.copy(phase = ImagePromptToolPhase.SAVING) }
                        val paths = withContext(Dispatchers.IO) { images.map { imageStorage.save(historyId, it) } }
                        withContext(NonCancellable) {
                            repository.saveHistory(
                                NovelAiGenerationHistoryEntry(
                                    id = historyId,
                                    images = novelAiHistoryImages(paths, seed),
                                    recipe = generationDraft.toRecipe(requestSettings),
                                    createdAt = System.currentTimeMillis()
                                )
                            )
                            pendingHistoryId = null
                        }
                        completed += paths.size
                        _uiState.update {
                            it.copy(
                                autoCompletedCount = completed,
                                rateLimitStatus = null,
                                phase = if (completed == target) ImagePromptToolPhase.FINISHED else ImagePromptToolPhase.GENERATING,
                                imagePreview = images.last(),
                                completedPreviews = images,
                                imagePaths = paths,
                                selectedOutputPath = paths.last(),
                                selectedOutputIndex = images.lastIndex,
                                imageProgress = 1f,
                                vibeCacheMisses = countVibeCacheMisses(it.draft)
                            )
                        }
                        refreshAccountUsage()
                    }
                    if (automatic) {
                        val notice = "连续生图完成：已成功生成 $completed 张"
                        _uiState.update { it.copy(completionNotice = notice) }
                        AiBackgroundWorkManager.notifyCompletion(notice) { error ->
                            _uiState.update { it.copy(completionNotice = "$notice（通知发送失败：${error.message}）") }
                        }
                    }
                }
            } catch (error: Throwable) {
                finishStudioImageFailure(
                    cleanup = {
                        pendingHistoryId?.let { id ->
                            check(imageStorage.deleteSession(id)) { "未完成图片清理失败" }
                        }
                    }
                ) { cleanupError ->
                    _uiState.update {
                        it.copy(
                            phase = if (error is CancellationException) ImagePromptToolPhase.CANCELLED
                                else ImagePromptToolPhase.FAILED,
                            rateLimitStatus = null,
                            error = listOfNotNull(
                                if (error is CancellationException) null else "生图失败：${error.message ?: "未知错误"}",
                                cleanupError?.let { failure -> "图片清理失败：${failure.message ?: "未知错误"}" }
                            ).joinToString("\n").ifBlank { null }
                        )
                    }
                }
                refreshAccountUsage()
                if (error is CancellationException) throw error
            }
        }
        imageJob = job
        job.invokeOnCompletion { error ->
            if (imageJob === job) {
                imageJob = null
                // A Job cancelled before its body starts never enters the catch above.
                if (error is CancellationException) {
                    _uiState.update { state ->
                        if (state.isGeneratingImage) state.copy(
                            phase = ImagePromptToolPhase.CANCELLED, rateLimitStatus = null
                        ) else state
                    }
                }
            }
        }
        job.start()
    }

    fun selectOutput(index: Int) {
        val preview = _uiState.value.completedPreviews.getOrNull(index) ?: return
        _uiState.update {
            it.copy(
                selectedOutputIndex = index,
                selectedOutputPath = it.imagePaths.getOrNull(index),
                imagePreview = preview
            )
        }
    }

    fun selectRecentImage(path: String) {
        _uiState.update { it.copy(selectedOutputPath = path, imagePreview = null) }
    }

    fun applySelectedRecentHistory(mode: NovelAiHistoryApplyMode) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.applyingHistory) return
        val selected = snapshot.selectedRecentHistoryItem ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(applyingHistory = true, error = null) }
            runCatching {
                val entry = repository.loadHistory(selected.entry.id) ?: error("历史记录已删除")
                val image = entry.images.firstOrNull { it.path == selected.image.path } ?: error("历史图片已删除")
                repository.applyHistory(entry, image, mode)
            }.onSuccess { appliedDraft ->
                if (appliedDraft != snapshot.draft) recordDraftChange(snapshot.draft, null)
                _uiState.update {
                    it.copy(
                        draft = appliedDraft,
                        canUndoDraft = draftUndo.isNotEmpty(),
                        canRedoDraft = draftRedo.isNotEmpty(),
                        hasHistoryUndo = true,
                        applyingHistory = false,
                        phase = if (appliedDraft.basePrompt.isBlank()) ImagePromptToolPhase.IDLE else ImagePromptToolPhase.READY
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        applyingHistory = false,
                        error = "应用历史失败：${error.message ?: "未知错误"}"
                    )
                }
            }
        }
    }

    fun requestTagSuggestions(field: NovelAiPromptFieldKey, text: String, cursor: Int) {
        app.novelAiTagSuggestionService.warmUp()
        val fragment = NovelAiTagCompletion.activeFragment(text, cursor)
        if (fragment == null) {
            clearTagSuggestions()
            return
        }
        val key = field to com.example.chatbar.domain.image.completionQueryKey(fragment.query)
        if (lastTagSuggestionKey == key) return
        lastTagSuggestionKey = key
        tagJob?.cancel()
        val revision = ++tagSuggestionRevision
        _uiState.update { it.copy(tagSuggestions = NovelAiTagSuggestionState(field = field, loading = true, requestRevision = revision)) }
        tagJob = viewModelScope.launch {
            app.novelAiTagSuggestionService.observe(fragment.query).collect { update ->
                com.example.chatbar.ui.components.awaitTagSuggestionFrame()
                if (revision == tagSuggestionRevision && app.novelAiTagSuggestionService.isCurrent(update)) {
                    _uiState.update { it.copy(tagSuggestions = NovelAiTagSuggestionState(
                        field = field, candidates = update.candidates, loading = update.loading, error = update.error,
                        requestRevision = revision
                    )) }
                }
            }
        }
    }

    fun clearTagSuggestions() {
        tagSuggestionRevision++
        lastTagSuggestionKey = null
        tagJob?.cancel()
        _uiState.update { it.copy(tagSuggestions = NovelAiTagSuggestionState()) }
    }

    fun setPromptTranslationEnabled(enabled: Boolean) {
        val consent = if (enabled) {
            NovelAiPromptTranslationConsent.ENABLED
        } else {
            NovelAiPromptTranslationConsent.DISABLED
        }
        _uiState.update { it.copy(promptTranslationConsent = consent) }
        if (enabled) {
            schedulePromptAnnotations(_uiState.value.draft, delayMillis = 0L)
        } else {
            cancelPromptAnnotations(clear = true)
        }
        viewModelScope.launch {
            settingsRepository.initialize()
            val current = settingsRepository.currentAppSettings
            settingsRepository.saveAppSettings(current.copy(novelAiPromptTranslationConsent = consent))
        }
    }

    fun consumePromptTranslationNotice() {
        _uiState.update { it.copy(promptTranslationNotice = null) }
    }

    fun requestFullscreenPromptAnnotations(
        field: NovelAiPromptFieldKey,
        text: String,
        naturalLanguage: Boolean
    ) {
        if (_uiState.value.promptTranslationConsent != NovelAiPromptTranslationConsent.ENABLED) return
        fullscreenTranslationInput = NovelAiPromptTranslationInput(field, text, naturalLanguage)
        schedulePromptAnnotations(_uiState.value.draft)
    }

    fun restoreDraftPromptAnnotations() {
        fullscreenTranslationInput = null
        if (_uiState.value.promptTranslationConsent == NovelAiPromptTranslationConsent.ENABLED) {
            schedulePromptAnnotations(_uiState.value.draft, delayMillis = 0L)
        }
    }

    fun undoHistoryApply() {
        viewModelScope.launch {
            val previous = repository.loadUndoDraft() ?: return@launch
            val current = _uiState.value.draft
            val restored = repository.updateDraft(resetPromptEditors = true) { previous }
            repository.clearUndoDraft()
            if (restored != current) recordDraftChange(current, null)
            _uiState.update {
                it.copy(
                    draft = restored,
                    promptEditorRevision = restored.promptContentRevision,
                    canUndoDraft = draftUndo.isNotEmpty(),
                    canRedoDraft = draftRedo.isNotEmpty(),
                    hasHistoryUndo = false
                )
            }
        }
    }

    fun clearHistoryUndo() {
        viewModelScope.launch {
            repository.clearUndoDraft()
            _uiState.update { it.copy(hasHistoryUndo = false) }
        }
    }

    fun cancelActiveTask() {
        cancelPostProcess()
        if (_uiState.value.isDesigning) {
            cancelReversePrompt()
        }
        if (_uiState.value.isGeneratingImage) {
            _uiState.update { it.copy(phase = ImagePromptToolPhase.CANCELLING) }
        }
        imageJob?.cancel(CancellationException("用户取消"))
        imageImportJob?.cancel(CancellationException("用户取消"))
    }

    fun dismissError() = _uiState.update { it.copy(error = null) }

    fun positivePromptForClipboard(): String =
        (repository.draft.value ?: _uiState.value.draft).copyPositivePrompt()

    fun clearPrompts() {
        updateDraft(resetPromptEditors = true) { draft ->
            val card = _uiState.value.characterCards.firstOrNull { it.id == draft.importedCharacterCardId }
            draft.clearPrompts(card?.defaultImageNegativePrompt)
        }
    }

    fun pastePositivePrompt(text: String) {
        try {
            updateDraft(resetPromptEditors = true) { NovelAiStudioPromptClipboard.apply(text, it) }
        } catch (error: IllegalArgumentException) {
            _uiState.update { it.copy(error = error.message) }
        }
    }

    fun persistDraftNow() {
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch { repository.flushLatestDraft() }
    }

    fun openAiDesign(onPersisted: () -> Unit) {
        if (_uiState.value.isBusy || _uiState.value.applyingHistory) return
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            try {
                repository.flushLatestDraft()
                onPersisted()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                _uiState.update {
                    it.copy(error = "打开 AI 设计前保存工作室失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun updateCharacterPositions(
        openedDraft: NovelAiStudioDraft,
        enabled: Boolean,
        centers: Map<String, DesignedCharacterCenter>
    ) = updateDraft { current ->
        if (current.characters != openedDraft.characters || current.selectedModel != openedDraft.selectedModel ||
            current.activeSettings.useCharacterPositions != openedDraft.activeSettings.useCharacterPositions
        ) return@updateDraft current
        current.copy(characters = current.characters.map { character ->
            character.copy(center = centers[character.id]?.let {
                NovelAiCharacterPositionPolicy.normalize(it, current.selectedModel)
            } ?: character.center)
        }).withActiveSettings(current.activeSettings.copy(useCharacterPositions = enabled))
    }

    private suspend fun prepareImageGuidance(
        token: String,
        draft: NovelAiStudioDraft,
        settings: NovelAiGenerationSettings
    ): PreparedImageGuidanceResult = withContext(Dispatchers.IO) {
        val guidance = draft.imageGuidance
        val model = settings.model
        fun encodedFile(asset: NovelAiStudioAssetRef?): String? = asset?.takeIf(NovelAiStudioAssetRef::isUsable)?.let {
            val file = File(it.path)
            require(file.isFile) { "图像引导文件不存在" }
            Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
        }
        val effectiveMode = guidance.effectiveReferenceMode(settings)
        val usableVibes = if (effectiveMode == NovelAiReferenceMode.VIBE) {
            guidance.vibes.filter(NovelAiVibeReferenceDraft::isUsable)
        } else emptyList()
        val strengths = guidance.copy(vibes = usableVibes).effectiveVibeStrengths()
        val encodedById = mutableMapOf<String, String>()
        val preparedVibes = usableVibes.mapIndexed { index, vibe ->
            val encoding = vibe.encodedVibe?.takeIf(String::isNotBlank)?.let {
                com.example.chatbar.domain.image.NovelAiInlinePayloadStore(ChatBarApp.instance.filesDir).resolve(it)
            } ?: vibe.asset?.let { asset ->
                vibeEncoder.resolve(token, asset, model, vibe.informationExtracted).also { encodedById[vibe.id] = it }
            } ?: error("氛围参考缺少原图或编码")
            NovelAiPreparedVibeReference(encoding, vibe.informationExtracted, strengths[index])
        }
        val updated = if (encodedById.isEmpty()) guidance else guidance.copy(
            vibes = guidance.vibes.map { vibe ->
                encodedById[vibe.id]?.let { vibe.copy(encodedVibe = com.example.chatbar.domain.image.NovelAiInlinePayloadStore(ChatBarApp.instance.filesDir).retain(it)) } ?: vibe
            }
        )
        val inpaint = if (guidance.action == NovelAiGenerationAction.INPAINT) {
            NovelAiInpaintProcessor.prepare(
                baseImage = requireNotNull(guidance.baseImage) { "重绘缺少原图" },
                originalMask = guidance.maskImage,
                region = if (guidance.usesFocusedInpaint) {
                    requireNotNull(guidance.resolvedFocusRegion()) { "聚焦重绘缺少有效聚焦区域" }
                } else null,
                minimumContextPixels = guidance.focusedInpaintMinimumContext,
                allowUnpaintedRegion = guidance.effectiveInpaintMode == NovelAiInpaintMode.MANUAL_FOCUS
            )
        } else {
            null
        }
        PreparedImageGuidanceResult(
            guidance = NovelAiPreparedImageGuidance(
                action = guidance.action,
                imageBase64 = inpaint?.imageBase64 ?: encodedFile(guidance.baseImage),
                maskBase64 = inpaint?.maskBase64,
                imageToImageStrength = guidance.imageToImageStrength,
                imageToImageNoise = guidance.imageToImageNoise,
                inpaintStrength = guidance.inpaintStrength,
                preciseReferences = guidance.activePreciseReferences(settings).map { reference ->
                    currentCoroutineContext().ensureActive()
                    NovelAiPreparedPreciseReference(
                        imageBase64 = guidanceAssets.encodePreciseReference(requireNotNull(reference.asset), model),
                        type = reference.typeFor(model),
                        strength = reference.strengthFor(model),
                        fidelity = reference.fidelity,
                        preferSameOutfit = reference.v5PreferSameOutfit
                    )
                },
                vibes = preparedVibes
            ),
            updatedDraft = updated,
            inpaintPlan = inpaint?.plan,
            inpaintBlendMask = inpaint?.blendMaskAlpha
        )
    }

    private fun countVibeCacheMisses(draft: NovelAiStudioDraft): Int {
        if (draft.imageGuidance.effectiveReferenceMode(draft.activeSettings) != NovelAiReferenceMode.VIBE) return 0
        return draft.imageGuidance.vibes.count { vibe ->
            vibe.isUsable && vibe.encodedVibe.isNullOrBlank() && vibe.asset?.let { asset ->
                !vibeEncoder.isCached(asset.sha256, draft.selectedModel, vibe.informationExtracted)
            } == true
        }
    }

    private fun matchSettingsToAsset(
        settings: NovelAiGenerationSettings,
        asset: NovelAiStudioAssetRef
    ): NovelAiGenerationSettings {
        if (settings.usesCustomSize) {
            return settings.copy(customWidth = asset.width, customHeight = asset.height)
        }
        val aspect = NovelAiAspectRatio.entries.firstOrNull { candidate ->
            val size = settings.copy(aspectRatio = candidate).normalized().imageSize()
            size.width == asset.width && size.height == asset.height
        } ?: settings.aspectRatio
        return settings.copy(aspectRatio = aspect).normalized()
    }

    private suspend fun cleanupGuidanceAssets(draft: NovelAiStudioDraft) {
        val undo = repository.loadUndoDraft()
        val checkpoint = repository.loadGuidanceCheckpoint()
        val retainedHistoryPaths = (draftUndo + draftRedo)
            .flatMap { it.imageGuidance.ownedAssetPaths() }
        withContext(Dispatchers.IO) {
            guidanceAssets.cleanupOrphans(
                draft.imageGuidance.ownedAssetPaths() +
                    undo?.imageGuidance?.ownedAssetPaths().orEmpty() +
                    checkpoint?.ownedAssetPaths().orEmpty() +
                    retainedHistoryPaths
            )
        }
    }

    private fun recordDraftChange(before: NovelAiStudioDraft, historyKey: String?) {
        val now = System.currentTimeMillis()
        val coalesced = historyKey != null &&
            historyKey == lastDraftHistoryKey &&
            now - lastDraftHistoryAt <= DRAFT_HISTORY_COALESCE_MS &&
            draftUndo.isNotEmpty()
        if (!coalesced) {
            draftUndo += before
        }
        draftRedo.clear()
        trimDraftHistory(draftUndo)
        lastDraftHistoryKey = historyKey
        lastDraftHistoryAt = now
    }

    private fun resetDraftCoalescing() {
        lastDraftHistoryKey = null
        lastDraftHistoryAt = 0L
    }

    private fun trimDraftHistory(history: MutableList<NovelAiStudioDraft>) {
        trimStudioDraftHistory(history)
    }

    private fun applyDraftHistoryState(draft: NovelAiStudioDraft) {
        clearTagSuggestions()
        val restored = repository.stageDraft(resetPromptEditors = true) { draft }
        _uiState.update {
            it.copy(
                draft = restored,
                promptEditorRevision = restored.promptContentRevision,
                canUndoDraft = draftUndo.isNotEmpty(),
                canRedoDraft = draftRedo.isNotEmpty(),
                phase = if (it.isGeneratingImage) it.phase
                else if (restored.basePrompt.isBlank()) ImagePromptToolPhase.IDLE
                else ImagePromptToolPhase.READY,
                tagSuggestions = NovelAiTagSuggestionState(),
                error = null
            )
        }
        scheduleDraftSave()
        viewModelScope.launch { cleanupGuidanceAssets(restored) }
    }

    private fun scheduleDraftSave() {
        if (!_uiState.value.draftLoaded) return
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(400)
            repository.flushLatestDraft()
        }
    }

    private fun scheduleTokenCount(draft: NovelAiStudioDraft) {
        if (!_uiState.value.draftLoaded) return
        if (draft.sameTokenInputs(lastTokenCountDraft) && _uiState.value.promptTokens.error == null) return
        lastTokenCountDraft = draft
        val revision = ++tokenCountRevision
        tokenCountJob?.cancel()
        _uiState.update { state ->
            val modelChanged = state.promptTokens.limit != draft.selectedModel.promptTokenLimit
            state.copy(
                promptTokens = state.promptTokens.copy(
                    positive = state.promptTokens.positive.takeUnless { modelChanged },
                    negative = state.promptTokens.negative.takeUnless { modelChanged },
                    limit = draft.selectedModel.promptTokenLimit,
                    loading = true,
                    error = null
                )
            )
        }
        tokenCountJob = viewModelScope.launch {
            val debounce = if (draft.promptTextLength() > LARGE_PROMPT_TEXT_THRESHOLD) 450L else 135L
            delay(maxOf(debounce, remainingStudioTransitionMillis()))
            try {
                val usage = withContext(Dispatchers.Default) {
                    val prepared = com.example.chatbar.domain.image.NovelAiV5TextPromptPolicy.prepareForRequest(
                        draft.toPromptPlan(), draft.activeSettings
                    )
                    promptTokenCounter.countPrepared(prepared, draft.selectedModel)
                }
                if (revision != tokenCountRevision) return@launch
                _uiState.update {
                    it.copy(
                        promptTokens = NovelAiPromptTokenState(
                            positive = usage.positive,
                            negative = usage.negative,
                            limit = usage.limit,
                            loading = false
                        )
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (revision != tokenCountRevision) return@launch
                _uiState.update {
                    it.copy(
                        promptTokens = it.promptTokens.copy(
                            loading = false,
                            error = "Token 计数不可用：${error.message ?: "资产读取失败"}"
                        )
                    )
                }
            }
        }
    }

    private fun schedulePromptAnnotations(
        draft: NovelAiStudioDraft,
        delayMillis: Long = PROMPT_TRANSLATION_DEBOUNCE_MS
    ) {
        if (_uiState.value.promptTranslationConsent != NovelAiPromptTranslationConsent.ENABLED) {
            cancelPromptAnnotations(clear = true)
            return
        }
        val draftFields = draft.promptTranslationInputs().associateBy { it.field }
        val only = fullscreenTranslationInput
        val inputs = if (only == null) draftFields else draftFields + (only.field to only)
        if (inputs == requestedTranslations && (promptTranslationJob?.isActive == true || inputs == translatedFields)) return
        requestedTranslations = inputs
        val reuse = translatedFields.filter { (key, previous) -> inputs[key] == previous }
        val changed = inputs.filterKeys { it !in reuse }
        translatedFields = reuse
        _uiState.update { state -> state.copy(promptAnnotations = state.promptAnnotations.filterKeys { it in reuse }) }
        promptTranslationRevision++
        val revision = promptTranslationRevision
        promptTranslationJob?.cancel()
        if (changed.isEmpty()) return
        promptTranslationJob = viewModelScope.launch {
            try {
                delay(maxOf(delayMillis, remainingStudioTransitionMillis()))
                val segmentsByField = withContext(Dispatchers.Default) {
                    changed.mapValues { (_, input) ->
                        NovelAiPromptTranslationParser.parse(input.text, input.naturalLanguage) { ensureActive() }
                    }
                }
                val result = promptTranslationService.resolve(segmentsByField.values.flatten())
                val additions = withContext(Dispatchers.Default) {
                    segmentsByField.mapValues { (_, segments) ->
                        segments.mapNotNull { segment ->
                            ensureActive()
                            result.translations[segment.cacheKey]?.let { translation ->
                                NovelAiPromptAnnotation(segment.start, segment.end, segment.source, translation)
                            }
                        }
                    }
                }
                if (revision != promptTranslationRevision) return@launch
                translatedFields = inputs
                _uiState.update { it.copy(promptAnnotations = it.promptAnnotations + additions) }
                publishPromptTranslationWarning(result.warning)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (revision == promptTranslationRevision) {
                    publishPromptTranslationWarning(
                        "Prompt 中文注释不可用：${error.message ?: "网络错误"}"
                    )
                }
            }
        }
    }

    private fun cancelPromptAnnotations(clear: Boolean) {
        promptTranslationRevision++
        promptTranslationJob?.cancel()
        promptTranslationJob = null
        requestedTranslations = emptyMap()
        translatedFields = emptyMap()
        if (clear && _uiState.value.promptAnnotations.isNotEmpty()) {
            _uiState.update { it.copy(promptAnnotations = emptyMap()) }
        }
    }

    private fun publishPromptTranslationWarning(warning: String?) {
        if (warning.isNullOrBlank() || promptTranslationFailureShown) return
        promptTranslationFailureShown = true
        _uiState.update { it.copy(promptTranslationNotice = warning) }
    }

    private fun NovelAiStudioDraft.promptTranslationInputs(): List<NovelAiPromptTranslationInput> =
        buildList {
            add(NovelAiPromptTranslationInput(NovelAiPromptFieldKey("style"), stylePrompt, false))
            add(NovelAiPromptTranslationInput(NovelAiPromptFieldKey("base"), basePrompt, false))
            add(NovelAiPromptTranslationInput(NovelAiPromptFieldKey("extra"), extraPrompt, false))
            add(NovelAiPromptTranslationInput(NovelAiPromptFieldKey("negative"), negativePrompt, false))
            characters.forEach { character ->
                add(
                    NovelAiPromptTranslationInput(
                        NovelAiPromptFieldKey("character", character.id),
                        character.prompt,
                        false
                    )
                )
                add(
                    NovelAiPromptTranslationInput(
                        NovelAiPromptFieldKey("character_negative", character.id),
                        character.negativePrompt,
                        false
                    )
                )
            }
        }

    private fun observeAccountUsage() {
        viewModelScope.launch {
            delay(remainingStudioTransitionMillis())
            credentials.configured.collect { configured ->
                if (configured) {
                    refreshAccountUsage()
                } else {
                    accountJob?.cancel()
                    _uiState.update {
                        it.copy(account = NovelAiAccountUiState(loading = false, error = "未配置 Token"))
                    }
                }
            }
        }
    }

    fun refreshAccountUsage() {
        accountJob?.cancel()
        accountJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(account = state.account.copy(loading = true, error = null))
            }
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val token = credentials.load() ?: error("未配置 Token")
                    accountService.fetch(token)
                }
            }
            result.onSuccess { usage ->
                _uiState.update { state ->
                    state.copy(account = NovelAiAccountUiState(usage = usage, loading = false))
                }
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                _uiState.update { state ->
                    state.copy(
                        account = state.account.copy(
                            loading = false,
                            error = error.message ?: "账户信息获取失败"
                        )
                    )
                }
            }
        }
    }

    private fun observeModelConfiguration() {
        viewModelScope.launch {
            delay(remainingStudioTransitionMillis())
            characterRepository.initialize()
            combine(
                modelResolver.observeConfiguration(),
                repository.draft,
                characterRepository.characters
            ) { configuration, draft, cards -> Triple(configuration, draft, cards) }
                .collect { (configuration, draft, cards) ->
                val settings = configuration.settings
                if (draft != null && draft.followDefaultNovelAiImageModel) {
                    val currentCardDefault = draft.importedCharacterCardId
                        ?.let { cardId -> cards.firstOrNull { it.id == cardId } }
                        ?.defaultNovelAiImageModel
                    val effective = NovelAiImageModelResolution.resolve(
                        explicitOverride = null,
                        characterDefault = currentCardDefault,
                        globalDefault = settings.novelAiImageModel
                    )
                    if (draft.selectedModel != effective) {
                        repository.stageDraft { current ->
                            if (!current.followDefaultNovelAiImageModel) {
                                current
                            } else {
                                val latestCardDefault = current.importedCharacterCardId
                                    ?.let { cardId -> cards.firstOrNull { it.id == cardId } }
                                    ?.defaultNovelAiImageModel
                                current.copy(
                                    selectedModel = NovelAiImageModelResolution.resolve(
                                        explicitOverride = null,
                                        characterDefault = latestCardDefault,
                                        globalDefault = settings.novelAiImageModel
                                    )
                                )
                            }
                        }
                        repository.flushLatestDraft()
                    }
                }
                val models = configuration.chatModels
                val explicitModelId = draft?.aiDesignModelId
                val selectedModel = configuration.imageDesignModel(explicitModelId)
                val errors = buildList {
                    if (explicitModelId != null && selectedModel == null) {
                        add("已选择的生图辅助模型不可用，请在 AI 设计设置中重新选择")
                    } else if (selectedModel == null) {
                        add("未配置可用默认生图辅助模型")
                    } else if (!selectedModel.hasConfiguredAuthentication(settings)) {
                        add("生图辅助模型/API Key 未配置")
                    }
                }
                _uiState.update {
                    it.copy(
                        models = models,
                        selectedModelId = selectedModel?.id,
                        modelErrors = errors,
                        modelUsable = errors.isEmpty()
                    )
                }
            }
        }
    }

    private fun initialState(): ImagePromptToolUiState {
        val draft = repository.draft.value
        return ImagePromptToolUiState(
            draft = draft ?: NovelAiStudioDraft(),
            draftLoaded = draft != null,
            promptEditorRevision = draft?.promptContentRevision ?: 0L,
            phase = ImagePromptToolPhase.IDLE.afterDraftSync(draft?.basePrompt.isNullOrBlank()),
            promptTokens = NovelAiPromptTokenState(
                limit = (draft?.selectedModel ?: NovelAiImageModel.V4_5_FULL).promptTokenLimit
            ),
            selectedCharacterCardId = draft?.importedCharacterCardId,
            characterCards = characterRepository.cachedCharacters,
            hasHistoryUndo = repository.hasHistoryUndo.value,
            guidanceCheckpoint = repository.guidanceCheckpoint.value,
            promptTranslationConsent = settingsRepository.currentAppSettings.novelAiPromptTranslationConsent,
            promptTranslationPreferenceLoaded = settingsRepository.hasLoadedSettings
        ).withRecentHistory(repository.cachedRecentHistory.value.orEmpty())
    }

    private fun ImagePromptToolUiState.withRecentHistory(
        entries: List<com.example.chatbar.data.repository.NovelAiHistorySummary>
    ): ImagePromptToolUiState {
        val recent = entries.asSequence().flatMap { entry ->
            entry.images.asReversed().asSequence().map { NovelAiRecentHistoryItem(entry, it) }
        }.take(NovelAiStudioRepository.RECENT_HISTORY_LIMIT).toList()
        val availablePaths = recent.map { it.image.path }.toSet() + imagePaths
        return copy(
            recentHistoryItems = recent,
            selectedOutputPath = selectedOutputPath?.takeIf(availablePaths::contains)
                ?: imagePaths.lastOrNull() ?: recent.firstOrNull()?.image?.path
        )
    }

    private fun observeRecentImages() {
        viewModelScope.launch {
            repository.observeRecentHistory(NovelAiStudioRepository.RECENT_HISTORY_LIMIT).catch { error ->
                _uiState.update { it.copy(error = "读取近期图片失败：${error.message}") }
            }.collect { entries ->
                _uiState.update { it.withRecentHistory(entries) }
            }
        }
    }

    private fun remainingStudioTransitionMillis(): Long =
        (STUDIO_SETTLE_DELAY_MS - (System.nanoTime() - enteredAt) / 1_000_000).coerceAtLeast(0L)

    private data class StudioEditorInputs(
        val draft: NovelAiStudioDraft?,
        val undo: Boolean,
        val checkpoint: NovelAiImageGuidanceDraft?,
        val cards: List<CharacterCard>
    )

    override fun onCleared() {
        postProcessJob?.cancel()
        app.applicationScope.launch { repository.flushLatestDraft() }
        draftSaveJob?.cancel()
        tagJob?.cancel()
        promptTranslationJob?.cancel()
        tokenCountJob?.cancel()
        designJob?.cancel()
        imageJob?.cancel()
        imageImportJob?.cancel()
        guidanceCheckpointJob?.cancel()
        super.onCleared()
    }

    private companion object {
        const val DRAFT_HISTORY_COALESCE_MS = 800L
        const val PROMPT_TRANSLATION_DEBOUNCE_MS = 200L
        const val STUDIO_SETTLE_DELAY_MS = 350L
        const val STUDIO_WARMUP_DELAY_MS = 400L
    }
}
