package com.example.chatbar.ui.character

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterEditMode
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.data.local.entity.CharacterResearchSourceMode
import com.example.chatbar.data.local.entity.ChunkSourceType
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.data.local.entity.DocumentRagStatus
import com.example.chatbar.data.local.entity.EditorDraft
import com.example.chatbar.data.local.entity.EditorDraftType
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.RagIndexStatus
import com.example.chatbar.data.local.entity.SpeakerTagRename
import com.example.chatbar.data.local.entity.SpeakerTagRenameTask
import com.example.chatbar.data.local.entity.WorldBookEntry
import com.example.chatbar.data.repository.EditorDraftRepository
import com.example.chatbar.domain.card.CharacterSpeakerNamePolicy
import com.example.chatbar.domain.card.CharacterCardCharacterImportResult
import com.example.chatbar.domain.card.CharacterSectionImportPolicy
import com.example.chatbar.domain.card.CharacterUnifiedInfoPolicy
import com.example.chatbar.domain.card.applyTo
import com.example.chatbar.domain.card.CharacterSectionSelection
import com.example.chatbar.domain.card.CharacterPlaceholderPolicy
import com.example.chatbar.domain.card.NamePolicy
import com.example.chatbar.domain.card.CharacterAutoFillDraft
import com.example.chatbar.domain.card.CharacterAutoFillGenerationCheckpoint
import com.example.chatbar.domain.card.CharacterAppearanceImageDraft
import com.example.chatbar.domain.card.CharacterAppearanceImageModelRoute
import com.example.chatbar.domain.card.CharacterRewriteDraft
import com.example.chatbar.domain.card.CharacterRewriteGenerationCheckpoint
import com.example.chatbar.domain.card.StructuredCharacterFreeformConverter
import com.example.chatbar.domain.draft.CharacterOpenModalKind
import com.example.chatbar.domain.draft.CharacterOpenModalState
import com.example.chatbar.domain.image.CharacterAvatarImagePolicy
import com.example.chatbar.domain.image.ImageCropFractionRect
import com.example.chatbar.domain.image.ImageFileEncoder
import com.example.chatbar.domain.image.NovelAiImageEvent
import com.example.chatbar.domain.image.NovelAiGenerationSettings
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiImageSize
import com.example.chatbar.domain.image.NovelAiImageSizePolicy
import com.example.chatbar.domain.image.NovelAiPromptPlan
import com.example.chatbar.domain.image.NovelAiStyleCatalogLoadResult
import com.example.chatbar.domain.image.NovelAiStylePreset
import com.example.chatbar.domain.image.NovelAiStylePromptFillState
import com.example.chatbar.domain.image.hasImageDesignSource
import com.example.chatbar.domain.model.hasConfiguredAuthentication
import com.example.chatbar.domain.card.CharacterMediaCleanup
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.search.CharacterReferenceDocument
import com.example.chatbar.domain.search.CharacterResearchOptions
import com.example.chatbar.domain.search.ResearchDebugSnapshot
import com.example.chatbar.domain.search.sourceSignaturePart
import com.example.chatbar.domain.search.usesEncyclopediaSearch
import com.example.chatbar.domain.search.usesManualUrls
import com.example.chatbar.domain.search.validateManualResearchUrls
import com.example.chatbar.domain.service.AiBackgroundWorkManager
import com.example.chatbar.domain.voice.FishAudioModel
import com.example.chatbar.domain.voice.FishAudioModelPage
import com.example.chatbar.domain.voice.FishAudioModelQuery
import com.example.chatbar.domain.voice.FishAudioPreviewSessionCache
import com.example.chatbar.domain.voice.VoiceGenerationPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

data class CharacterCoverImageUiState(
    val isGenerating: Boolean = false,
    val preview: ByteArray? = null,
    val progress: Float = 0f,
    val path: String? = null,
    val promptText: String = "",
    val promptPlan: NovelAiPromptPlan? = null,
    val imageSize: NovelAiImageSize? = null,
    val avatarPath: String? = null,
    val imageContentHint: String = "",
    val finalPromptRequirement: String = "",
    val sourceSignature: String = "",
    val completedImage: ByteArray? = null,
    val error: String? = null,
    val statusText: String = ""
)

data class CharacterAiOutputUiState(
    val key: String,
    val title: String,
    val text: String
)

data class CharacterAvatarImageUiState(
    val characterId: String? = null,
    val isGenerating: Boolean = false,
    val preview: ByteArray? = null,
    val progress: Float = 0f,
    val path: String? = null,
    val promptText: String = "",
    val sourceSignature: String = "",
    val promptPlan: NovelAiPromptPlan? = null,
    val completedImage: ByteArray? = null,
    val error: String? = null,
    val statusText: String = ""
)

data class CharacterAppearanceImageUiState(
    val characterId: String? = null,
    val isGenerating: Boolean = false,
    val sourcePath: String? = null,
    val appearanceText: String = "",
    val clothingText: String = "",
    val hasResult: Boolean = false,
    val modelRoute: CharacterAppearanceImageModelRoute? = null,
    val error: String? = null,
    val statusText: String = ""
) {
    val result: CharacterAppearanceImageDraft
        get() = CharacterAppearanceImageDraft(appearanceText, clothingText)

    val canApply: Boolean
        get() = hasResult && !isGenerating && (appearanceText.isNotBlank() || clothingText.isNotBlank())

    internal fun start(characterId: String, sourcePath: String): CharacterAppearanceImageUiState {
        val existing = takeIf { it.characterId == characterId && it.sourcePath == sourcePath }
            ?: CharacterAppearanceImageUiState(characterId = characterId, sourcePath = sourcePath)
        return existing.copy(isGenerating = true, error = null, statusText = "正在读取上传图片")
    }

    internal fun finish(draft: CharacterAppearanceImageDraft, route: CharacterAppearanceImageModelRoute) =
        copy(
            isGenerating = false,
            appearanceText = draft.appearance,
            clothingText = draft.clothing,
            hasResult = true,
            modelRoute = route,
            error = null,
            statusText = "识别完成"
        )

    internal fun fail(message: String, cancelled: Boolean = false) = copy(
        isGenerating = false,
        error = message,
        statusText = if (cancelled) "识别已取消" else "识别失败"
    )
}

data class CharacterVoicePickerUiState(
    val isLoading: Boolean = false,
    val query: FishAudioModelQuery = FishAudioModelQuery(),
    val page: FishAudioModelPage = FishAudioModelPage(),
    val previewingModelId: String? = null,
    val error: String? = null
)

data class CharacterRewriteDiffUiState(
    val sections: List<CharacterRewriteDiffSection> = emptyList()
)

data class CharacterRewriteDiffSection(
    val title: String,
    val kind: CharacterRewriteDiffKind,
    val rows: List<CharacterRewriteDiffRow>
)

data class CharacterRewriteDiffRow(
    val label: String,
    val before: String,
    val after: String,
    val kind: CharacterRewriteDiffKind,
    val beforeFragments: List<CharacterRewriteDiffFragment> = emptyList(),
    val afterFragments: List<CharacterRewriteDiffFragment> = emptyList()
)

data class CharacterRewriteDiffFragment(
    val text: String,
    val kind: CharacterRewriteTextDiffKind
)

enum class CharacterRewriteDiffKind {
    Added,
    Removed,
    Modified
}

enum class CharacterRewriteTextDiffKind {
    Unchanged,
    Added,
    Removed
}

data class CharacterAutoFillUiState(
    val isGenerating: Boolean = false,
    val draft: CharacterAutoFillDraft? = null,
    val error: String? = null,
    val streamingText: String = "",
    val statusText: String = "",
    val progressLines: List<String> = emptyList(),
    val researchDebug: ResearchDebugSnapshot? = null,
    val visibleOutputs: List<CharacterAiOutputUiState> = emptyList(),
    val modelId: String? = null,
    val sourceSignature: String = "",
    val checkpoint: CharacterAutoFillGenerationCheckpoint? = null,
    val coverImage: CharacterCoverImageUiState = CharacterCoverImageUiState()
)

data class CharacterRewriteUiState(
    val isGenerating: Boolean = false,
    val draft: CharacterRewriteDraft? = null,
    val diff: CharacterRewriteDiffUiState = CharacterRewriteDiffUiState(),
    val error: String? = null,
    val streamingText: String = "",
    val statusText: String = "",
    val progressLines: List<String> = emptyList(),
    val researchDebug: ResearchDebugSnapshot? = null,
    val visibleOutputs: List<CharacterAiOutputUiState> = emptyList(),
    val sourceSignature: String = "",
    val checkpoint: CharacterRewriteGenerationCheckpoint? = null,
    val coverImage: CharacterCoverImageUiState = CharacterCoverImageUiState()
)

internal const val CHARACTER_REFERENCE_DOCUMENT_WARNING_CHARS = 1_000_000
internal const val MAX_CHARACTER_REFERENCE_DOCUMENT_CHARS = 5_000_000

internal fun requireSupportedCharacterReferenceDocumentLength(length: Int) {
    require(length <= MAX_CHARACTER_REFERENCE_DOCUMENT_CHARS) {
        "参考文档超过 500 万字符限制"
    }
}

private enum class CoverImageTarget { Current, AutoFill, Rewrite }

private data class CharacterAvatarPromptInput(
    val stylePrompt: String,
    val characterPrompt: String
)

class CharacterEditViewModel(
    private val characterId: String?,
    routeDraftId: String
) : ViewModel() {
    private val characterRepository = ChatBarApp.instance.characterRepository
    private val worldBookRepository = ChatBarApp.instance.worldBookRepository
    private val formatCardRepository = ChatBarApp.instance.formatCardRepository
    private val settingsRepository = ChatBarApp.instance.settingsRepository
    private val draftRepository = ChatBarApp.instance.editorDraftRepository
    private val draftAssetService = ChatBarApp.instance.editorDraftAssetService
    private val ragManager = ChatBarApp.instance.ragManager
    private val modelResolver = ChatBarApp.instance.effectiveModelResolver
    private val characterAutoFillService = ChatBarApp.instance.characterAutoFillService
    private val characterAppearanceImageService = ChatBarApp.instance.characterAppearanceImageService
    private val characterRewriteService = ChatBarApp.instance.characterRewriteService
    private val novelAiCredentials = ChatBarApp.instance.novelAiCredentialStore
    private val novelAiPromptDesigner = ChatBarApp.instance.novelAiPromptDesigner
    private val novelAiImageService = ChatBarApp.instance.novelAiImageService
    private val novelAiImageStorage = ChatBarApp.instance.novelAiImageStorage
    private val novelAiStyleCatalogService = ChatBarApp.instance.novelAiStyleCatalogService
    private val fishAudioCredentials = ChatBarApp.instance.fishAudioCredentialStore
    private val fishAudioService = ChatBarApp.instance.fishAudioService
    private val voicePlayback = ChatBarApp.instance.voicePlaybackController
    private val speakerTagHistoryService = ChatBarApp.instance.speakerTagHistoryService
    private val draftJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private var indexingJob: Job? = null
    private var autoFillJob: Job? = null
    private var autoFillGenerationToken = 0
    private var rewriteJob: Job? = null
    private var rewriteGenerationToken = 0
    private val characterAiSearchPreferenceSaveMutex = Mutex()
    private var coverImageJob: Job? = null
    private var coverImageGenerationToken = 0
    private var coverImageTarget: CoverImageTarget? = null
    private var avatarImageJob: Job? = null
    private var avatarImageGenerationToken = 0
    private var appearanceImageJob: Job? = null
    private var appearanceImageGenerationToken = 0
    private var baseCard: CharacterCard? = null
    private var loadedDraft: EditorDraft? = null
    private var ignoredDraft: EditorDraft? = null
    private var draftJob: Job? = null
    private val draftWriteMutex = Mutex()
    private var draftExitInProgress = false
    private val draftSessionId = routeDraftId.ifBlank { UUID.randomUUID().toString() }
    private var voicePreviewJob: Job? = null
    private var voicePreviewGenerationToken = 0
    private var voicePreviewSessionId = UUID.randomUUID().toString()
    private val voicePreviewSessionCache = FishAudioPreviewSessionCache()
    private val pendingDeletedAssets = mutableSetOf<String>()
    private val removedDraftDocuments = mutableSetOf<String>()
    private val pendingDeletedDocumentIds = mutableSetOf<String>()
    private val transientGeneratedAvatarPaths = mutableSetOf<String>()

    private val _characterCard = MutableStateFlow<CharacterCard?>(null)
    val characterCard: StateFlow<CharacterCard?> = _characterCard.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()
    private var formalSaveInProgress = false
    private data class CommittedDraftCleanup(
        val oldCard: CharacterCard?,
        val savedCard: CharacterCard,
        val consumedDraft: EditorDraft?,
        var retirementId: String? = null,
    )
    private var committedDraftCleanup by mutableStateOf<CommittedDraftCleanup?>(null)
    val isDraftCleanupPending: Boolean get() = committedDraftCleanup != null
    val missingRetirementSnapshot: Boolean get() = committedDraftCleanup?.let { it.retirementId == null } == true

    private val _indexingStatus = MutableStateFlow<String?>(null)
    val indexingStatus: StateFlow<String?> = _indexingStatus.asStateFlow()

    val autoFillProgress = com.example.chatbar.domain.chat.AiStreamProgress()
    val rewriteProgress = com.example.chatbar.domain.chat.AiStreamProgress()
    val appearanceProgress = com.example.chatbar.domain.chat.AiStreamProgress()
    private val _autoFillState = MutableStateFlow(CharacterAutoFillUiState())
    val autoFillState: StateFlow<CharacterAutoFillUiState> = _autoFillState.asStateFlow()

    private val _rewriteState = MutableStateFlow(CharacterRewriteUiState())
    val rewriteState: StateFlow<CharacterRewriteUiState> = _rewriteState.asStateFlow()

    private val _coverImageState = MutableStateFlow(CharacterCoverImageUiState())
    val coverImageState: StateFlow<CharacterCoverImageUiState> = _coverImageState.asStateFlow()

    private val _avatarImageState = MutableStateFlow(CharacterAvatarImageUiState())
    val avatarImageState: StateFlow<CharacterAvatarImageUiState> = _avatarImageState.asStateFlow()
    private val _appearanceImageState = MutableStateFlow(CharacterAppearanceImageUiState())
    val appearanceImageState: StateFlow<CharacterAppearanceImageUiState> = _appearanceImageState.asStateFlow()
    val fishAudioConfigured: StateFlow<Boolean> = fishAudioCredentials.configured
    private val _voicePickerState = MutableStateFlow(CharacterVoicePickerUiState())
    val voicePickerState: StateFlow<CharacterVoicePickerUiState> = _voicePickerState.asStateFlow()

    private val _autoFillModels = MutableStateFlow<List<ModelConfig>>(emptyList())
    val autoFillModels: StateFlow<List<ModelConfig>> = _autoFillModels.asStateFlow()

    private val _novelAiStyleCatalog = MutableStateFlow(
        NovelAiStyleCatalogLoadResult(isLoading = true)
    )
    val novelAiStyleCatalog: StateFlow<NovelAiStyleCatalogLoadResult> =
        _novelAiStyleCatalog.asStateFlow()

    private val _autoFillDefaultModelId = MutableStateFlow<String?>(null)
    val autoFillDefaultModelId: StateFlow<String?> = _autoFillDefaultModelId.asStateFlow()

    private val _autoFillResearchSourceMode = MutableStateFlow(
        settingsRepository.currentAppSettings.characterAutoFillResearchSourceMode
    )
    val autoFillResearchSourceMode: StateFlow<CharacterResearchSourceMode> =
        _autoFillResearchSourceMode.asStateFlow()

    private val _rewriteResearchSourceMode = MutableStateFlow(
        settingsRepository.currentAppSettings.characterRewriteResearchSourceMode
    )
    val rewriteResearchSourceMode: StateFlow<CharacterResearchSourceMode> =
        _rewriteResearchSourceMode.asStateFlow()

    private val _availableWorldBooks = MutableStateFlow<List<com.example.chatbar.data.local.entity.WorldBook>>(emptyList())
    val availableWorldBooks: StateFlow<List<com.example.chatbar.data.local.entity.WorldBook>> = _availableWorldBooks.asStateFlow()
    private val _availableFormatCards = MutableStateFlow<List<com.example.chatbar.data.local.entity.FormatCard>>(emptyList())
    val availableFormatCards = _availableFormatCards.asStateFlow()

    private val _availableCharacterCards = MutableStateFlow<List<CharacterCard>>(emptyList())
    val availableCharacterCards: StateFlow<List<CharacterCard>> = _availableCharacterCards.asStateFlow()

    var name by mutableStateOf("")
    var botName by mutableStateOf("")
    var greeting by mutableStateOf("")
    var alternateGreetings by mutableStateOf(listOf<String>())
    var avatar by mutableStateOf<String?>(null)
    var chatBackground by mutableStateOf<String?>(null)
    var chatBackgroundImages by mutableStateOf<List<String>>(emptyList())
    var editMode by mutableStateOf(CharacterEditMode.STRUCTURED)
    var mergeCharacterInfo by mutableStateOf(false)
        private set
    var basicSetting by mutableStateOf("")
    var freeformCharacterText by mutableStateOf("")
    private var defaultImagePromptFillState by mutableStateOf(
        NovelAiStylePromptFillState(
            negativeValue = PromptTemplates.defaultCharacterNaiNegativePrompt()
        )
    )
    val defaultImagePrompt: String
        get() = defaultImagePromptFillState.value
    val defaultImagePromptUndo
        get() = defaultImagePromptFillState.undo
    var defaultImageNegativePrompt: String
        get() = defaultImagePromptFillState.negativeValue
        set(value) {
            defaultImagePromptFillState = defaultImagePromptFillState.editNegative(value)
        }
    var systemPrompt by mutableStateOf("")
    var postHistoryInstructions by mutableStateOf("")
    var mesExample by mutableStateOf("")
    var creatorNotes by mutableStateOf("")
    var tags by mutableStateOf(listOf<String>())
    var creator by mutableStateOf("")
    var characterVersion by mutableStateOf("")
    var extensions by mutableStateOf("")
        private set
    var momentsEnabled by mutableStateOf(true)
    var defaultNovelAiImageModel by mutableStateOf<NovelAiImageModel?>(null)
    var defaultImageGenerationSettings by mutableStateOf<com.example.chatbar.domain.image.NovelAiCharacterImageSettings?>(null)
    val charactersList = mutableStateListOf<CharacterInfo>()
    private val freeformAvatarPromptDrafts = mutableStateMapOf<String, String>()
    val documentsList = mutableStateListOf<DocumentInfo>()
    val selectedWorldBookIds = mutableStateListOf<String>()
    var selectedDefaultFormatCardId by mutableStateOf<String?>(null)
    val worldBookEntries = mutableStateListOf<com.example.chatbar.data.local.entity.WorldBookEntry>()
    var draftSavedAt by mutableStateOf<Long?>(null)
        private set
    var draftReady by mutableStateOf(false)
        private set
    var hasLocalChanges by mutableStateOf(false)
        private set
    var hasUnsavedDraftChanges by mutableStateOf(false)
        private set
    var restoreDraft by mutableStateOf<EditorDraft?>(null)
        private set
    var restoreConflict by mutableStateOf(false)
        private set
    var saveConflict by mutableStateOf(false)
    var sourceDeleted by mutableStateOf(false)
        private set
    var restoredOpenModalState by mutableStateOf<CharacterOpenModalState?>(null)
        private set
    var openModalState by mutableStateOf<CharacterOpenModalState?>(null)
        private set

    init {
        viewModelScope.launch {
            worldBookRepository.initialize()
            worldBookRepository.worldBooks.collect { _availableWorldBooks.value = it }
        }
        viewModelScope.launch {
            formatCardRepository.initialize()
            formatCardRepository.formatCards.collect { _availableFormatCards.value = it }
        }
        loadCharacterCard()
        observeDiscardedDrafts()
        observeAutoFillModels()
        loadNovelAiStyleCatalog()
    }

    private fun loadNovelAiStyleCatalog() {
        viewModelScope.launch(Dispatchers.IO) {
            _novelAiStyleCatalog.value = novelAiStyleCatalogService.load()
        }
    }

    fun updateDefaultImagePrompt(value: String) {
        defaultImagePromptFillState = defaultImagePromptFillState.edit(value)
    }

    fun applyNovelAiStylePreset(preset: NovelAiStylePreset) {
        defaultImagePromptFillState = defaultImagePromptFillState.apply(
            preset = preset,
            defaultNegativePrompt = PromptTemplates.defaultCharacterNaiNegativePrompt()
        )
    }

    fun undoNovelAiStylePreset() {
        defaultImagePromptFillState = defaultImagePromptFillState.undoLastFill()
    }

    private fun observeAutoFillModels() {
        viewModelScope.launch {
            modelResolver.observeConfiguration().collect { configuration ->
                _autoFillModels.value = configuration.chatModels
                _autoFillDefaultModelId.value = configuration.defaultChatModel?.id
            }
        }
        loadCharacterAiPreferences()
    }

    private fun loadCharacterAiPreferences() {
        viewModelScope.launch {
            runCatching {
                val settings = settingsRepository.getAppSettings()
                _autoFillResearchSourceMode.value = settings.characterAutoFillResearchSourceMode
                _rewriteResearchSourceMode.value = settings.characterRewriteResearchSourceMode
            }
        }
    }

    fun setAutoFillResearchSourceMode(mode: CharacterResearchSourceMode) {
        if (_autoFillResearchSourceMode.value == mode) return
        _autoFillResearchSourceMode.value = mode
        persistCharacterAiSearchPreferences()
    }

    fun setRewriteResearchSourceMode(mode: CharacterResearchSourceMode) {
        if (_rewriteResearchSourceMode.value == mode) return
        _rewriteResearchSourceMode.value = mode
        persistCharacterAiSearchPreferences()
    }

    private fun persistCharacterAiSearchPreferences() {
        viewModelScope.launch(Dispatchers.IO) {
            characterAiSearchPreferenceSaveMutex.withLock {
                val settings = settingsRepository.getAppSettings()
                settingsRepository.saveAppSettings(
                    settings.copy(
                        characterAutoFillWebSearchEnabled =
                            _autoFillResearchSourceMode.value.usesEncyclopediaSearch(),
                        characterRewriteWebSearchEnabled =
                            _rewriteResearchSourceMode.value.usesEncyclopediaSearch(),
                        characterAutoFillResearchSourceMode = _autoFillResearchSourceMode.value,
                        characterRewriteResearchSourceMode = _rewriteResearchSourceMode.value
                    )
                )
            }
        }
    }

    private fun loadCharacterCard() {
        viewModelScope.launch {
            _availableCharacterCards.value = characterRepository.getAll().filter { card ->
                card.id != characterId &&
                    card.editMode == CharacterEditMode.STRUCTURED &&
                    card.characters.any { it.name.isNotBlank() }
            }
            val draft = draftRepository.getForTarget(EditorDraftType.CHARACTER_CARD, characterId)
            if (characterId != null) {
                val card = characterRepository.getById(characterId)
                baseCard = card
                if (card != null) {
                    applyCard(card)
                } else {
                    sourceDeleted = draft != null
                }
                if (draft != null) {
                    if (card == null) {
                        loadedDraft = draft
                        draft.characterPayload?.let(::applyCard)
                        restoreOpenModal(draft.openModalState)
                        pendingDeletedAssets.addAll(draft.pendingDeletedAssets)
                        pendingDeletedDocumentIds.addAll(draft.pendingDeletedDocumentIds)
                        refreshChangeState()
                    } else if (isRedundantDraft(card, draft)) {
                        // A reverted or already committed snapshot has nothing left to restore.
                        cleanupRedundantDraft(draft)
                    } else {
                        restoreDraft = draft
                        restoreConflict = draftRepository.isChanged(card, draft)
                    }
                }
            } else {
                val newDraft = draft ?: draftRepository.getLatestNew(EditorDraftType.CHARACTER_CARD)
                if (newDraft?.characterPayload != null) {
                    loadedDraft = newDraft
                    applyCard(newDraft.characterPayload)
                    restoreOpenModal(newDraft.openModalState)
                    pendingDeletedAssets.addAll(newDraft.pendingDeletedAssets)
                    pendingDeletedDocumentIds.addAll(newDraft.pendingDeletedDocumentIds)
                    refreshChangeState()
                }
            }
            draftReady = true
        }
    }

    fun restoreDraft() {
        restoreDraft?.let { draft ->
            loadedDraft = draft
            ignoredDraft = null
            draft.characterPayload?.let(::applyCard)
            restoreOpenModal(draft.openModalState)
            pendingDeletedAssets.clear()
            pendingDeletedAssets.addAll(draft.pendingDeletedAssets)
            pendingDeletedDocumentIds.clear()
            pendingDeletedDocumentIds.addAll(draft.pendingDeletedDocumentIds)
            refreshChangeState()
            hasUnsavedDraftChanges = false
        }
        restoreDraft = null
        restoreConflict = false
    }

    fun keepOriginal() {
        restoreDraft?.let { ignoredDraft = it }
        restoreDraft = null
        restoreConflict = false
    }

    private fun observeDiscardedDrafts() {
        viewModelScope.launch {
            draftRepository.drafts.collect { drafts ->
                val ignored = ignoredDraft
                if (ignored != null && drafts.none { it.id == ignored.id }) {
                    // The ignored draft never owned the current edits. Release only its save precondition.
                    ignoredDraft = null
                }
                val remembered = loadedDraft ?: restoreDraft
                // A management-list discard must also invalidate a retained editor.
                // Internal discard/save already owns its reset while not ready/saving.
                if (draftReady && !_isSaving.value && remembered != null && drafts.none { it.id == remembered.id }) {
                    discardDraft(recordAlreadyDeleted = true)
                }
            }
        }
    }

    fun discardDraft(onDone: (() -> Unit)? = null) = discardDraft(recordAlreadyDeleted = false, onDone = onDone)

    private fun discardDraft(recordAlreadyDeleted: Boolean, onDone: (() -> Unit)? = null) {
        if (_isSaving.value || !draftReady) return
        _isSaving.value = true
        draftReady = false
        viewModelScope.launch {
            var discarded = false
            try {
                finishDraftAutosave()
                val savedCard = characterId?.let { characterRepository.getById(it) }
                val reset = {
                    // Reset once the selected record is gone, even if its resource cleanup fails.
                    discarded = true
                    loadedDraft = null
                    ignoredDraft = null
                    baseCard = savedCard
                    _indexingStatus.value = null
                    applyCard(savedCard)
                    draftSavedAt = null
                    sourceDeleted = false
                    saveConflict = false
                    pendingDeletedAssets.clear()
                    removedDraftDocuments.clear()
                    pendingDeletedDocumentIds.clear()
                    openModalState = null
                    restoredOpenModalState = null
                    hasLocalChanges = false
                    hasUnsavedDraftChanges = false
                    restoreDraft = null
                    restoreConflict = false
                }
                if (recordAlreadyDeleted) {
                    // Management owns the selected row and its assets. A recovery draft can have a different target row.
                    reset()
                } else {
                    val draft = loadedDraft ?: restoreDraft
                    val retirement = prepareDraftCleanup(draft)
                    if (draft != null && !draftRepository.deleteIfUnchanged(draft)) {
                        draftAssetService.cancelRetirement(retirement)
                        error("草稿已更新，请重新确认")
                    }
                    reset()
                    draftAssetService.completeRetirement(retirement, draftRepository)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _indexingStatus.value = if (discarded) {
                    "角色卡草稿已清除，临时资源清理失败：${error.message}"
                } else {
                    "清除角色卡草稿失败：${error.message}"
                }
            } finally {
                draftReady = true
                _isSaving.value = false
            }
            if (discarded) onDone?.invoke()
        }
    }

    fun saveCharacterCard(onSuccess: () -> Unit, forceOverwrite: Boolean = false, saveAsNew: Boolean = false) {
        if (_isSaving.value || !draftReady) return
        committedDraftCleanup?.let { pending ->
            formalSaveInProgress = true
            _isSaving.value = true
            viewModelScope.launch {
                val cleaned = completeCommittedDraftCleanup(pending)
                finishCharacterSave()
                if (cleaned) onSuccess()
            }
            return
        }
        if (_characterCard.value?.isCommunityDownload == true) {
            _indexingStatus.value = "下载角色卡只读，请复制后编辑"
            return
        }
        if (validateForSave().isNotEmpty()) return
        formalSaveInProgress = true
        _isSaving.value = true

        viewModelScope.launch {
            // A delayed draft write can otherwise recreate an older draft after this
            // formal save has deleted it. That stale draft is then restorable and can
            // overwrite newly materialized image paths on the next save.
            finishDraftAutosave()
            name = NamePolicy.normalize(name)
            val targetId = if (saveAsNew || sourceDeleted) null else characterId
            if (!forceOverwrite && targetId != null && loadedDraft != null && draftRepository.isChanged(characterRepository.getById(targetId), loadedDraft!!)) {
                saveConflict = true
                finishCharacterSave()
                return@launch
            }
            val conflict = characterRepository.getAll().firstOrNull {
                it.id != targetId && NamePolicy.isSame(it.name, name)
            }
            if (conflict != null && targetId != null) {
                _indexingStatus.value = "角色卡名称与“${conflict.name}”冲突"
                finishCharacterSave()
                return@launch
            }
            if (targetId == null && conflict != null) {
                name = NamePolicy.nextCopyName(name, characterRepository.getAll().map { it.name })
            }
            val oldCard = targetId?.let { characterRepository.getById(it) }
            val rawCard = buildCurrentCard(markDirty = true).let { card ->
                if (targetId == null) {
                    val now = System.currentTimeMillis()
                    card.copy(id = UUID.randomUUID().toString(), createdAt = now, updatedAt = now)
                } else {
                    card
                }
            }
            val materializedCard = try {
                draftAssetService.materializeCharacterAssets(rawCard)
            } catch (error: Throwable) {
                _indexingStatus.value = "角色卡保存失败：${error.message ?: "草稿资源读取失败"}"
                finishCharacterSave()
                return@launch
            }
            val speakerRenames = buildSpeakerRenames(oldCard, materializedCard)
            val speakerRenameTask = speakerTagHistoryService.createTask(
                characterCardId = materializedCard.id,
                expectedCardUpdatedAt = materializedCard.updatedAt,
                renames = speakerRenames
            )
            val card = materializedCard.copy(
                pendingSpeakerRenameTasks = materializedCard.pendingSpeakerRenameTasks +
                    listOfNotNull(speakerRenameTask)
            )
            try {
                characterRepository.save(card)
            } catch (error: Throwable) {
                _indexingStatus.value = "角色卡保存失败：${error.message}"
                finishCharacterSave()
                return@launch
            }
            transientGeneratedAvatarPaths.removeAll(
                card.characters.mapNotNull(CharacterInfo::appearanceImage).toSet()
            )
            _characterCard.value = card
            var speakerRenameFailure: String? = null
            for (task in card.pendingSpeakerRenameTasks.sortedBy(SpeakerTagRenameTask::createdAt)) {
                val failure = runCatching { speakerTagHistoryService.execute(card.id, task.id) }.exceptionOrNull()
                if (failure != null) {
                    speakerRenameFailure = "角色名已保存，历史消息改名待重试：${failure.message}"
                    break
                }
            }
            oldCard?.name?.let { oldName ->
                if (oldName.trim() != card.name.trim() && oldName.trim().isNotEmpty() && card.name.trim().isNotEmpty()) {
                    runCatching {
                        ChatBarApp.instance.chatRepository.rewriteSessionTitlesForCharacterCard(
                            characterCardId = card.id,
                            oldName = oldName,
                            newName = card.name
                        )
                    }
                }
            }
            val effectiveCard = characterRepository.getById(card.id) ?: card
            _characterCard.value = effectiveCard
            // The editor must use the persisted paths before consumed draft files can retire.
            avatar = effectiveCard.avatar
            chatBackground = effectiveCard.chatBackground
            chatBackgroundImages = effectiveCard.chatBackgroundImages
            charactersList.clear()
            charactersList.addAll(effectiveCard.characters)
            documentsList.clear()
            documentsList.addAll(effectiveCard.customDocuments)
            openModalState = null
            restoredOpenModalState = null
            baseCard = effectiveCard
            hasLocalChanges = false
            hasUnsavedDraftChanges = false
            val consumedDraft = loadedDraft ?: ignoredDraft?.takeIf { it.targetId == effectiveCard.id }
            val cleanup = CommittedDraftCleanup(oldCard, effectiveCard, consumedDraft)
            val cleaned = completeCommittedDraftCleanup(cleanup)
            finishCharacterSave()
            startBackgroundIndex(effectiveCard)
            if (effectiveCard.momentsEnabled) ChatBarApp.instance.momentScheduler.kick("character-save")
            if (!cleaned) return@launch
            if (speakerRenameFailure == null) {
                onSuccess()
            } else {
                _indexingStatus.value = speakerRenameFailure
            }
        }
    }

    private suspend fun completeCommittedDraftCleanup(cleanup: CommittedDraftCleanup): Boolean {
        return try {
            // Freeze all staged candidates once, before consuming the draft. Retry only this request.
            // If the first freeze failed there is no evidence for deleting any staged bytes.
            if (committedDraftCleanup == null) {
                cleanup.retirementId = prepareDraftCleanup(cleanup.consumedDraft, cleanup)
            }
            cleanup.consumedDraft?.let { draftRepository.deleteIfUnchanged(it) }
            cleanupAfterCharacterSave(cleanup.oldCard, cleanup.savedCard)
            cleanup.retirementId?.let { draftAssetService.completeRetirement(it, draftRepository) }
            loadedDraft = null
            ignoredDraft = null
            draftSavedAt = null
            restoreDraft = null
            restoreConflict = false
            pendingDeletedAssets.clear()
            removedDraftDocuments.clear()
            pendingDeletedDocumentIds.clear()
            committedDraftCleanup = null
            _indexingStatus.value = null
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            committedDraftCleanup = cleanup
            _indexingStatus.value = "角色卡已保存，草稿清理待重试：${error.message}"
            false
        }
    }

    private suspend fun prepareDraftCleanup(draft: EditorDraft?, save: CommittedDraftCleanup? = null): String {
        val files = buildSet {
            addAll(draft?.draftAssetPaths.orEmpty())
            addAll(draft?.characterPayload?.let(draftAssetService::ownedAssetPaths).orEmpty())
            if (save != null) {
                addAll(removedCharacterAssets(save.oldCard, save.savedCard).filter(draftAssetService::isDraftAsset))
            }
        }
        return draftAssetService.prepareRetirement(
            sessions = listOfNotNull(draft?.draftSessionId, draftSessionId),
            files = files,
            requireFileDeletion = save != null,
            discardedDraft = draft,
        )
    }

    private fun isRedundantDraft(card: CharacterCard, draft: EditorDraft): Boolean {
        val payload = draft.characterPayload ?: return false
        if (draft.openModalState != null || draftAssetService.mayReferenceDraftAssets(card)) {
            return false
        }
        fun effective(card: CharacterCard) = card.copy(
            defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(card.defaultImageNegativePrompt)
        )
        return draftRepository.sameCharacterContent(effective(card), effective(payload))
    }

    private suspend fun cleanupRedundantDraft(draft: EditorDraft) {
        try {
            if (!draftRepository.deleteIfUnchanged(draft)) {
                restoreDraft = draftRepository.getById(draft.id)
                restoreConflict = restoreDraft?.let { draftRepository.isChanged(baseCard, it) } == true
                return
            }
            draftAssetService.cleanupRedundantSnapshot(draft, draftRepository)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _indexingStatus.value = "草稿清理失败：${error.message}"
        }
    }

    fun validateForSave(): List<String> {
        val errors = mutableListOf<String>()
        if (name.isBlank()) errors += "角色卡名称不能为空。"
        if (greeting.isBlank()) errors += "开场白不能为空。"
        val meaningfulCharacters = charactersList.filterNot(CharacterPlaceholderPolicy::isEmpty)
        if (meaningfulCharacters.any { it.name.isBlank() }) errors += "人物名称不能为空。"
        val duplicateNames = CharacterSpeakerNamePolicy.duplicateNames(meaningfulCharacters)
        if (duplicateNames.isNotEmpty()) {
            errors += "人物名称不能重复：${duplicateNames.distinct().joinToString("、")}"
        }
        return errors
    }

    fun scheduleDraftSave() {
        if (!draftReady || restoreDraft != null || formalSaveInProgress || draftExitInProgress || isDraftCleanupPending) return
        refreshChangeState()
        draftJob?.cancel()
        if (!hasLocalChanges && !needsRevertedDraftCleanup()) {
            hasUnsavedDraftChanges = false
            return
        }
        hasUnsavedDraftChanges = true
        draftJob = viewModelScope.launch {
            delay(700)
            try {
                draftWriteMutex.withLock {
                    // Finish publishing the row and its in-memory owner together once writing starts.
                    withContext(NonCancellable) { saveDraftNow() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _indexingStatus.value = "处理角色卡草稿失败：${error.message}"
            }
        }
    }

    fun requestExit(onUnsavedChanges: () -> Unit, onDone: () -> Unit) {
        if (_isSaving.value || isDraftCleanupPending) return
        refreshChangeState()
        when {
            hasLocalChanges -> onUnsavedChanges()
            draftReady && restoreDraft == null && needsRevertedDraftCleanup() -> saveDraftAndExit(onDone)
            else -> onDone()
        }
    }

    fun saveDraftAndExit(onDone: () -> Unit) {
        if (_isSaving.value || !draftReady || restoreDraft != null || isDraftCleanupPending) return
        draftExitInProgress = true
        _isSaving.value = true
        viewModelScope.launch {
            try {
                finishDraftAutosave()
                withContext(NonCancellable) { saveDraftNow() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _indexingStatus.value = "保存草稿失败：${error.message}"
                return@launch
            } finally {
                draftExitInProgress = false
                _isSaving.value = false
            }
            onDone()
        }
    }

    private fun needsRevertedDraftCleanup(): Boolean =
        loadedDraft != null || removedDraftDocuments.isNotEmpty() || draftWriteMutex.isLocked

    private suspend fun finishDraftAutosave() {
        draftJob?.cancelAndJoin()
        draftJob = null
        // A prior job may have been replaced after it began writing.
        draftWriteMutex.withLock { }
    }

    private var originalDocumentModal: CharacterOpenModalState? = null

    fun updateOpenModalState(state: CharacterOpenModalState?) {
        if (state?.kind != CharacterOpenModalKind.EDIT_DOCUMENT) {
            originalDocumentModal = null
        } else if (openModalState?.documentId != state.documentId) {
            originalDocumentModal = state
        }
        openModalState = state
        scheduleDraftSave()
    }

    fun consumeRestoredOpenModalState() {
        restoredOpenModalState = null
    }

    private suspend fun saveDraftNow() {
        if (!draftReady || restoreDraft != null || formalSaveInProgress || isDraftCleanupPending) return
        refreshChangeState()
        if (!hasLocalChanges) {
            loadedDraft?.let { previous ->
                loadedDraft = null
                try {
                    draftRepository.deleteIfUnchanged(previous)
                    draftSavedAt = null
                } catch (error: Exception) {
                    loadedDraft = previous
                    throw error
                }
            }
            reclaimRemovedDraftDocuments()
            hasUnsavedDraftChanges = false
            return
        }
        val payload = buildCurrentCard(markDirty = false)
        val draftAssetPaths = (draftAssetService.ownedAssetPaths(payload) +
            listOfNotNull(openModalState?.character?.appearanceImage)).distinct()
            .filter { draftAssetService.isDraftAsset(it) }
        val targetId = if (sourceDeleted) null else characterId
        val owner = loadedDraft ?: ignoredDraft
        val previous = loadedDraft?.takeIf { it.targetId == targetId }
        val draft = draftRepository.characterDraft(
            targetId = targetId,
            draftSessionId = draftSessionId,
            payload = payload,
            base = baseCard,
            draftAssetPaths = draftAssetPaths,
            pendingDeletedAssets = pendingDeletedAssets.toList(),
            pendingDeletedDocumentIds = pendingDeletedDocumentIds.toList(),
            openModalState = openModalState?.let {
                draftJson.encodeToString(CharacterOpenModalState.serializer(), it)
            }
        )
        // Loading a draft does not acknowledge changes made to its source card.
        val update = previous?.let { draft.copy(baseHash = it.baseHash, baseUpdatedAt = it.baseUpdatedAt) } ?: draft
        loadedDraft = checkNotNull(draftRepository.saveIfUnchanged(update, owner)) {
            "草稿已更新或清除，请重新打开角色卡"
        }
        ignoredDraft = null
        draftSavedAt = loadedDraft?.updatedAt
        reclaimRemovedDraftDocuments()
        hasUnsavedDraftChanges = false
    }

    private suspend fun reclaimRemovedDraftDocuments() {
        if (removedDraftDocuments.isEmpty()) return
        val retainedPaths = documentsList.map { it.filePath } +
            baseCard?.customDocuments.orEmpty().map { it.filePath } + loadedDraft?.draftAssetPaths.orEmpty()
        val removed = removedDraftDocuments - retainedPaths.toSet()
        if (removed.isEmpty()) return
        try {
            val reclaimed = draftAssetService.deleteUnreferencedDraftAssets(draftRepository, files = removed)
            removedDraftDocuments.removeAll(reclaimed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _indexingStatus.value = "清理草稿临时资源失败：${error.message}"
        }
    }

    private fun finishCharacterSave() {
        formalSaveInProgress = false
        _isSaving.value = false
        // Formal save owns draft cleanup. Resume only a genuine outstanding edit,
        // including a failed save, rather than a delayed UI snapshot of that cleanup.
        scheduleDraftSave()
    }

    private fun restoreOpenModal(raw: String?) {
        val state = raw?.let {
            runCatching { draftJson.decodeFromString(CharacterOpenModalState.serializer(), it) }.getOrNull()
        }
        openModalState = state
        originalDocumentModal = null
        restoredOpenModalState = state
    }

    fun switchEditMode(target: CharacterEditMode) {
        if (target == editMode) return
        editMode = target
        scheduleDraftSave()
    }

    fun updateMergeCharacterInfo(enabled: Boolean) {
        if (editMode != CharacterEditMode.STRUCTURED || mergeCharacterInfo == enabled) return
        if (enabled) {
            charactersList.indices.forEach { index ->
                charactersList[index] = CharacterUnifiedInfoPolicy.seed(charactersList[index])
            }
        }
        mergeCharacterInfo = enabled
        scheduleDraftSave()
    }

    val canConvertStructuredToFreeform: Boolean
        get() = editMode == CharacterEditMode.STRUCTURED &&
            StructuredCharacterFreeformConverter.hasConvertibleContent(charactersList, mergeCharacterInfo)

    fun convertStructuredToFreeform(): Boolean {
        if (editMode != CharacterEditMode.STRUCTURED) return false
        val transition = StructuredCharacterFreeformConverter.createTransition(charactersList, mergeCharacterInfo)
            ?: return false
        freeformCharacterText = transition.freeformCharacterText
        switchEditMode(transition.targetMode)
        return true
    }

    fun generateAutoFillDraft(
        userInput: String,
        modelId: String? = null,
        imagePaths: List<String> = emptyList(),
        referenceDocument: CharacterReferenceDocument? = null,
        researchOptions: CharacterResearchOptions =
            CharacterResearchOptions(mode = _autoFillResearchSourceMode.value),
        reusePrepared: Boolean = false
    ) {
        if (editMode != CharacterEditMode.STRUCTURED) {
            _autoFillState.value = CharacterAutoFillUiState(error = "AI 自动填充仅支持分段模式")
            return
        }
        val sourceImagePaths = imagePaths.filter(String::isNotBlank)
        val manualUrlValidation = validateManualResearchUrls(researchOptions.urls)
        if (researchOptions.mode.usesManualUrls() &&
            (!manualUrlValidation.isValid || manualUrlValidation.urls.isEmpty())
        ) {
            _autoFillState.value = CharacterAutoFillUiState(
                error = manualUrlValidation.errors.firstOrNull() ?: "请至少输入一个有效网址"
            )
            return
        }
        val normalizedResearchOptions = researchOptions.copy(
            urls = if (researchOptions.mode.usesManualUrls()) {
                manualUrlValidation.urls
            } else {
                emptyList()
            }
        )
        if (
            userInput.isBlank() &&
            sourceImagePaths.isEmpty() &&
            referenceDocument == null &&
            normalizedResearchOptions.urls.isEmpty()
        ) {
            _autoFillState.value = CharacterAutoFillUiState(error = "请输入角色信息，或提供参考图片、文档、网址")
            return
        }
        val selectedModel = modelId?.let { id -> _autoFillModels.value.firstOrNull { it.id == id } }
        if (modelId != null && selectedModel == null) {
            _autoFillState.value = CharacterAutoFillUiState(error = "所选模型不可用，请重新选择")
            return
        }
        val selectedModelId = selectedModel?.id
        val currentCard = buildCurrentCard(markDirty = false)
        val cardContentHash = currentCard.copy(id = "", createdAt = 0L, updatedAt = 0L).hashCode()
        val sourceSignature =
            "$userInput\n${sourceImagePaths.joinToString("\n")}\n" +
                "${referenceDocument?.fileName.orEmpty()}\n${referenceDocument?.content?.hashCode()}\n" +
                "${normalizedResearchOptions.sourceSignaturePart()}\n" +
                cardContentHash
        val previousState = _autoFillState.value
        val resumeCheckpoint = previousState.checkpoint.takeIf {
            previousState.sourceSignature == sourceSignature && (reusePrepared || previousState.error != null)
        }?.let { if (reusePrepared) it.copy(rawFinalText = "") else it }
        val resumeNotice = when {
            resumeCheckpoint != null && reusePrepared ->
                "断点续传：沿用已完成的分析与资料，仅重新生成最终结果"
            resumeCheckpoint != null ->
                "断点续传：沿用已完成的分析与资料，跳过搜索与清洗"
            previousState.checkpoint == null ->
                "无可用断点，从头执行完整流程"
            previousState.sourceSignature != sourceSignature ->
                "输入或角色卡内容已变化，断点失效，从头执行"
            else ->
                "上一次已成功完成，本次为全新生成"
        }
        android.util.Log.d(
            "CharacterEditResume",
            "autofill sigMatches=${previousState.sourceSignature == sourceSignature} " +
                "prevHasCheckpoint=${previousState.checkpoint != null} " +
                "prevHasError=${previousState.error != null} reusePrepared=$reusePrepared " +
                "resume=${resumeCheckpoint != null}"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "autofill PREV_SIG=[${previousState.sourceSignature}]"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "autofill NEW_SIG=[$sourceSignature]"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "autofill parts: userInput=[$userInput] modelId=[$selectedModelId] " +
                "imagePaths=[$sourceImagePaths] docName=[${referenceDocument?.fileName.orEmpty()}] " +
                "docHash=[${referenceDocument?.content?.hashCode()}] " +
                "options=[${normalizedResearchOptions.sourceSignaturePart()}] " +
                "cardHash=[${currentCard.copy(createdAt = 0L, updatedAt = 0L).hashCode()}]"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "autofill resumeDetail: prevError=[${previousState.error?.take(80)}] " +
                "resumeCheckpoint=${resumeCheckpoint != null} " +
                "researchPlan=${resumeCheckpoint?.research?.plan != null} " +
                "researchSources=${resumeCheckpoint?.research?.sources?.size} " +
                "researchBrief=${resumeCheckpoint?.research?.brief?.hasContent()} " +
                "rawLen=${resumeCheckpoint?.rawFinalText?.length}"
        )
        autoFillGenerationToken += 1
        autoFillJob?.cancel()
        deleteAutoFillCandidateImage(_autoFillState.value.coverImage.path)
        val generationToken = autoFillGenerationToken
        val statusText = selectedModel?.autoFillLabel()
            ?.let { "正在使用 $it 生成角色卡候选" }
            ?: "正在使用默认模型生成角色卡候选"
        _autoFillState.value = CharacterAutoFillUiState(
            isGenerating = true,
            statusText = statusText,
            progressLines = listOf(statusText) + listOf(resumeNotice),
            modelId = selectedModelId,
            sourceSignature = sourceSignature,
            checkpoint = resumeCheckpoint,
            researchDebug = previousState.researchDebug.takeIf { resumeCheckpoint != null },
            visibleOutputs = previousState.visibleOutputs.takeIf { resumeCheckpoint != null }.orEmpty()
        )
        autoFillProgress.clear()
        autoFillJob = viewModelScope.launch(autoFillProgress) {
            var latestRawText = ""
            var currentStatusText = statusText
            var progressLines = listOf(statusText) + listOf(resumeNotice)
            var latestResearchDebug: ResearchDebugSnapshot? = previousState.researchDebug.takeIf { resumeCheckpoint != null }
            var latestVisibleOutputs = previousState.visibleOutputs.takeIf { resumeCheckpoint != null }.orEmpty()
            var latestCheckpoint = resumeCheckpoint
            fun rememberVisibleOutput(key: String, title: String, text: String) {
                latestVisibleOutputs = latestVisibleOutputs.upsertAiOutput(key, title, text)
                updateAutoFillStateIfCurrent(generationToken) {
                    it.copy(visibleOutputs = latestVisibleOutputs)
                }
            }
            try {
                val imageBase64s = sourceImagePaths.mapIndexed { index, path ->
                    currentStatusText = "正在读取上传图片 ${index + 1}/${sourceImagePaths.size}"
                    progressLines = progressLines.appendProgressLine(currentStatusText)
                    updateAutoFillStateIfCurrent(generationToken) {
                        it.copy(
                            isGenerating = true,
                            streamingText = latestRawText,
                            statusText = currentStatusText,
                            progressLines = progressLines,
                            researchDebug = latestResearchDebug,
                            visibleOutputs = latestVisibleOutputs,
                            modelId = selectedModelId,
                            sourceSignature = sourceSignature,
                            checkpoint = latestCheckpoint
                        )
                    }
                    ImageFileEncoder.encodeToJpegBase64(path)
                }
                val draft = characterAutoFillService.generateStreaming(
                    userInput = userInput,
                    currentCard = currentCard,
                    modelOverride = selectedModel,
                    imageBase64s = imageBase64s,
                    referenceDocuments = listOfNotNull(referenceDocument),
                    researchOptions = normalizedResearchOptions,
                    resumeFrom = resumeCheckpoint,
                    onCheckpoint = { checkpoint ->
                        latestCheckpoint = checkpoint
                        if (generationToken == autoFillGenerationToken) {
                            _autoFillState.value = _autoFillState.value.copy(checkpoint = checkpoint)
                        }
                    },
                    onStatus = { nextStatus ->
                        currentStatusText = nextStatus
                        progressLines = progressLines.appendProgressLine(nextStatus)
                        if (generationToken == autoFillGenerationToken) {
                            _autoFillState.value = CharacterAutoFillUiState(
                                isGenerating = true,
                                streamingText = latestRawText,
                                statusText = nextStatus,
                                progressLines = progressLines,
                                researchDebug = latestResearchDebug,
                                visibleOutputs = latestVisibleOutputs,
                                modelId = selectedModelId,
                                sourceSignature = sourceSignature,
                                checkpoint = latestCheckpoint
                            )
                        }
                    },
                    onResearchDebug = { snapshot ->
                        latestResearchDebug = snapshot
                        if (generationToken == autoFillGenerationToken) {
                            _autoFillState.value = _autoFillState.value.copy(researchDebug = snapshot)
                        }
                    },
                    onVisibleOutput = { key, title, text ->
                        rememberVisibleOutput(key, title, text)
                    },
                    onRawText = { rawText ->
                        latestRawText = rawText
                        if (generationToken == autoFillGenerationToken) {
                            _autoFillState.value = CharacterAutoFillUiState(
                                isGenerating = true,
                                streamingText = rawText,
                                statusText = currentStatusText,
                                progressLines = progressLines,
                                researchDebug = latestResearchDebug,
                                visibleOutputs = latestVisibleOutputs,
                                modelId = selectedModelId,
                                sourceSignature = sourceSignature,
                                checkpoint = latestCheckpoint
                            )
                        }
                    }
                )
                if (generationToken == autoFillGenerationToken) {
                    _autoFillState.value = CharacterAutoFillUiState(
                        draft = draft,
                        streamingText = latestRawText,
                        progressLines = progressLines.appendProgressLine("角色卡候选已生成"),
                        researchDebug = latestResearchDebug,
                        visibleOutputs = latestVisibleOutputs,
                        modelId = selectedModelId,
                        sourceSignature = sourceSignature,
                        checkpoint = latestCheckpoint
                    )
                }
            } catch (_: CancellationException) {
                if (generationToken == autoFillGenerationToken) {
                    _autoFillState.value = CharacterAutoFillUiState(
                        error = "已取消生成",
                        streamingText = latestRawText,
                        statusText = "已取消生成",
                        progressLines = progressLines.appendProgressLine("已取消生成"),
                        researchDebug = latestResearchDebug,
                        visibleOutputs = latestVisibleOutputs,
                        modelId = selectedModelId,
                        sourceSignature = sourceSignature,
                        checkpoint = latestCheckpoint
                    )
                }
            } catch (error: Throwable) {
                if (generationToken == autoFillGenerationToken) {
                    _autoFillState.value = CharacterAutoFillUiState(
                        error = error.message ?: "AI 自动填充失败",
                        streamingText = latestRawText,
                        progressLines = progressLines.appendProgressLine("生成失败"),
                        researchDebug = latestResearchDebug,
                        visibleOutputs = latestVisibleOutputs,
                        modelId = selectedModelId,
                        sourceSignature = sourceSignature,
                        checkpoint = latestCheckpoint
                    )
                }
            } finally {
                if (generationToken == autoFillGenerationToken) {
                    autoFillJob = null
                }
            }
        }
    }

    fun cancelAutoFillGeneration() {
        val state = _autoFillState.value
        if (!state.isGenerating) return
        autoFillGenerationToken += 1
        autoFillJob?.cancel()
        deleteAutoFillCandidateImage(state.coverImage.path)
        _autoFillState.value = state.copy(
            isGenerating = false,
            draft = null,
            error = "已取消生成",
            statusText = "已取消生成",
            progressLines = state.progressLines.appendProgressLine("已取消生成"),
            coverImage = CharacterCoverImageUiState()
        )
    }

    fun applyAutoFillDraft() {
        val state = _autoFillState.value
        val draft = state.draft ?: return
        if (editMode != CharacterEditMode.STRUCTURED) {
            _autoFillState.value = CharacterAutoFillUiState(error = "AI 自动填充仅支持分段模式")
            return
        }
        val merged = characterAutoFillService.mergeInto(buildCurrentCard(markDirty = false), draft)
        name = merged.name
        greeting = merged.greeting
        basicSetting = merged.basicSetting
        updateDefaultImagePrompt(merged.defaultImagePrompt)
        defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(
            merged.defaultImageNegativePrompt
        )
        charactersList.clear()
        charactersList.addAll(merged.characters)
        state.coverImage.path?.takeIf(String::isNotBlank)?.let { path ->
            avatar = state.coverImage.avatarPath ?: path
            setDefaultChatBackground(path)
        }
        _autoFillState.value = CharacterAutoFillUiState()
    }

    fun freeformAvatarPrompt(characterId: String): String =
        freeformAvatarPromptDrafts[characterId].orEmpty()

    fun updateFreeformAvatarPrompt(characterId: String, value: String) {
        if (value.isEmpty()) {
            freeformAvatarPromptDrafts.remove(characterId)
        } else {
            freeformAvatarPromptDrafts[characterId] = value
        }
    }

    fun generateCharacterAppearanceFromImage(
        character: CharacterInfo,
        sourcePath: String
    ) {
        if (sourcePath.isBlank()) return
        appearanceImageGenerationToken += 1
        val generationToken = appearanceImageGenerationToken
        appearanceImageJob?.cancel()
        _appearanceImageState.value.sourcePath
            ?.takeIf { it != sourcePath }
            ?.let(::deleteCharacterAppearanceSource)
        _appearanceImageState.value = _appearanceImageState.value.start(character.id, sourcePath)
        appearanceProgress.clear()
        appearanceImageJob = viewModelScope.launch(appearanceProgress) {
            try {
                val imageBase64 = ImageFileEncoder.encodeToJpegBase64(sourcePath)
                if (generationToken != appearanceImageGenerationToken) return@launch
                val result = characterAppearanceImageService.generate(
                    imageBase64 = imageBase64,
                    characterName = character.name,
                    onModelResolved = { route ->
                        viewModelScope.launch {
                            val state = _appearanceImageState.value
                            if (generationToken == appearanceImageGenerationToken && state.isGenerating) {
                                _appearanceImageState.value = state.copy(modelRoute = route)
                            }
                        }
                    }
                )
                if (generationToken != appearanceImageGenerationToken) return@launch
                _appearanceImageState.value = _appearanceImageState.value.finish(result.draft, result.modelRoute)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (generationToken == appearanceImageGenerationToken) {
                    _appearanceImageState.value = _appearanceImageState.value.fail(
                        error.message ?: error::class.java.simpleName
                    )
                }
            }
        }
    }

    fun updateCharacterAppearanceDraft(characterId: String, appearance: String, clothing: String) {
        val state = _appearanceImageState.value
        if (state.characterId != characterId || !state.hasResult || state.isGenerating) return
        _appearanceImageState.value = state.copy(appearanceText = appearance, clothingText = clothing)
    }

    fun retryCharacterAppearanceFromImage(character: CharacterInfo) {
        val state = _appearanceImageState.value
        if (state.characterId != character.id || state.isGenerating) return
        state.sourcePath?.let { generateCharacterAppearanceFromImage(character, it) }
    }

    fun applyCharacterAppearanceImageCandidate(character: CharacterInfo): CharacterInfo? {
        val state = _appearanceImageState.value
        if (state.characterId != character.id || !state.canApply) return null
        val updated = state.result.applyTo(character, editMode == CharacterEditMode.STRUCTURED && mergeCharacterInfo)
        clearCharacterAppearanceImageCandidate(character.id)
        return updated
    }

    fun clearCharacterAppearanceImageCandidate(characterId: String? = null) {
        val state = _appearanceImageState.value
        if (characterId != null && state.characterId != characterId) return
        appearanceProgress.clear()
        appearanceImageGenerationToken += 1
        appearanceImageJob?.cancel()
        appearanceImageJob = null
        state.sourcePath?.let(::deleteCharacterAppearanceSource)
        _appearanceImageState.value = CharacterAppearanceImageUiState()
    }

    fun cancelCharacterAppearanceImageGeneration() {
        val state = _appearanceImageState.value
        if (!state.isGenerating) return
        appearanceImageGenerationToken += 1
        appearanceImageJob?.cancel()
        appearanceImageJob = null
        _appearanceImageState.value = state.fail("已取消图片识别", cancelled = true)
    }

    private fun deleteCharacterAppearanceSource(path: String) {
        if (!draftAssetService.isDraftAsset(path)) return
        viewModelScope.launch(Dispatchers.IO) {
            draftAssetService.deleteFiles(listOf(path))
        }
    }

    fun generateCharacterAvatar(character: CharacterInfo) {
        val currentState = _avatarImageState.value
        if (currentState.isGenerating || !currentState.path.isNullOrBlank()) {
            _avatarImageState.value = currentState.copy(error = "请先处理当前头像候选")
            return
        }
        val promptInput = if (editMode == CharacterEditMode.FREEFORM) {
            val manualPrompt = freeformAvatarPrompt(character.id).trim()
            if (manualPrompt.isEmpty()) {
                _avatarImageState.value = CharacterAvatarImageUiState(
                    characterId = character.id,
                    error = "请先输入完整 NovelAI 正向 Prompt",
                    statusText = "头像未生成"
                )
                return
            }
            CharacterAvatarPromptInput(
                stylePrompt = "",
                characterPrompt = manualPrompt
            )
        } else {
            val characterPrompt = character.imagePrompt.trim()
            if (characterPrompt.isEmpty()) {
                _avatarImageState.value = CharacterAvatarImageUiState(
                    characterId = character.id,
                    error = "请先填写 NovelAI 人物提示词",
                    statusText = "头像未生成"
                )
                return
            }
            CharacterAvatarPromptInput(
                stylePrompt = defaultImagePrompt,
                characterPrompt = characterPrompt
            )
        }
        startCharacterAvatarGeneration(character.id, promptInput)
    }

    fun applyCharacterAvatarCandidate(characterId: String): String? {
        val state = _avatarImageState.value
        if (state.characterId != characterId) return null
        val path = state.path?.takeIf(String::isNotBlank) ?: return null
        transientGeneratedAvatarPaths += path
        _avatarImageState.value = CharacterAvatarImageUiState()
        return path
    }

    fun discardTransientGeneratedAvatar(path: String?, preservedPath: String? = null) {
        if (path.isNullOrBlank() || path == preservedPath) return
        if (transientGeneratedAvatarPaths.remove(path)) {
            novelAiImageStorage.deleteIfOwned(path)
        }
    }

    fun clearCharacterAvatarCandidate(characterId: String? = null) {
        val state = _avatarImageState.value
        if (characterId != null && state.characterId != characterId) return
        if (state.isGenerating) {
            cancelCharacterAvatarGeneration()
            _avatarImageState.value = CharacterAvatarImageUiState()
            return
        }
        state.path?.let(novelAiImageStorage::deleteIfOwned)
        _avatarImageState.value = CharacterAvatarImageUiState()
    }

    fun cancelCharacterAvatarGeneration() {
        if (!_avatarImageState.value.isGenerating) return
        avatarImageGenerationToken += 1
        avatarImageJob?.cancel()
        avatarImageJob = null
        _avatarImageState.value = _avatarImageState.value.copy(
            isGenerating = false,
            error = "已取消头像生成",
            statusText = "头像生成已取消"
        )
    }

    fun removeCharacterTransientState(characterId: String) {
        freeformAvatarPromptDrafts.remove(characterId)
        clearCharacterAvatarCandidate(characterId)
        clearCharacterAppearanceImageCandidate(characterId)
        charactersList.firstOrNull { it.id == characterId }?.appearanceImage?.let { path ->
            discardTransientGeneratedAvatar(path)
        }
    }

    private fun startCharacterAvatarGeneration(characterId: String, promptInput: CharacterAvatarPromptInput) {
        val plan = CharacterAvatarImagePolicy.promptPlan(
            stylePrompt = promptInput.stylePrompt,
            characterPrompt = promptInput.characterPrompt,
            negativePrompt = defaultImageNegativePrompt
        )
        val imageSize = CharacterAvatarImagePolicy.imageSize
        val signature = "$characterId\n${plan.baseCaption}\n${plan.effectiveNegativePrompt}\n${imageSize.width}x${imageSize.height}" +
            "\n${defaultNovelAiImageModel ?: settingsRepository.currentAppSettings.novelAiImageModel}\n$defaultImageGenerationSettings"
        val resumeState = _avatarImageState.value.takeIf {
            it.error != null && it.characterId == characterId && it.sourceSignature == signature
        }
        avatarImageGenerationToken += 1
        val generationToken = avatarImageGenerationToken
        avatarImageJob?.cancel()
        _avatarImageState.value = CharacterAvatarImageUiState(
            characterId = characterId,
            isGenerating = true,
            sourceSignature = signature,
            promptText = plan.debugPromptText(),
            promptPlan = plan,
            completedImage = resumeState?.completedImage,
            statusText = if (resumeState?.completedImage != null) {
                "正在重新保存头像候选"
            } else {
                "正在调用 NovelAI 生成头像"
            }
        )
        avatarImageJob = viewModelScope.launch {
            try {
                val token = withContext(Dispatchers.IO) { novelAiCredentials.load() }
                if (token == null) {
                    _avatarImageState.value = _avatarImageState.value.copy(
                        isGenerating = false,
                        error = "缺少 NovelAI Token，未生成头像",
                        statusText = "头像未生成"
                    )
                    return@launch
                }
                val card = buildCurrentCard(markDirty = false)
                val appSettings = settingsRepository.getAppSettings()
                AiBackgroundWorkManager.run(card.id) {
                    val seed = novelAiImageService.newSeed()
                    var finalImage: ByteArray? = resumeState?.completedImage
                    if (finalImage == null) novelAiImageService.generate(
                        token = token,
                        prompt = plan,
                        imageSize = imageSize,
                        settings = NovelAiGenerationSettings.legacy(
                            seed = seed,
                            model = card.defaultNovelAiImageModel ?: appSettings.novelAiImageModel
                        ).let { card.defaultImageGenerationSettings?.applyTo(it) ?: it }
                    ).collect { event ->
                        if (generationToken != avatarImageGenerationToken) return@collect
                        when (event) {
                            is NovelAiImageEvent.Intermediate -> {
                                finalImage = event.image
                                _avatarImageState.value = _avatarImageState.value.copy(
                                    preview = event.image,
                                    completedImage = event.image,
                                    progress = event.progress,
                                    statusText = "正在流式生成头像"
                                )
                            }
                            is NovelAiImageEvent.Final -> {
                                finalImage = event.image
                                _avatarImageState.value = _avatarImageState.value.copy(
                                    preview = event.image,
                                    completedImage = event.image,
                                    progress = 1f,
                                    statusText = "正在保存头像候选"
                                )
                            }
                            is NovelAiImageEvent.Error -> error(event.message)
                        }
                    }
                    if (generationToken != avatarImageGenerationToken) return@run
                    val bytes = finalImage ?: error("NovelAI 未返回最终图片")
                    val path = withContext(Dispatchers.IO) {
                        novelAiImageStorage.save("${card.id}_avatar_$characterId", bytes)
                    }
                    if (generationToken != avatarImageGenerationToken) {
                        withContext(Dispatchers.IO) { novelAiImageStorage.deleteIfOwned(path) }
                        return@run
                    }
                    _avatarImageState.value = _avatarImageState.value.copy(
                        isGenerating = false,
                        path = path,
                        preview = bytes,
                        progress = 1f,
                        statusText = "头像候选已生成，等待应用"
                    )
                }
            } catch (_: CancellationException) {
                // State is updated by cancellation or the next generation.
            } catch (error: Throwable) {
                if (generationToken == avatarImageGenerationToken) {
                    _avatarImageState.value = _avatarImageState.value.copy(
                        isGenerating = false,
                        error = error.message ?: "头像生成失败",
                        statusText = "头像生成失败"
                    )
                }
            } finally {
                if (generationToken == avatarImageGenerationToken) avatarImageJob = null
            }
        }
    }

    suspend fun loadCoverImageRequirement(): String =
        ChatBarApp.instance.novelAiStudioRepository.loadDraft().extraRequirement

    fun setCoverCandidateAvatar(sourcePath: String, croppedPath: String) {
        var accepted = false
        CoverImageTarget.entries.forEach { target ->
            val state = currentCoverImageState(target)
            if (state.path == sourcePath && !state.isGenerating) {
                accepted = true
                putCoverImageState(target, state.copy(avatarPath = croppedPath))
                deleteAutoFillCandidateImage(state.avatarPath)
            }
        }
        if (!accepted) deleteAutoFillCandidateImage(croppedPath)
    }

    fun generateCurrentCoverImage(imageContentHint: String = "", finalPromptRequirement: String = "") {
        startCoverImageGeneration(
            target = CoverImageTarget.Current,
            card = buildCurrentCard(markDirty = false),
            previousCandidatePath = _coverImageState.value.path,
            imageContentHint = imageContentHint,
            finalPromptRequirement = finalPromptRequirement
        )
    }

    fun applyCurrentCoverImageCandidate() {
        val path = _coverImageState.value.path?.takeIf(String::isNotBlank) ?: run {
            _coverImageState.value = _coverImageState.value.copy(error = "没有可应用的封面候选")
            return
        }
        avatar = _coverImageState.value.avatarPath ?: path
        setDefaultChatBackground(path)
        _coverImageState.value = CharacterCoverImageUiState()
    }

    fun clearCurrentCoverImageCandidate() {
        if (coverImageTarget == CoverImageTarget.Current && _coverImageState.value.isGenerating) {
            cancelCoverImageGeneration()
            return
        }
        deleteAutoFillCandidateImage(_coverImageState.value.path)
        _coverImageState.value = CharacterCoverImageUiState()
    }

    fun generateAutoFillCoverImageCandidate(imageContentHint: String = "", finalPromptRequirement: String = "") {
        val state = _autoFillState.value
        val draft = state.draft ?: run {
            _autoFillState.value = state.copy(
                coverImage = CharacterCoverImageUiState(error = "请先生成角色卡候选")
            )
            return
        }
        val mergedCard = characterAutoFillService.mergeInto(buildCurrentCard(markDirty = false), draft)
        startCoverImageGeneration(
            target = CoverImageTarget.AutoFill,
            card = mergedCard,
            previousCandidatePath = state.coverImage.path,
            imageContentHint = imageContentHint,
            finalPromptRequirement = finalPromptRequirement
        )
    }

    fun generateRewriteCoverImageCandidate(imageContentHint: String = "", finalPromptRequirement: String = "") {
        val state = _rewriteState.value
        val draft = state.draft ?: run {
            _rewriteState.value = state.copy(
                coverImage = CharacterCoverImageUiState(error = "请先生成改写候选")
            )
            return
        }
        val mergedCard = characterRewriteService.mergeInto(buildCurrentCard(markDirty = false), draft)
        startCoverImageGeneration(
            target = CoverImageTarget.Rewrite,
            card = mergedCard,
            previousCandidatePath = state.coverImage.path,
            imageContentHint = imageContentHint,
            finalPromptRequirement = finalPromptRequirement
        )
    }

    fun cancelCoverImageGeneration() {
        val target = coverImageTarget ?: return
        coverImageGenerationToken += 1
        coverImageJob?.cancel()
        coverImageJob = null
        putCoverImageState(
            target,
            currentCoverImageState(target).copy(
                isGenerating = false,
                error = "已取消封面设计",
                statusText = "已取消封面设计"
            )
        )
        coverImageTarget = null
    }

    private fun startCoverImageGeneration(
        target: CoverImageTarget,
        card: CharacterCard,
        previousCandidatePath: String? = null,
        imageContentHint: String,
        finalPromptRequirement: String
    ) {
        if (!card.hasImageDesignSource()) {
            putCoverImageState(
                target,
                CharacterCoverImageUiState(
                    error = "请先填写角色卡内容，再设计封面",
                    statusText = "封面未生成"
                )
            )
            return
        }
        val settingsSnapshot = settingsRepository.currentAppSettings
        val sourceSignature = draftJson.encodeToString(
            card.copy(id = "", createdAt = 0L, updatedAt = 0L)
        ) + draftJson.encodeToString(listOf(
            imageContentHint, finalPromptRequirement,
            settingsSnapshot.novelAiImageModel.name, settingsSnapshot.novelAiImageAspectRatio
        ))
        val resumeState = currentCoverImageState(target).takeIf {
            it.error != null && it.sourceSignature == sourceSignature
        }
        coverImageGenerationToken += 1
        val generationToken = coverImageGenerationToken
        coverImageJob?.cancel()
        deleteAutoFillCandidateImage(previousCandidatePath)
        coverImageTarget = target
        putCoverImageState(
            target,
            CharacterCoverImageUiState(
                isGenerating = true,
                imageContentHint = imageContentHint,
                finalPromptRequirement = finalPromptRequirement,
                sourceSignature = sourceSignature,
                promptText = resumeState?.promptText.orEmpty(),
                promptPlan = resumeState?.promptPlan,
                imageSize = resumeState?.imageSize,
                completedImage = resumeState?.completedImage,
                statusText = "正在设计封面 Prompt"
            )
        )
        coverImageJob = viewModelScope.launch {
            try {
                val token = withContext(Dispatchers.IO) { novelAiCredentials.load() }
                val settings = settingsSnapshot
                val model = modelResolver.defaultImageModel(settings)
                    ?.takeIf { it.hasConfiguredAuthentication(settings) }
                val imageRatioError = NovelAiImageSizePolicy.validationError(settings.novelAiImageAspectRatio)
                if (token == null || model == null) {
                    val missing = mutableListOf<String>()
                    if (token == null) missing += "NovelAI Token"
                    if (model == null) missing += "默认生图模型/API Key"
                    updateCoverImageStateIfCurrent(generationToken, target) {
                        it.copy(
                            isGenerating = false,
                            error = "缺少${missing.joinToString("、")}，未生成封面",
                            statusText = "封面未生成"
                        )
                    }
                    return@launch
                }
                if (imageRatioError != null) {
                    updateCoverImageStateIfCurrent(generationToken, target) {
                        it.copy(
                            isGenerating = false,
                            error = imageRatioError,
                            statusText = "封面未生成"
                        )
                    }
                    return@launch
                }
                AiBackgroundWorkManager.run(card.id) {
                    updateCoverImageStateIfCurrent(generationToken, target) {
                        it.copy(
                            isGenerating = true,
                            statusText = "正在设计封面 Prompt"
                        )
                    }
                    val prompt = resumeState?.promptPlan ?: novelAiPromptDesigner.designForCharacterCard(
                        card = card,
                        model = model,
                        finalPromptRequirement = finalPromptRequirement,
                        imageContentHint = imageContentHint,
                        playerName = settingsRepository.getPlayerSetting().playerName
                    ) { promptDraft ->
                        updateCoverImageStateIfCurrent(generationToken, target) {
                            it.copy(
                                promptText = promptDraft,
                                statusText = "正在设计封面 Prompt"
                            )
                        }
                    }
                    val imageSize = resumeState?.imageSize
                        ?: NovelAiImageSizePolicy.resolve(settings.novelAiImageAspectRatio, prompt.sizePreset)
                    updateCoverImageStateIfCurrent(generationToken, target) {
                        it.copy(
                            promptPlan = prompt,
                            imageSize = imageSize,
                            statusText = if (resumeState?.promptPlan != null) "沿用已完成的封面 Prompt" else "正在调用 NovelAI 生成封面"
                        )
                    }
                    val seed = novelAiImageService.newSeed()
                    var finalImage: ByteArray? = resumeState?.completedImage
                    if (finalImage == null) novelAiImageService.generate(
                        token = token,
                        prompt = prompt,
                        imageSize = imageSize,
                        settings = NovelAiGenerationSettings.legacy(
                            seed = seed,
                            model = card.defaultNovelAiImageModel ?: settings.novelAiImageModel
                        ).let { card.defaultImageGenerationSettings?.applyTo(it) ?: it }
                    ).collect { event ->
                        when (event) {
                            is NovelAiImageEvent.Intermediate -> {
                                updateCoverImageStateIfCurrent(generationToken, target) {
                                    it.copy(
                                        preview = event.image,
                                        progress = event.progress,
                                        statusText = "正在流式生成封面"
                                    )
                                }
                            }
                            is NovelAiImageEvent.Final -> {
                                finalImage = event.image
                                updateCoverImageStateIfCurrent(generationToken, target) {
                                    it.copy(
                                        preview = event.image,
                                        completedImage = event.image,
                                        progress = 1f,
                                        statusText = "正在保存封面"
                                    )
                                }
                            }
                            is NovelAiImageEvent.Error -> error(event.message)
                        }
                    }
                    if (generationToken != coverImageGenerationToken) return@run
                    val bytes = finalImage ?: error("NovelAI 未返回最终图片")
                    val path = withContext(Dispatchers.IO) {
                        novelAiImageStorage.save(card.id, bytes)
                    }
                    if (generationToken != coverImageGenerationToken) {
                        withContext(Dispatchers.IO) {
                            novelAiImageStorage.deleteIfOwned(path)
                        }
                        return@run
                    }
                    updateCoverImageStateIfCurrent(generationToken, target) {
                        it.copy(
                            isGenerating = false,
                            path = path,
                            preview = bytes,
                            progress = 1f,
                            statusText = if (target == CoverImageTarget.Current) {
                                "封面候选已生成，等待应用"
                            } else {
                                "封面候选已生成"
                            }
                        )
                    }
                }
            } catch (_: CancellationException) {
                // State is updated by cancelCoverImageGeneration or the next generation.
            } catch (error: Throwable) {
                updateCoverImageStateIfCurrent(generationToken, target) {
                    it.copy(
                        isGenerating = false,
                        error = error.message ?: "封面生成失败",
                        statusText = "封面生成失败"
                    )
                }
            } finally {
                if (generationToken == coverImageGenerationToken) {
                    coverImageJob = null
                    coverImageTarget = null
                }
            }
        }
    }

    private fun currentCoverImageState(target: CoverImageTarget): CharacterCoverImageUiState =
        when (target) {
            CoverImageTarget.Current -> _coverImageState.value
            CoverImageTarget.AutoFill -> _autoFillState.value.coverImage
            CoverImageTarget.Rewrite -> _rewriteState.value.coverImage
        }

    private fun putCoverImageState(target: CoverImageTarget, state: CharacterCoverImageUiState) {
        when (target) {
            CoverImageTarget.Current -> _coverImageState.value = state
            CoverImageTarget.AutoFill -> {
                _autoFillState.value = _autoFillState.value.copy(coverImage = state)
            }
            CoverImageTarget.Rewrite -> {
                _rewriteState.value = _rewriteState.value.copy(coverImage = state)
            }
        }
    }

    private fun updateCoverImageStateIfCurrent(
        generationToken: Int,
        target: CoverImageTarget,
        transform: (CharacterCoverImageUiState) -> CharacterCoverImageUiState
    ) {
        if (generationToken == coverImageGenerationToken) {
            putCoverImageState(target, transform(currentCoverImageState(target)))
        }
    }

    fun clearAutoFillDraft() {
        autoFillProgress.clear()
        val coverImagePath = _autoFillState.value.coverImage.path
        autoFillGenerationToken += 1
        autoFillJob?.cancel()
        autoFillJob = null
        if (coverImageTarget == CoverImageTarget.AutoFill) {
            cancelCoverImageGeneration()
        }
        deleteAutoFillCandidateImage(coverImagePath)
        _autoFillState.value = CharacterAutoFillUiState()
    }

    fun deleteTransientImage(path: String?) {
        if (path.isNullOrBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            com.example.chatbar.domain.backup.LocalDataMaintenance.access {
                runCatching {
                    val file = File(path)
                    val imagesDir = File(ChatBarApp.instance.filesDir, "images")
                    val filePath = file.canonicalPath
                    val imagesDirPath = imagesDir.canonicalPath
                    if (file.exists() &&
                        (filePath.startsWith(imagesDirPath + File.separator) || draftAssetService.isDraftAsset(path))
                    ) {
                        file.delete()
                    }
                }
            }
        }
    }

    private fun updateAutoFillStateIfCurrent(
        generationToken: Int,
        transform: (CharacterAutoFillUiState) -> CharacterAutoFillUiState
    ) {
        if (generationToken == autoFillGenerationToken) {
            _autoFillState.value = transform(_autoFillState.value)
        }
    }

    private fun deleteAutoFillCandidateImage(path: String?) {
        if (path.isNullOrBlank()) return
        val cropPaths = CoverImageTarget.entries.mapNotNull { target ->
            currentCoverImageState(target).takeIf { it.path == path }?.avatarPath
        }
        viewModelScope.launch(Dispatchers.IO) {
            novelAiImageStorage.deleteIfOwned(path)
            cropPaths.forEach(novelAiImageStorage::deleteIfOwned)
        }
    }

    fun generateRewriteDraft(
        userInput: String,
        modelId: String? = null,
        referenceDocument: CharacterReferenceDocument? = null,
        researchOptions: CharacterResearchOptions =
            CharacterResearchOptions(mode = _rewriteResearchSourceMode.value),
        reusePrepared: Boolean = false
    ) {
        if (userInput.isBlank()) {
            _rewriteState.value = CharacterRewriteUiState(error = "请输入改写要求")
            return
        }
        val manualUrlValidation = validateManualResearchUrls(researchOptions.urls)
        if (researchOptions.mode.usesManualUrls() &&
            (!manualUrlValidation.isValid || manualUrlValidation.urls.isEmpty())
        ) {
            _rewriteState.value = CharacterRewriteUiState(
                error = manualUrlValidation.errors.firstOrNull() ?: "请至少输入一个有效网址"
            )
            return
        }
        val normalizedResearchOptions = researchOptions.copy(
            urls = if (researchOptions.mode.usesManualUrls()) {
                manualUrlValidation.urls
            } else {
                emptyList()
            }
        )
        val selectedModel = modelId?.let { id -> _autoFillModels.value.firstOrNull { it.id == id } }
        if (modelId != null && selectedModel == null) {
            _rewriteState.value = CharacterRewriteUiState(error = "所选模型不可用，请重新选择")
            return
        }
        val currentCard = buildCurrentCard(markDirty = false)
        val selectedModelId = selectedModel?.id
        val cardContentHash = currentCard.copy(id = "", createdAt = 0L, updatedAt = 0L).hashCode()
        val sourceSignature =
            "$userInput\n${referenceDocument?.fileName.orEmpty()}\n" +
                "${referenceDocument?.content?.hashCode()}\n${normalizedResearchOptions.sourceSignaturePart()}\n" +
                cardContentHash
        val previousState = _rewriteState.value
        val resumeCheckpoint = previousState.checkpoint.takeIf {
            previousState.sourceSignature == sourceSignature && (reusePrepared || previousState.error != null)
        }?.let { if (reusePrepared) it.copy(rawFinalText = "") else it }
        val resumeNotice = when {
            resumeCheckpoint != null && reusePrepared ->
                "断点续传：沿用已完成的分析与资料，仅重新生成最终结果"
            resumeCheckpoint != null ->
                "断点续传：沿用已完成的分析与资料，跳过搜索与清洗"
            previousState.checkpoint == null ->
                "无可用断点，从头执行完整流程"
            previousState.sourceSignature != sourceSignature ->
                "输入或角色卡内容已变化，断点失效，从头执行"
            else ->
                "上一次已成功完成，本次为全新生成"
        }
        android.util.Log.d(
            "CharacterEditResume",
            "rewrite sigMatches=${previousState.sourceSignature == sourceSignature} " +
                "prevHasCheckpoint=${previousState.checkpoint != null} " +
                "prevHasError=${previousState.error != null} reusePrepared=$reusePrepared " +
                "resume=${resumeCheckpoint != null}"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "rewrite PREV_SIG=[${previousState.sourceSignature}]"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "rewrite NEW_SIG=[$sourceSignature]"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "rewrite parts: userInput=[$userInput] modelId=[$selectedModelId] " +
                "docName=[${referenceDocument?.fileName.orEmpty()}] " +
                "docHash=[${referenceDocument?.content?.hashCode()}] " +
                "options=[${normalizedResearchOptions.sourceSignaturePart()}] " +
                "cardHash=[${currentCard.copy(createdAt = 0L, updatedAt = 0L).hashCode()}]"
        )
        android.util.Log.d(
            "CharacterEditResume",
            "rewrite resumeDetail: prevError=[${previousState.error?.take(80)}] " +
                "resumeCheckpoint=${resumeCheckpoint != null} " +
                "researchPlan=${resumeCheckpoint?.research?.plan != null} " +
                "researchSources=${resumeCheckpoint?.research?.sources?.size} " +
                "researchBrief=${resumeCheckpoint?.research?.brief?.hasContent()} " +
                "rawLen=${resumeCheckpoint?.rawFinalText?.length}"
        )
        rewriteJob?.cancel()
        rewriteGenerationToken += 1
        val generationToken = rewriteGenerationToken
        val statusText = selectedModel?.autoFillLabel()
            ?.let { "正在使用 $it 改写角色卡候选" }
            ?: "正在使用默认模型改写角色卡候选"
        _rewriteState.value = CharacterRewriteUiState(
            isGenerating = true,
            statusText = statusText,
            progressLines = listOf(statusText) + listOf(resumeNotice),
            sourceSignature = sourceSignature,
            checkpoint = resumeCheckpoint,
            researchDebug = previousState.researchDebug.takeIf { resumeCheckpoint != null },
            visibleOutputs = previousState.visibleOutputs.takeIf { resumeCheckpoint != null }.orEmpty()
        )
        rewriteProgress.clear()
        rewriteJob = viewModelScope.launch(rewriteProgress) {
            var latestRawText = ""
            var currentStatusText = statusText
            var progressLines = listOf(statusText) + listOf(resumeNotice)
            var latestResearchDebug: ResearchDebugSnapshot? = previousState.researchDebug.takeIf { resumeCheckpoint != null }
            var latestVisibleOutputs = previousState.visibleOutputs.takeIf { resumeCheckpoint != null }.orEmpty()
            var latestCheckpoint = resumeCheckpoint
            fun rememberVisibleOutput(key: String, title: String, text: String) {
                latestVisibleOutputs = latestVisibleOutputs.upsertAiOutput(key, title, text)
                if (generationToken == rewriteGenerationToken) {
                    _rewriteState.value = _rewriteState.value.copy(visibleOutputs = latestVisibleOutputs)
                }
            }
            try {
                val draft = characterRewriteService.rewriteStreaming(
                    userInput = userInput,
                    currentCard = currentCard,
                    modelOverride = selectedModel,
                    referenceDocuments = listOfNotNull(referenceDocument),
                    researchOptions = normalizedResearchOptions,
                    resumeFrom = resumeCheckpoint,
                    onCheckpoint = { checkpoint ->
                        latestCheckpoint = checkpoint
                        if (generationToken == rewriteGenerationToken) {
                            _rewriteState.value = _rewriteState.value.copy(checkpoint = checkpoint)
                        }
                    },
                    onStatus = { nextStatus ->
                        currentStatusText = nextStatus
                        progressLines = progressLines.appendProgressLine(nextStatus)
                        if (generationToken == rewriteGenerationToken) {
                            _rewriteState.value = CharacterRewriteUiState(
                                isGenerating = true,
                                streamingText = latestRawText,
                                statusText = nextStatus,
                                progressLines = progressLines,
                                researchDebug = latestResearchDebug,
                                visibleOutputs = latestVisibleOutputs,
                                sourceSignature = sourceSignature,
                                checkpoint = latestCheckpoint
                            )
                        }
                    },
                    onResearchDebug = { snapshot ->
                        latestResearchDebug = snapshot
                        if (generationToken == rewriteGenerationToken) {
                            _rewriteState.value = _rewriteState.value.copy(researchDebug = snapshot)
                        }
                    },
                    onVisibleOutput = { key, title, text ->
                        rememberVisibleOutput(key, title, text)
                    },
                    onRawText = { rawText ->
                        latestRawText = rawText
                        if (generationToken == rewriteGenerationToken) {
                            _rewriteState.value = CharacterRewriteUiState(
                                isGenerating = true,
                                streamingText = rawText,
                                statusText = currentStatusText,
                                progressLines = progressLines,
                                researchDebug = latestResearchDebug,
                                visibleOutputs = latestVisibleOutputs,
                                sourceSignature = sourceSignature,
                                checkpoint = latestCheckpoint
                            )
                        }
                    }
                )
                if (generationToken == rewriteGenerationToken) {
                    _rewriteState.value = CharacterRewriteUiState(
                        draft = draft,
                        diff = buildRewriteDiff(currentCard, draft),
                        streamingText = latestRawText,
                        progressLines = progressLines.appendProgressLine("改写候选已生成"),
                        researchDebug = latestResearchDebug,
                        visibleOutputs = latestVisibleOutputs,
                        sourceSignature = sourceSignature,
                        checkpoint = latestCheckpoint
                    )
                }
            } catch (_: CancellationException) {
                if (generationToken == rewriteGenerationToken) {
                    _rewriteState.value = CharacterRewriteUiState(
                        error = "已取消生成",
                        streamingText = latestRawText,
                        statusText = "已取消生成",
                        progressLines = progressLines.appendProgressLine("已取消生成"),
                        researchDebug = latestResearchDebug,
                        visibleOutputs = latestVisibleOutputs,
                        sourceSignature = sourceSignature,
                        checkpoint = latestCheckpoint
                    )
                }
            } catch (error: Throwable) {
                if (generationToken == rewriteGenerationToken) {
                    _rewriteState.value = CharacterRewriteUiState(
                        error = error.message ?: "AI 自动改写失败",
                        streamingText = latestRawText,
                        progressLines = progressLines.appendProgressLine("改写失败"),
                        researchDebug = latestResearchDebug,
                        visibleOutputs = latestVisibleOutputs,
                        sourceSignature = sourceSignature,
                        checkpoint = latestCheckpoint
                    )
                }
            } finally {
                if (generationToken == rewriteGenerationToken) {
                    rewriteJob = null
                }
            }
        }
    }

    fun cancelRewriteGeneration() {
        val state = _rewriteState.value
        if (!state.isGenerating) return
        rewriteJob?.cancel()
        _rewriteState.value = state.copy(
            isGenerating = false,
            draft = null,
            error = "已取消生成",
            statusText = "已取消生成",
            progressLines = state.progressLines.appendProgressLine("已取消生成")
        )
    }

    fun applyRewriteDraft() {
        val state = _rewriteState.value
        val draft = state.draft ?: return
        val merged = characterRewriteService.mergeInto(buildCurrentCard(markDirty = false), draft)
        name = merged.name
        greeting = merged.greeting
        basicSetting = merged.basicSetting
        updateDefaultImagePrompt(merged.defaultImagePrompt)
        defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(
            merged.defaultImageNegativePrompt
        )
        freeformCharacterText = merged.freeformCharacterText
        if (editMode == CharacterEditMode.STRUCTURED) {
            charactersList.clear()
            charactersList.addAll(merged.characters)
        }
        state.coverImage.path?.takeIf(String::isNotBlank)?.let { path ->
            avatar = state.coverImage.avatarPath ?: path
            setDefaultChatBackground(path)
        }
        _rewriteState.value = CharacterRewriteUiState()
    }

    fun clearRewriteDraft() {
        rewriteProgress.clear()
        rewriteGenerationToken += 1
        rewriteJob?.cancel()
        rewriteJob = null
        if (coverImageTarget == CoverImageTarget.Rewrite) {
            cancelCoverImageGeneration()
        }
        deleteAutoFillCandidateImage(_rewriteState.value.coverImage.path)
        _rewriteState.value = CharacterRewriteUiState()
    }

    private fun buildRewriteDiff(
        current: CharacterCard,
        draft: CharacterRewriteDraft
    ): CharacterRewriteDiffUiState {
        var nextNewCharacterIndex = 1
        val merged = characterRewriteService.mergeInto(current, draft) {
            "__rewrite_new_${nextNewCharacterIndex++}"
        }
        val sections = mutableListOf<CharacterRewriteDiffSection>()
        val cardRows = buildCardDiffRows(current, merged)
        if (cardRows.isNotEmpty()) {
            sections += CharacterRewriteDiffSection(
                title = "角色卡字段",
                kind = CharacterRewriteDiffKind.Modified,
                rows = cardRows
            )
        }
        if (current.editMode == CharacterEditMode.STRUCTURED) {
            sections += buildCharacterDiffSections(current.characters, merged.characters, current.usesUnifiedCharacterInfo)
        }
        return CharacterRewriteDiffUiState(sections)
    }

    private fun buildCardDiffRows(
        current: CharacterCard,
        merged: CharacterCard
    ): List<CharacterRewriteDiffRow> {
        val rows = mutableListOf<CharacterRewriteDiffRow>()
        rows.addChangedDiff("角色卡名称", current.name, merged.name)
        rows.addChangedDiff("开场白", current.greeting, merged.greeting)
        rows.addChangedDiff("基本设定", current.basicSetting, merged.basicSetting)
        rows.addChangedDiff("NovelAI 默认风格", current.defaultImagePrompt, merged.defaultImagePrompt)
        rows.addChangedDiff(
            "NovelAI 默认负面",
            current.defaultImageNegativePrompt,
            merged.defaultImageNegativePrompt
        )
        if (current.editMode == CharacterEditMode.FREEFORM) {
            rows.addChangedDiff("自由人物设定", current.freeformCharacterText, merged.freeformCharacterText)
        }
        return rows
    }

    private fun buildCharacterDiffSections(
        currentCharacters: List<CharacterInfo>,
        mergedCharacters: List<CharacterInfo>,
        mergeCharacterInfo: Boolean
    ): List<CharacterRewriteDiffSection> {
        val currentById = currentCharacters.associateBy { it.id }
        val mergedById = mergedCharacters.associateBy { it.id }
        val sections = mutableListOf<CharacterRewriteDiffSection>()
        mergedCharacters.forEach { merged ->
            val current = currentById[merged.id]
            if (current == null) {
                val rows = buildCharacterRows(merged, CharacterRewriteDiffKind.Added, mergeCharacterInfo)
                sections += CharacterRewriteDiffSection(
                    title = "新增人物：${merged.name.ifBlank { "未命名" }}",
                    kind = CharacterRewriteDiffKind.Added,
                    rows = rows
                )
            } else {
                val rows = buildChangedCharacterRows(current, merged, mergeCharacterInfo)
                if (rows.isNotEmpty()) {
                    val title = if (current.name != merged.name) {
                        "人物：${current.name.ifBlank { current.id }} -> ${merged.name.ifBlank { merged.id }}"
                    } else {
                        "人物：${merged.name.ifBlank { merged.id }}"
                    }
                    sections += CharacterRewriteDiffSection(
                        title = title,
                        kind = CharacterRewriteDiffKind.Modified,
                        rows = rows
                    )
                }
            }
        }
        currentCharacters
            .filter { it.id !in mergedById }
            .forEach { removed ->
                sections += CharacterRewriteDiffSection(
                    title = "删除人物：${removed.name.ifBlank { removed.id }}",
                    kind = CharacterRewriteDiffKind.Removed,
                    rows = buildCharacterRows(removed, CharacterRewriteDiffKind.Removed, mergeCharacterInfo)
                )
            }
        return sections
    }

    private fun buildChangedCharacterRows(
        current: CharacterInfo,
        merged: CharacterInfo,
        mergeCharacterInfo: Boolean
    ): List<CharacterRewriteDiffRow> {
        val rows = mutableListOf<CharacterRewriteDiffRow>()
        rows.addChangedDiff("姓名", current.name, merged.name)
        if (mergeCharacterInfo) {
            rows.addChangedDiff("角色信息", current.unifiedInfo, merged.unifiedInfo)
        } else {
            CharacterUnifiedInfoPolicy.sections(current).zip(CharacterUnifiedInfoPolicy.sections(merged))
                .forEach { (before, after) -> rows.addChangedDiff(before.first, before.second, after.second) }
        }
        rows.addChangedDiff("NAI 人物提示词", current.imagePrompt, merged.imagePrompt)
        return rows
    }

    private fun buildCharacterRows(
        character: CharacterInfo,
        kind: CharacterRewriteDiffKind,
        mergeCharacterInfo: Boolean
    ): List<CharacterRewriteDiffRow> {
        val rows = mutableListOf<CharacterRewriteDiffRow>()
        rows.addVisibleDiff("姓名", character.name, kind)
        if (mergeCharacterInfo) {
            rows.addVisibleDiff("角色信息", character.unifiedInfo, kind)
        } else {
            CharacterUnifiedInfoPolicy.sections(character).forEach { (label, value) ->
                rows.addVisibleDiff(label, value, kind)
            }
        }
        rows.addVisibleDiff("NAI 人物提示词", character.imagePrompt, kind)
        return rows
    }

    private fun startBackgroundIndex(card: CharacterCard) {
        indexingJob?.cancel()
        indexingJob = ChatBarApp.instance.applicationScope.launch {
            val cardForIndex = ChatBarApp.instance.presetCatalogService.repairPresetCharacterResources(card)
            val total = cardForIndex.customDocuments.size
            if (total == 0) {
                ChatBarApp.instance.ragRepository.deleteChunksBySource(ChunkSourceType.DOCUMENT, cardForIndex.id)
                persistRagIndexState(cardForIndex.id, RagIndexStatus.COMPLETE, 0, 0, "无参考文档，已跳过文档 RAG")
                return@launch
            }
            val embeddingConfig = modelResolver.embeddingModel(settingsRepository.getAppSettings())
            if (embeddingConfig == null) {
                persistRagIndexState(cardForIndex.id, RagIndexStatus.FAILED, 0, total, "未配置全局嵌入模型，无法建立 RAG 索引")
                return@launch
            }

            try {
                AiBackgroundWorkManager.run(cardForIndex.id) {
                persistRagIndexState(cardForIndex.id, RagIndexStatus.INDEXING, 0, total, "正在检查文档索引状态")
                val existingChunks = ChatBarApp.instance.ragRepository
                    .getAllChunksForCharacter(cardForIndex.id)
                    .filter { it.sourceType == ChunkSourceType.DOCUMENT }
                    .groupBy { it.metadata["originalDocId"] }

                val initialDocs = cardForIndex.customDocuments.map { doc ->
                    val file = File(doc.filePath)
                    if (!file.exists()) {
                        doc.copy(ragStatus = DocumentRagStatus.FAILED.name, ragError = "文件不存在")
                    } else {
                        val contentHash = ragManager.hashContent(file.readText())
                        val indexedHash = existingChunks[doc.id]?.firstOrNull()?.metadata?.get("contentHash")
                            ?: doc.indexedHash
                        val indexedEmbeddingKey = existingChunks[doc.id]?.firstOrNull()?.metadata?.get("embeddingKey")
                        val currentEmbeddingKey = ragManager.embeddingKey(embeddingConfig)
                        if (indexedHash == contentHash && indexedEmbeddingKey == currentEmbeddingKey && !existingChunks[doc.id].isNullOrEmpty()) {
                            doc.copy(
                                contentHash = contentHash,
                                indexedHash = contentHash,
                                ragStatus = DocumentRagStatus.INDEXED.name,
                                ragChunkCount = existingChunks[doc.id]?.size ?: doc.ragChunkCount,
                                ragError = null
                            )
                        } else {
                            doc.copy(
                                contentHash = contentHash,
                                ragStatus = DocumentRagStatus.PENDING.name,
                                ragError = null
                            )
                        }
                    }
                }

                val docsById = initialDocs.associateBy { it.id }.toMutableMap()
                val docsToIndex = initialDocs.filter { it.ragStatus != DocumentRagStatus.INDEXED.name }
                val skipped = total - docsToIndex.size
                val progressMutex = Mutex()
                val semaphore = Semaphore(2)
                var done = skipped
                var failed = initialDocs.count { it.ragStatus == DocumentRagStatus.FAILED.name }

                persistRagIndexSnapshot(
                    cardForIndex.id,
                    docsById.values.toList(),
                    RagIndexStatus.INDEXING,
                    done,
                    total,
                    "增量索引：跳过 $skipped 个未变化文档，待重建 ${docsToIndex.size} 个"
                )

                docsToIndex.map { doc ->
                    async {
                        semaphore.withPermit {
                            val resultDoc = try {
                                val file = File(doc.filePath)
                                if (!file.exists()) {
                                    doc.copy(ragStatus = DocumentRagStatus.FAILED.name, ragError = "文件不存在")
                                } else {
                                    val result = ragManager.indexDocument(doc, file.readText(), cardForIndex.id, embeddingConfig)
                                    doc.copy(
                                        contentHash = result.contentHash,
                                        indexedHash = result.contentHash,
                                        ragStatus = DocumentRagStatus.INDEXED.name,
                                        ragChunkCount = result.chunkCount,
                                        ragIndexedAt = System.currentTimeMillis(),
                                        ragError = null
                                    )
                                }
                            } catch (e: Exception) {
                                doc.copy(ragStatus = DocumentRagStatus.FAILED.name, ragError = e.message)
                            }

                            progressMutex.withLock {
                                docsById[resultDoc.id] = resultDoc
                                done++
                                if (resultDoc.ragStatus == DocumentRagStatus.FAILED.name) failed++
                                val status = if (failed > 0) RagIndexStatus.FAILED else RagIndexStatus.INDEXING
                                val message = "索引进度：$done/$total，跳过 $skipped，失败 $failed"
                                _indexingStatus.value = message
                                if (done % 3 == 0 || done == total || resultDoc.ragStatus == DocumentRagStatus.FAILED.name) {
                                    persistRagIndexSnapshot(cardForIndex.id, docsById.values.toList(), status, done, total, message)
                                }
                            }
                        }
                    }
                }.awaitAll()

                val finalStatus = if (failed > 0) RagIndexStatus.FAILED else RagIndexStatus.COMPLETE
                persistRagIndexSnapshot(
                    cardForIndex.id,
                    docsById.values.toList(),
                    finalStatus,
                    done,
                    total,
                    if (failed > 0) "RAG 索引完成但有 $failed 个文档失败" else "RAG 索引完成：跳过 $skipped 个未变化文档"
                )
                }
            } catch (e: Exception) {
                persistRagIndexState(cardForIndex.id, RagIndexStatus.FAILED, 0, total, "RAG 索引失败: ${e.message}")
            }
        }
    }

    private suspend fun persistRagIndexState(
        cardId: String,
        status: RagIndexStatus,
        done: Int,
        total: Int,
        message: String
    ) {
        val current = characterRepository.getById(cardId) ?: return
        val updated = current.copy(
            ragIndexStatus = status.name,
            ragIndexDone = done,
            ragIndexTotal = total,
            ragIndexMessage = message,
            ragIndexedAt = if (status == RagIndexStatus.COMPLETE) System.currentTimeMillis() else current.ragIndexedAt
        )
        characterRepository.save(updated)
        _characterCard.value = updated
        _indexingStatus.value = message
    }

    private suspend fun persistRagIndexSnapshot(
        cardId: String,
        docs: List<DocumentInfo>,
        status: RagIndexStatus,
        done: Int,
        total: Int,
        message: String
    ) {
        val current = characterRepository.getById(cardId) ?: return
        val orderedDocs = current.customDocuments.map { old -> docs.firstOrNull { it.id == old.id } ?: old }
        val updated = current.copy(
            customDocuments = orderedDocs,
            ragIndexStatus = status.name,
            ragIndexDone = done,
            ragIndexTotal = total,
            ragIndexMessage = message,
            ragIndexedAt = if (status == RagIndexStatus.COMPLETE) System.currentTimeMillis() else current.ragIndexedAt
        )
        characterRepository.save(updated)
        _characterCard.value = updated
        _indexingStatus.value = message
        withContext(Dispatchers.Main) {
            if (_characterCard.value?.id == cardId) {
                documentsList.clear()
                documentsList.addAll(orderedDocs)
            }
        }
    }

    fun addDocument(fileName: String, content: String, onSuccess: () -> Unit = {}) {
        writeCharacterDocument(onSuccess) {
            val localPath = draftAssetService.writeDocumentToDraft(draftSessionId, fileName, content)
            documentsList.add(DocumentInfo.create(fileName, localPath, fileName.substringAfterLast('.', "txt")))
            markRagIndexDirty("文档已添加，保存角色卡后将重建 RAG 索引")
        }
    }

    private fun writeCharacterDocument(onSuccess: () -> Unit, write: suspend () -> Unit) {
        if (_isSaving.value || !draftReady || isDraftCleanupPending) return
        // Take ownership before the IO suspension, so Save cannot capture the previous document list.
        _isSaving.value = true
        viewModelScope.launch {
            try {
                write()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _indexingStatus.value = "参考文档保存失败：${error.message}"
                return@launch
            } finally {
                _isSaving.value = false
            }
            onSuccess()
            scheduleDraftSave()
        }
    }

    fun addWorldBookEntry(entry: WorldBookEntry) {
        worldBookEntries.add(entry)
        scheduleDraftSave()
    }

    fun importCharacterCardCharacters(
        sourceCardId: String,
        selections: List<CharacterSectionSelection>
    ): CharacterCardCharacterImportResult? {
        val source = _availableCharacterCards.value.firstOrNull { it.id == sourceCardId } ?: return null
        val result = CharacterSectionImportPolicy.importIntoCharacterCard(
            currentCharacters = charactersList.toList(),
            sourceCharacters = source.characters,
            selections = selections,
            mergeCharacterInfo = mergeCharacterInfo
        )
        if (result.createdCount + result.updatedCount == 0) return null
        charactersList.clear()
        charactersList.addAll(result.characters)
        scheduleDraftSave()
        return result
    }

    fun updateWorldBookEntry(index: Int, entry: WorldBookEntry) {
        if (index in worldBookEntries.indices) {
            worldBookEntries[index] = entry
            scheduleDraftSave()
        }
    }

    fun deleteWorldBookEntry(index: Int) {
        if (index in worldBookEntries.indices) {
            worldBookEntries.removeAt(index)
            scheduleDraftSave()
        }
    }

    fun toggleWorldBookEntry(index: Int) {
        if (index in worldBookEntries.indices) {
            val e = worldBookEntries[index]
            worldBookEntries[index] = e.copy(enabled = !e.enabled)
            scheduleDraftSave()
        }
    }

    fun toggleWorldBookBinding(id: String) {
        if (id in selectedWorldBookIds) selectedWorldBookIds.remove(id) else selectedWorldBookIds.add(id)
        scheduleDraftSave()
    }

    fun updateDocument(doc: DocumentInfo, newName: String, newContent: String, onSuccess: () -> Unit = {}) {
        writeCharacterDocument(onSuccess) {
            val effectiveName = newName.ifBlank { doc.fileName }
            val previous = documentsList.firstOrNull { it.id == doc.id } ?: error("参考文档已移除")
            val newPath = draftAssetService.writeDocumentToDraft(draftSessionId, effectiveName, newContent)
            if (!draftAssetService.isDraftAsset(previous.filePath)) {
                pendingDeletedAssets += previous.filePath
                pendingDeletedDocumentIds += previous.id
            }
            val index = documentsList.indexOfFirst { it.id == previous.id }
            if (index >= 0) {
                documentsList[index] = previous.copy(
                    fileName = effectiveName,
                    filePath = newPath,
                    fileType = effectiveName.substringAfterLast('.', previous.fileType),
                    ragStatus = DocumentRagStatus.PENDING.name,
                    ragChunkCount = 0,
                    ragIndexedAt = null,
                    ragError = null
                )
            }
            markRagIndexDirty("文档已编辑，保存角色卡后将重建 RAG 索引")
        }
    }

    private fun applyCard(savedCard: CharacterCard?) {
        val card = savedCard ?: CharacterCard.create(name = "")
        _characterCard.value = savedCard
        name = card.name
        botName = card.botName
        greeting = card.greeting
        alternateGreetings = card.alternateGreetings
        avatar = card.avatar
        chatBackground = card.chatBackground
        chatBackgroundImages = card.chatBackgroundImages
        editMode = card.editMode
        mergeCharacterInfo = card.mergeCharacterInfo
        basicSetting = card.basicSetting
        freeformCharacterText = card.freeformCharacterText
        updateDefaultImagePrompt(card.defaultImagePrompt)
        defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(
            card.defaultImageNegativePrompt
        )
        systemPrompt = card.systemPrompt
        postHistoryInstructions = card.postHistoryInstructions
        mesExample = card.mesExample
        creatorNotes = card.creatorNotes
        tags = card.tags
        creator = card.creator
        characterVersion = card.characterVersion
        extensions = card.extensions
        momentsEnabled = card.momentsEnabled
        defaultNovelAiImageModel = card.defaultNovelAiImageModel
        defaultImageGenerationSettings = card.defaultImageGenerationSettings
        charactersList.clear()
        charactersList.addAll(card.characters.filterNot(CharacterPlaceholderPolicy::isEmpty))
        documentsList.clear()
        documentsList.addAll(card.customDocuments)
        selectedWorldBookIds.clear()
        selectedDefaultFormatCardId = card.defaultFormatCardId
        selectedWorldBookIds.addAll(
            (card.worldBookIds + listOfNotNull(card.boundWorldBookId, card.characterBook?.id))
                .filter { it.isNotBlank() }
                .distinct()
        )
        worldBookEntries.clear()
        card.characterBook?.entries?.let { worldBookEntries.addAll(it) }
        card.pendingSpeakerRenameTasks.firstNotNullOfOrNull { task -> task.lastError }?.let { error ->
            _indexingStatus.value = "历史消息人物改名待重试：$error"
        }
    }

    private fun removedCharacterAssets(oldCard: CharacterCard?, newCard: CharacterCard): Set<String> {
        val oldAssets = oldCard?.let(draftAssetService::ownedAssetPaths).orEmpty().toSet()
        val newAssets = draftAssetService.ownedAssetPaths(newCard).toSet()
        return oldAssets - newAssets + pendingDeletedAssets
    }

    private suspend fun cleanupAfterCharacterSave(oldCard: CharacterCard?, newCard: CharacterCard) {
        val persistent = removedCharacterAssets(oldCard, newCard).filterNot(draftAssetService::isDraftAsset).toSet()
        if (persistent.isNotEmpty()) {
            CharacterMediaCleanup.deleteUnreferenced(ChatBarApp.instance.jsonFileStorage, persistent)
        }

        val newDocsById = newCard.customDocuments.associateBy { it.id }
        val staleDocIds = oldCard?.customDocuments.orEmpty()
            .filter { oldDoc -> newDocsById[oldDoc.id]?.filePath != oldDoc.filePath }
            .map { it.id }
        (pendingDeletedDocumentIds + staleDocIds).distinct().forEach { docId ->
            ChatBarApp.instance.ragRepository.deleteChunksByDocumentId(docId)
        }
    }

    private fun buildSpeakerRenames(
        oldCard: CharacterCard?,
        newCard: CharacterCard
    ): List<SpeakerTagRename> {
        val oldById = oldCard?.characters.orEmpty().associateBy(CharacterInfo::id)
        return newCard.characters.mapNotNull { character ->
            val old = oldById[character.id] ?: return@mapNotNull null
            val oldName = old.name.trim()
            val newName = character.name.trim()
            if (oldName.isEmpty() || newName.isEmpty() || oldName == newName) return@mapNotNull null
            SpeakerTagRename(
                characterId = character.id,
                oldName = oldName,
                newName = newName
            )
        }
    }

    private fun refreshChangeState() {
        val base = baseCard
        hasLocalChanges = hasUnconfirmedModalChanges() || if (base == null) {
            sourceDeleted || hasNewCharacterInput()
        } else {
            base.copy(
                name = name,
                botName = botName,
                greeting = greeting,
                alternateGreetings = alternateGreetings,
                avatar = avatar,
                chatBackground = chatBackground,
                chatBackgroundImages = chatBackgroundImages,
                editMode = editMode,
                mergeCharacterInfo = mergeCharacterInfo,
                basicSetting = basicSetting,
                freeformCharacterText = freeformCharacterText,
                defaultImagePrompt = defaultImagePrompt,
                defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(defaultImageNegativePrompt),
                systemPrompt = systemPrompt,
                postHistoryInstructions = postHistoryInstructions,
                mesExample = mesExample,
                creatorNotes = creatorNotes,
                tags = tags,
                creator = creator,
                characterVersion = characterVersion,
                extensions = extensions,
                momentsEnabled = momentsEnabled,
                defaultNovelAiImageModel = defaultNovelAiImageModel,
                defaultImageGenerationSettings = defaultImageGenerationSettings,
                worldBookIds = selectedWorldBookIds.distinct(),
                defaultFormatCardId = selectedDefaultFormatCardId,
                characters = charactersList.map { it.copy(name = NamePolicy.normalize(it.name)) },
                customDocuments = documentsList.map { it.withoutIndexState() }
            ) != base.copy(
                defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(base.defaultImageNegativePrompt),
                customDocuments = base.customDocuments.map { it.withoutIndexState() }
            )
        }
    }

    private fun hasUnconfirmedModalChanges(): Boolean {
        val modal = openModalState ?: return false
        return when (modal.kind) {
            CharacterOpenModalKind.CHARACTER -> modal.character?.let { edited ->
                val confirmed = charactersList.firstOrNull { it.id == edited.id }
                if (confirmed != null) confirmed != edited else edited.hasEditorContent()
            } ?: false
            CharacterOpenModalKind.NEW_DOCUMENT -> modal.documentName.isNotBlank() || modal.documentContent.isNotBlank()
            CharacterOpenModalKind.EDIT_DOCUMENT -> modal != originalDocumentModal
        }
    }

    // Indexing progress is derived state, matching the draft repository's conflict
    // fingerprint. It must not turn an untouched editor into a new user draft.
    private fun DocumentInfo.withoutIndexState(): DocumentInfo = copy(
        contentHash = null,
        indexedHash = null,
        ragStatus = "",
        ragChunkCount = 0,
        ragIndexedAt = null,
        ragError = null
    )

    private fun hasNewCharacterInput(): Boolean =
        name.isNotBlank() || botName.isNotBlank() || greeting.isNotBlank() || alternateGreetings.any(String::isNotBlank) ||
            avatar != null || chatBackground != null || chatBackgroundImages.isNotEmpty() || editMode != CharacterEditMode.STRUCTURED ||
            mergeCharacterInfo || basicSetting.isNotBlank() || freeformCharacterText.isNotBlank() || defaultImagePrompt.isNotBlank() ||
            systemPrompt.isNotBlank() || postHistoryInstructions.isNotBlank() || mesExample.isNotBlank() ||
            tags.isNotEmpty() || creator.isNotBlank() || characterVersion.isNotBlank() ||
            creatorNotes.isNotBlank() || !momentsEnabled || selectedWorldBookIds.isNotEmpty() ||
            defaultNovelAiImageModel != null || defaultImageGenerationSettings != null || selectedDefaultFormatCardId != null ||
            documentsList.isNotEmpty() || charactersList.any { it.hasEditorContent() }

    private fun CharacterInfo.hasEditorContent(): Boolean = !CharacterPlaceholderPolicy.isEmpty(this)

    private fun buildCurrentCard(markDirty: Boolean): CharacterCard {
        val now = System.currentTimeMillis()
        val base = _characterCard.value
        val normalizedCharacters = charactersList
            .filterNot(CharacterPlaceholderPolicy::isEmpty)
            .map { character -> character.copy(name = NamePolicy.normalize(character.name)) }
        val dirtyStatus = if (markDirty) RagIndexStatus.NOT_INDEXED.name else base?.ragIndexStatus ?: RagIndexStatus.NOT_INDEXED.name
        val dirtyMessage = if (markDirty) "RAG 索引待重建" else base?.ragIndexMessage
        return base?.copy(
            name = name,
            botName = botName,
            greeting = greeting,
            alternateGreetings = alternateGreetings,
            avatar = avatar,
            chatBackground = chatBackground,
            chatBackgroundImages = chatBackgroundImages,
            editMode = editMode,
            mergeCharacterInfo = mergeCharacterInfo,
            basicSetting = basicSetting,
            freeformCharacterText = freeformCharacterText,
            defaultImagePrompt = defaultImagePrompt,
            defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(defaultImageNegativePrompt),
            systemPrompt = systemPrompt,
            postHistoryInstructions = postHistoryInstructions,
            mesExample = mesExample,
            creatorNotes = creatorNotes,
            tags = tags,
            creator = creator,
            characterVersion = characterVersion,
            extensions = extensions,
            momentsEnabled = momentsEnabled,
            defaultNovelAiImageModel = defaultNovelAiImageModel,
            defaultImageGenerationSettings = defaultImageGenerationSettings,
            worldBookIds = selectedWorldBookIds.distinct(),
            defaultFormatCardId = selectedDefaultFormatCardId,
            characterBook = null,
            boundWorldBookId = null,
            characters = normalizedCharacters,
            customDocuments = documentsList.toList(),
            ragIndexStatus = dirtyStatus,
            ragIndexDone = if (markDirty) 0 else base.ragIndexDone,
            ragIndexTotal = documentsList.size,
            ragIndexMessage = dirtyMessage,
            ragIndexedAt = if (markDirty) null else base.ragIndexedAt,
            updatedAt = now
        ) ?: CharacterCard(
            id = characterId ?: java.util.UUID.randomUUID().toString(),
            name = name,
            botName = botName,
            greeting = greeting,
            alternateGreetings = alternateGreetings,
            avatar = avatar,
            chatBackground = chatBackground,
            chatBackgroundImages = chatBackgroundImages,
            editMode = editMode,
            mergeCharacterInfo = mergeCharacterInfo,
            basicSetting = basicSetting,
            freeformCharacterText = freeformCharacterText,
            defaultImagePrompt = defaultImagePrompt,
            defaultImageNegativePrompt = PromptTemplates.effectiveCharacterNaiNegativePrompt(defaultImageNegativePrompt),
            systemPrompt = systemPrompt,
            postHistoryInstructions = postHistoryInstructions,
            mesExample = mesExample,
            creatorNotes = creatorNotes,
            tags = tags,
            creator = creator,
            characterVersion = characterVersion,
            extensions = extensions,
            momentsEnabled = momentsEnabled,
            defaultNovelAiImageModel = defaultNovelAiImageModel,
            defaultImageGenerationSettings = defaultImageGenerationSettings,
            worldBookIds = selectedWorldBookIds.distinct(),
            defaultFormatCardId = selectedDefaultFormatCardId,
            characterBook = null,
            boundWorldBookId = null,
            characters = normalizedCharacters,
            customDocuments = documentsList.toList(),
            ragIndexStatus = dirtyStatus,
            ragIndexDone = 0,
            ragIndexTotal = documentsList.size,
            ragIndexMessage = dirtyMessage,
            ragIndexedAt = null,
            createdAt = now,
            updatedAt = now
        )
    }

    private suspend fun markRagIndexDirty(message: String) {
        val current = _characterCard.value
        if (current == null) {
            _indexingStatus.value = message
            scheduleDraftSave()
            return
        }
        val updated = current.copy(
            ragIndexStatus = RagIndexStatus.NOT_INDEXED.name,
            ragIndexDone = 0,
            ragIndexTotal = documentsList.size,
            ragIndexMessage = message,
            ragIndexedAt = null
        )
        _characterCard.value = updated
        _indexingStatus.value = message
        scheduleDraftSave()
    }

    fun deleteDocument(doc: DocumentInfo) {
        writeCharacterDocument(onSuccess = {}) {
            if (!draftAssetService.isDraftAsset(doc.filePath)) {
                pendingDeletedAssets += doc.filePath
                pendingDeletedDocumentIds += doc.id
            } else {
                removedDraftDocuments += doc.filePath
            }
            documentsList.remove(doc)
            markRagIndexDirty("文档已删除，保存角色卡后将重建 RAG 索引")
        }
    }

    fun clearAllDocuments() {
        writeCharacterDocument(onSuccess = {}) {
            indexingJob?.cancel()
            val docs = documentsList.toList()
            docs.forEach { doc ->
                if (!draftAssetService.isDraftAsset(doc.filePath)) {
                    pendingDeletedAssets += doc.filePath
                    pendingDeletedDocumentIds += doc.id
                } else {
                    removedDraftDocuments += doc.filePath
                }
            }
            documentsList.clear()
            val now = System.currentTimeMillis()
            val current = _characterCard.value
            if (current != null) {
                val updated = current.copy(
                    customDocuments = emptyList(),
                    ragIndexStatus = RagIndexStatus.COMPLETE.name,
                    ragIndexDone = 0,
                    ragIndexTotal = 0,
                    ragIndexMessage = "已清空当前角色卡文档，保存角色卡后将清理 RAG 索引",
                    ragIndexedAt = now,
                    updatedAt = now
                )
                _characterCard.value = updated
            } else {
                _characterCard.value = buildCurrentCard(markDirty = true).copy(
                    customDocuments = emptyList(),
                    ragIndexStatus = RagIndexStatus.COMPLETE.name,
                    ragIndexDone = 0,
                    ragIndexTotal = 0,
                    ragIndexMessage = "已清空当前角色卡文档，保存角色卡后将清理 RAG 索引",
                    ragIndexedAt = now
                )
            }
            _indexingStatus.value = "已清空当前角色卡文档，保存角色卡后将清理 RAG 索引"
            scheduleDraftSave()
        }
    }

    fun readReferenceDocument(
        uri: Uri,
        onResult: (Result<CharacterReferenceDocument>) -> Unit
    ) {
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val contentResolver = ChatBarApp.instance.contentResolver
                    val fileName = contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
                    }?.takeIf(String::isNotBlank) ?: "参考文档.txt"
                    val extension = fileName.substringAfterLast('.', "").lowercase()
                    require(extension in setOf("txt", "md", "json")) {
                        "仅支持 TXT、MD、JSON 参考文档"
                    }
                    val content = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val output = StringBuilder()
                        val buffer = CharArray(8_192)
                        while (true) {
                            val read = reader.read(buffer)
                            if (read < 0) break
                            requireSupportedCharacterReferenceDocumentLength(output.length + read)
                            output.append(buffer, 0, read)
                        }
                        output.toString().trimStart('\uFEFF')
                    } ?: error("无法读取参考文档")
                    require(content.isNotBlank()) { "参考文档内容为空" }
                    CharacterReferenceDocument(fileName = fileName, content = content)
                }
                    .let(Result.Companion::success)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Result.failure(error)
            }
            onResult(result)
        }
    }

    fun importDocumentsFromFolder(treeUri: Uri) {
        if (_isSaving.value || !draftReady || isDraftCleanupPending) return
        _isSaving.value = true
        viewModelScope.launch {
            try {
                val context = ChatBarApp.instance
                val contentResolver = context.contentResolver
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                val filesToProcess = mutableListOf<Pair<Uri, String>>()

                contentResolver.query(childrenUri, projection, null, null, null)?.use {
                    val idCol = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (it.moveToNext()) {
                        val mimeType = it.getString(mimeCol)
                        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val displayName = it.getString(nameCol) ?: "unknown"
                        val lowerName = displayName.lowercase()
                        if (lowerName.endsWith(".txt") || lowerName.endsWith(".md") || lowerName.endsWith(".json")) {
                            val childId = it.getString(idCol)
                            filesToProcess.add(DocumentsContract.buildDocumentUriUsingTree(treeUri, childId) to displayName)
                        }
                    }
                }

                if (filesToProcess.isNotEmpty()) {
                    filesToProcess.forEachIndexed { index, (fileUri, displayName) ->
                        try {
                            _indexingStatus.value = "正在导入 ${index + 1}/${filesToProcess.size}: $displayName"
                            val content = contentResolver.openInputStream(fileUri)?.bufferedReader()?.use { it.readText() }
                            if (!content.isNullOrBlank()) {
                                val localPath = draftAssetService.writeDocumentToDraft(draftSessionId, displayName, content)
                                val extension = displayName.substringAfterLast('.', "txt")
                                documentsList.add(DocumentInfo.create(displayName, localPath, extension))
                            }
                        } catch (e: Exception) {
                            _indexingStatus.value = "读取文档 [$displayName] 失败: ${e.message}"
                        }
                    }

                    markRagIndexDirty("已导入 ${filesToProcess.size} 个文档，保存角色卡后将重建 RAG 索引")
                    scheduleDraftSave()
                }
            } catch (e: Exception) {
                _indexingStatus.value = "批量导入失败: ${e.message}"
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun copyReferenceImages(uris: List<Uri>, onResult: (Result<List<String>>) -> Unit) {
        viewModelScope.launch {
            val paths = mutableListOf<String>()
            try {
                for (uri in uris) {
                    val extension = when (ChatBarApp.instance.contentResolver.getType(uri)) {
                        "image/png" -> "png"
                        "image/gif" -> "gif"
                        "image/webp" -> "webp"
                        else -> "jpg"
                    }
                    paths += draftAssetService.copyImageToDraft(draftSessionId, uri, extension)
                }
                onResult(Result.success(paths.toList()))
            } catch (e: CancellationException) {
                paths.forEach(::deleteTransientImage)
                throw e
            } catch (e: Exception) {
                paths.forEach(::deleteTransientImage)
                onResult(Result.failure(e))
            }
        }
    }

    fun setDefaultChatBackground(path: String) {
        chatBackgroundImages = (listOfNotNull(chatBackground) + chatBackgroundImages + path).filter(String::isNotBlank).distinct()
        chatBackground = path
        scheduleDraftSave()
    }

    fun removeChatBackground(path: String) {
        chatBackgroundImages = chatBackgroundImages.filterNot { it == path }
        if (chatBackground == path) chatBackground = null
        scheduleDraftSave()
    }

    fun addChatBackgroundImages(uris: List<Uri>) {
        if (uris.isEmpty() || _isSaving.value) return
        viewModelScope.launch {
            _isSaving.value = true
            val created = mutableListOf<String>()
            try {
                for (uri in uris) {
                    val extension = when (ChatBarApp.instance.contentResolver.getType(uri)) {
                        "image/png" -> "png"
                        "image/webp" -> "webp"
                        "image/gif" -> "gif"
                        else -> "jpg"
                    }
                    val path = draftAssetService.copyImageToDraft(draftSessionId, uri, extension)
                    created += path
                    withContext(Dispatchers.IO) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(path, bounds)
                        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "所选背景图片无法读取" }
                    }
                }
                chatBackgroundImages = (listOfNotNull(chatBackground) + chatBackgroundImages + created).distinct()
                if (chatBackground == null) chatBackground = created.firstOrNull()
                scheduleDraftSave()
            } catch (error: Throwable) {
                withContext(kotlinx.coroutines.NonCancellable) { draftAssetService.deleteFiles(created) }
                if (error is CancellationException) throw error
                _indexingStatus.value = "添加聊天背景失败：${error.message ?: "图片无法读取"}"
            } finally { _isSaving.value = false }
        }
    }

    fun copyUriToLocalFile(uri: Uri, onSuccess: (String) -> Unit) {
        if (_isSaving.value) return
        viewModelScope.launch {
            _isSaving.value = true
            try {
                val context = ChatBarApp.instance
                val contentResolver = context.contentResolver
                val extension = when (contentResolver.getType(uri)) {
                    "image/png" -> "png"
                    "image/gif" -> "gif"
                    "image/webp" -> "webp"
                    else -> "jpg"
                }
                val path = draftAssetService.copyImageToDraft(draftSessionId, uri, extension)
                onSuccess(path)
                scheduleDraftSave()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _indexingStatus.value = "拷贝图片文件失败：${e.message ?: "未知错误"}"
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun cropUriToLocalFile(
        uri: Uri,
        cropRect: ImageCropFractionRect,
        outputWidth: Int,
        outputHeight: Int,
        keepAsCoverCandidate: Boolean = false,
        onSuccess: (String) -> Unit
    ) {
        if (_isSaving.value) return
        viewModelScope.launch {
            _isSaving.value = true
            try {
                val savedPath = withContext(Dispatchers.IO) {
                    val source = decodeBitmapFromUri(uri)
                    val output = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
                    try {
                        val sourceRect = cropRect.toBitmapRect(source.width, source.height)
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                        Canvas(output).drawBitmap(
                            source,
                            sourceRect,
                            RectF(0f, 0f, outputWidth.toFloat(), outputHeight.toFloat()),
                            paint
                        )
                        if (keepAsCoverCandidate) {
                            val bytes = java.io.ByteArrayOutputStream().use { stream ->
                                check(output.compress(Bitmap.CompressFormat.PNG, 100, stream)) { "图片裁剪保存失败" }
                                stream.toByteArray()
                            }
                            novelAiImageStorage.save(draftSessionId, bytes)
                        } else {
                            draftAssetService.writeDraftFile(draftSessionId, "img_${UUID.randomUUID()}.jpg") { localFile ->
                                localFile.outputStream().use { stream ->
                                    check(output.compress(Bitmap.CompressFormat.JPEG, 92, stream)) { "图片裁剪保存失败" }
                                }
                                check(localFile.exists() && localFile.length() > 0L) { "图片裁剪保存失败" }
                            }
                        }
                    } finally {
                        source.recycle()
                        output.recycle()
                    }
                }
                onSuccess(savedPath)
                scheduleDraftSave()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _indexingStatus.value = "裁剪图片失败：${e.message ?: "未知错误"}"
            } finally {
                _isSaving.value = false
            }
        }
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap {
        val context = ChatBarApp.instance
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("无法读取所选图片")
            input.use { stream ->
                BitmapFactory.decodeStream(stream) ?: error("图片文件无法读取")
            }
        }
    }

    fun searchFishAudioVoices(query: FishAudioModelQuery) {
        viewModelScope.launch {
            val apiKey = fishAudioCredentials.load()
            if (apiKey == null) {
                _voicePickerState.value = CharacterVoicePickerUiState(
                    query = query,
                    error = "Fish Audio API Key 未配置"
                )
                return@launch
            }
            _voicePickerState.value = _voicePickerState.value.copy(
                isLoading = true,
                query = query,
                error = null
            )
            runCatching { fishAudioService.listModels(apiKey, query) }
                .onSuccess { page ->
                    _voicePickerState.value = CharacterVoicePickerUiState(
                        query = query,
                        page = page
                    )
                }
                .onFailure { error ->
                    _voicePickerState.value = _voicePickerState.value.copy(
                        isLoading = false,
                        error = error.message ?: error.javaClass.simpleName
                    )
                }
        }
    }

    fun previewFishAudioVoice(model: FishAudioModel, requestedText: String) {
        val previewText = requestedText.trim()
        val previewUrl = model.samples
            .firstOrNull { it.previewUrl.isNotBlank() }
            ?.previewUrl
        if (previewText.isEmpty() && previewUrl == null) return

        voicePreviewJob?.cancel()
        val generationToken = ++voicePreviewGenerationToken
        val previewSessionId = voicePreviewSessionId
        voicePreviewJob = viewModelScope.launch {
            _voicePickerState.value = _voicePickerState.value.copy(
                previewingModelId = model.id,
                error = null
            )
            try {
                val apiKey = fishAudioCredentials.load()
                    ?: error("Fish Audio API Key 未配置")
                val path = if (previewText.isEmpty()) {
                    fishAudioService.downloadPreview(
                        apiKey = apiKey,
                        modelId = model.id,
                        url = checkNotNull(previewUrl)
                    ).absolutePath
                } else {
                    voicePreviewSessionCache.get(model.id)
                        ?: AiBackgroundWorkManager.run(draftSessionId) {
                            val fishModelId = VoiceGenerationPolicy.resolveFishModelId(
                                settingsRepository.currentAppSettings.fishAudioTtsModelId
                            )
                            fishAudioService.synthesizePreview(
                                apiKey = apiKey,
                                modelId = fishModelId,
                                referenceId = model.id,
                                text = previewText,
                                previewSessionId = previewSessionId
                            ).absolutePath
                        }.also { path ->
                            voicePreviewSessionCache.remember(model.id, path)
                        }
                }
                voicePlayback.playPreview(path)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (voicePreviewGenerationToken == generationToken) {
                    _voicePickerState.value = _voicePickerState.value.copy(
                        error = error.message ?: error.javaClass.simpleName
                    )
                }
            } finally {
                if (voicePreviewGenerationToken == generationToken) {
                    _voicePickerState.value = _voicePickerState.value.copy(
                        previewingModelId = null
                    )
                    voicePreviewJob = null
                }
            }
        }
    }

    fun stopFishAudioPreview() {
        voicePreviewGenerationToken += 1
        voicePreviewJob?.cancel()
        voicePreviewJob = null
        voicePlayback.stop()
        _voicePickerState.value = _voicePickerState.value.copy(previewingModelId = null)
        val closingSessionId = voicePreviewSessionId
        voicePreviewSessionId = UUID.randomUUID().toString()
        voicePreviewSessionCache.clear()
        fishAudioService.clearGeneratedPreviews(closingSessionId)
    }

    override fun onCleared() {
        avatarImageGenerationToken += 1
        avatarImageJob?.cancel()
        appearanceImageGenerationToken += 1
        appearanceImageJob?.cancel()
        _appearanceImageState.value.sourcePath
            ?.takeIf(draftAssetService::isDraftAsset)
            ?.let { File(it).delete() }
        _avatarImageState.value.path?.let(novelAiImageStorage::deleteIfOwned)
        transientGeneratedAvatarPaths.forEach(novelAiImageStorage::deleteIfOwned)
        transientGeneratedAvatarPaths.clear()
        freeformAvatarPromptDrafts.clear()
        stopFishAudioPreview()
        super.onCleared()
    }
}

private fun ImageCropFractionRect.toBitmapRect(width: Int, height: Int): Rect {
    val safeLeft = left.coerceIn(0f, 1f)
    val safeTop = top.coerceIn(0f, 1f)
    val safeRight = right.coerceIn(safeLeft, 1f)
    val safeBottom = bottom.coerceIn(safeTop, 1f)
    val l = (safeLeft * width).roundToInt().coerceIn(0, width - 1)
    val t = (safeTop * height).roundToInt().coerceIn(0, height - 1)
    val r = (safeRight * width).roundToInt().coerceIn(l + 1, width)
    val b = (safeBottom * height).roundToInt().coerceIn(t + 1, height)
    return Rect(l, t, r, b)
}

private fun NovelAiPromptPlan.debugPromptText(): String = buildString {
    appendLine(baseCaption)
    characterCaptions.forEachIndexed { index, caption ->
        appendLine()
        appendLine("Character ${index + 1}: ${caption.prompt}")
    }
}.trim()

private fun List<String>.appendProgressLine(line: String): List<String> {
    val normalized = line.replace(Regex("\\s+"), " ").trim()
    if (normalized.isBlank() || lastOrNull() == normalized) return this
    return (this + normalized).takeLast(14)
}

private fun List<CharacterAiOutputUiState>.upsertAiOutput(
    key: String,
    title: String,
    text: String
): List<CharacterAiOutputUiState> {
    if (text.isBlank()) return this
    val normalized = text.trim()
    val next = CharacterAiOutputUiState(key, title, normalized)
    val index = indexOfFirst { it.key == key }
    return if (index >= 0) {
        toMutableList().also { it[index] = next }
    } else {
        this + next
    }
}

private fun ModelConfig.autoFillLabel(): String =
    displayName.ifBlank { modelName.ifBlank { id } }

private const val MAX_INLINE_DIFF_TOKENS = 1600

private fun MutableList<CharacterRewriteDiffRow>.addChangedDiff(
    label: String,
    before: String,
    after: String
) {
    if (before == after) return
    val textDiff = buildTextDiffFragments(before, after)
    add(
        CharacterRewriteDiffRow(
            label = label,
            before = before,
            after = after,
            kind = CharacterRewriteDiffKind.Modified,
            beforeFragments = textDiff.before,
            afterFragments = textDiff.after
        )
    )
}

private fun MutableList<CharacterRewriteDiffRow>.addVisibleDiff(
    label: String,
    value: String,
    kind: CharacterRewriteDiffKind
) {
    if (value.isBlank()) return
    add(
        CharacterRewriteDiffRow(
            label = label,
            before = if (kind == CharacterRewriteDiffKind.Removed) value else "",
            after = if (kind == CharacterRewriteDiffKind.Added) value else "",
            kind = kind,
            beforeFragments = if (kind == CharacterRewriteDiffKind.Removed) {
                listOf(CharacterRewriteDiffFragment(value, CharacterRewriteTextDiffKind.Removed))
            } else {
                emptyList()
            },
            afterFragments = if (kind == CharacterRewriteDiffKind.Added) {
                listOf(CharacterRewriteDiffFragment(value, CharacterRewriteTextDiffKind.Added))
            } else {
                emptyList()
            }
        )
    )
}

private data class TextDiffFragments(
    val before: List<CharacterRewriteDiffFragment>,
    val after: List<CharacterRewriteDiffFragment>
)

private fun buildTextDiffFragments(before: String, after: String): TextDiffFragments {
    val prefixLength = commonPrefixLength(before, after)
    val suffixLength = commonSuffixLength(before, after, prefixLength)
    val beforePrefix = before.take(prefixLength)
    val afterPrefix = after.take(prefixLength)
    val beforeMiddle = before.substring(prefixLength, before.length - suffixLength)
    val afterMiddle = after.substring(prefixLength, after.length - suffixLength)
    val beforeSuffix = before.takeLast(suffixLength)
    val afterSuffix = after.takeLast(suffixLength)

    val beforeFragments = mutableListOf<CharacterRewriteDiffFragment>()
    val afterFragments = mutableListOf<CharacterRewriteDiffFragment>()
    beforeFragments.addFragment(beforePrefix, CharacterRewriteTextDiffKind.Unchanged)
    afterFragments.addFragment(afterPrefix, CharacterRewriteTextDiffKind.Unchanged)

    val beforeTokens = beforeMiddle.diffTokens()
    val afterTokens = afterMiddle.diffTokens()
    if (beforeTokens.size + afterTokens.size <= MAX_INLINE_DIFF_TOKENS) {
        appendTokenDiff(beforeTokens, afterTokens, beforeFragments, afterFragments)
    } else {
        beforeFragments.addFragment(beforeMiddle, CharacterRewriteTextDiffKind.Removed)
        afterFragments.addFragment(afterMiddle, CharacterRewriteTextDiffKind.Added)
    }

    beforeFragments.addFragment(beforeSuffix, CharacterRewriteTextDiffKind.Unchanged)
    afterFragments.addFragment(afterSuffix, CharacterRewriteTextDiffKind.Unchanged)
    return TextDiffFragments(beforeFragments, afterFragments)
}

private fun appendTokenDiff(
    beforeTokens: List<String>,
    afterTokens: List<String>,
    beforeFragments: MutableList<CharacterRewriteDiffFragment>,
    afterFragments: MutableList<CharacterRewriteDiffFragment>
) {
    val n = beforeTokens.size
    val m = afterTokens.size
    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
        for (j in m - 1 downTo 0) {
            dp[i][j] = if (beforeTokens[i] == afterTokens[j]) {
                dp[i + 1][j + 1] + 1
            } else {
                maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
    }

    var i = 0
    var j = 0
    while (i < n && j < m) {
        if (beforeTokens[i] == afterTokens[j]) {
            beforeFragments.addFragment(beforeTokens[i], CharacterRewriteTextDiffKind.Unchanged)
            afterFragments.addFragment(afterTokens[j], CharacterRewriteTextDiffKind.Unchanged)
            i += 1
            j += 1
        } else if (dp[i + 1][j] >= dp[i][j + 1]) {
            beforeFragments.addFragment(beforeTokens[i], CharacterRewriteTextDiffKind.Removed)
            i += 1
        } else {
            afterFragments.addFragment(afterTokens[j], CharacterRewriteTextDiffKind.Added)
            j += 1
        }
    }
    while (i < n) {
        beforeFragments.addFragment(beforeTokens[i], CharacterRewriteTextDiffKind.Removed)
        i += 1
    }
    while (j < m) {
        afterFragments.addFragment(afterTokens[j], CharacterRewriteTextDiffKind.Added)
        j += 1
    }
}

private fun MutableList<CharacterRewriteDiffFragment>.addFragment(
    text: String,
    kind: CharacterRewriteTextDiffKind
) {
    if (text.isEmpty()) return
    val last = lastOrNull()
    if (last?.kind == kind) {
        this[lastIndex] = last.copy(text = last.text + text)
    } else {
        add(CharacterRewriteDiffFragment(text, kind))
    }
}

private fun String.diffTokens(): List<String> {
    val tokens = mutableListOf<String>()
    var index = 0
    while (index < length) {
        val char = this[index]
        when {
            char == '\r' && getOrNull(index + 1) == '\n' -> {
                tokens += "\r\n"
                index += 2
            }
            char == '\n' || char == '\r' -> {
                tokens += char.toString()
                index += 1
            }
            char.isWhitespace() -> {
                val start = index
                while (index < length && this[index].isWhitespace() && this[index] != '\n' && this[index] != '\r') {
                    index += 1
                }
                tokens += substring(start, index)
            }
            char.isAsciiWordChar() -> {
                val start = index
                while (index < length && this[index].isAsciiWordChar()) {
                    index += 1
                }
                tokens += substring(start, index)
            }
            Character.isHighSurrogate(char) && index + 1 < length -> {
                tokens += substring(index, index + 2)
                index += 2
            }
            else -> {
                tokens += char.toString()
                index += 1
            }
        }
    }
    return tokens
}

private fun Char.isAsciiWordChar(): Boolean =
    this == '_' || this in '0'..'9' || this in 'A'..'Z' || this in 'a'..'z'

private fun commonPrefixLength(left: String, right: String): Int {
    val max = minOf(left.length, right.length)
    var index = 0
    while (index < max && left[index] == right[index]) {
        index += 1
    }
    return index
}

private fun commonSuffixLength(left: String, right: String, prefixLength: Int): Int {
    val max = minOf(left.length, right.length) - prefixLength
    var count = 0
    while (count < max && left[left.lastIndex - count] == right[right.lastIndex - count]) {
        count += 1
    }
    return count
}
