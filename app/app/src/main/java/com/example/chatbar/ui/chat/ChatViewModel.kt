package com.example.chatbar.ui.chat

import android.net.Uri
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRagSourceRevision
import com.example.chatbar.domain.card.CharacterCardImageTarget
import com.example.chatbar.domain.card.CharacterCardImagePolicy
import com.example.chatbar.domain.card.CharacterCardImageUpdater
import com.example.chatbar.domain.card.FormatCardUserToolPolicy
import com.example.chatbar.domain.card.NamePolicy
import com.example.chatbar.domain.chat.ChatApiMessage
import com.example.chatbar.domain.chat.ChatContextGroupPolicy
import com.example.chatbar.domain.chat.ChatHistoryActionProjection
import com.example.chatbar.domain.chat.RoleplayActionOptionsPolicy
import com.example.chatbar.domain.chat.ChatHistoryActionRequestSource
import com.example.chatbar.domain.chat.ChatHistoryPromptPolicy
import com.example.chatbar.domain.chat.NarrativeHistoryEcho
import com.example.chatbar.domain.chat.ChatHistoryPromptZone
import com.example.chatbar.domain.chat.ChatMessageOrderSnapshot
import com.example.chatbar.domain.chat.ChatRequestMemoryPolicy
import com.example.chatbar.domain.chat.InterruptedReplyPolicy
import com.example.chatbar.domain.chat.MessageFormatRepairPolicy
import com.example.chatbar.domain.chat.MessageFormatRepairService
import com.example.chatbar.domain.chat.MessageAlternativeVersionPolicy
import com.example.chatbar.domain.chat.PlaceholderRenderer
import com.example.chatbar.domain.chat.PromptCacheKeyFactory
import com.example.chatbar.domain.chat.resolveFormatCardForRequest
import com.example.chatbar.domain.chat.stablePromptSeedForSession
import com.example.chatbar.domain.chat.SaveSlotJsonTransfer
import com.example.chatbar.domain.chat.SaveSlotRecoveryRequired
import com.example.chatbar.domain.chat.SaveSlotRestoreJournal
import com.example.chatbar.domain.chat.SaveSlotPackageStorage
import com.example.chatbar.domain.backup.LocalDataMaintenance
import com.example.chatbar.domain.chat.StreamEvent
import com.example.chatbar.domain.chat.StoryOutlineFork
import com.example.chatbar.domain.chat.StoryOutlineSnapshot
import com.example.chatbar.domain.chat.canSeedStoryOutline
import com.example.chatbar.domain.chat.TimelineArchiveBoundaryPolicy
import com.example.chatbar.domain.chat.editRoleplayMessageSegment
import com.example.chatbar.domain.deletion.ReplyRemovalConflict
import com.example.chatbar.domain.deletion.ReplyRemovalCoordinator
import com.example.chatbar.domain.image.NovelAiImageEvent
import com.example.chatbar.domain.image.NovelAiGenerationSettings
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.ImageFileEncoder
import com.example.chatbar.domain.image.GlobalImageGenerationConcurrencyGate
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.image.NovelAiImageSize
import com.example.chatbar.domain.image.NovelAiImageSizePolicy
import com.example.chatbar.domain.image.NovelAiImageRegenerationDraft
import com.example.chatbar.domain.image.NovelAiPromptPlan
import com.example.chatbar.domain.image.NOVEL_AI_MAX_BATCH_SIZE
import com.example.chatbar.domain.image.toGeneratedImageMetadata
import com.example.chatbar.domain.image.toRegenerationDraft
import com.example.chatbar.domain.memory.MemoryPromptView
import com.example.chatbar.domain.memory.MemoryBackfillEstimate
import com.example.chatbar.domain.memory.MemoryBackfillPhase
import com.example.chatbar.domain.memory.MemoryBackfillProgress
import com.example.chatbar.domain.memory.MemoryHeadMaintenanceState
import com.example.chatbar.domain.memory.MemorySourceRepairProgress
import com.example.chatbar.domain.memory.MemoryTimelinePolicy
import com.example.chatbar.domain.memory.MemoryEpisodeBatchPolicy
import com.example.chatbar.domain.memory.MemoryMaintenanceTrigger
import com.example.chatbar.domain.memory.MemoryManualMaintenanceKind
import com.example.chatbar.domain.model.hasConfiguredAuthentication
import com.example.chatbar.domain.rag.RetrievedKnowledgeCard
import com.example.chatbar.domain.rag.RetrievalPlan
import com.example.chatbar.domain.rag.RagSourcePlan
import com.example.chatbar.domain.rag.ChatMemoryIndexPolicy
import com.example.chatbar.domain.rag.ChatMemoryProjection
import com.example.chatbar.domain.rag.ChatMemoryTurn
import com.example.chatbar.domain.rag.VectorSearchEngine
import com.example.chatbar.domain.rag.chatMemoryChunkId
import com.example.chatbar.domain.rag.isChatMemoryForSession
import com.example.chatbar.domain.worldbook.WorldBookEngine
import com.example.chatbar.domain.voice.VoiceGenerationPolicy
import com.example.chatbar.domain.voice.VoiceGenerationBatchState
import com.example.chatbar.domain.voice.VoicePlaybackState
import com.example.chatbar.data.repository.VoiceMessagePlacement
import com.example.chatbar.domain.service.AiBackgroundWorkManager
import com.example.chatbar.domain.service.BackgroundGenerationProtectionCancellationException
import com.example.chatbar.domain.service.StreamingNotificationManager
import com.example.chatbar.utils.diagnostics.CrashReportManager
import com.example.chatbar.utils.diagnostics.OperationDiagnostic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import com.example.chatbar.domain.chat.AutomaticChatImagePolicy
import com.example.chatbar.domain.chat.ChatReplyCompletion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

private class UserStoppedResponseGenerationException : CancellationException("用户停止生成")
private const val CHAT_VIEW_MODEL_TAG = "ChatViewModel"

internal fun buildCcbStablePrefixMessages(
    coreSystemPrompt: String,
    stableContextSystemPrompt: String,
    positionedRequirementsSystemPrompt: String,
    formatPromptPosition: FormatPromptPosition,
    settingReferenceSystemPrompt: String = "",
    playerSystemPrompt: String = "",
    supplementarySystemPrompt: String = "",
    narrativeModeSystemPrompt: String = ""
): List<ChatApiMessage> = buildList {
    add(
        ChatApiMessage.text(
            role = "system",
            content = joinPromptParts(
                coreSystemPrompt,
                PromptTemplates.CCB_CREATOR_IDENTITY_SYSTEM_PROMPT
            )
        )
    )
    add(
        ChatApiMessage.text(
            role = "assistant",
            content = PromptTemplates.CCB_FIRST_ACK_ASSISTANT_PROMPT.trimIndent().trim()
        )
    )
    add(
        ChatApiMessage.text(
            role = "user",
            content = PromptTemplates.CCB_CREATIVE_CONTRACT_USER_PROMPT.trimIndent().trim()
        )
    )
    add(
        ChatApiMessage.text(
            role = "assistant",
            content = PromptTemplates.CCB_CONTRACT_CONFIRMATION_ASSISTANT_PROMPT.trimIndent().trim()
        )
    )
    positionedRequirementsSystemPrompt.takeIf { formatPromptPosition.includesStart }
        ?.takeIf(String::isNotBlank)?.let {
            add(ChatApiMessage.text(role = "system", content = it))
        }
    stableContextSystemPrompt.takeIf(String::isNotBlank)?.let { stableContext ->
        add(ChatApiMessage.text(role = "system", content = stableContext))
    }
    settingReferenceSystemPrompt.takeIf(String::isNotBlank)?.let {
        add(ChatApiMessage.text(role = "system", content = it))
    }
    supplementarySystemPrompt.takeIf(String::isNotBlank)?.let {
        add(ChatApiMessage.text(role = "system", content = it))
    }
    playerSystemPrompt.takeIf(String::isNotBlank)?.let {
        add(ChatApiMessage.text(role = "system", content = it))
    }
    narrativeModeSystemPrompt.takeIf(String::isNotBlank)?.let {
        add(ChatApiMessage.text(role = "system", content = it))
    }
    add(
        ChatApiMessage.text(
            role = "assistant",
            content = PromptTemplates.CCB_CONTEXT_APPROVAL_ASSISTANT_PROMPT.trimIndent().trim()
        )
    )
}

internal fun buildCcbFinalTailSystemPrompt(
    postHistorySystemPrompt: String,
    positionedRequirementsSystemPrompt: String,
    formatPromptPosition: FormatPromptPosition
): String = joinPromptParts(
    postHistorySystemPrompt,
    positionedRequirementsSystemPrompt.takeIf { formatPromptPosition.includesEnd }.orEmpty()
)

internal fun appendCurrentUserAndCcbTailMessages(
    messages: MutableList<ChatApiMessage>,
    userMessage: ChatApiMessage,
    strongPromptSystemSuffix: String,
    postUserSystemPrompt: String = "",
    narrativeModeSystemPrompt: String = ""
): Int {
    require(userMessage.role == "user")
    messages.add(userMessage)
    val throughCurrentUser = messages.size
    if (postUserSystemPrompt.isNotBlank()) {
        messages.add(ChatApiMessage.text(role = "system", content = postUserSystemPrompt))
    }
    if (strongPromptSystemSuffix.isNotBlank()) {
        messages.add(
            ChatApiMessage.text(
                role = "system",
                content = strongPromptSystemSuffix
            )
        )
    }
    if (narrativeModeSystemPrompt.isNotBlank()) {
        messages.add(ChatApiMessage.text(role = "system", content = narrativeModeSystemPrompt))
    }
    messages.add(
        ChatApiMessage.text(
            role = "assistant",
            content = PromptTemplates.CCB_POST_USER_ACK_ASSISTANT_PROMPT.trimIndent().trim()
        )
    )
    return throughCurrentUser
}

private fun joinPromptParts(vararg parts: String): String = parts
    .map { it.trimIndent().trim() }
    .filter(String::isNotBlank)
    .joinToString("\n\n")

internal fun filterRegenerationTargetMessage(
    messages: List<ChatMessage>,
    regeneratingMessageId: String?
): List<ChatMessage> {
    if (regeneratingMessageId == null) return messages
    return messages.filterNot { it.id == regeneratingMessageId }
}

internal fun mergeStreamingMessageIntoTimeline(
    messages: List<ChatMessage>,
    streamingMessage: ChatMessage?
): List<ChatMessage> {
    streamingMessage ?: return messages
    return (messages.filterNot { it.id == streamingMessage.id } + streamingMessage)
        .sortedWith(ChatMessage.TimelineComparator)
}

enum class ImageGenerationPhase {
    QUEUED,
    DESIGNING,
    GENERATING,
    STREAMING,
    SAVING,
    CANCELLED,
    FAILED
}

data class ImageGenerationState(
    val taskId: String,
    val anchorMessageId: String,
    val phase: ImageGenerationPhase,
    val previewImage: ByteArray? = null,
    val promptDraft: String = "",
    val progress: Float = 0f,
    val error: String? = null,
    val imageContentHint: String = "",
    val finalPromptRequirement: String = "",
    val batchSize: Int = 1
)

data class MemoryNodeDiffUi(
    val label: String,
    val before: String?,
    val after: String?
)

data class MemoryVersionUi(
    val revision: MemoryTierRevision,
    val diffs: List<MemoryNodeDiffUi>,
    val isCurrent: Boolean,
    val affectedRangeLabel: String,
    val restoreBeforeRevisionId: String? = null
)

data class LongTermMemoryUiState(
    val nodes: List<MemoryNode> = emptyList(),
    val head: MemoryHead? = null,
    val memoryState: MemorySessionState? = null,
    val versionsByTier: Map<MemoryTier, List<MemoryVersionUi>> = emptyMap(),
    val historyHasMoreByTier: Map<MemoryTier, Boolean> = emptyMap(),
    val preview: String = "",
    val effectiveBudgetChars: Int = 0,
    val usedArchiveChars: Int = 0,
    val backfillEstimate: MemoryBackfillEstimate? = null,
    val backfillProgress: MemoryBackfillProgress? = null,
    val sourceRepairProgress: MemorySourceRepairProgress? = null,
    val headPresent: Boolean = false,
    val headInitializationPending: Boolean = false,
    val headMaintenanceState: MemoryHeadMaintenanceState =
        MemoryHeadMaintenanceState.WAITING_FOR_INITIALIZATION,
    val warnings: List<String> = emptyList(),
    val archiveMaintenanceRunning: Boolean = false,
    val manualMaintenance: MemoryManualMaintenanceKind? = null,
    val episodeTargetSourceTurns: Int = 2,
    val trailingPendingSourceTurns: Int = 0,
    val loading: Boolean = false,
    val error: String? = null
)

private const val MEMORY_HISTORY_PAGE_SIZE = 20

data class MessageFormatRepairState(
    val messageId: String,
    val messageVersionId: String,
    val sourceContent: String,
    val previewContent: String
) {
    internal fun appliesTo(message: ChatMessage): Boolean =
        messageId == message.id && messageVersionId == MessageAlternativeVersionPolicy.activeVersionId(message) &&
            sourceContent == message.displayContent
}

data class SaveSlotOperationState(
    val busy: Boolean = false,
    val status: String? = null,
    val cancellable: Boolean = false,
    val restoring: Boolean = false
)

data class DebugMessageOrderMove(
    val messageId: String,
    val fromPosition: Int,
    val toPosition: Int,
    val summary: String
)

data class DebugMessageOrderRepairPreview(
    val baseline: List<ChatMessageOrderSnapshot>,
    val totalMessages: Int,
    val moves: List<DebugMessageOrderMove>,
    val anchoredMessageCount: Int,
    val orphanedAnchorCount: Int,
    val cyclicAnchorCount: Int,
    val backupAvailable: Boolean
)

val ImageGenerationState.isTerminal: Boolean
    get() = phase == ImageGenerationPhase.FAILED || phase == ImageGenerationPhase.CANCELLED

val ImageGenerationState.isCancellable: Boolean
    get() = when (phase) {
        ImageGenerationPhase.QUEUED,
        ImageGenerationPhase.DESIGNING,
        ImageGenerationPhase.GENERATING,
        ImageGenerationPhase.STREAMING -> true
        ImageGenerationPhase.SAVING,
        ImageGenerationPhase.CANCELLED,
        ImageGenerationPhase.FAILED -> false
    }

/**
 * 聊天会话 ViewModel
 */
class ChatViewModel(private val sessionId: String) : ViewModel() {

    private val _initialMessageLoadCompleted = MutableStateFlow(false)
    val initialMessageLoadCompleted: StateFlow<Boolean> = _initialMessageLoadCompleted.asStateFlow()
    private val chatRepository = ChatBarApp.instance.chatRepository
    private val characterRepository = ChatBarApp.instance.characterRepository
    private val modelRepository = ChatBarApp.instance.modelRepository
    private val formatCardRepository = ChatBarApp.instance.formatCardRepository
    private val worldBookRepository = ChatBarApp.instance.worldBookRepository
    private val saveSlotRepository = ChatBarApp.instance.saveSlotRepository
    private val settingsRepository = ChatBarApp.instance.settingsRepository
    private val ragManager = ChatBarApp.instance.ragManager
    private val retrievalPlanner = ChatBarApp.instance.retrievalPlanner
    private val promptAssembler = ChatBarApp.instance.promptAssembler
    private val contextWindowManager = ChatBarApp.instance.contextWindowManager
    private val longTermMemoryService = ChatBarApp.instance.longTermMemoryService
    private val longTermMemoryAutoMaintenanceCoordinator =
        ChatBarApp.instance.longTermMemoryAutoMaintenanceCoordinator
    private val streamingChatService = ChatBarApp.instance.streamingChatService
    private val messageFormatRepairService = ChatBarApp.instance.messageFormatRepairService
    private val imageUnderstandingService = ChatBarApp.instance.imageUnderstandingService
    private val modelResolver = ChatBarApp.instance.effectiveModelResolver
    private val novelAiCredentials = ChatBarApp.instance.novelAiCredentialStore
    private val novelAiPromptDesigner = ChatBarApp.instance.novelAiPromptDesigner
    private val novelAiImageService = ChatBarApp.instance.novelAiImageService
    private val novelAiImageStorage = ChatBarApp.instance.novelAiImageStorage
    private val voiceMessageRepository = ChatBarApp.instance.voiceMessageRepository
    private val fishAudioCredentials = ChatBarApp.instance.fishAudioCredentialStore
    private val fishAudioCoordinator = ChatBarApp.instance.fishAudioGenerationCoordinator
    private val replyRemovalCoordinator = ChatBarApp.instance.replyRemovalCoordinator

    // UI 状态
    private val _session = MutableStateFlow<ChatSession?>(null)
    val session: StateFlow<ChatSession?> = _session.asStateFlow()

    private val _narrativeMode = MutableStateFlow(ChatNarrativeMode.FOCUS)
    val narrativeMode = _narrativeMode.asStateFlow()
    private val _activeResponseNarrativeMode = MutableStateFlow<ChatNarrativeMode?>(null)
    val activeResponseNarrativeMode = _activeResponseNarrativeMode.asStateFlow()
    private val _narrativeModeError = MutableStateFlow<String?>(null)
    val narrativeModeError = _narrativeModeError.asStateFlow()
    private val narrativeModeSaveMutex = Mutex()
    // Selection/save revisions are confined to Main; writes survive leaving this screen.
    private var narrativeModeRevision = 0L
    private var narrativeModeSavedRevision = 0L
    private var persistedNarrativeMode = ChatNarrativeMode.FOCUS

    private fun acceptPersistedNarrativeMode(session: ChatSession) {
        persistedNarrativeMode = session.narrativeMode
        if (narrativeModeRevision == narrativeModeSavedRevision) {
            _narrativeMode.value = session.narrativeMode
        }
    }

    fun setNarrativeMode(mode: ChatNarrativeMode) {
        if (settingsRepository.currentAppSettings.disableNarrativeModes) return
        if (_session.value == null || _isArchived.value || _saveSlotOperation.value.busy) return
        if (_narrativeMode.value == mode) return
        val revision = ++narrativeModeRevision
        _narrativeMode.value = mode
        _narrativeModeError.value = null
        ChatBarApp.instance.applicationScope.launch(Dispatchers.Main.immediate) {
            narrativeModeSaveMutex.withLock {
                try {
                    val saved = chatRepository.setNarrativeMode(sessionId, mode)
                    persistedNarrativeMode = saved.narrativeMode
                    narrativeModeSavedRevision = revision
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    narrativeModeSavedRevision = revision
                    if (revision == narrativeModeRevision) {
                        _narrativeMode.value = persistedNarrativeMode
                        _narrativeModeError.value = "模式保存失败：${error.message ?: error::class.simpleName}"
                    }
                }
            }
        }
    }

    private val _characterCard = MutableStateFlow<CharacterCard?>(null)
    val characterCard: StateFlow<CharacterCard?> = _characterCard.asStateFlow()

    private val _isArchived = MutableStateFlow(false)
    val isArchived: StateFlow<Boolean> = _isArchived.asStateFlow()

    val relinkCharacterCards = characterRepository.characters

    suspend fun relinkCharacterCard(characterCardId: String) {
        check(!_isResponding.value && !_saveSlotOperation.value.busy) { "请等待当前回复或存档操作结束后再更换角色卡" }
        check(characterRepository.getById(characterCardId) != null) { "所选角色卡已不存在" }
        check(chatRepository.getSession(sessionId)?.characterCardId != characterCardId) { "请选择另一张角色卡" }
        check(!_isResponding.value && !_saveSlotOperation.value.busy) { "对话正在处理其他操作，请稍后再更换角色卡" }
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在创建换绑前的恢复存档…", false)
        try {
            com.example.chatbar.domain.backup.LocalDataMaintenance.access {
                val captured = captureSaveSlot("更换角色卡前的存档", null, SaveSlotImagePolicy.ORIGINAL, true, cancellable = false)
                chatRepository.rebindSession(captured.second, characterCardId, characterRepository)
            }
            _saveSlotOperation.value = SaveSlotOperationState(status = "角色卡已更换，历史和会话设置已保留。")
        } catch (error: Throwable) {
            _saveSlotOperation.value = SaveSlotOperationState(status = "更换角色卡未完成：${error.message ?: "操作已取消"}")
            throw error
        }
    }

    private val _modelConfigurationErrors = MutableStateFlow<List<String>>(emptyList())
    val modelConfigurationErrors: StateFlow<List<String>> = _modelConfigurationErrors.asStateFlow()
    private val _isModelUsable = MutableStateFlow(false)
    val isModelUsable: StateFlow<Boolean> = _isModelUsable.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _hasOlderMessages = MutableStateFlow(false)
    val hasOlderMessages: StateFlow<Boolean> = _hasOlderMessages.asStateFlow()
    private val _hasNewerMessages = MutableStateFlow(false)
    val hasNewerMessages: StateFlow<Boolean> = _hasNewerMessages.asStateFlow()
    private val _messagePageLoading = MutableStateFlow(false)
    val messagePageLoading: StateFlow<Boolean> = _messagePageLoading.asStateFlow()
    private val _voicePlacements = MutableStateFlow<Map<String, List<VoiceMessagePlacement>>>(emptyMap())
    val voicePlacements: StateFlow<Map<String, List<VoiceMessagePlacement>>> =
        _voicePlacements.asStateFlow()
    val voiceGenerationBatches: StateFlow<List<VoiceGenerationBatchState>> =
        fishAudioCoordinator.batches
    val voicePlaybackState: StateFlow<VoicePlaybackState> =
        ChatBarApp.instance.voicePlaybackController.state
    val fishAudioConfigured: StateFlow<Boolean> = fishAudioCredentials.configured
    private val _voiceGenerationAvailabilityError = MutableStateFlow<String?>(null)
    val voiceGenerationAvailabilityError: StateFlow<String?> =
        _voiceGenerationAvailabilityError.asStateFlow()

    private val _draftInput = MutableStateFlow("")
    val draftInput: StateFlow<String> = _draftInput.asStateFlow()
    private val _draftLoaded = MutableStateFlow(false)
    val draftLoaded: StateFlow<Boolean> = _draftLoaded.asStateFlow()

    private val _isResponding = MutableStateFlow(false)
    val isResponding: StateFlow<Boolean> = _isResponding.asStateFlow()

    private val _streamingMessage = MutableStateFlow<ChatMessage?>(null)
    val streamingMessage: StateFlow<ChatMessage?> = _streamingMessage.asStateFlow()

    private val _messageFormatRepairState = MutableStateFlow<MessageFormatRepairState?>(null)
    val messageFormatRepairState: StateFlow<MessageFormatRepairState?> =
        _messageFormatRepairState.asStateFlow()

    private val _messageFormatRepairEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messageFormatRepairEvents: SharedFlow<String> = _messageFormatRepairEvents.asSharedFlow()

    private val _automaticImageEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val automaticImageEvents: SharedFlow<String> = _automaticImageEvents.asSharedFlow()

    private val _memoryCompressionEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val memoryCompressionEvents: SharedFlow<String> = _memoryCompressionEvents.asSharedFlow()
    private val memoryHistoryLimits = ConcurrentHashMap<MemoryTier, Int>()

    private val _chatBubbleFontScale = MutableStateFlow(1.0f)
    val chatBubbleFontScale: StateFlow<Float> = _chatBubbleFontScale.asStateFlow()

    private val _assistantSegmentedBubblesEnabled = MutableStateFlow(true)
    val assistantSegmentedBubblesEnabled: StateFlow<Boolean> = _assistantSegmentedBubblesEnabled.asStateFlow()

    private val _audiobookModeEnabled = MutableStateFlow(false)
    val audiobookModeEnabled: StateFlow<Boolean> = _audiobookModeEnabled.asStateFlow()

    private val _contextWindowSize = MutableStateFlow(20)
    val contextWindowSize: StateFlow<Int> = _contextWindowSize.asStateFlow()
    val novelAiConfigured: StateFlow<Boolean> = novelAiCredentials.configured

    private val imageGenerationTaskStore = ImageGenerationTaskStateStore()
    val imageGenerations: StateFlow<List<ImageGenerationState>> = imageGenerationTaskStore.states

    private val _showBatteryOptimizationHint = MutableStateFlow(false)
    val showBatteryOptimizationHint: StateFlow<Boolean> = _showBatteryOptimizationHint.asStateFlow()

    // 各种配置项列表（用于设置面板）
    private val _availableModels = MutableStateFlow<List<ModelConfig>>(emptyList())
    val availableModels: StateFlow<List<ModelConfig>> = _availableModels.asStateFlow()
    private val _hiddenModelNames = MutableStateFlow<Map<String, String>>(emptyMap())
    val hiddenModelNames: StateFlow<Map<String, String>> = _hiddenModelNames.asStateFlow()

    private val _availableFormats = MutableStateFlow<List<FormatCard>>(emptyList())
    val availableFormats: StateFlow<List<FormatCard>> = _availableFormats.asStateFlow()

    private val _availableWorldBooks = MutableStateFlow<List<WorldBook>>(emptyList())
    val availableWorldBooks: StateFlow<List<WorldBook>> = _availableWorldBooks.asStateFlow()

    private val _effectiveDefaultModelId = MutableStateFlow<String?>(null)
    val effectiveDefaultModelId: StateFlow<String?> = _effectiveDefaultModelId.asStateFlow()

    private val _effectiveDefaultImageModelId = MutableStateFlow<String?>(null)
    val effectiveDefaultImageModelId: StateFlow<String?> = _effectiveDefaultImageModelId.asStateFlow()

    private val _effectiveDefaultFormatCardId = MutableStateFlow<String?>(null)
    val effectiveDefaultFormatCardId: StateFlow<String?> = _effectiveDefaultFormatCardId.asStateFlow()

    private val _availableSaveSlots = MutableStateFlow<List<SaveSlotSummary>>(emptyList())
    val availableSaveSlots: StateFlow<List<SaveSlotSummary>> = _availableSaveSlots.asStateFlow()
    private val _saveSlotOperation = MutableStateFlow(SaveSlotOperationState())
    val saveSlotOperation: StateFlow<SaveSlotOperationState> = _saveSlotOperation.asStateFlow()
    private var saveSlotOperationJob: Job? = null

    private val _ragMemoryChunks = MutableStateFlow<List<VectorChunk>>(emptyList())
    val ragMemoryChunks: StateFlow<List<VectorChunk>> = _ragMemoryChunks.asStateFlow()

    private val _ragMemoryStatus = MutableStateFlow<String?>(null)
    val ragMemoryStatus: StateFlow<String?> = _ragMemoryStatus.asStateFlow()

    private val _ragMemoryBusy = MutableStateFlow(false)
    val ragMemoryBusy: StateFlow<Boolean> = _ragMemoryBusy.asStateFlow()

    private val _longTermMemoryUiState = MutableStateFlow(LongTermMemoryUiState(loading = true))
    val longTermMemoryUiState: StateFlow<LongTermMemoryUiState> = _longTermMemoryUiState.asStateFlow()
    @Volatile
    private var memoryArchiveMaintenanceRunning = false
    @Volatile
    private var memoryCompressionDecisionResolving = false
    @Volatile
    private var memoryManualMaintenance: MemoryManualMaintenanceKind? = null
    @Volatile
    private var memoryBackfillProgress: MemoryBackfillProgress? = null
    @Volatile
    private var memorySourceRepairProgress: MemorySourceRepairProgress? = null

    private var draftTouched = false
    private var draftSaveSequence = 0
    private val scrollPositionSaveSequence = AtomicLong(System.currentTimeMillis())
    private var responseJob: Job? = null
    private val hiddenRegenerationMessageId = AtomicReference<String?>(null)
    private var manualFormatRepairJob: Job? = null
    private var activeFormatRepairJob: Job? = null
    private val formatRepairCommitMutex = Mutex()
    private var formatRepairStopRequested = false
    private val imageGenerationJobs = ConcurrentHashMap<String, Job>()
    private val imageGenerationPromptCheckpoints =
        ConcurrentHashMap<String, Pair<NovelAiPromptPlan, NovelAiImageSize>>()
    private val imageGenerationCompletedImageCheckpoints = ConcurrentHashMap<String, List<ByteArray>>()
    private val imageGenerationRegenerationSources = ConcurrentHashMap<String, Pair<String, String>>()
    private val imagePromptPreferenceMutationMutex = Mutex()
    private val imagePromptPreferenceSaveSequence = AtomicLong()
    private val messageRefreshSequence = AtomicLong()
    private val messagePageMutex = Mutex()
    private val messageWindowAnchorId = AtomicReference<String?>(null)

    private data class PlaceholderRenderContext(
        val playerName: String?,
        val botName: String
    )

    init {
        observeMemoryBackfillProgress()
        observeMemoryManualMaintenance()
        observeMemorySourceRepairProgress()
        loadSessionData()
        observeSessionChanges()
        observeCharacterCardChanges()
        observeSettingsChanges()
        observeFishAudioCredentialChanges()
        observeVoiceMessages()
        viewModelScope.launch {
            replyRemovalCoordinator.recoveredSessions.collect { recoveredSessionId ->
                if (recoveredSessionId == sessionId) refreshMessages()
            }
        }
    }

    private fun observeVoiceMessages() {
        viewModelScope.launch {
            combine(_messages, voiceMessageRepository.voices, LocalDataMaintenance.blocked) { messages, _, blocked ->
                messages.takeUnless { blocked }
            }
                .collect { currentMessages ->
                    if (currentMessages == null) return@collect
                    val lease = LocalDataMaintenance.tryEnter() ?: return@collect
                    lease.use {
                        val placements = linkedMapOf<String, List<VoiceMessagePlacement>>()
                        currentMessages.forEach { message ->
                            if (message.role == MessageRole.ASSISTANT) {
                                placements[message.id] = voiceMessageRepository.placementsForMessage(message)
                            }
                        }
                        _voicePlacements.value = placements
                    }
                }
        }
    }

    private fun observeFishAudioCredentialChanges() {
        viewModelScope.launch {
            fishAudioCredentials.configured.collect {
                refreshVoiceGenerationAvailability()
            }
        }
    }

    private suspend fun refreshVoiceGenerationAvailability() {
        if (!fishAudioCredentials.isConfigured()) {
            _voiceGenerationAvailabilityError.value = null
            return
        }
        val settings = settingsRepository.getAppSettings()
        if (_audiobookModeEnabled.value && _session.value?.voiceLanguage.isNullOrBlank()) {
            _voiceGenerationAvailabilityError.value = null
            return
        }
        val model = if (settings.voiceTagModelId.isNullOrBlank()) {
            modelResolver.resolveChatModel(_session.value?.modelId, settings)
                ?: run {
                    _voiceGenerationAvailabilityError.value = "当前会话没有可用对话模型"
                    return
                }
        } else {
            modelResolver.resolveAuxiliaryTextModelExact(settings.voiceTagModelId, settings)
                ?: run {
                    _voiceGenerationAvailabilityError.value =
                        "所选语音翻译/标签模型已失效，请在设置中重新选择"
                    return
                }
        }
        _voiceGenerationAvailabilityError.value =
            if (model.hasConfiguredAuthentication(settings)) null
            else "语音翻译/标签模型/API Key 未配置"
    }

    fun setVoiceScreenForeground(isForeground: Boolean) {
        fishAudioCoordinator.setForegroundSession(sessionId.takeIf { isForeground })
    }

    fun hasVoiceTargetForSegment(message: ChatMessage, segmentIndex: Int): Boolean {
        if (message.role != MessageRole.ASSISTANT) return false
        val segment = currentVoiceGenerationSegments(message)
            .firstOrNull { it.segmentIndex == segmentIndex }
            ?: return false
        val card = _characterCard.value ?: return false
        return VoiceGenerationPolicy.hasResolvableTarget(card, segment)
    }

    fun hasVoiceTargetForMessage(message: ChatMessage): Boolean {
        if (message.role != MessageRole.ASSISTANT) return false
        val card = _characterCard.value ?: return false
        return currentVoiceGenerationSegments(message)
            .any { VoiceGenerationPolicy.hasResolvableTarget(card, it) }
    }

    fun voiceCharacterSelectionRequiredForSegment(
        message: ChatMessage,
        segmentIndex: Int
    ): Boolean {
        val segment = currentVoiceGenerationSegments(message)
            .firstOrNull { it.segmentIndex == segmentIndex }
            ?: return false
        val card = _characterCard.value ?: return false
        return VoiceGenerationPolicy.requiresNarratorSelection(card, listOf(segment))
    }

    fun voiceCharacterSelectionRequiredForMessage(message: ChatMessage): Boolean {
        val card = _characterCard.value ?: return false
        return VoiceGenerationPolicy.requiresNarratorSelection(
            card,
            currentVoiceGenerationSegments(message)
        )
    }

    fun generateVoiceForSegment(
        message: ChatMessage,
        segmentIndex: Int,
        narratorCharacterId: String? = null
    ) {
        if (canRequestVoice(message) && hasVoiceTargetForSegment(message, segmentIndex)) {
            fishAudioCoordinator.generateSingle(message, segmentIndex, narratorCharacterId)
        }
    }

    fun generateVoiceForMessage(
        message: ChatMessage,
        narratorCharacterId: String? = null
    ) {
        if (canRequestVoice(message) && hasVoiceTargetForMessage(message)) {
            fishAudioCoordinator.generateWhole(message, narratorCharacterId)
        }
    }

    private fun canRequestVoice(message: ChatMessage): Boolean =
        message.sessionId == sessionId && fishAudioCredentials.isConfigured() && _voiceGenerationAvailabilityError.value == null

    private fun currentVoiceGenerationSegments(message: ChatMessage) =
        VoiceGenerationPolicy.generationSegments(
            content = message.displayContent,
            audiobookEnabled = _audiobookModeEnabled.value,
            segmentedBubblesEnabled = _assistantSegmentedBubblesEnabled.value,
            actionOptionsFormat = message.displayActionOptionsFormat
        )

    fun cancelVoiceGeneration(batchId: String) {
        fishAudioCoordinator.cancel(batchId)
    }

    fun resolveVoiceTextConfirmation(batchId: String, useAiText: Boolean) {
        fishAudioCoordinator.resolveTextConfirmation(batchId, useAiText)
    }

    fun dismissVoiceGeneration(batchId: String) {
        fishAudioCoordinator.dismiss(batchId)
    }

    fun playVoice(
        voice: GeneratedVoiceMessage,
        orderedVisibleVoices: List<GeneratedVoiceMessage>
    ) {
        if (voice.sessionId != sessionId || !canStartVoicePlayback()) return
        fishAudioCoordinator.playFrom(voice, orderedVisibleVoices, ::canStartVoicePlayback)
    }

    private fun canStartVoicePlayback(): Boolean =
        saveSlotOperationJob?.isActive != true && !_saveSlotOperation.value.busy

    fun stopVoicePlayback() {
        fishAudioCoordinator.stopPlayback()
    }

    fun seekVoice(voice: GeneratedVoiceMessage, positionMs: Long) {
        if (voice.sessionId != sessionId || !canStartVoicePlayback()) return
        ChatBarApp.instance.voicePlaybackController.seekTo(voice, positionMs)
    }

    fun regenerateVoice(voiceId: String, taggedText: String) {
        fishAudioCoordinator.regenerate(voiceId, taggedText)
    }

    fun deleteVoice(voiceId: String) {
        fishAudioCoordinator.deleteVoice(voiceId)
    }

    private fun observeSessionChanges() {
        viewModelScope.launch {
            combine(chatRepository.observeSessions(), LocalDataMaintenance.blocked) { sessions, blocked ->
                sessions.takeUnless { blocked }
            }.collect { sessions ->
                if (sessions == null) return@collect
                val updatedSession = sessions.find { it.id == sessionId } ?: return@collect
                val lease = LocalDataMaintenance.tryEnter() ?: return@collect
                lease.use {
                    acceptPersistedNarrativeMode(updatedSession)
                    val modelChanged = _session.value?.modelId != updatedSession.modelId
                    val voiceLanguageChanged =
                        _session.value?.voiceLanguage != updatedSession.voiceLanguage
                    val previousAudiobookMode = _audiobookModeEnabled.value
                    _session.value = updatedSession
                    updateEffectiveAudiobookMode()
                    if (modelChanged) {
                        refreshModelStatus(updatedSession)
                    }
                    if (
                        modelChanged ||
                        voiceLanguageChanged ||
                        previousAudiobookMode != _audiobookModeEnabled.value
                    ) {
                        refreshVoiceGenerationAvailability()
                    }
                }
            }
        }
    }

    private fun observeSettingsChanges() {
        viewModelScope.launch {
            modelResolver.observeConfiguration().collect { configuration ->
                val settings = configuration.settings
                _availableModels.value = configuration.chatModels
                _hiddenModelNames.value = configuration.auxiliaryTextModels.filterNot { it.selectableForChat }
                    .associate { it.id to it.displayName }
                _effectiveDefaultModelId.value = configuration.defaultChatModel?.id
                _effectiveDefaultImageModelId.value = configuration.defaultImageModel?.id
                _effectiveDefaultFormatCardId.value = settings.defaultFormatCardId
                _chatBubbleFontScale.value = settings.chatBubbleFontScale
                _assistantSegmentedBubblesEnabled.value = settings.assistantSegmentedBubblesEnabled
                updateEffectiveAudiobookMode(settings)
                val status = configuration.status(_session.value?.modelId)
                _modelConfigurationErrors.value = status.errors
                _isModelUsable.value = status.isUsable
                refreshVoiceGenerationAvailability()
            }
        }
    }

    private fun observeCharacterCardChanges() {
        viewModelScope.launch {
            characterRepository.initialize()
            combine(_session, characterRepository.characters) { session, cards ->
                session?.let { activeSession ->
                    cards.firstOrNull { it.id == activeSession.characterCardId }
                }
            }.collect { card ->
                if (_session.value != null) {
                    _characterCard.value = card
                    _isArchived.value = card == null
                    refreshVoiceGenerationAvailability()
                }
            }
        }
    }

    fun loadSessionData() {
        viewModelScope.launch {
            try {
                val s = chatRepository.getSession(sessionId)
                _session.value = s
                s?.let(::acceptPersistedNarrativeMode)
                if (s != null && !draftTouched) {
                    _draftInput.value = chatRepository.getSessionDraft(sessionId)
                }
                _draftLoaded.value = true
                val settings = settingsRepository.getAppSettings()
                _contextWindowSize.value = settings.defaultContextWindowSize.coerceAtLeast(0)
                _chatBubbleFontScale.value = settings.chatBubbleFontScale
                _assistantSegmentedBubblesEnabled.value = settings.assistantSegmentedBubblesEnabled
                val modelStatus = modelResolver.status(s?.modelId, settings)
                _modelConfigurationErrors.value = modelStatus.errors
                _isModelUsable.value = modelStatus.isUsable
                updateEffectiveAudiobookMode(settings)
                refreshVoiceGenerationAvailability()
                if (s != null) {
                    ChatBarApp.instance.longTermMemoryAutoMaintenanceCoordinator.selectSession(sessionId)
                    val card = characterRepository.getById(s.characterCardId)
                    _characterCard.value = card
                    _isArchived.value = card == null
                    val savedAnchor = chatRepository.getScrollPosition(sessionId)?.anchorMessageId
                    messageWindowAnchorId.set(savedAnchor)
                    replaceMessagesFromRepository(savedAnchor)
                }
            } finally {
                _initialMessageLoadCompleted.value = true
            }
        }
    }

    suspend fun awaitInitialMessageLoad() = initialMessageLoadCompleted.first { it }

    /** Loads the same paged timeline as normal chat, without touching the input draft. */
    suspend fun loadMessageWindowForSearch(messageId: String): Boolean {
        initialMessageLoadCompleted.first { it }
        return messagePageMutex.withLock {
            val target = chatRepository.getMessage(messageId, sessionId)
            if (target == null || target.sessionId != sessionId || target.id != messageId) return@withLock false
            _messagePageLoading.value = true
            try {
                messageWindowAnchorId.set(messageId)
                replaceMessagesFromRepository(messageId)
                _messages.value.any { it.id == messageId }
            } finally {
                _messagePageLoading.value = false
            }
        }
    }

    /** Restore the pre-search window, including the ordinary latest-window fallback. */
    internal suspend fun restoreMessageWindowAfterSearch(anchorMessageId: String?) {
        messagePageMutex.withLock {
            _messagePageLoading.value = true
            try {
                if (anchorMessageId != null) {
                    // This shared strict lookup only reads. The normal page loader
                    // skips unreadable rows, which must not turn a corrupt anchor
                    // into an accepted fallback and overwrite its durable position.
                    val anchor = chatRepository.getMessageForDeletion(anchorMessageId, sessionId)
                    if (anchor != null && (anchor.id != anchorMessageId || anchor.sessionId != sessionId)) {
                        throw java.io.IOException("原阅读位置的消息归属不匹配")
                    }
                }
                messageWindowAnchorId.set(anchorMessageId)
                replaceMessagesFromRepository(anchorMessageId, retainCurrentWindow = false)
            } finally {
                _messagePageLoading.value = false
            }
        }
    }

    fun refreshConfigurations() {
        viewModelScope.launch {
            val settings = settingsRepository.getAppSettings()
            val formats = formatCardRepository.getAll()
            _availableFormats.value = formats
            _availableWorldBooks.value = worldBookRepository.getAll()
            _effectiveDefaultFormatCardId.value = settings.defaultFormatCardId
        }
    }

    fun refreshMessages() {
        viewModelScope.launch {
            try {
                replaceMessagesFromRepository()
            } catch (_: Exception) {}
        }
    }

    private suspend fun replaceMessagesFromRepository(
        anchorMessageId: String? = null,
        retainCurrentWindow: Boolean = true
    ) {
        val sequence = messageRefreshSequence.incrementAndGet()
        val anchor = anchorMessageId ?: if (retainCurrentWindow) {
            messageWindowAnchorId.get() ?: _messages.value.lastOrNull()?.id
        } else null
        val page = chatRepository.getInitialMessagePage(sessionId, anchor)
        if (sequence == messageRefreshSequence.get()) {
            _messages.value = filterRegenerationTargetMessage(
                messages = page.messages,
                regeneratingMessageId = hiddenRegenerationMessageId.get()
            )
            _hasOlderMessages.value = page.hasOlder
            _hasNewerMessages.value = page.hasNewer
        }
    }

    private suspend fun refreshModelStatus(session: ChatSession? = _session.value) {
        val status = modelResolver.status(session?.modelId, settingsRepository.getAppSettings())
        _modelConfigurationErrors.value = status.errors
        _isModelUsable.value = status.isUsable
    }

    fun updateMessageWindowAnchor(messageId: String?) {
        if (messageId != null) messageWindowAnchorId.set(messageId)
    }

    suspend fun loadSourceTurnWindow(sourceTurnId: String): String? {
        val messageId = chatRepository.getFirstMessageIdForSourceTurn(sessionId, sourceTurnId)
            ?: return null
        messageWindowAnchorId.set(messageId)
        replaceMessagesFromRepository(messageId)
        return messageId
    }

    fun loadOlderMessages() {
        if (!_hasOlderMessages.value || _messagePageLoading.value) return
        viewModelScope.launch {
            messagePageMutex.withLock {
                if (!_hasOlderMessages.value) return@withLock
                val boundary = _messages.value.firstOrNull()?.id ?: return@withLock
                _messagePageLoading.value = true
                try {
                    val page = chatRepository.getOlderMessagePage(sessionId, boundary)
                    val merged = (page.messages + _messages.value)
                        .distinctBy(ChatMessage::id)
                        .sortedWith(ChatMessage.TimelineComparator)
                    val trimmed = trimMessageWindow(merged, keepOlder = true)
                    _messages.value = filterRegenerationTargetMessage(
                        trimmed,
                        hiddenRegenerationMessageId.get()
                    )
                    _hasOlderMessages.value = page.hasOlder
                    _hasNewerMessages.value = page.hasNewer || trimmed.size < merged.size
                } finally {
                    _messagePageLoading.value = false
                }
            }
        }
    }

    fun loadNewerMessages() {
        if (!_hasNewerMessages.value || _messagePageLoading.value) return
        viewModelScope.launch {
            messagePageMutex.withLock {
                if (!_hasNewerMessages.value) return@withLock
                val boundary = _messages.value.lastOrNull()?.id ?: return@withLock
                _messagePageLoading.value = true
                try {
                    val page = chatRepository.getNewerMessagePage(sessionId, boundary)
                    val merged = (_messages.value + page.messages)
                        .distinctBy(ChatMessage::id)
                        .sortedWith(ChatMessage.TimelineComparator)
                    val trimmed = trimMessageWindow(merged, keepOlder = false)
                    _messages.value = filterRegenerationTargetMessage(
                        trimmed,
                        hiddenRegenerationMessageId.get()
                    )
                    _hasOlderMessages.value = page.hasOlder || trimmed.size < merged.size
                    _hasNewerMessages.value = page.hasNewer
                } finally {
                    _messagePageLoading.value = false
                }
            }
        }
    }

    private fun trimMessageWindow(
        messages: List<ChatMessage>,
        keepOlder: Boolean
    ): List<ChatMessage> {
        if (messages.isEmpty()) return messages
        val groups = ChatContextGroupPolicy.groups(messages).map { it.messages }
        if (groups.size <= com.example.chatbar.data.repository.ChatRepository.MAX_WINDOW_TURNS) {
            return messages
        }
        val kept = if (keepOlder) {
            groups.take(com.example.chatbar.data.repository.ChatRepository.MAX_WINDOW_TURNS)
        } else {
            groups.takeLast(com.example.chatbar.data.repository.ChatRepository.MAX_WINDOW_TURNS)
        }
        return kept.flatten()
    }

    private fun selectNeighborWindowAnchor(removedMessageId: String) {
        val current = _messages.value
        val index = current.indexOfFirst { it.id == removedMessageId }
        if (index < 0) return
        val neighbor = current.getOrNull(index + 1) ?: current.getOrNull(index - 1)
        messageWindowAnchorId.set(neighbor?.id)
    }

    internal suspend fun previewDebugMessageOrderRepair(): DebugMessageOrderRepairPreview {
        requireMessageOrderRepairIdle()
        val plan = chatRepository.previewMessageOrderRepair(sessionId)
        val messagesById = plan.repairedMessages.associateBy(ChatMessage::id)
        return DebugMessageOrderRepairPreview(
            baseline = plan.baseline,
            totalMessages = plan.repairedMessages.size,
            moves = plan.moves.map { move ->
                DebugMessageOrderMove(
                    messageId = move.messageId,
                    fromPosition = move.fromIndex + 1,
                    toPosition = move.toIndex + 1,
                    summary = messagesById.getValue(move.messageId).debugOrderSummary()
                )
            },
            anchoredMessageCount = plan.anchoredMessageCount,
            orphanedAnchorCount = plan.orphanedAnchorMessageIds.size,
            cyclicAnchorCount = plan.cyclicAnchorMessageIds.size,
            backupAvailable = chatRepository.hasMessageOrderBackup(sessionId)
        )
    }

    internal suspend fun applyDebugMessageOrderRepair(
        preview: DebugMessageOrderRepairPreview
    ): String {
        requireMessageOrderRepairIdle()
        val plan = chatRepository.repairMessageOrder(sessionId, preview.baseline)
        replaceMessagesFromRepository()
        _session.value = chatRepository.getSession(sessionId)
        val derivedWarning = refreshDerivedStateAfterMessageOrderChange()
        return buildString {
            if (plan.requiresRepair) {
                append("已修复 ${plan.moves.size} 条消息的位置，并保存修复前顺序备份。")
            } else {
                append("当前消息顺序无需修复。")
            }
            derivedWarning?.let { append("\n\n$it") }
        }
    }

    internal suspend fun undoDebugMessageOrderRepair(): String {
        requireMessageOrderRepairIdle()
        chatRepository.restoreMessageOrderBackup(sessionId)
        replaceMessagesFromRepository()
        _session.value = chatRepository.getSession(sessionId)
        val derivedWarning = refreshDerivedStateAfterMessageOrderChange()
        return buildString {
            append("已恢复修复前的消息顺序。")
            derivedWarning?.let { append("\n\n$it") }
        }
    }

    private fun requireMessageOrderRepairIdle() {
        check(!_isResponding.value) { "消息生成或格式处理进行中，请完成后再修复顺序" }
        check(imageGenerationTaskStore.states.value.none { !it.isTerminal }) {
            "图片生成进行中，请完成或停止后再修复顺序"
        }
    }

    private suspend fun refreshDerivedStateAfterMessageOrderChange(): String? {
        if (_session.value?.longTermMemoryEnabled != true) return null
        return runCatching {
            longTermMemoryService.refreshForCurrentConditions(sessionId)
            _longTermMemoryUiState.value = loadLongTermMemoryUiState()
        }.exceptionOrNull()?.let { error ->
            "消息顺序已写入，但长期记忆变更检测失败：${error.message ?: error::class.java.simpleName}"
        }
    }

    private fun ChatMessage.debugOrderSummary(): String {
        val roleLabel = when (role) {
            MessageRole.USER -> "用户"
            MessageRole.ASSISTANT -> "助手"
            MessageRole.SYSTEM -> "系统"
        }
        val text = displayContent.replace(Regex("\\s+"), " ").trim().take(48)
        val body = when {
            text.isNotEmpty() -> text
            images.isNotEmpty() -> "图片 ×${images.size}"
            else -> "空消息"
        }
        return "$roleLabel · $body"
    }

    fun refreshSaveSlots() {
        viewModelScope.launch {
            try {
                _availableSaveSlots.value = saveSlotRepository.getBySessionId(sessionId)
            } catch (_: Exception) {}
        }
    }

    private suspend fun placeholderRenderContext(
        session: ChatSession? = _session.value
    ): PlaceholderRenderContext? {
        val currentSession = session ?: chatRepository.getSession(sessionId) ?: return null
        val card = _characterCard.value?.takeIf { it.id == currentSession.characterCardId }
            ?: characterRepository.getById(currentSession.characterCardId)
        val globalPlayerName = settingsRepository.getPlayerSetting()
            .playerName
            .takeIf { it.isNotBlank() }
        val playerName = currentSession.playerName?.takeIf { it.isNotBlank() } ?: globalPlayerName
        return PlaceholderRenderContext(
            playerName = playerName,
            botName = card?.effectiveBotName ?: currentSession.title
        )
    }

    private fun ChatMessage.renderWith(context: PlaceholderRenderContext?): ChatMessage =
        context?.let { PlaceholderRenderer.renderMessage(this, it.playerName, it.botName) } ?: this

    private fun List<ChatMessage>.renderWith(context: PlaceholderRenderContext?): List<ChatMessage> =
        if (context == null) this else map { it.renderWith(context) }

    private fun imageGenerationState(taskId: String): ImageGenerationState? =
        imageGenerationTaskStore.get(taskId)

    private fun putImageGeneration(state: ImageGenerationState) {
        imageGenerationTaskStore.put(state)
    }

    private fun updateImageGeneration(
        taskId: String,
        transform: (ImageGenerationState) -> ImageGenerationState
    ) {
        imageGenerationTaskStore.update(taskId, transform)
    }

    private fun removeImageGeneration(taskId: String) {
        imageGenerationTaskStore.remove(taskId)
        imageGenerationPromptCheckpoints.remove(taskId)
        imageGenerationCompletedImageCheckpoints.remove(taskId)
        imageGenerationRegenerationSources.remove(taskId)
    }

    private fun persistImagePromptPreference(preference: String) {
        val current = _session.value ?: return
        if (current.imagePromptPreference == preference) return
        val sequence = imagePromptPreferenceSaveSequence.incrementAndGet()
        _session.value = current.copy(imagePromptPreference = preference)
        ChatBarApp.instance.applicationScope.launch {
            imagePromptPreferenceMutationMutex.withLock {
                if (sequence != imagePromptPreferenceSaveSequence.get()) return@withLock
                val stored = chatRepository.getSession(sessionId) ?: return@withLock
                if (stored.imagePromptPreference != preference) {
                    chatRepository.updateSession(stored.copy(imagePromptPreference = preference))
                }
            }
        }
    }

    fun generateNovelAiImage(
        anchorMessageId: String,
        imageContentHint: String = "",
        imagePromptPreference: String? = null,
        persistPreference: Boolean = false
    ) {
        startNovelAiImageGeneration(
            taskId = UUID.randomUUID().toString(),
            anchorMessageId = anchorMessageId,
            imageContentHint = imageContentHint,
            imagePromptPreference = imagePromptPreference,
            persistPreference = persistPreference
        )
    }

    fun retryNovelAiImageGeneration(taskId: String) {
        val failed = imageGenerationState(taskId)?.takeIf { it.isTerminal } ?: return
        imageGenerationJobs.remove(taskId)?.cancel(CancellationException("用户重试生图"))
        val checkpoint = imageGenerationPromptCheckpoints[taskId]
        val regenerationSource = imageGenerationRegenerationSources[taskId]
        if (checkpoint == null && regenerationSource != null) {
            loadNovelAiRegeneration(
                taskId = taskId,
                messageId = regenerationSource.first,
                imagePath = regenerationSource.second,
                batchSize = failed.batchSize
            )
            return
        }
        startNovelAiImageGeneration(
            taskId = taskId,
            anchorMessageId = failed.anchorMessageId,
            imageContentHint = failed.imageContentHint,
            imagePromptPreference = failed.finalPromptRequirement,
            promptOverride = checkpoint?.first,
            imageSizeOverride = checkpoint?.second,
            batchSize = failed.batchSize
        )
    }

    fun refreshRagMemoryChunks() {
        viewModelScope.launch {
            runCatching { loadRagMemoryChunks() }
                .onFailure { _ragMemoryStatus.value = "读取 RAG 检索库失败：${it.message}" }
        }
    }

    suspend fun saveRagMemoryChunk(chunkId: String?, content: String): Boolean {
        val normalizedContent = content.trim()
        if (normalizedContent.isBlank()) {
            _ragMemoryStatus.value = "RAG 块内容不能为空。"
            return false
        }
        if (_ragMemoryBusy.value) return false

        _ragMemoryBusy.value = true
        _ragMemoryStatus.value = if (chunkId == null) "正在创建 RAG 块…" else "正在更新 RAG 块…"
        return try {
            val embeddingConfig = modelResolver.embeddingModel(settingsRepository.getAppSettings())
                ?: error("当前配置层级没有可用向量模型")
            val embedding = ChatBarApp.instance.embeddingService.getEmbedding(normalizedContent, embeddingConfig)
            replyRemovalCoordinator.withStoredReplyMemory {
                val existing = chunkId?.let { ChatBarApp.instance.ragRepository.getChunkById(it) }
                if (chunkId != null && existing?.isChatMemoryForSession(sessionId) != true) {
                    error("目标 RAG 块不存在或不属于当前会话")
                }
                val now = System.currentTimeMillis()
                val chunk = existing?.copy(
                    content = normalizedContent,
                    embedding = embedding,
                    metadata = existing.metadata + mapOf(
                        "embeddingKey" to ragManager.embeddingKey(embeddingConfig),
                        "editedAt" to now.toString(),
                        "indexMode" to ChatMemoryIndexPolicy.MANUAL_MODE
                    )
                ) ?: VectorChunk.create(
                    sourceType = ChunkSourceType.CHAT_MEMORY,
                    sourceId = sessionId,
                    content = normalizedContent,
                    embedding = embedding,
                    metadata = mapOf(
                        "sessionId" to sessionId,
                        "indexMode" to ChatMemoryIndexPolicy.MANUAL_MODE,
                        "role" to "MANUAL",
                        "embeddingKey" to ragManager.embeddingKey(embeddingConfig)
                    )
                )
                ChatBarApp.instance.ragRepository.saveChunks(listOf(chunk))
                loadRagMemoryChunks()
            }
            _ragMemoryStatus.value = if (chunkId == null) "RAG 块已创建。" else "RAG 块已更新。"
            true
        } catch (e: Exception) {
            _ragMemoryStatus.value = "保存失败：${e.message}"
            false
        } finally {
            _ragMemoryBusy.value = false
        }
    }

    suspend fun deleteRagMemoryChunk(chunkId: String): Boolean {
        if (_ragMemoryBusy.value) return false
        _ragMemoryBusy.value = true
        _ragMemoryStatus.value = "正在删除 RAG 块…"
        return try {
            replyRemovalCoordinator.withStoredReplyMemory {
                val existing = ChatBarApp.instance.ragRepository.getChunkById(chunkId)
                if (existing?.isChatMemoryForSession(sessionId) != true) {
                    error("目标 RAG 块不存在或不属于当前会话")
                }
                ChatBarApp.instance.ragRepository.deleteChunkById(chunkId)
                loadRagMemoryChunks()
            }
            _ragMemoryStatus.value = "RAG 块已删除。"
            true
        } catch (e: Exception) {
            _ragMemoryStatus.value = "删除失败：${e.message}"
            false
        } finally {
            _ragMemoryBusy.value = false
        }
    }

    suspend fun rebuildLegacyRagMemoryChunks(): Boolean {
        if (_ragMemoryBusy.value) return false
        _ragMemoryBusy.value = true
        _ragMemoryStatus.value = "正在读取已滑出上下文的原始T轮次…"
        return try {
            val repository = ChatBarApp.instance.ragRepository
            val revision = chatRepository.ragSourceRevision(sessionId)
            val allMessages = chatRepository.getMessages(sessionId)
            check(replyRemovalCoordinator.withCurrentRagSources(sessionId, revision) {
                repository.pruneChatMemory(
                    sessionId = sessionId,
                    liveMessageIds = allMessages.mapTo(mutableSetOf()) { it.id }
                )
            }) { "聊天记录已变化，请重新重建 RAG 索引" }
            val activeIds = contextWindowManager
                .getRecentMessages(allMessages, effectiveContextWindowSize())
                .mapTo(mutableSetOf()) { it.id }
            val renderContext = placeholderRenderContext()
            val renderedMessages = allMessages.renderWith(renderContext)
            val sourceMessages = allMessages.groupBy(ChatMessage::sourceTurnId)
            val turnsToRebuild = ChatMemoryIndexPolicy.buildIndexableTurns(
                messages = renderedMessages,
                activeMessageIds = activeIds
            )

            if (turnsToRebuild.isNotEmpty()) {
                val embeddingConfig = modelResolver.embeddingModel(settingsRepository.getAppSettings())
                    ?: error("当前配置层级没有可用向量模型")
                AiBackgroundWorkManager.run(sessionId) {
                    turnsToRebuild.forEachIndexed { index, turn ->
                        _ragMemoryStatus.value = "正在重建RAG索引 ${index + 1}/${turnsToRebuild.size}…"
                        check(indexTimelineTurnMemory(turn, embeddingConfig, revision, sourceMessages[turn.sourceTurnId])) {
                            "聊天记录已变化，请重新重建 RAG 索引"
                        }
                    }
                }
            }
            check(replyRemovalCoordinator.withCurrentRagSources(sessionId, revision) {
                repository.deleteObsoleteAutomaticChatMemory(
                    sessionId = sessionId,
                    keepChunkIds = turnsToRebuild.flatMapTo(mutableSetOf()) { turn ->
                        ChatMemoryIndexPolicy.contentsForIndex(turn).indices.map { chunkIndex ->
                            chatMemoryChunkId(sessionId, turn.identityKey, chunkIndex)
                        }
                    }
                )
            }) { "聊天记录已变化，请重新重建 RAG 索引" }
            loadRagMemoryChunks()
            _ragMemoryStatus.value = if (turnsToRebuild.isEmpty()) {
                "当前没有已滑出上下文、需要建立索引的T轮次。"
            } else {
                "RAG索引已按完整T轮次边界重建，超长轮次已自动分片。"
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (e: Exception) {
            _ragMemoryStatus.value = "重建失败：${e.message}"
            runCatching { loadRagMemoryChunks() }
            false
        } finally {
            _ragMemoryBusy.value = false
        }
    }

    fun clearRagMemoryStatus() {
        _ragMemoryStatus.value = null
    }

    private suspend fun loadRagMemoryChunks() {
        _ragMemoryChunks.value = ChatBarApp.instance.ragRepository
            .getAllChunksForSession(sessionId)
            .sortedByDescending { it.createdAt }
    }

    internal suspend fun loadNovelAiImageRegenerationDraft(
        messageId: String,
        imagePath: String
    ): NovelAiImageRegenerationDraft {
        val message = _messages.value.firstOrNull { it.id == messageId }
            ?: error("原图片消息不存在")
        val metadata = message.generatedImageMetadata.firstOrNull { it.imagePath == imagePath }
            ?: withContext(Dispatchers.IO) {
                com.example.chatbar.domain.image.NovelAiPngMetadataReader.read(imagePath)
            }
            ?: error("该图片不含可复用的 NovelAI 元数据")
        return metadata.toRegenerationDraft()
    }

    fun refreshLongTermMemory() {
        viewModelScope.launch {
            _longTermMemoryUiState.value = _longTermMemoryUiState.value.copy(loading = true, error = null)
            runCatching {
                val settings = settingsRepository.getAppSettings()
                _contextWindowSize.value = settings.defaultContextWindowSize.coerceAtLeast(0)
                longTermMemoryService.refreshForCurrentConditions(sessionId)
                loadLongTermMemoryUiState()
            }
                .onSuccess {
                    _longTermMemoryUiState.value = it
                    longTermMemoryAutoMaintenanceCoordinator.enqueue(
                        sessionId,
                        MemoryMaintenanceTrigger.SESSION_LOADED
                    )
                }
                .onFailure {
                    _longTermMemoryUiState.value = _longTermMemoryUiState.value.copy(
                        loading = false,
                        error = it.message ?: "长期记忆读取失败"
                    )
                }
        }
    }

    fun editMemoryNode(nodeId: String, bodyText: String) {
        viewModelScope.launch {
            val error = runCatching {
                longTermMemoryService.editNode(sessionId, nodeId, bodyText)
            }.exceptionOrNull()
            refreshMemoryAfterAction(error)
        }
    }

    suspend fun regenerateMemoryNodeCandidate(
        nodeId: String,
        onStreamingSummary: (String) -> Unit
    ): Result<String> = coroutineScope {
        val streamedSummaries = Channel<String>(Channel.UNLIMITED)
        val streamCollector = launch(Dispatchers.Main.immediate) {
            for (summary in streamedSummaries) onStreamingSummary(summary)
        }
        try {
            val current = chatRepository.getSession(sessionId) ?: error("会话不存在")
            val model = modelResolver.resolveChatModel(current.modelId) ?: error("对话模型未配置")
            Result.success(
                longTermMemoryService.regenerateNodeCandidate(sessionId, nodeId, model) { summary ->
                    streamedSummaries.trySend(summary)
                }
            )
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        } finally {
            streamedSummaries.close()
            streamCollector.join()
        }
    }

    fun editMemoryHead(head: MemoryHead) {
        viewModelScope.launch {
            val error = runCatching {
                longTermMemoryService.editHead(sessionId, head)
            }.exceptionOrNull()
            refreshMemoryAfterAction(error)
        }
    }

    fun restoreMemoryVersion(revisionId: String) {
        viewModelScope.launch {
            val error = runCatching {
                longTermMemoryService.restoreTierRevision(sessionId, revisionId)
            }.exceptionOrNull()
            refreshMemoryAfterAction(error)
        }
    }

    private suspend fun refreshMemoryAfterAction(actionError: Throwable?) {
        _session.value = chatRepository.getSession(sessionId)
        val loaded = runCatching { loadLongTermMemoryUiState() }
        _longTermMemoryUiState.value = loaded.getOrElse { loadError ->
            _longTermMemoryUiState.value.copy(
                loading = false,
                error = loadError.message ?: "长期记忆读取失败"
            )
        }.let { state ->
            if (actionError == null) state else state.copy(
                error = actionError.message ?: "长期记忆操作失败"
            )
        }
    }

    fun increaseMemoryLimit() {
        viewModelScope.launch {
            longTermMemoryService.increaseLimit(sessionId)
            _session.value = chatRepository.getSession(sessionId)
            refreshLongTermMemory()
        }
    }

    fun retryMemoryMaintenance() {
        if (memoryArchiveMaintenanceRunning) return
        memoryArchiveMaintenanceRunning = true
        _longTermMemoryUiState.update {
            it.copy(archiveMaintenanceRunning = true, error = null)
        }
        ChatBarApp.instance.longTermMemoryAutoMaintenanceCoordinator.enqueue(
            sessionId,
            MemoryMaintenanceTrigger.MANUAL,
            manual = true
        )
        viewModelScope.launch {
            kotlinx.coroutines.delay(500)
            memoryArchiveMaintenanceRunning = false
            refreshMemoryAfterAction(null)
        }
    }

    fun retryMemoryHead() {
        ChatBarApp.instance.longTermMemoryAutoMaintenanceCoordinator.enqueue(
            sessionId,
            MemoryMaintenanceTrigger.MANUAL,
            manual = true
        )
    }

    fun fullyRegenerateLongTermMemory() {
        if (!longTermMemoryAutoMaintenanceCoordinator.enqueueFullRegeneration(sessionId)) {
            _longTermMemoryUiState.update { current ->
                current.copy(error = "已有长期记忆补录或重建任务，请等待当前任务结束")
            }
        }
    }

    fun regenerateHeadFromCurrentMemory() {
        if (!longTermMemoryAutoMaintenanceCoordinator.enqueueHeadRegeneration(sessionId)) {
            _longTermMemoryUiState.update { current ->
                current.copy(error = "已有长期记忆补录或重建任务，请等待当前任务结束")
            }
        }
    }

    fun drainMemoryCompressionEvents() {
        viewModelScope.launch {
            longTermMemoryService.consumeCompressionEvents(sessionId).forEach { event ->
                val message = when (event.kind) {
                    MemoryCompressionKind.EPISODE_TO_ARC ->
                        "近期流程已有 ${event.consumedCount} 条压缩到事件总结"
                    MemoryCompressionKind.ARC_TO_ERA ->
                        "事件总结已有 ${event.consumedCount} 条压缩到故事进程"
                    MemoryCompressionKind.ERA_TO_ERA ->
                        "故事进程已有 ${event.consumedCount} 条进一步压缩为 1 条故事进程"
                }
                _memoryCompressionEvents.emit(message)
            }
        }
    }

    fun pauseMemoryUpdates() {
        viewModelScope.launch {
            longTermMemoryService.pauseBackfill(sessionId)
            _session.value = chatRepository.getSession(sessionId)
            refreshLongTermMemory()
        }
    }

    fun abortFullRegeneration() {
        viewModelScope.launch {
            runCatching { longTermMemoryService.abortFullRegeneration(sessionId) }
                .onFailure { error ->
                    _longTermMemoryUiState.update { current ->
                        current.copy(error = error.message)
                    }
                }
            _session.value = chatRepository.getSession(sessionId)
            refreshLongTermMemory()
        }
    }

    fun repairChangedMemorySources() {
        val currentState = _longTermMemoryUiState.value
        _longTermMemoryUiState.value = currentState.copy(
            memoryState = currentState.memoryState?.copy(
                sourceRepair = currentState.memoryState.sourceRepair.copy(
                    status = MemorySourceRepairStatus.RUNNING,
                    error = null
                )
            )
        )
        memorySourceRepairProgress = null
        longTermMemoryAutoMaintenanceCoordinator.enqueueSourceRepair(sessionId)
    }

    fun pauseChangedMemorySourceRepair() {
        viewModelScope.launch {
            longTermMemoryService.pauseSourceRepair(sessionId)
            refreshLongTermMemory()
        }
    }

    fun loadMoreMemoryHistory(tier: MemoryTier) {
        memoryHistoryLimits.compute(tier) { _, current ->
            (current ?: MEMORY_HISTORY_PAGE_SIZE) + MEMORY_HISTORY_PAGE_SIZE
        }
        refreshLongTermMemory()
    }

    fun resolveMemoryCompressionDecision(expand: Boolean) {
        if (memoryCompressionDecisionResolving) return
        memoryCompressionDecisionResolving = true
        _longTermMemoryUiState.update { current ->
            current.copy(
                memoryState = current.memoryState?.copy(pendingDecision = null),
                error = null
            )
        }
        viewModelScope.launch {
            try {
                val result = runCatching {
                    longTermMemoryService.resolveCompressionDecision(
                        sessionId = sessionId,
                        expand = expand
                    )
                }
                result.getOrNull()?.let { continuation ->
                    longTermMemoryAutoMaintenanceCoordinator
                        .enqueueCompressionDecisionContinuation(sessionId, continuation)
                }
                refreshMemoryAfterAction(result.exceptionOrNull())
            } finally {
                memoryCompressionDecisionResolving = false
            }
        }
    }

    fun rebuildMemoryFromOriginal() = launchMemoryBackfill()

    private fun launchMemoryBackfill() {
        val currentState = _longTermMemoryUiState.value
        _longTermMemoryUiState.value = currentState.copy(
            error = null
        )
        longTermMemoryAutoMaintenanceCoordinator.enqueueBackfill(sessionId)
    }

    private fun observeMemoryBackfillProgress() {
        viewModelScope.launch {
            var observedRunningTask = false
            longTermMemoryAutoMaintenanceCoordinator.backfillProgress.collect { progressBySession ->
                val progress = progressBySession[sessionId]
                if (progress != null) {
                    observedRunningTask = true
                    memoryBackfillProgress = progress
                    _longTermMemoryUiState.update { current ->
                        current.copy(
                            backfillProgress = progress,
                            memoryState = if (progress.phase == MemoryBackfillPhase.WAITING_FOR_ARCHIVE) {
                                current.memoryState
                            } else {
                                current.memoryState?.copy(
                                    backfill = current.memoryState.backfill.copy(
                                        status = MemoryBackfillStatus.RUNNING,
                                        error = null
                                    )
                                )
                            }
                        )
                    }
                } else if (observedRunningTask) {
                    observedRunningTask = false
                    memoryBackfillProgress = null
                    refreshMemoryAfterAction(null)
                }
            }
        }
    }

    private fun observeMemoryManualMaintenance() {
        viewModelScope.launch {
            var observedTask = false
            longTermMemoryAutoMaintenanceCoordinator.manualMaintenance.collect { tasks ->
                val task = tasks[sessionId]
                memoryManualMaintenance = task
                if (task != null) {
                    observedTask = true
                    _longTermMemoryUiState.update { current ->
                        current.copy(manualMaintenance = task, error = null)
                    }
                } else if (observedTask) {
                    observedTask = false
                    refreshMemoryAfterAction(null)
                }
            }
        }
    }

    private suspend fun loadLongTermMemoryUiState(): LongTermMemoryUiState {
        val view = longTermMemoryService.promptView(sessionId)
        val state = longTermMemoryService.currentState(sessionId) ?: error("当前记忆状态不存在")
        val nodes = longTermMemoryService.activeNodes(sessionId)
        val backfillEstimate = longTermMemoryService.estimateBackfill(sessionId)
        val episodeTarget = settingsRepository.getAppSettings().episodeMaxSourceTurns.coerceIn(1, 6)
        fun rangeLabel(sourceTurnIds: List<String>): String {
            val range = MemoryTimelinePolicy.range(sourceTurnIds, state.timeline)
            return if (range == null) "T?" else "T${range.startT}-T${range.endT}"
        }
        val historyHasMore = mutableMapOf<MemoryTier, Boolean>()
        val versionsByTier = listOf(MemoryTier.EPISODE, MemoryTier.ARC, MemoryTier.ERA)
            .associateWith { tier ->
                val limit = memoryHistoryLimits[tier] ?: MEMORY_HISTORY_PAGE_SIZE
                val history = longTermMemoryService.history(sessionId, tier, limit + 1)
                historyHasMore[tier] = history.size > limit
                history.take(limit).map { revision ->
                    val after = longTermMemoryService.revisionNodes(revision.id)
                    val before = revision.parentRevisionId
                        ?.let { longTermMemoryService.revisionNodes(it) }
                        .orEmpty()
                    fun key(node: MemoryNode): String = node.sourceTurnIds.joinToString("\u001F")
                    val beforeByRange = before.associateBy(::key)
                    val afterByRange = after.associateBy(::key)
                    val diffs = (beforeByRange.keys + afterByRange.keys).distinct().mapNotNull { key ->
                        val old = beforeByRange[key]
                        val new = afterByRange[key]
                        if (old?.body == new?.body && old?.id == new?.id) return@mapNotNull null
                        MemoryNodeDiffUi(
                            label = rangeLabel((new ?: old)?.sourceTurnIds.orEmpty()),
                            before = old?.body,
                            after = new?.body
                        )
                    }
                    MemoryVersionUi(
                        revision = revision,
                        diffs = diffs,
                        isCurrent = state.page(tier).currentRevisionId == revision.id,
                        affectedRangeLabel = rangeLabel(revision.affectedSourceTurnIds),
                        restoreBeforeRevisionId = revision.parentRevisionId
                    )
                }
            }
        var displayedState = if (
            memoryBackfillProgress == null ||
            memoryBackfillProgress?.phase == MemoryBackfillPhase.WAITING_FOR_ARCHIVE
        ) state else {
            state.copy(
                backfill = state.backfill.copy(
                    status = MemoryBackfillStatus.RUNNING,
                    error = null
                )
            )
        }
        if (memorySourceRepairProgress != null) {
            displayedState = displayedState.copy(
                sourceRepair = displayedState.sourceRepair.copy(
                    status = MemorySourceRepairStatus.RUNNING,
                    error = null
                )
            )
        }
        return LongTermMemoryUiState(
            nodes = nodes,
            head = state.head,
            memoryState = displayedState,
            versionsByTier = versionsByTier,
            historyHasMoreByTier = historyHasMore,
            preview = view.fullText,
            effectiveBudgetChars = view.effectiveBudgetChars,
            usedArchiveChars = view.usedArchiveChars,
            backfillEstimate = backfillEstimate,
            backfillProgress = memoryBackfillProgress,
            sourceRepairProgress = memorySourceRepairProgress,
            headPresent = view.headPresent,
            headInitializationPending = view.headInitializationPending,
            headMaintenanceState = view.headMaintenanceState,
            warnings = view.warnings.map { it.message },
            archiveMaintenanceRunning = memoryArchiveMaintenanceRunning,
            manualMaintenance = memoryManualMaintenance,
            episodeTargetSourceTurns = episodeTarget,
            trailingPendingSourceTurns = MemoryEpisodeBatchPolicy.trailingWaitCount(
                state.pendingSourceTurnIds.size,
                episodeTarget
            ),
            loading = false
        )
    }

    internal fun regenerateNovelAiImage(
        messageId: String,
        imagePath: String,
        draft: NovelAiImageRegenerationDraft,
        batchSize: Int = 1
    ) {
        if (
            _messages.value.none { it.id == messageId } ||
            draft.baseCaption.isBlank() ||
            batchSize !in 1..NOVEL_AI_MAX_BATCH_SIZE
        ) return
        val taskId = UUID.randomUUID().toString()
        imageGenerationRegenerationSources[taskId] = messageId to imagePath
        startNovelAiImageGeneration(
            taskId = taskId,
            anchorMessageId = messageId,
            promptOverride = draft.toPromptPlan(),
            imageSizeOverride = draft.imageSize(),
            batchSize = batchSize
        )
    }

    fun regenerateNovelAiImage(messageId: String, imagePath: String) {
        if (_messages.value.none { it.id == messageId }) return
        val taskId = UUID.randomUUID().toString()
        imageGenerationRegenerationSources[taskId] = messageId to imagePath
        loadNovelAiRegeneration(taskId, messageId, imagePath)
    }

    private fun loadNovelAiRegeneration(
        taskId: String,
        messageId: String,
        imagePath: String,
        batchSize: Int = 1
    ) {
        putImageGeneration(
            ImageGenerationState(
                taskId = taskId,
                anchorMessageId = messageId,
                phase = ImageGenerationPhase.QUEUED,
                batchSize = batchSize
            )
        )
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val message = _messages.value.firstOrNull { it.id == messageId }
            if (message == null) {
                updateImageGeneration(taskId) {
                    it.copy(phase = ImageGenerationPhase.FAILED, error = "原图片消息不存在")
                }
                return@launch
            }
            val metadata = try {
                message.generatedImageMetadata.firstOrNull { it.imagePath == imagePath }
                    ?: withContext(Dispatchers.IO) {
                        com.example.chatbar.domain.image.NovelAiPngMetadataReader.read(imagePath)
                    }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                updateImageGeneration(taskId) {
                    it.copy(
                        phase = ImageGenerationPhase.FAILED,
                        error = "读取图片元数据失败：${error.message ?: "未知错误"}"
                    )
                }
                return@launch
            }
            if (metadata == null) {
                updateImageGeneration(taskId) {
                    it.copy(
                        phase = ImageGenerationPhase.FAILED,
                        error = "该图片不含可复用的 NovelAI 元数据"
                    )
                }
                return@launch
            }
            val prompt = metadata.toRegenerationDraft().toPromptPlan()
            startNovelAiImageGeneration(
                taskId = taskId,
                anchorMessageId = messageId,
                promptOverride = prompt,
                imageSizeOverride = NovelAiImageSize(metadata.width, metadata.height, "复用原图尺寸"),
                batchSize = batchSize
            )
        }
        imageGenerationJobs[taskId] = job
        job.invokeOnCompletion { error ->
            imageGenerationJobs.remove(taskId, job)
            if (error != null && error !is CancellationException) {
                updateImageGeneration(taskId) { state ->
                    if (state.isTerminal) state else state.copy(
                        phase = ImageGenerationPhase.FAILED,
                        error = "生图任务异常结束：${error.message ?: "未知错误"}"
                    )
                }
            }
        }
        job.start()
    }

    private fun startNovelAiImageGeneration(
        taskId: String,
        anchorMessageId: String,
        imageContentHint: String = "",
        imagePromptPreference: String? = null,
        persistPreference: Boolean = false,
        promptOverride: NovelAiPromptPlan? = null,
        imageSizeOverride: NovelAiImageSize? = null,
        batchSize: Int = 1
    ) {
        require(batchSize in 1..NOVEL_AI_MAX_BATCH_SIZE)
        if (promptOverride == null) {
            imageGenerationPromptCheckpoints.remove(taskId)
            imageGenerationCompletedImageCheckpoints.remove(taskId)
        } else if (imageSizeOverride != null) {
            imageGenerationPromptCheckpoints[taskId] = promptOverride to imageSizeOverride
            if (imageGenerationCompletedImageCheckpoints[taskId]?.size != batchSize) {
                imageGenerationCompletedImageCheckpoints.remove(taskId)
            }
        }
        val initialPreference = imagePromptPreference ?: _session.value?.imagePromptPreference.orEmpty()
        if (persistPreference) persistImagePromptPreference(initialPreference)
        putImageGeneration(ImageGenerationState(
            taskId = taskId,
            anchorMessageId = anchorMessageId,
            phase = ImageGenerationPhase.QUEUED,
            imageContentHint = imageContentHint,
            finalPromptRequirement = initialPreference,
            batchSize = batchSize
        ))
        val job = ChatBarApp.instance.applicationScope.launch(start = CoroutineStart.LAZY) {
            GlobalImageGenerationConcurrencyGate.instance.run generationPermit@ {
            updateImageGeneration(taskId) {
                it.copy(
                    phase = if (promptOverride == null) {
                        ImageGenerationPhase.DESIGNING
                    } else {
                        ImageGenerationPhase.GENERATING
                    },
                    error = null
                )
            }
            val token = novelAiCredentials.load()
            val currentSession = chatRepository.getSession(sessionId)
            val finalPromptRequirement = initialPreference
            val card = currentSession?.let { characterRepository.getById(it.characterCardId) }
            val settings = settingsRepository.getAppSettings()
            val targetImageModel = currentSession?.resolvedNovelAiImageModel(
                characterDefault = card?.defaultNovelAiImageModel,
                globalDefault = settings.novelAiImageModel
            ) ?: card?.defaultNovelAiImageModel ?: settings.novelAiImageModel
            val model = currentSession?.let { modelResolver.resolveImageModel(it.imageModelId, settings) }
            val modelUsable = model?.hasConfiguredAuthentication(settings) == true
            val imageRatioError = NovelAiImageSizePolicy.validationError(settings.novelAiImageAspectRatio)
            val globalPlayerForImage = settingsRepository.getPlayerSetting()
            val globalPlayerName = globalPlayerForImage.playerName.takeIf { it.isNotBlank() }
            val playerName = currentSession?.playerName?.takeIf { it.isNotBlank() } ?: globalPlayerName
            if (token == null || (promptOverride == null && (card == null || !modelUsable))) {
                val missing = mutableListOf<String>()
                if (token == null) missing.add("NovelAI Token")
                if (promptOverride == null && card == null) missing.add("角色卡")
                if (promptOverride == null && !modelUsable) missing.add("默认生图模型/API Key")
                updateImageGeneration(taskId) {
                    it.copy(
                        phase = ImageGenerationPhase.FAILED,
                        error = "缺少配置：${missing.joinToString("、")} 不可用，无法生图"
                    )
                }
                return@generationPermit
            }
            if (promptOverride == null && imageRatioError != null) {
                updateImageGeneration(taskId) {
                    it.copy(phase = ImageGenerationPhase.FAILED, error = imageRatioError)
                }
                return@generationPermit
            }
            try {
                AiBackgroundWorkManager.run(sessionId) {
                val playerIdentity = if (promptOverride == null && card != null) {
                    com.example.chatbar.domain.image.PlayerImageIdentityPolicy.resolve(
                        com.example.chatbar.domain.chat.PlayerConfigurationPolicy.imageProfile(currentSession, globalPlayerForImage),
                        card, playerName,
                    )
                } else null
                val prompt = promptOverride ?: novelAiPromptDesigner.design(
                    chatRepository.getInitialMessagePage(sessionId, anchorMessageId).messages,
                    anchorMessageId,
                    card!!,
                    model!!,
                    playerName = playerName,
                    sessionId = sessionId,
                    imageContentHint = imageContentHint,
                    finalPromptRequirement = finalPromptRequirement,
                    targetImageModel = targetImageModel,
                    naturalLanguageMode = currentSession?.novelAiNaturalLanguageMode == true &&
                        targetImageModel == NovelAiImageModel.V5_FULL,
                    playerIdentity = playerIdentity
                ) { draft ->
                    val current = imageGenerationState(taskId)
                    if (current?.phase == ImageGenerationPhase.DESIGNING) {
                        updateImageGeneration(taskId) { it.copy(promptDraft = draft) }
                    }
                }
                val imageSize = imageSizeOverride
                    ?: NovelAiImageSizePolicy.resolve(settings.novelAiImageAspectRatio, prompt.sizePreset)
                imageGenerationPromptCheckpoints[taskId] = prompt to imageSize
                imageGenerationCompletedImageCheckpoints[taskId]?.let { completedImages ->
                    saveNovelAiImageResult(taskId, anchorMessageId, prompt, imageSize, completedImages)
                    return@run
                }
                val seed = novelAiImageService.newSeed()
                val generationSettings = NovelAiGenerationSettings.legacy(
                    seed = seed,
                    count = batchSize,
                    model = targetImageModel
                ).let { card?.defaultImageGenerationSettings?.applyTo(it) ?: it }
                val requestBody = novelAiImageService.buildRequestBody(prompt, imageSize, generationSettings)
                com.example.chatbar.utils.DebugLogManager.recordCompleted(
                    sessionId = sessionId,
                    modelName = "NovelAI Diffusion ${generationSettings.model.displayName}",
                    apiUrl = "https://image.novelai.net/ai/generate-image-stream",
                    requestBodyJson = requestBody,
                    rawAiOutput = debugPrompt(prompt, imageSize)
                )
                updateImageGeneration(taskId) {
                    it.copy(phase = ImageGenerationPhase.GENERATING, error = null)
                }
                var attempt = 0
                var retry = true
                var rateLimitRetries = 0
                while (retry && attempt < 3) {
                    attempt++
                    retry = false
                    val currentSeed = if (attempt == 1) seed else novelAiImageService.newSeed()
                    try {
                        val finalImages = mutableListOf<ByteArray>()
                        var streamError: String? = null
                        novelAiImageService.generate(
                            token = token,
                            prompt = prompt,
                            imageSize = imageSize,
                            settings = generationSettings.copy(seed = currentSeed.toLong()),
                            maxRateLimitRetries = 10 - rateLimitRetries,
                            onRateLimitRetry = { _, delayMs ->
                                rateLimitRetries++
                                android.util.Log.w("ChatViewModel", "NovelAI HTTP 429：重试 $rateLimitRetries/10，等待 ${delayMs}ms")
                            }
                        ).collect { event ->
                            when (event) {
                                is NovelAiImageEvent.Intermediate -> {
                                    updateImageGeneration(taskId) {
                                        it.copy(
                                            phase = ImageGenerationPhase.STREAMING,
                                            previewImage = event.image,
                                            progress = ((finalImages.size + event.progress) / batchSize)
                                                .coerceIn(0f, 1f),
                                            error = null
                                        )
                                    }
                                }
                                is NovelAiImageEvent.Final -> {
                                    finalImages += event.image
                                    updateImageGeneration(taskId) {
                                        it.copy(
                                            phase = ImageGenerationPhase.STREAMING,
                                            previewImage = event.image,
                                            progress = (finalImages.size / batchSize.toFloat()).coerceIn(0f, 1f),
                                            error = null
                                        )
                                    }
                                }
                                is NovelAiImageEvent.Error -> {
                                    streamError = event.message
                                }
                            }
                        }
                        when {
                            streamError != null && isRetryableError(streamError) && attempt < 3 -> {
                                retry = true
                                updateImageGeneration(taskId) {
                                    it.copy(phase = ImageGenerationPhase.GENERATING, error = null)
                                }
                            }
                            streamError != null -> updateImageGeneration(taskId) {
                                it.copy(phase = ImageGenerationPhase.FAILED, error = streamError)
                            }
                            finalImages.size != batchSize -> updateImageGeneration(taskId) {
                                it.copy(
                                    phase = ImageGenerationPhase.FAILED,
                                    error = "NovelAI 批量生图返回数量异常：请求 $batchSize 张，收到 ${finalImages.size} 张"
                                )
                            }
                            else -> {
                                val completedImages = finalImages.toList()
                                imageGenerationCompletedImageCheckpoints[taskId] = completedImages
                                saveNovelAiImageResult(
                                    taskId,
                                    anchorMessageId,
                                    prompt,
                                    imageSize,
                                    completedImages
                                )
                            }
                        }
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        if (isRetryableError(error.message) && attempt < 3) {
                            retry = true
                            updateImageGeneration(taskId) {
                                it.copy(phase = ImageGenerationPhase.GENERATING, error = null)
                            }
                        } else {
                            updateImageGeneration(taskId) {
                                it.copy(
                                    phase = ImageGenerationPhase.FAILED,
                                    error = "生图或保存失败 (第${attempt}次尝试): ${error.message ?: "未知错误"}"
                                )
                            }
                        }
                    }
                }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                updateImageGeneration(taskId) {
                    it.copy(
                        phase = ImageGenerationPhase.FAILED,
                        error = if (promptOverride == null) {
                            "生图失败 (提示设计阶段): ${error.message ?: "未知错误"}"
                        } else {
                            "生图失败 (复用图片元数据): ${error.message ?: "未知错误"}"
                        }
                    )
                }
            }
            }
        }
        imageGenerationJobs[taskId] = job
        job.invokeOnCompletion { error ->
            imageGenerationJobs.remove(taskId, job)
            if (error != null && error !is CancellationException) {
                updateImageGeneration(taskId) { state ->
                    if (state.isTerminal) state else state.copy(
                        phase = ImageGenerationPhase.FAILED,
                        error = "生图任务异常结束：${error.message ?: "未知错误"}"
                    )
                }
            }
        }
        job.start()
    }

    private suspend fun saveNovelAiImageResult(
        taskId: String,
        anchorMessageId: String,
        prompt: NovelAiPromptPlan,
        imageSize: NovelAiImageSize,
        images: List<ByteArray>
    ) {
        require(images.isNotEmpty()) { "没有可保存的 NovelAI 图片" }
        updateImageGeneration(taskId) {
            it.copy(
                phase = ImageGenerationPhase.SAVING,
                previewImage = images.last(),
                progress = 1f,
                error = null
            )
        }
        val paths = withContext(Dispatchers.IO) {
            val saved = mutableListOf<String>()
            try {
                images.forEach { image -> saved += novelAiImageStorage.save(sessionId, image) }
                saved.toList()
            } catch (error: Throwable) {
                saved.forEach { path -> novelAiImageStorage.deleteIfOwned(path) }
                throw error
            }
        }
        try {
            chatRepository.addMessageAfter(
                ChatMessage.create(
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = "",
                    images = paths,
                    generatedImageMetadata = paths.map { path ->
                        prompt.toGeneratedImageMetadata(path, imageSize)
                    },
                    generatedFromMessageId = anchorMessageId
                ),
                anchorMessageId
            )
        } catch (error: Throwable) {
            withContext(Dispatchers.IO) {
                paths.forEach { path -> novelAiImageStorage.deleteIfOwned(path) }
            }
            throw error
        }
        refreshMessages()
        removeImageGeneration(taskId)
    }

    private fun debugPrompt(prompt: NovelAiPromptPlan, imageSize: NovelAiImageSize): String = buildString {
        appendLine("Size: ${imageSize.label} (${imageSize.width}x${imageSize.height})")
        appendLine("Base: ${prompt.baseCaption}")
        prompt.characterCaptions.forEachIndexed { index, caption ->
            appendLine("Character ${index + 1}: ${caption.prompt}")
        }
    }

    private fun isRetryableError(message: String?): Boolean {
        val msg = message?.lowercase(Locale.ROOT) ?: return false
        // HTTP rate limits belong to the service budget, even if the body mentions a network error.
        if (msg.contains("http 429")) return false
        return listOf("connection", "timeout", "closed", "eof", "reset", "refused", "unreachable", "network", "socket")
            .any { msg.contains(it) }
    }

    fun dismissNovelAiImageGeneration(taskId: String) {
        val current = imageGenerationState(taskId)?.takeIf { it.isTerminal } ?: return
        imageGenerationJobs.remove(taskId)?.cancel(CancellationException("用户关闭生图任务"))
        removeImageGeneration(current.taskId)
    }

    fun cancelNovelAiImageGeneration(taskId: String) {
        val current = imageGenerationState(taskId)?.takeIf { it.isCancellable } ?: return
        putImageGeneration(current.copy(phase = ImageGenerationPhase.CANCELLED, error = null))
        imageGenerationJobs[taskId]?.cancel(CancellationException("用户停止生图"))
    }

    fun dismissBatteryOptimizationHint() {
        _showBatteryOptimizationHint.value = false
        ChatBarApp.batteryOptimizationHintShown = true
    }

    private fun checkBatteryOptimization() {
        if (ChatBarApp.batteryOptimizationHintShown) return
        val ctx = ChatBarApp.instance
        val powerManager = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!powerManager.isIgnoringBatteryOptimizations(ctx.packageName)) {
            _showBatteryOptimizationHint.value = true
        }
    }

    private fun startStreamingForegroundWork() {
        AiBackgroundWorkManager.start(sessionId)
        checkBatteryOptimization()
    }

    private fun stopStreamingForegroundWork() {
        AiBackgroundWorkManager.finish()
    }

    private suspend fun effectiveContextWindowSize(): Int {
        val settings = settingsRepository.getAppSettings()
        val size = settings.defaultContextWindowSize.coerceAtLeast(0)
        _contextWindowSize.value = size
        return size
    }

    private fun effectiveContextWindowSize(session: ChatSession?, settings: AppSettings): Int {
        val size = settings.defaultContextWindowSize.coerceAtLeast(0)
        _contextWindowSize.value = size
        return size
    }

    private suspend fun buildWorldBookPrompt(
        card: CharacterCard,
        session: ChatSession,
        previousTimed: Map<String, com.example.chatbar.data.local.entity.TimedEffectState>,
        excludedMessageId: String?,
        transientUserMessage: ChatMessage?,
        scanContext: com.example.chatbar.domain.worldbook.WorldBookScanContext,
        debugLogs: MutableList<String>,
        stableSeed: Long? = null,
        stableTimestampMillis: Long? = null
    ): Triple<String?, Map<String, String>, Map<String, com.example.chatbar.data.local.entity.TimedEffectState>> {
        val engine = ChatBarApp.instance.worldBookEngine
        val worldBooks = mutableListOf<com.example.chatbar.data.local.entity.WorldBook>()

        card.characterBook?.let { worldBooks += it }
        card.boundWorldBookId?.let { id ->
            worldBookRepository.getById(id)?.let { worldBooks += it }
        }
        card.worldBookIds.forEach { id ->
            worldBookRepository.getById(id)?.let { worldBooks += it }
        }
        session.extraWorldBookIds.forEach { id ->
            worldBookRepository.getById(id)?.let { worldBooks += it }
        }
        // 明确绑定的独立书优先于同 ID 的内嵌旧副本；书的首次出现顺序不变。
        val orderedWorldBooks = worldBooks.map { book ->
            worldBooks.last { it.id == book.id }
        }.distinctBy { it.id }

        if (orderedWorldBooks.isEmpty()) {
            debugLogs.add("世界书：当前角色和会话未绑定世界书。")
            return Triple(null, emptyMap(), emptyMap())
        }
        val scanDepth = orderedWorldBooks.maxOf { book ->
            maxOf(book.scanDepth, book.entries.filter { it.enabled }.maxOfOrNull {
                it.scanDepth ?: book.scanDepth
            } ?: 0)
        }.coerceAtLeast(0)
        val (storedMessageCount, storedMessages) = chatRepository.getWorldBookScanSnapshot(
            sessionId = session.id,
            scanDepth = scanDepth,
            excludedMessageId = excludedMessageId
        )
        val messages = storedMessages + listOfNotNull(transientUserMessage)
        val messageCount = storedMessageCount + if (transientUserMessage != null) 1 else 0
        debugLogs.add("世界书：扫描最近 $scanDepth 条，实际载入 ${messages.size} 条，计时消息数 $messageCount。")
        orderedWorldBooks.forEach { book ->
            debugLogs.add("世界书来源：${book.name} [${book.id}]，版本 ${book.updatedAt}，词条 ${book.entries.size}。")
        }

        val tokens = mutableSetOf(card.name.lowercase())
        card.characters.mapTo(tokens) { it.name.lowercase() }
        if (card.editMode == com.example.chatbar.data.local.entity.CharacterEditMode.FREEFORM) {
            Regex("【角色名称】\\s*\\n?\\s*(\\S+)").findAll(card.freeformCharacterText)
                .mapTo(tokens) { it.groupValues[1].lowercase().trim() }
        }

        val timedStates = previousTimed.mapValues { (_, v) ->
            WorldBookEngine.TimedState(v.entryId, v.stickyUntil, v.cooldownUntil)
        }
        fun timedKey(bookId: String, entryId: String) = "$bookId::$entryId"
        val bookTimedStates = orderedWorldBooks.associate { book ->
            book.id to book.entries.mapNotNull { entry ->
                (timedStates[timedKey(book.id, entry.id)] ?: timedStates[entry.id])
                    ?.let { entry.id to it }
            }.toMap()
        }
        val activated = engine.evaluateAll(orderedWorldBooks, messages,
            messageCount = messageCount, characterTokens = tokens, timedStates = bookTimedStates,
            debugLog = { debugLogs.add(it) }, scanContext = scanContext)
        val before = activated.filter { it.entry.position == com.example.chatbar.data.local.entity.WorldBookPosition.BEFORE_CHAR }
        val after = activated.filter { it.entry.position == com.example.chatbar.data.local.entity.WorldBookPosition.AFTER_CHAR }
        val allEntries = before + after
        val outlets = engine.collectOutlets(activated)

        val prompt = if (allEntries.isEmpty()) null else {
            val globalPlayerName = ChatBarApp.instance.settingsRepository.getPlayerSetting()
                .playerName
                .takeIf { it.isNotBlank() }
            val playerName = session.playerName?.takeIf { it.isNotBlank() } ?: globalPlayerName
            engine.buildWorldBookPrompt(
                activated = allEntries,
                characterName = card.effectiveBotName,
                playerName = playerName,
                stableSeed = stableSeed,
                stableTimestampMillis = stableTimestampMillis
            )
        }

        // Compute new timed states from activated entries
        val newTimed = orderedWorldBooks.flatMap { book ->
            engine.computeTimedStates(
                bookTimedStates[book.id].orEmpty(),
                activated.filter { it.sourceBookId == book.id }.map { it.entry.id }.toSet(),
                book.entries.associateBy { it.id },
                messageCount
            ).map { (entryId, v) ->
                timedKey(book.id, entryId) to com.example.chatbar.data.local.entity.TimedEffectState(
                    entryId, v.stickyUntil, v.cooldownUntil
                )
            }
        }.toMap()

        return Triple(prompt, outlets, newTimed)
    }

    /**
     * 发送文本及图片
     */
    fun sendMessage(content: String, imagePaths: List<String> = emptyList()): Boolean {
        if (_saveSlotOperation.value.busy) return false
        if (_isArchived.value || !_isModelUsable.value || _isResponding.value) return false
        val isBlank = content.isBlank() && imagePaths.isEmpty()
        val effectiveContent = if (isBlank) PromptTemplates.continueGenerationUserPrompt() else content
        if (!isBlank && _draftInput.value.isNotEmpty()) updateDraftInput("")
        sendMessageInternal(
            content = effectiveContent,
            requestNarrativeMode = snapshotNarrativeMode(),
            outlineSnapshot = snapshotStoryOutline(),
            imagePaths = imagePaths,
            persistUserMessage = !isBlank,
            resumeLatestUser = isBlank
        )
        return true
    }

    fun cancelResponseGeneration() {
        if (!_isResponding.value) return
        activeFormatRepairJob?.let { repairJob ->
            formatRepairStopRequested = true
            repairJob.cancel(CancellationException("用户停止格式修复"))
            return
        }
        ChatBarApp.instance.streamingStopRequested.value = true
        responseJob?.cancel(UserStoppedResponseGenerationException())
    }

    fun repairMessageFormat(messageId: String) {
        if (_isResponding.value || saveSlotOperationJob?.isActive == true) return
        _isResponding.value = true
        val job = viewModelScope.launch {
            try {
                val timelineRevision = chatRepository.messageTimelineRevision(sessionId)
                val message = chatRepository.getMessage(messageId, sessionId) ?: return@launch
                if (message.role != MessageRole.ASSISTANT) return@launch
                performMessageFormatRepair(message, automatic = false, timelineRevision = timelineRevision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _messageActionError.value = error.message ?: "保存格式修复结果失败"
            } finally {
                _messageFormatRepairState.value = null
                _isResponding.value = false
            }
        }
        manualFormatRepairJob = job
        job.invokeOnCompletion {
            if (manualFormatRepairJob == job) manualFormatRepairJob = null
        }
    }

    private val _messageActionError = MutableStateFlow<String?>(null)
    val messageActionError = _messageActionError.asStateFlow()
    fun clearMessageActionError() { _messageActionError.value = null }

    private val _deletionFailure = MutableStateFlow<OperationDiagnostic?>(null)
    internal val deletionFailure = _deletionFailure.asStateFlow()
    internal fun clearDeletionFailure() { _deletionFailure.value = null }

    private val _deletionNotices = MutableSharedFlow<String>(extraBufferCapacity = 1)
    internal val deletionNotices = _deletionNotices.asSharedFlow()

    private fun showDeletionConflict() {
        refreshMessages()
        _deletionNotices.tryEmit("消息已变化，删除已取消")
    }

    private suspend fun <T> commitDeletion(title: String, operation: suspend () -> T): T? = try {
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO + NonCancellable) { operation() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ReplyRemovalConflict) {
        showDeletionConflict()
        null
    } catch (error: Exception) {
        _deletionFailure.value = CrashReportManager.createOperationDiagnostic(title, error)
        null
    }

    fun restoreMessageFormatOriginal(messageId: String, shown: ChatMessage? = null) =
        toggleFormatRepair(messageId, shown, redo = false)
    fun redoMessageFormatRepair(messageId: String, shown: ChatMessage? = null) =
        toggleFormatRepair(messageId, shown, redo = true)

    private fun toggleFormatRepair(messageId: String, shown: ChatMessage?, redo: Boolean) {
        if (_isResponding.value || _saveSlotOperation.value.busy) return
        viewModelScope.launch {
            try {
                val timelineRevision = chatRepository.messageTimelineRevision(sessionId)
                val message = chatRepository.getMessage(messageId, sessionId) ?: return@launch
                check(shown == null || message == shown) { "消息已变化，请重新操作" }
                val changed = (if (redo) MessageFormatRepairPolicy.redoRepair(message)
                    else MessageFormatRepairPolicy.restoreOriginal(message)) ?: return@launch
                longTermMemoryService.preserveActionProjectionBeforeMutation(message, changed)
                val persisted = checkNotNull(chatRepository.updateMessageIfUnchanged(message, changed, timelineRevision)) {
                    "消息已变化，请重新操作"
                }
                replaceMessagesFromRepository()
                refreshMemoryAfterMessageEdit(persisted)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _messageActionError.value = error.message ?: "保存失败" }
        }
    }

    fun deleteMessageAlternative(messageId: String, versionId: String) =
        deleteMessageAlternative(messageId, versionId, _messages.value.firstOrNull { it.id == messageId })

    fun deleteMessageAlternative(expected: ChatMessage, versionId: String) =
        deleteMessageAlternative(expected.id, versionId, expected)

    private fun deleteMessageAlternative(messageId: String, versionId: String, expected: ChatMessage?) {
        if (_isResponding.value) return
        viewModelScope.launch {
            val message = commitDeletion("删除备选失败") {
                chatRepository.getMessageForDeletion(messageId, sessionId)
            }
            if (message == null || MessageAlternativeVersionPolicy.versions(message).none { it.id == versionId }) {
                refreshMessages()
                return@launch
            }
            if (expected != message) {
                showDeletionConflict()
                return@launch
            }
            val changed = MessageAlternativeVersionPolicy.remove(message, versionId)
            if (changed == null) {
                deleteMessage(messageId, message)
            } else {
                commitReplyAlternativeRemoval(message, versionId, changed)
            }
        }
    }

    private suspend fun commitReplyAlternativeRemoval(
        message: ChatMessage,
        versionId: String,
        changed: ChatMessage
    ) {
        val commit = commitDeletion("删除备选失败") {
            longTermMemoryService.preserveActionProjectionBeforeMutation(message, changed)
            replyRemovalCoordinator.remove(message, changed, versionId).also {
                fishAudioCoordinator.cancelForMessage(sessionId, message.id)
            }
        } ?: return
        val saved = checkNotNull(commit.replacement)
        publishMessageDeletion(message.id, saved)
        updateMemoryAfterDeletion { refreshMemoryAfterMessageEdit(saved, cleanupSupersededMemory = false) }
    }

    private suspend fun performMessageFormatRepair(
        message: ChatMessage,
        automatic: Boolean,
        timelineRevision: Long
    ): ChatMessage? {
        val inactiveRecovery = MessageFormatRepairPolicy.inactiveRecoveryNotice(message)
            ?.takeIf { MessageFormatRepairPolicy.applicableNotice(message) == null }
        var attemptError: String? = null
        suspend fun commit(replacement: ChatMessage, unchanged: Boolean = false): ChatMessage? =
            formatRepairCommitMutex.withLock {
                longTermMemoryService.preserveActionProjectionBeforeMutation(message, replacement)
                val persisted = chatRepository.updateMessageIfUnchanged(message, replacement, timelineRevision)
                if (persisted == null) {
                    _messageFormatRepairEvents.tryEmit("消息已变化，已放弃本次格式修复")
                    return@withLock null
                }
                replaceMessagesFromRepository()
                if (!automatic && persisted.displayContent != message.displayContent) {
                    refreshMemoryAfterMessageEdit(persisted)
                }
                if (unchanged) _messageFormatRepairEvents.tryEmit("格式无需修复")
                attemptError?.let { _messageActionError.value = it }
                persisted
            }

        fun failure(error: String): ChatMessage {
            if (inactiveRecovery == null) {
                return MessageFormatRepairPolicy.updateCurrentNotice(
                    message, MessageFormatRepairPolicy.failedAttemptNotice(message, error)
                )
            }
            // The existing durable checkpoint belongs to a different reply version.
            attemptError = error
            return message
        }

        val appSettings = settingsRepository.getAppSettings()
        val currentSession = chatRepository.getSession(sessionId) ?: return null
        val renderContext = placeholderRenderContext(currentSession)
        val activeFormatCard = resolveFormatCardForRequest(
            sessionFormatCardId = currentSession.formatCardId,
            defaultFormatCardId = appSettings.defaultFormatCardId,
            availableCards = formatCardRepository.getAll()
        )
        val renderedFormatCard = activeFormatCard
            ?.content
            ?.takeIf(String::isNotBlank)
            ?.let { content ->
                renderContext?.let { context ->
                    promptAssembler.renderFormatCardForUserMessage(
                        content = content,
                        playerName = context.playerName,
                        botName = context.botName,
                        worldBookOutlets = emptyMap(),
                        stableSeed = stablePromptSeedForSession(currentSession),
                        stableTimestampMillis = currentSession.createdAt
                    )
                } ?: content
            }
            ?.takeIf(String::isNotBlank)
        val originalContent = message.displayContent
        val optionsFormat = message.displayActionOptionsFormat
        val repairInput = RoleplayActionOptionsPolicy.completeTrailingBlock(originalContent, optionsFormat)
        fun actionItems(text: String) = RoleplayActionOptionsPolicy.blocks(text, optionsFormat).map { block ->
            block.options.map { option -> option.text }
        }
        val originalActions = RoleplayActionOptionsPolicy.blocksBeforeRepair(repairInput, optionsFormat)
            .map { block -> block.options.map { it.text } }
            .ifEmpty { RoleplayActionOptionsPolicy.recoverableActionOptionBlocks(repairInput, optionsFormat) }
        val formatCard = listOfNotNull(
            renderedFormatCard,
            PromptTemplates.actionOptionsRepairRequirement(optionsFormat).takeIf { originalActions.isNotEmpty() }
        ).joinToString("\n\n").takeIf(String::isNotBlank)
        val segmentedFormat = if (appSettings.assistantSegmentedBubblesEnabled) {
            val card = _characterCard.value?.takeIf { it.id == currentSession.characterCardId }
                ?: characterRepository.getById(currentSession.characterCardId)
            PromptTemplates.roleplaySpeakerFormatSystemPrompt(
                card?.characters?.map { it.name }.orEmpty()
            )
        } else {
            null
        }
        if (formatCard == null && segmentedFormat == null) {
            if (!automatic) _messageFormatRepairEvents.tryEmit("当前无可检查规则")
            return message.takeIf { chatRepository.isCurrentMessageSnapshot(it, timelineRevision) }
        }

        val model = modelResolver.resolveFormatRepairModel(
            appSettings.formatRepairModelId,
            appSettings
        )
        if (model == null || model.apiKey.isBlank()) {
            return commit(failure("格式修复模型及默认对话模型未配置或已失效"))
        }

        val repairRequest = MessageFormatRepairService.PreparedRequest(repairInput, formatCard, segmentedFormat)
        val repairEcho = repairRequest.historyCleanup()
        val repairDeltaPreview = repairEcho.streamingPreview()
        val repairOrdinaryPreview = repairEcho.streamingPreview()
        var result: ChatMessage? = null
        var unchanged = false
        var repairedPrefix = ""
        var ordinaryPreview: String? = null
        val interruptedRepairToolReader = AtomicReference<(() -> List<String>)?>()
        var repairPartLengths = emptyList<Int>()
        var sawDone = false
        formatRepairStopRequested = false
        val initialPreview = MessageFormatRepairState(
            messageId = message.id,
            messageVersionId = MessageAlternativeVersionPolicy.activeVersionId(message),
            sourceContent = originalContent,
            previewContent = originalContent
        )
        _messageFormatRepairState.value = initialPreview

        fun updateRepairPreview(cleanedPrefix: String) {
            _messageFormatRepairState.value = initialPreview.copy(
                previewContent = MessageFormatRepairPolicy.progressiveOverlay(
                    original = originalContent,
                    repairedPrefix = cleanedPrefix,
                    protectedTags = repairRequest.protectedThinkingTags
                )
            )
        }

        try {
            coroutineScope {
                val repairJob = launch {
                    try {
                        val stoppedBeforeDone = try {
                            messageFormatRepairService.streamRepair(
                                request = repairRequest,
                                modelConfig = model,
                                onToolReplyPrefixReader = interruptedRepairToolReader::set,
                            ).collect { event ->
                                when (event) {
                                    is StreamEvent.Delta -> {
                                        ordinaryPreview = null
                                        val previousLength = repairedPrefix.length
                                        repairedPrefix += event.text
                                        repairPartLengths = event.toolReplyPartLengths
                                        updateRepairPreview(repairDeltaPreview.appendedBody(repairedPrefix, previousLength, repairPartLengths))
                                    }
                                    is StreamEvent.ContentPreview -> {
                                        val previousLength = ordinaryPreview.orEmpty().length
                                        ordinaryPreview = event.text.takeIf(String::isNotEmpty)
                                        val cleaned = ordinaryPreview?.let {
                                            repairOrdinaryPreview.appendedBody(it, previousLength, repairPartLengths)
                                        } ?: repairEcho.completedBody(repairedPrefix, partLengths = repairPartLengths, streaming = true)
                                        updateRepairPreview(cleaned)
                                    }
                                    is StreamEvent.Error -> throw IllegalStateException(event.message)
                                    StreamEvent.Done -> sawDone = true
                                    is StreamEvent.ReasoningDelta, is StreamEvent.Usage -> Unit
                                }
                            }
                            false
                        } catch (cancelled: CancellationException) {
                            if (!formatRepairStopRequested) throw cancelled
                            !sawDone
                        }

                        if (stoppedBeforeDone) {
                            val bufferedParts = if (repairPartLengths.isEmpty()) {
                                interruptedRepairToolReader.get()?.invoke().orEmpty()
                            } else emptyList()
                            val bufferedBody = bufferedParts.takeIf { it.isNotEmpty() }?.joinToString("\n")
                            val partLengths = if (bufferedBody == null) repairPartLengths else bufferedParts.map(String::length)
                            val cleaned = repairEcho.completedBody(
                                bufferedBody ?: ordinaryPreview ?: repairedPrefix, interrupted = true, partLengths = partLengths,
                            )
                            val cleanedVisible = MessageFormatRepairPolicy.stripModelThinkingBlocks(
                                output = cleaned,
                                protectedTags = repairRequest.protectedThinkingTags
                            )
                            val isStandaloneRefusal = com.example.chatbar.domain.prompt.AiTaskRefusalPolicy.failure(
                                content = cleanedVisible,
                                finishReason = null,
                                refused = false
                            ) != null
                            val mixedContent = if (isStandaloneRefusal) originalContent else {
                                MessageFormatRepairPolicy.progressiveOverlay(
                                    original = originalContent,
                                    repairedPrefix = cleaned,
                                    protectedTags = repairRequest.protectedThinkingTags
                                )
                            }
                            val stoppedCompleted = RoleplayActionOptionsPolicy.completeTrailingBlock(mixedContent, optionsFormat)
                            val stoppedCandidateActions = RoleplayActionOptionsPolicy.blocksBeforeRepair(
                                stoppedCompleted,
                                optionsFormat
                            ).map { block -> block.options.map { it.text } }
                                .ifEmpty { RoleplayActionOptionsPolicy.recoverableActionOptionBlocks(stoppedCompleted, optionsFormat) }
                            val safeContent = mixedContent.takeIf {
                                MessageFormatRepairPolicy.preservesActionOptions(
                                    originalActions = originalActions,
                                    candidateActions = stoppedCandidateActions
                                )
                            } ?: originalContent
                            result = MessageFormatRepairPolicy.afterStoppedRepair(message, safeContent)
                        } else {
                            val repaired = MessageFormatRepairPolicy.stripModelThinkingBlocks(
                                output = repairEcho.completedBody(repairedPrefix, partLengths = repairPartLengths),
                                protectedTags = repairRequest.protectedThinkingTags
                            )
                            check(sawDone && repaired.isNotBlank()) { "格式修复模型返回空结果" }
                            val candidate = if (MessageFormatRepairPolicy.isUnchangedResult(repaired, repairRequest.protectedThinkingTags)) repairInput
                                else RoleplayActionOptionsPolicy.completeTrailingBlock(repaired, optionsFormat)
                            check(
                                candidate == repairInput ||
                                    MessageFormatRepairPolicy.preservesActionOptions(
                                        originalActions = originalActions,
                                        candidateActions = actionItems(candidate)
                                    )
                            ) {
                                "修复结果改动了行动选项，已保留原文"
                            }
                            unchanged = candidate == originalContent
                            result = if (unchanged) {
                                MessageFormatRepairPolicy.afterUnchangedRepair(message)
                            } else {
                                MessageFormatRepairPolicy.replaceCurrentDisplayContent(
                                    message = message,
                                    replacement = candidate,
                                    notice = MessageFormatRepairPolicy.completedRepairNotice(originalContent, candidate)
                                )
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        result = failure(error.message ?: "格式修复失败")
                    }
                }
                activeFormatRepairJob = repairJob
                try {
                    repairJob.join()
                } finally {
                    if (activeFormatRepairJob == repairJob) activeFormatRepairJob = null
                    formatRepairStopRequested = false
                }
            }
            return result?.let { commit(it, unchanged) }
        } finally {
            _messageFormatRepairState.value = null
        }
    }

    fun updateDraftInput(text: String) {
        if (_draftInput.value == text) return
        draftTouched = true
        _draftInput.value = text
        val sequence = ++draftSaveSequence
        ChatBarApp.instance.applicationScope.launch {
            try {
                if (sequence == draftSaveSequence) {
                    chatRepository.updateSessionDraft(sessionId, text)
                }
            } catch (_: Exception) {}
        }
    }

    private fun updateEffectiveAudiobookMode(
        settings: AppSettings = settingsRepository.currentAppSettings
    ) {
        _audiobookModeEnabled.value =
            _session.value?.audiobookModeEnabled ?: settings.audiobookModeEnabled
    }

    internal suspend fun loadChatScrollPosition(): ChatScrollPosition? =
        runCatching { chatRepository.getScrollPosition(sessionId) }
            .onFailure { error ->
                Log.w(CHAT_VIEW_MODEL_TAG, "Failed to load chat scroll position", error)
            }
            .getOrNull()

    internal fun persistChatScrollPosition(position: ChatScrollPosition) {
        val capturedAt = scrollPositionSaveSequence.updateAndGet { previous ->
            maxOf(previous + 1, System.currentTimeMillis())
        }
        ChatBarApp.instance.applicationScope.launch {
            runCatching {
                chatRepository.updateScrollPosition(position.copy(capturedAt = capturedAt))
            }.onFailure { error ->
                Log.w(CHAT_VIEW_MODEL_TAG, "Failed to persist chat scroll position", error)
            }
        }
    }

    private fun snapshotNarrativeMode(): ChatNarrativeMode? =
        _narrativeMode.value.takeUnless { settingsRepository.currentAppSettings.disableNarrativeModes }

    private fun snapshotStoryOutline(): StoryOutlineSnapshot {
        val session = _session.value
        return StoryOutlineSnapshot.capture(
            settingsRepository.currentAppSettings.storyOutlineEnabled,
            session?.storyOutlineEnabled == true,
            session?.storyOutline
        )
    }

    private data class RecentStoryOutlineFork(
        val fork: StoryOutlineFork,
        val outlineContent: String?,
        val publishedAt: Long
    )

    private val recentStoryOutlineFork = AtomicReference<RecentStoryOutlineFork?>()
    private val storyOutlineCoordinator get() = ChatBarApp.instance.storyOutlineCoordinator
    private val storyOutlineCoreToneSaveMutex = Mutex()

    private fun rememberStoryOutlineFork(fork: StoryOutlineFork, outlineContent: String?) {
        val publishedAt = android.os.SystemClock.elapsedRealtime()
        recentStoryOutlineFork.set(RecentStoryOutlineFork(fork, outlineContent, publishedAt))
        viewModelScope.launch {
            delay(60_000)
            recentStoryOutlineFork.updateAndGet { it?.takeUnless { entry -> entry.publishedAt <= publishedAt } }
        }
    }

    fun rerunStoryOutline() {
        if (!snapshotStoryOutline().enabled || _saveSlotOperation.value.busy) return
        storyOutlineCoordinator.rerun(sessionId) { revision ->
            val session = chatRepository.getSession(sessionId) ?: error("会话已不存在")
            val environment = chatRequestEnvironment(session)
            val buildFork: suspend (String) -> StoryOutlineFork = { coreTone ->
                val (latest, latestAssistant) = chatRepository.latestStoryOutlineMessages(sessionId)
                val cached = recentStoryOutlineFork.get()?.let { recent ->
                    recent.fork.takeIf {
                        latest != null && android.os.SystemClock.elapsedRealtime() - recent.publishedAt < 60_000 &&
                            it.historyRevision == revision && it.model == environment.modelConfig &&
                            it.basedOnMessageId == latest.id && latest.role == MessageRole.ASSISTANT &&
                            it.finalAssistantReply == latest.displayContent &&
                            recent.outlineContent == session.storyOutline?.content
                    }
                }
                val fork = cached ?: buildManualStoryOutlineFork(environment, latest, latestAssistant, revision)
                fork.withCoreTone(coreTone, environment.renderSessionText)
            }
            environment.modelConfig to buildFork
        }
    }

    private suspend fun buildManualStoryOutlineFork(
        environment: ChatRequestEnvironment,
        latest: ChatMessage?,
        latestAssistant: ChatMessage?,
        revision: Long
    ): StoryOutlineFork {
        val session = environment.currentSession
        val settings = environment.appSettings
        val resumed = latest?.takeIf { it.role == MessageRole.USER }
        val userMsg = resumed ?: ChatMessage.create(sessionId, MessageRole.USER, "")
        val prepared = prepareChatRequest(
            environment = environment,
            requestNarrativeMode = session.narrativeMode.takeUnless { settings.disableNarrativeModes },
            outlineSnapshot = StoryOutlineSnapshot(enabled = true, content = session.storyOutline?.content),
            embeddingConfig = modelResolver.embeddingModel(settings),
            effectiveContextWindowSize = effectiveContextWindowSize(session, settings),
            userMsg = userMsg,
            finalUserContent = userMsg.displayContent,
            userMsgImages = userMsg.images,
            content = "",
            persistUserMessage = false,
            resumedUserMessage = resumed,
            alternativeTargetMessageId = null,
            resumeLatestUser = resumed != null,
            outlineOnly = true
        )
        return StoryOutlineFork(
            environment.modelConfig, prepared.directorForkPrefix, prepared.promptCacheKey,
            prepared.hasExistingOutline, prepared.ragDebugLogs, latestAssistant?.id, revision
        )
    }

    fun cancelStoryOutline() = storyOutlineCoordinator.cancel(sessionId)

    fun setStoryOutlineEnabled(enabled: Boolean) = storyOutlineUiAction {
        chatRepository.setStoryOutlineEnabled(sessionId, enabled)
    }

    fun setStoryOutlineCoreTone(coreTone: String, onComplete: (Boolean) -> Unit) =
        storyOutlineUiAction(persistAfterClose = true, onComplete = onComplete) {
            storyOutlineCoreToneSaveMutex.withLock {
                chatRepository.setStoryOutlineCoreTone(sessionId, coreTone)
            }
        }

    fun editStoryOutline(content: String) = storyOutlineUiAction {
        storyOutlineCoordinator.cancel(sessionId)
        val (_, assistant) = chatRepository.latestStoryOutlineMessages(sessionId)
        chatRepository.mutateStoryOutline(sessionId) {
            StoryOutlineState(
                content = content,
                updatedAt = System.currentTimeMillis(),
                basedOnMessageId = assistant?.id,
                isUserEdited = true
            )
        }
    }

    fun clearStoryOutline() = storyOutlineUiAction {
        recentStoryOutlineFork.set(null)
        storyOutlineCoordinator.cancel(sessionId)
        chatRepository.mutateStoryOutline(sessionId) { null }
    }

    private fun storyOutlineUiAction(
        persistAfterClose: Boolean = false,
        onComplete: (Boolean) -> Unit = {},
        block: suspend () -> Unit
    ) {
        val scope = if (persistAfterClose) ChatBarApp.instance.applicationScope else viewModelScope
        scope.launch(Dispatchers.Main.immediate) {
            _storyOutlineUiError.value = null
            val saved = try {
                block()
                true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(CHAT_VIEW_MODEL_TAG, "Story outline settings update failed", error)
                _storyOutlineUiError.value = error.message ?: "剧情大纲保存失败"
                false
            }
            onComplete(saved)
        }
    }

    private val _storyOutlineUiError = MutableStateFlow<String?>(null)
    val storyOutlineUiError = _storyOutlineUiError.asStateFlow()

    private data class RegenerationTarget(val message: ChatMessage, val timelineRevision: Long)

    private fun sendMessageInternal(
        content: String,
        requestNarrativeMode: ChatNarrativeMode?,
        outlineSnapshot: StoryOutlineSnapshot,
        imagePaths: List<String> = emptyList(),
        persistUserMessage: Boolean,
        resumeLatestUser: Boolean = false,
        regenerationTarget: RegenerationTarget? = null,
        respondingAlreadyStarted: Boolean = false
    ) {
        // Regeneration has already reserved response state; it must reach its completion cleanup.
        if (!respondingAlreadyStarted && (_saveSlotOperation.value.busy || _isResponding.value)) return

        val alternativeTargetMessageId = regenerationTarget?.message?.id
        _activeResponseNarrativeMode.value = requestNarrativeMode

        val job = ChatBarApp.instance.applicationScope.launch(start = CoroutineStart.LAZY) {
            com.example.chatbar.domain.backup.LocalDataMaintenance.access {
                if (!respondingAlreadyStarted) {
                    _isResponding.value = true
                }

                // 1. 获取全局与会话设定
                val cachedSession = _session.value ?: return@launch
                val currentSession = chatRepository.getSession(sessionId) ?: cachedSession
                _session.value = currentSession
                val environment = try {
                    chatRequestEnvironment(currentSession)
                } catch (error: ChatRequestConfigurationException) {
                    if (error.archived) {
                        _characterCard.value = null
                        _isArchived.value = true
                    } else {
                        addSystemMessage(error.message.orEmpty())
                    }
                    _isResponding.value = false
                    return@launch
                }
                _characterCard.value = environment.storedCard
                val modelConfig = environment.modelConfig
                val appSettings = environment.appSettings
                val activeFormatCard = environment.activeFormatCard
                val renderSessionText = environment.renderSessionText

                // 确定是否要用 Embedding 做 RAG 检索
                startStreamingForegroundWork()
                val generationJob = coroutineContext[Job]
                var interruptedReplyDraft: ChatMessage? = null
                val interruptedToolReplyReader = AtomicReference<(() -> List<String>)?>()
                var receivedToolReplyPartLengths = emptyList<Int>()
                var assistantReplyPersisted = false
                var narrativeEcho = NarrativeHistoryEcho.forRequest(null, null)
                val protectionLossHandle = AiBackgroundWorkManager.observeProtectionLoss { reason ->
                    generationJob?.cancel(BackgroundGenerationProtectionCancellationException(reason))
                }
                try {
                AiBackgroundWorkManager.awaitForegroundProtection()
                val embeddingConfig = modelResolver.embeddingModel(appSettings)

                // 2. 多模态图片处理 (如果是纯文本模型但附带了图片，则先调用视觉模型生成图片描述)
                val resumedUserMessage = if (resumeLatestUser) {
                    chatRepository.getRecentMessages(sessionId, 1).lastOrNull()
                        ?.takeIf { it.role == MessageRole.USER }
                } else null
                var finalUserContent = resumedUserMessage?.displayContent ?: content
                val userMsgImages = mutableListOf<String>()
                userMsgImages.addAll(resumedUserMessage?.images.orEmpty())

                if (imagePaths.isNotEmpty()) {
                    userMsgImages.addAll(imagePaths)

                    if (!modelConfig.isMultimodal) {
                        try {
                            val imageUnderstanding = imageUnderstandingService.prepare(
                                imageBase64s = listOf(encodeImageToBase64(imagePaths.first())),
                                generationModel = modelConfig,
                                requireUnderstanding = false,
                                onStatus = { addSystemMessage(it) }
                            )
                            if (imageUnderstanding.descriptions.isNotEmpty()) {
                                finalUserContent += "\n[用户附图描述: ${imageUnderstanding.descriptions.joinToString("\n")}]"
                            } else if (!imageUnderstanding.unavailableReason.isNullOrBlank()) {
                                addSystemMessage("${imageUnderstanding.unavailableReason}，将作为无图消息发送。")
                            }
                        } catch (e: Exception) {
                            addSystemMessage("图片解析失败: ${e.message}。将作为无图消息发送。")
                        }
                    }
                }

                // 3. 将用户消息存入仓库并更新 UI
                val userMsg = resumedUserMessage ?: ChatMessage.create(
                    sessionId = sessionId,
                    role = MessageRole.USER,
                    content = finalUserContent,
                    images = userMsgImages
                )
                if (persistUserMessage) {
                    val persistedUserMessage = chatRepository.addMessage(userMsg)
                    messageWindowAnchorId.set(persistedUserMessage.id)
                    replaceMessagesFromRepository(persistedUserMessage.id)
                    if (currentSession.longTermMemoryEnabled) {
                        longTermMemoryAutoMaintenanceCoordinator.enqueue(
                            sessionId,
                            MemoryMaintenanceTrigger.USER_MESSAGE_PERSISTED
                        )
                    }
                }

                val effectiveContextWindowSize = effectiveContextWindowSize(currentSession, appSettings)
                try {
                    val outlineHistoryRevision = if (outlineSnapshot.enabled) {
                        chatRepository.storyOutlineHistoryRevision(sessionId)
                    } else 0L
                    val prepared = prepareChatRequest(
                        environment, requestNarrativeMode, outlineSnapshot, embeddingConfig,
                        effectiveContextWindowSize, userMsg, finalUserContent, userMsgImages,
                        content, persistUserMessage, resumedUserMessage, alternativeTargetMessageId, resumeLatestUser
                    )
                    narrativeEcho = prepared.narrativeEcho
                    // 8. 开启流式响应
                    var accumulatedText = ""
                    var accumulatedReasoning = ""
                    var ordinaryPreview: String? = null
                    val assistantMsgId = alternativeTargetMessageId ?: java.util.UUID.randomUUID().toString()
                    val streamStartedAt = System.currentTimeMillis()
                    val streamCreatedAt = regenerationTarget?.message?.createdAt ?: streamStartedAt
                    val streamOrderKey = regenerationTarget?.message?.orderKey ?: streamCreatedAt.toMessageOrderKey()

                    val ctx = ChatBarApp.instance
                    var previewedToolPartLengths = emptyList<Int>()
                    val deltaPreview = narrativeEcho.streamingPreview()
                    val ordinaryTextPreview = narrativeEcho.streamingPreview()
                    fun updateStreamingDraft(rawBody: String, cleanedBody: String? = null): String {
                        val displayed = _streamingMessage.value
                        val renderedBody = if (
                            displayed != null && interruptedReplyDraft?.content == rawBody &&
                            previewedToolPartLengths == receivedToolReplyPartLengths
                        ) displayed.content else renderSessionText(
                            cleanedBody ?: narrativeEcho.completedBody(
                                rawBody, partLengths = receivedToolReplyPartLengths,
                                streaming = true,
                            )
                        )
                        previewedToolPartLengths = receivedToolReplyPartLengths
                        val draft = ChatMessage(
                            id = assistantMsgId,
                            sessionId = sessionId,
                            role = MessageRole.ASSISTANT,
                            content = rawBody,
                            narrativeMode = requestNarrativeMode,
                            actionOptionsFormat = activeFormatCard?.actionOptionsFormat,
                            reasoningContent = accumulatedReasoning.takeIf { it.isNotEmpty() },
                            createdAt = streamCreatedAt,
                            updatedAt = System.currentTimeMillis(),
                            orderKey = streamOrderKey
                        )
                        interruptedReplyDraft = draft
                        _streamingMessage.value = draft.copy(
                            content = renderedBody,
                            reasoningContent = draft.reasoningContent?.let(renderSessionText)
                        )
                        return renderedBody
                    }
                    _streamingMessage.value = ChatMessage(
                        id = assistantMsgId,
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = "...",
                        narrativeMode = requestNarrativeMode,
                        createdAt = streamCreatedAt,
                        updatedAt = streamStartedAt,
                        orderKey = streamOrderKey
                    )
                    StreamingNotificationManager.update(ctx, "正在连接流式响应...", sessionId)

                    val replyCompletion = AtomicReference<ChatReplyCompletion?>()
                    var automaticImageHandled = false
                    streamingChatService.streamChat(
                        sessionId = sessionId,
                        messages = prepared.messages,
                        modelConfig = modelConfig,
                        systemPrompt = prepared.promptSystemDebug,
                        ragChunks = prepared.ragDebugLogs,
                        promptCacheKey = prepared.promptCacheKey,
                        onToolReplyPrefixReader = interruptedToolReplyReader::set,
                        onReplyCompletion = { replyCompletion.set(it) },
                        thinkingOverride = currentSession.thinkingOverride
                    ).collect { event ->
                        if (ChatBarApp.instance.streamingStopRequested.value) {
                            throw UserStoppedResponseGenerationException()
                        }
                        when (event) {
                            is StreamEvent.Usage -> Unit
                            is StreamEvent.ReasoningDelta -> {
                                accumulatedReasoning += event.text
                                updateStreamingDraft(ordinaryPreview ?: accumulatedText)
                            }
                            is StreamEvent.ContentPreview -> {
                                val previousLength = ordinaryPreview.orEmpty().length
                                ordinaryPreview = event.text.takeIf(String::isNotEmpty)
                                val cleaned = ordinaryPreview?.let { body -> ordinaryTextPreview.appendedBody(body, previousLength) }
                                val body = updateStreamingDraft(ordinaryPreview ?: accumulatedText, cleaned)
                                StreamingNotificationManager.update(ctx, body, sessionId)
                            }
                            is StreamEvent.Delta -> {
                                ordinaryPreview = null
                                val previousLength = accumulatedText.length
                                accumulatedText += event.text
                                receivedToolReplyPartLengths = event.toolReplyPartLengths
                                val cleaned = deltaPreview.appendedBody(accumulatedText, previousLength, receivedToolReplyPartLengths)
                                val body = updateStreamingDraft(accumulatedText, cleaned)
                                StreamingNotificationManager.update(ctx, body, sessionId)
                            }
                            is StreamEvent.Error -> {
                                throw Exception(event.message)
                            }
                            is StreamEvent.Done -> {
                                ChatBarApp.instance.streamingStopRequested.value = false
                                // 流生成完毕，保存到数据库
                                val completion = replyCompletion.get()
                                val replyBody = ChatHistoryPromptPolicy.requirePersistableAssistantBody(
                                    narrativeEcho.completedBody(
                                        accumulatedText,
                                        interrupted = completion?.finishReason == "length",
                                        partLengths = completion?.toolReplyPartLengths.orEmpty(),
                                    )
                                )
                                val assistantMsg = ChatMessage(
                                    id = assistantMsgId,
                                    sessionId = sessionId,
                                    role = MessageRole.ASSISTANT,
                                    content = replyBody,
                                    narrativeMode = requestNarrativeMode,
                                    actionOptionsFormat = activeFormatCard?.actionOptionsFormat,
                                    reasoningContent = accumulatedReasoning.takeIf { it.isNotEmpty() },
                                    createdAt = streamCreatedAt,
                                    updatedAt = System.currentTimeMillis(),
                                    orderKey = streamOrderKey
                                )
                                val replyTimelineRevision = regenerationTarget?.timelineRevision
                                    ?: chatRepository.messageTimelineRevision(sessionId)
                                var persistedAssistantMessage = withContext(NonCancellable) {
                                    persistGeneratedAssistantMessage(
                                        generatedMessage = assistantMsg,
                                        regenerationTarget = regenerationTarget
                                    )?.also { assistantReplyPersisted = true }
                                } ?: run {
                                    _isResponding.value = false
                                    return@collect
                                }

                                alternativeTargetMessageId?.let { targetId ->
                                    hiddenRegenerationMessageId.compareAndSet(targetId, null)
                                }
                                messageWindowAnchorId.set(persistedAssistantMessage.id)
                                replaceMessagesFromRepository(persistedAssistantMessage.id)
                                _streamingMessage.value = null
                                val originallyPersisted = persistedAssistantMessage
                                if (appSettings.automaticFormatCheckEnabled) {
                                    persistedAssistantMessage = performMessageFormatRepair(
                                        message = persistedAssistantMessage,
                                        automatic = true,
                                        timelineRevision = replyTimelineRevision
                                    ) ?: run {
                                        _isResponding.value = false
                                        return@collect
                                    }
                                }
                                if (outlineSnapshot.enabled && completion?.canSeedStoryOutline() == true) {
                                    // These two writes can change history between request assembly and the fork.
                                    // Any other historical mutation invalidates the captured prefix.
                                    var revision = outlineHistoryRevision
                                    if (regenerationTarget != null) revision++
                                    if (originallyPersisted.displayContent != persistedAssistantMessage.displayContent ||
                                        originallyPersisted.displayActionOptionsFormat != persistedAssistantMessage.displayActionOptionsFormat
                                    ) revision++
                                    val fork = StoryOutlineFork(
                                        modelConfig, prepared.directorForkPrefix, prepared.promptCacheKey,
                                        prepared.hasExistingOutline, prepared.ragDebugLogs, persistedAssistantMessage.id,
                                        revision, persistedAssistantMessage.displayContent
                                    )
                                    rememberStoryOutlineFork(fork, outlineSnapshot.content)
                                    storyOutlineCoordinator.onReply(sessionId, fork, renderSessionText)
                                }
                                if (!automaticImageHandled &&
                                    chatRepository.getSession(sessionId)?.automaticImageGenerationEnabled == true
                                ) {
                                    automaticImageHandled = true
                                    var skipReason = AutomaticChatImagePolicy.skipReason(
                                        replyCompletion.get(), replyBody
                                    ) ?: AutomaticChatImagePolicy.skipReason(
                                        replyCompletion.get(), persistedAssistantMessage.displayContent
                                    )
                                    currentCoroutineContext().ensureActive()
                                    if (ChatBarApp.instance.streamingStopRequested.value) {
                                        throw UserStoppedResponseGenerationException()
                                    }
                                    if (chatRepository.getSession(sessionId)?.automaticImageGenerationEnabled == true) {
                                        val latestMessage = chatRepository.getMessage(persistedAssistantMessage.id, sessionId)
                                        if (latestMessage?.displayContent != persistedAssistantMessage.displayContent) {
                                            skipReason = "生图前消息已更改或删除"
                                        }
                                        if (skipReason == null) {
                                            generateNovelAiImage(persistedAssistantMessage.id)
                                        } else {
                                            android.util.Log.i("ChatViewModel", "自动生图已跳过：$skipReason")
                                            _automaticImageEvents.tryEmit("自动生图已跳过：$skipReason")
                                        }
                                    }
                                }
                                if (persistedAssistantMessage.displayContent.isNotBlank()) {
                                    StreamingNotificationManager.showComplete(
                                        ctx,
                                        renderSessionText(persistedAssistantMessage.displayContent)
                                    )
                                }

                                updateLongTermMemoryAfterReply(
                                    session = currentSession,
                                    modelConfig = modelConfig,
                                    contextWindowSize = effectiveContextWindowSize
                                )
                                ChatBarApp.instance.momentScheduler.kick("chat-reply")

                                try {
                                    replaceMessagesFromRepository()
                                } catch (_: Exception) {}
                                _isResponding.value = false

                                // 对话存入 RAG 记忆库（后台异步）
                                if (embeddingConfig != null) {
                                    try {
                                        indexMessagesLeavingContextWindow(
                                            contextWindowSize = effectiveContextWindowSize,
                                            embeddingConfig = embeddingConfig
                                        )
                                    } catch (_: Exception) {}
                                }
                            }
                        }
                    }

                } catch (e: Exception) {
                    ChatBarApp.instance.streamingStopRequested.value = false
                    if (e is BackgroundGenerationProtectionCancellationException) {
                        addSystemMessage("后台生成已中止：${e.reason}")
                    } else if (e is UserStoppedResponseGenerationException) {
                        val bufferedParts = if (!assistantReplyPersisted && receivedToolReplyPartLengths.isEmpty()) {
                            interruptedToolReplyReader.get()?.invoke().orEmpty()
                        } else emptyList()
                        val bufferedBody = bufferedParts.takeIf { it.isNotEmpty() }?.joinToString("\n")
                        val rawDraft = interruptedReplyDraft ?: bufferedBody?.let { _streamingMessage.value }
                        val finalDraft = rawDraft?.let { partial ->
                            partial.copy(content = narrativeEcho.completedBody(
                                bufferedBody ?: partial.content, interrupted = true,
                                partLengths = if (bufferedBody == null) receivedToolReplyPartLengths else bufferedParts.map(String::length),
                            ))
                        }
                        val draft = InterruptedReplyPolicy.persistableDraft(finalDraft)
                        if (draft != null || assistantReplyPersisted) {
                            withContext(NonCancellable) {
                                try {
                                    if (!assistantReplyPersisted && draft != null) {
                                        persistGeneratedAssistantMessage(
                                            generatedMessage = draft.copy(updatedAt = System.currentTimeMillis()),
                                            regenerationTarget = regenerationTarget
                                        ) ?: return@withContext
                                        assistantReplyPersisted = true
                                    }
                                    alternativeTargetMessageId?.let { targetId ->
                                        hiddenRegenerationMessageId.compareAndSet(targetId, null)
                                    }
                                    replaceMessagesFromRepository()
                                    ChatBarApp.instance.longTermMemoryAutoMaintenanceCoordinator.enqueue(
                                        sessionId,
                                        MemoryMaintenanceTrigger.REPLY_PERSISTED
                                    )
                                } catch (persistenceError: Exception) {
                                    addSystemMessage(
                                        "中断回复保存失败：${persistenceError.message ?: persistenceError::class.java.simpleName}"
                                    )
                                }
                            }
                        }
                    } else if (e !is CancellationException) {
                        try {
                            if (alternativeTargetMessageId == null) {
                                val errorAssistantMsg = ChatMessage.create(
                                    sessionId = sessionId,
                                    role = MessageRole.ASSISTANT,
                                    content = "错误: ${e.message}"
                                )
                                chatRepository.addMessage(errorAssistantMsg)
                                try {
                                    replaceMessagesFromRepository()
                                } catch (_: Exception) {}
                            } else {
                                addSystemMessage("错误: ${e.message}")
                            }
                        } catch (_: Exception) {}
                    }
                    _streamingMessage.value = null
                    _isResponding.value = false
                } finally {
                    ChatBarApp.instance.streamingStopRequested.value = false
                }
                } catch (e: Exception) {
                    ChatBarApp.instance.streamingStopRequested.value = false
                    _isResponding.value = false
                    if (e !is CancellationException) {
                        try {
                            if (alternativeTargetMessageId == null) {
                                val errorAssistantMsg = ChatMessage.create(
                                    sessionId = sessionId,
                                    role = MessageRole.ASSISTANT,
                                    content = "閿欒: ${e.message}"
                                )
                                chatRepository.addMessage(errorAssistantMsg)
                                try {
                                    replaceMessagesFromRepository()
                                } catch (_: Exception) {}
                            } else {
                                addSystemMessage("閿欒: ${e.message}")
                            }
                        } catch (_: Exception) {}
                    }
                    _streamingMessage.value = null
                } finally {
                    protectionLossHandle?.dispose()
                    ChatBarApp.instance.streamingStopRequested.value = false
                    stopStreamingForegroundWork()
                    if (
                        alternativeTargetMessageId != null &&
                        hiddenRegenerationMessageId.compareAndSet(alternativeTargetMessageId, null)
                    ) {
                        _streamingMessage.value = null
                        runCatching { replaceMessagesFromRepository() }
                    }
                }
            }
        }
        responseJob = job
        job.invokeOnCompletion {
            if (responseJob == job) {
                responseJob = null
                _activeResponseNarrativeMode.value = null
                _streamingMessage.value = null
                if (
                    alternativeTargetMessageId != null &&
                    hiddenRegenerationMessageId.compareAndSet(alternativeTargetMessageId, null)
                ) {
                    ChatBarApp.instance.applicationScope.launch {
                        runCatching { replaceMessagesFromRepository() }
                    }
                }
            }
        }
        job.start()
    }

    private class ChatRequestConfigurationException(message: String, val archived: Boolean = false) :
        IllegalStateException(message)

    private class ChatRequestEnvironment(
        val currentSession: ChatSession,
        val storedCard: CharacterCard,
        val charCard: CharacterCard,
        val appSettings: AppSettings,
        val modelConfig: ModelConfig,
        val activeFormatCard: FormatCard?,
        val activePlayerSetting: String,
        val activePlayerName: String
    ) {
        val activePlayerNameOrNull = activePlayerName.takeIf(String::isNotBlank)
        val stablePromptSeed: Long = stablePromptSeedForSession(currentSession)
        val stablePromptTimestamp: Long = currentSession.createdAt
        val renderSessionText: (String) -> String = {
            PlaceholderRenderer.render(it, activePlayerNameOrNull, charCard.effectiveBotName)
        }
    }

    private suspend fun chatRequestEnvironment(currentSession: ChatSession): ChatRequestEnvironment {
        val storedCard = characterRepository.getById(currentSession.characterCardId)
            ?: throw ChatRequestConfigurationException("会话角色卡已不存在", archived = true)
        val charCard = com.example.chatbar.domain.chat.SessionCharacterParticipationPolicy.effectiveCard(currentSession, storedCard)
        val appSettings = settingsRepository.getAppSettings()
        val activeFormatCard = resolveFormatCardForRequest(
            sessionFormatCardId = currentSession.formatCardId,
            defaultFormatCardId = appSettings.defaultFormatCardId,
            availableCards = formatCardRepository.getAll()
        )
        FormatCardUserToolPolicy.firstValidationError(activeFormatCard?.userTools.orEmpty())?.let {
            throw ChatRequestConfigurationException("用户工具配置无效：$it")
        }
        val playerSetting = settingsRepository.getPlayerSetting()
        val activePlayerSetting = currentSession.playerSetting?.takeIf(String::isNotBlank) ?: playerSetting.globalPersona
        val activePlayerName = currentSession.playerName?.takeIf(String::isNotBlank) ?: playerSetting.playerName
        val configurationStatus = modelResolver.status(currentSession.modelId, appSettings)
        val modelConfig = modelResolver.resolveChatModel(currentSession.modelId, appSettings)
            ?: throw ChatRequestConfigurationException(
                "错误：${configurationStatus.errors.firstOrNull() ?: "未找到可用模型配置"}"
            )
        if (!modelConfig.hasConfiguredAuthentication(appSettings)) {
            throw ChatRequestConfigurationException("错误：${configurationStatus.errors.firstOrNull() ?: "API Key 未配置"}")
        }
        return ChatRequestEnvironment(
            currentSession, storedCard, charCard, appSettings, modelConfig, activeFormatCard,
            activePlayerSetting, activePlayerName
        )
    }

    private class PreparedChatRequest(
        val messages: List<ChatApiMessage>,
        val narrativeEcho: NarrativeHistoryEcho.RequestCleanup,
        val promptCacheKey: String?,
        val ragDebugLogs: List<String>,
        val promptSystemDebug: String,
        val directorForkPrefix: List<ChatApiMessage>,
        val hasExistingOutline: Boolean
    )

    private suspend fun prepareChatRequest(
        environment: ChatRequestEnvironment,
        requestNarrativeMode: ChatNarrativeMode?,
        outlineSnapshot: StoryOutlineSnapshot,
        embeddingConfig: EmbeddingConfig?,
        effectiveContextWindowSize: Int,
        userMsg: ChatMessage,
        finalUserContent: String,
        userMsgImages: List<String>,
        content: String,
        persistUserMessage: Boolean,
        resumedUserMessage: ChatMessage?,
        alternativeTargetMessageId: String?,
        resumeLatestUser: Boolean,
        outlineOnly: Boolean = false
    ): PreparedChatRequest {
        val currentSession = environment.currentSession
        val charCard = environment.charCard
        val appSettings = environment.appSettings
        val modelConfig = environment.modelConfig
        val activeFormatCard = environment.activeFormatCard
        val activePlayerSetting = environment.activePlayerSetting
        val activePlayerName = environment.activePlayerName
        val activePlayerNameOrNull = environment.activePlayerNameOrNull
        val renderSessionText = environment.renderSessionText
        val effectiveContextWindowSize = effectiveContextWindowSize(currentSession, appSettings)
        val boundaryView = if (currentSession.longTermMemoryEnabled) {
            runCatching { longTermMemoryService.promptView(sessionId) }.getOrNull()
        } else {
            null
        }
        val candidateSnapshot = chatRepository.getContextCandidateSnapshot(
            sessionId = sessionId,
            recentTurnCount = effectiveContextWindowSize + 6,
            includeSourceTurnIds = boundaryView?.pendingSourceTurnIds.orEmpty()
        )
        val allMsgs = candidateSnapshot.messages.filterNot { it.id == alternativeTargetMessageId }
        // Assess references against the query universe, before context/RAG budget projection.
        // Bind a persisted request to its own USER, not a concurrent later append.
        val actionCandidates = if (persistUserMessage || resumedUserMessage != null) {
            val currentIndex = allMsgs.indexOfLast { it.id == userMsg.id && it.role == MessageRole.USER }
            if (currentIndex >= 0) allMsgs.take(currentIndex + 1) else emptyList()
        } else allMsgs
        val actionRequestSource = ChatHistoryActionRequestSource.forSend(
            persistsNewUser = persistUserMessage,
            resumedUser = resumedUserMessage,
            regeneratesAlternative = alternativeTargetMessageId != null,
            continuesFromUi = resumeLatestUser,
        )
        val actionProjection = ChatHistoryActionProjection.prepare(
            candidates = actionCandidates,
            completeRecentMessageIds = candidateSnapshot.completeRecentMessageIds,
            requestSource = actionRequestSource
        )
        if (!outlineOnly) {
            val pruneRevision = chatRepository.ragSourceRevision(sessionId)
            replyRemovalCoordinator.withCurrentRagSources(sessionId, pruneRevision) {
                ChatBarApp.instance.ragRepository.pruneChatMemory(
                    sessionId = sessionId,
                    liveMessageIds = chatRepository.getMessageIds(sessionId)
                )
            }
        }
        var contextMsgs = TimelineArchiveBoundaryPolicy.expandDirectContextToWholeTurns(
            allMsgs,
            contextWindowManager.getRecentMessages(allMsgs, effectiveContextWindowSize)
        )
        if (currentSession.longTermMemoryEnabled) {
            contextMsgs = TimelineArchiveBoundaryPolicy.expandDirectContextAfterArchive(
                allMessages = allMsgs,
                directContext = contextMsgs,
                pendingSourceTurnIds = boundaryView?.pendingSourceTurnIds.orEmpty()
            )
        }
        val renderedContextMsgs = contextMsgs.map {
            PlaceholderRenderer.renderMessage(actionProjection.forRetrieval(it), activePlayerNameOrNull, charCard.effectiveBotName)
        }
        val currentRetrievalUserContent = when {
            persistUserMessage || resumedUserMessage != null -> finalUserContent
            outlineOnly -> contextMsgs.lastOrNull { it.role == MessageRole.USER }?.displayContent.orEmpty()
            alternativeTargetMessageId != null -> contextMsgs.lastOrNull {
                it.role == MessageRole.USER
            }?.displayContent ?: content
            else -> content
        }.let(renderSessionText)
        val retrievalCredentialMsgs = buildRagRetrievalCredentialMessages(
            contextMsgs = renderedContextMsgs,
            currentUserMessageId = userMsg.id,
            currentUserContent = currentRetrievalUserContent
        )
        val activeContextMessageIds = contextMsgs.map { it.id }.toSet()
        val indexedDocumentCount = maxOf(
            charCard.ragIndexDone,
            charCard.customDocuments.count { it.ragChunkCount > 0 }
        )
        val ragSourcePlan = RagSourcePlan.create(
            documentCount = charCard.customDocuments.size,
            indexedDocumentCount = indexedDocumentCount,
            messageGroupCount = chatRepository.getMessageTurnCount(sessionId),
            contextWindowSize = effectiveContextWindowSize,
            documentRecallCount = appSettings.docRagTopK,
            memoryRecallCount = appSettings.memoryRagTopK
        )

        // 4. RAG 检索
        val ragDebugLogs = mutableListOf<String>()
        val ragResults = if (appSettings.ragInjectionMode.equals("OFF", ignoreCase = true)) {
            ragDebugLogs.add("RAG 检索跳过：RAG 注入强度为关闭。")
            emptyList()
        } else if (!ragSourcePlan.shouldRetrieve) {
            val reason = if (appSettings.docRagTopK <= 0 && appSettings.memoryRagTopK <= 0) {
                "文档与记忆召回数量均为 0"
            } else {
                "没有启用且可召回的已索引文档或上下文外消息"
            }
            ragDebugLogs.add("RAG 检索跳过：$reason。")
            emptyList()
        } else if (embeddingConfig != null) {
            if (appSettings.docRagTopK <= 0) {
                ragDebugLogs.add("知识库文档召回跳过：文档召回数量为 0。")
            }
            if (appSettings.memoryRagTopK <= 0) {
                ragDebugLogs.add("对话记忆召回跳过：记忆召回数量为 0。")
            }
            if (ragSourcePlan.includeDocuments && charCard.ragIndexStatus != "COMPLETE") {
                ragDebugLogs.add("角色卡 RAG 索引未完成：${charCard.ragIndexStatus} ${charCard.ragIndexDone}/${charCard.ragIndexTotal}。${charCard.ragIndexMessage.orEmpty()}")
            }
            ragDebugLogs.add("开始 RAG 检索。来源: documents=${ragSourcePlan.includeDocuments}, memory=${ragSourcePlan.includeMemory}; Embedding配置: [${embeddingConfig.displayName}], 目标模型: ${embeddingConfig.modelName}")
            try {
                val retrievalChunks = replyRemovalCoordinator.getChunksForRetrieval(
                    characterId = charCard.id.takeIf { ragSourcePlan.includeDocuments },
                    sessionId = sessionId.takeIf { ragSourcePlan.includeMemory }
                )
                val currentEmbeddingKey = ragManager.embeddingKey(embeddingConfig)
                val allDocChunks = retrievalChunks.filter { it.sourceType == ChunkSourceType.DOCUMENT }
                val legacyDocChunks = allDocChunks.filter { it.metadata["embeddingKey"].isNullOrBlank() }
                val mismatchedDocChunks = allDocChunks.filter {
                    val key = it.metadata["embeddingKey"]
                    !key.isNullOrBlank() && key != currentEmbeddingKey
                }
                val docChunks = allDocChunks.filter { it.metadata["embeddingKey"] == currentEmbeddingKey }
                val allMemChunks = retrievalChunks.filter { it.sourceType == ChunkSourceType.CHAT_MEMORY }
                val staleAutomaticChunks = allMemChunks.filter(ChatMemoryIndexPolicy::needsAutomaticRebuild)
                val memChunks = allMemChunks.filter { chunk ->
                    ChatMemoryIndexPolicy.isManualChunk(chunk) ||
                        !ChatMemoryIndexPolicy.needsAutomaticRebuild(chunk) &&
                        chunk.messageIds().none { it in activeContextMessageIds }
                }
                val searchableMemChunks = memChunks
                val filteredMemCount = allMemChunks.size - staleAutomaticChunks.size - memChunks.size
                ragDebugLogs.add("RAG split retrieval: document candidates=${docChunks.size}; ignored legacy document chunks=${legacyDocChunks.size}; ignored embedding-mismatch document chunks=${mismatchedDocChunks.size}; chat_memory candidates=${allMemChunks.size}; active context messages=${activeContextMessageIds.size}; eligible chat_memory after context filter=${memChunks.size}.")
                if (legacyDocChunks.isNotEmpty() || mismatchedDocChunks.isNotEmpty()) {
                    ragDebugLogs.add("Document RAG index uses a different or unknown embedding model. Rebuild the character card RAG index before judging recall quality.")
                }
                if (filteredMemCount > 0) {
                    ragDebugLogs.add("Filtered $filteredMemCount chat_memory chunks because they overlap messages already sent in the normal context window.")
                }
                if (staleAutomaticChunks.isNotEmpty()) {
                    ragDebugLogs.add("Ignored ${staleAutomaticChunks.size} stale automatic memory chunks. Rebuild them from the RAG library page.")
                }

                ragDebugLogs.add("数据库向量块查询完成。知识库文档块数: ${docChunks.size}, 对话记忆块数: ${memChunks.size} (已排除角色设定块)")

                if (docChunks.isEmpty() && memChunks.isEmpty()) {
                    ragDebugLogs.add("警告：数据库中未检索到任何知识库文档或对话记忆块。")
                    emptyList()
                } else {
                    ragDebugLogs.add("Retrieval planner uses current chat model: ${modelConfig.displayName}")
                    val retrievalPlanResult = retrievalPlanner.plan(
                        currentUserContent = currentRetrievalUserContent,
                        contextMessages = retrievalCredentialMsgs,
                        characterName = charCard.name,
                        modelConfig = modelConfig
                    )
                    val retrievalPlan = retrievalPlanResult.plan
                    if (retrievalPlan != null) {
                        ragDebugLogs.add(retrievalPlan.toDebugLog())
                    } else {
                        ragDebugLogs.add(
                            buildString {
                                append("Retrieval planner failed. Fallback to local mixed retrieval query.")
                                retrievalPlanResult.failureReason?.let { append(" reason=$it") }
                            }
                        )
                    }
                    ragDebugLogs.add(
                        buildString {
                            append("Raw planner response preview (${retrievalPlanResult.rawResponsePreview.length} chars):\n")
                            append(retrievalPlanResult.rawResponsePreview.ifBlank { "<empty>" })
                        }
                    )

                    if (retrievalPlan != null &&
                        !retrievalPlan.shouldRecall
                    ) {
                        ragDebugLogs.add("Retrieval planner skipped RAG: no topic/query/entity returned.")
                        emptyList()
                    } else {
                    val ragQuery = retrievalPlan?.toRagQuery(
                        currentRetrievalUserContent,
                        retrievalCredentialMsgs
                    ) ?: buildRagQuery(currentRetrievalUserContent, retrievalCredentialMsgs)
                    val queryEmbedding = ChatBarApp.instance.embeddingService.getEmbedding(ragQuery, embeddingConfig)
                    ragDebugLogs.add("RAG query text (${ragQuery.length} chars):\n${ragQuery.take(1200)}")
                    ragDebugLogs.add("RAG retrieval credentials: last_assistant=${retrievalCredentialMsgs.size}, current_user=1.")
                    ragDebugLogs.add("查询文本 Embedding 计算完成。维度: ${queryEmbedding.size}")

                    val rankedDocChunks = if (ragSourcePlan.includeDocuments) {
                        rankChunksByMultiRoute(
                            chunks = docChunks,
                            queryEmbedding = queryEmbedding,
                            ragQuery = ragQuery,
                            embeddingKey = currentEmbeddingKey,
                            routeLimit = routeCandidateLimit(appSettings.docRagTopK, docChunks.size)
                        )
                    } else {
                        emptyList()
                    }

                    val rankedMemChunks = if (ragSourcePlan.includeMemory) {
                        rankChunksByMultiRoute(
                            chunks = searchableMemChunks,
                            queryEmbedding = queryEmbedding,
                            ragQuery = ragQuery,
                            embeddingKey = currentEmbeddingKey,
                            routeLimit = routeCandidateLimit(appSettings.memoryRagTopK, searchableMemChunks.size)
                        )
                    } else {
                        emptyList()
                    }

                    val mismatchedSourceLabelCount = docChunks.count { it.hasMismatchedSourceLabel() }
                    if (mismatchedSourceLabelCount > 0) {
                        ragDebugLogs.add("Document chunk source integrity warning: mismatched content source vs metadata source=$mismatchedSourceLabelCount/${docChunks.size}. Rebuild index if this stays non-zero.")
                    }

                    val topDocCandidates = rankedDocChunks.take(routeCandidateLimit(appSettings.docRagTopK, rankedDocChunks.size))
                    val eligibleDocCandidates = topDocCandidates.filter {
                        it.vectorScore?.let { score -> score >= appSettings.docRagSimilarityThreshold } == true ||
                            it.lexicalScore >= DOCUMENT_LEXICAL_ACCEPT_THRESHOLD
                    }
                    val topDocChunks = eligibleDocCandidates.withSourceDiversity(appSettings.docRagTopK)
                    if (topDocCandidates.isNotEmpty() && topDocChunks.isEmpty()) {
                        ragDebugLogs.add(
                            "Document RAG topK candidates all below threshold ${appSettings.docRagSimilarityThreshold}. Best scores: " +
                                topDocCandidates.take(5).joinToString(", ") { "%.4f".format(it.combinedScore) }
                        )
                    }
                    val eligibleMemChunks = rankedMemChunks.filter {
                        it.vectorScore?.let { score -> score >= appSettings.memoryRagSimilarityThreshold } == true ||
                            it.lexicalScore >= MEMORY_LEXICAL_ACCEPT_THRESHOLD
                    }
                    val currentRecallIds = replyRemovalCoordinator.selectCurrentRecallIds(
                        sessionId, eligibleMemChunks.map { it.chunk }, appSettings.memoryRagTopK
                    ) { PlaceholderRenderer.renderMessage(it, activePlayerNameOrNull, charCard.effectiveBotName) }
                    val topMemChunks = eligibleMemChunks.filter { it.chunk.id in currentRecallIds }
                    if (rankedDocChunks.isNotEmpty()) {
                        ragDebugLogs.add(
                            "Document multi-route top scores: " +
                                rankedDocChunks.take(10).joinToString("\n") { rank ->
                                    val chunk = rank.chunk
                                    val metaSource = chunk.metadata["sourceLabel"]
                                        ?: chunk.metadata["fileName"]
                                        ?: chunk.id
                                    val contentSource = chunk.contentSourceLabel() ?: "no-content-source"
                                    "rrf=${"%.4f".format(rank.rrfScore)} combined=${"%.4f".format(rank.combinedScore)} vector=${rank.vectorScore?.let { "%.4f".format(it) } ?: "-"}@${rank.vectorRank ?: "-"} lexical=${"%.4f".format(rank.lexicalScore)}@${rank.lexicalRank ?: "-"} | meta=$metaSource | content=$contentSource"
                                }
                        )
                        val topSources = rankedDocChunks.take(20)
                            .map { it.chunk.metadata["sourceLabel"] ?: it.chunk.metadata["fileName"] ?: "unknown" }
                            .groupingBy { it.substringBefore(" > ") }
                            .eachCount()
                        ragDebugLogs.add("Document top20 source distribution: $topSources")
                        val finalSources = topDocChunks
                            .map { it.chunk.sourceDiversityKey() }
                            .groupingBy { it }
                            .eachCount()
                        ragDebugLogs.add("Document final source distribution after local rerank: $finalSources")
                    }
                    if (rankedMemChunks.isNotEmpty()) {
                        ragDebugLogs.add(
                            "Chat memory multi-route top scores: " +
                                rankedMemChunks.take(10).joinToString("\n") { rank ->
                                    "rrf=${"%.4f".format(rank.rrfScore)} combined=${"%.4f".format(rank.combinedScore)} vector=${rank.vectorScore?.let { "%.4f".format(it) } ?: "-"}@${rank.vectorRank ?: "-"} lexical=${"%.4f".format(rank.lexicalScore)}@${rank.lexicalRank ?: "-"} | messageIds=${rank.chunk.messageIds()}"
                                }
                        )
                    }

                    if (ragSourcePlan.includeDocuments) {
                        ragDebugLogs.add("知识库文档召回完成。阈值: ${appSettings.docRagSimilarityThreshold}, Top-K: ${appSettings.docRagTopK}。召回块数: ${topDocChunks.size}")
                    }
                    if (ragSourcePlan.includeMemory) {
                        ragDebugLogs.add("对话记忆召回完成。阈值: ${appSettings.memoryRagSimilarityThreshold}, Top-K: ${appSettings.memoryRagTopK}。召回块数: ${topMemChunks.size}")
                    }

                    val finalCards = (topDocChunks.map { it.chunk } +
                        topMemChunks.map { it.chunk })
                        .distinctBy { it.id }
                        .map { RetrievedKnowledgeCard.fromChunk(it) }
                    if (finalCards.isNotEmpty()) {
                        ragDebugLogs.add("--- 最终召回的文本块详情 ---")
                        finalCards.forEachIndexed { i, card ->
                            ragDebugLogs.add("[召回 ${i + 1} | 类型: ${card.type} | 来源: ${card.sourceLabel} | ID: ${card.sourceId}]\n${card.content}")
                        }
                    }
                    finalCards
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ragDebugLogs.add("错误：RAG 检索过程中抛出异常: ${e.message}")
                emptyList()
            }
        } else {
            ragDebugLogs.add("RAG 检索未启用：未配置全局 Embedding 模型。")
            emptyList()
        }

        // 5. 组装 System Prompt
        val (wbPrompt, wbOutlets, wbTimed) = buildWorldBookPrompt(
            card = charCard,
            session = currentSession,
            previousTimed = currentSession.timedWorldInfo,
            excludedMessageId = alternativeTargetMessageId,
            transientUserMessage = userMsg.takeIf {
                !persistUserMessage && resumedUserMessage == null &&
                    alternativeTargetMessageId == null && finalUserContent.isNotBlank()
            },
            scanContext = com.example.chatbar.domain.worldbook.WorldBookScanContext.fromCard(
                charCard, activePlayerSetting, activePlayerNameOrNull
            ),
            debugLogs = ragDebugLogs,
            stableSeed = environment.stablePromptSeed,
            stableTimestampMillis = environment.stablePromptTimestamp
        )
        if (!outlineOnly && wbTimed != currentSession.timedWorldInfo) {
            _session.value = chatRepository.updateSessionWorldBookClock(
                sessionId, currentSession.characterCardId, wbTimed
            )
        }
        val replyLength = currentSession.replyLength
        val renderedFormatCardContent = activeFormatCard
            ?.content
            ?.takeIf(String::isNotBlank)
            ?.let { formatCardContent ->
                promptAssembler.renderFormatCardForUserMessage(
                    content = formatCardContent,
                    playerName = activePlayerNameOrNull,
                    botName = charCard.effectiveBotName,
                    worldBookOutlets = wbOutlets,
                    stableSeed = environment.stablePromptSeed,
                    stableTimestampMillis = environment.stablePromptTimestamp
                )
            }
        // 当前输入不属于历史；完整上一轮作为末尾热区，其余消息留在稳定缓存之后。
        val regenTargetUserMsg = resumedUserMessage ?: if (alternativeTargetMessageId != null) {
            contextMsgs.lastOrNull { it.role == MessageRole.USER }
        } else null
        val currentUserContent = when {
            persistUserMessage -> renderSessionText(finalUserContent)
            regenTargetUserMsg != null -> renderSessionText(regenTargetUserMsg.displayContent)
            content.isNotBlank() -> renderSessionText(content)
            else -> null
        }
        val currentUserImages = when {
            persistUserMessage -> userMsgImages
            regenTargetUserMsg != null -> regenTargetUserMsg.images
            else -> emptyList()
        }
        val requestUserContent = currentUserContent?.let { text ->
            FormatCardUserToolPolicy.appendRequestSuffix(
                userContent = text,
                tools = activeFormatCard?.userTools.orEmpty(),
            )
        }
        val currentUserApiMessage = requestUserContent?.let { text ->
            if (currentUserImages.isNotEmpty() && modelConfig.isMultimodal) {
                try {
                    val base64 = encodeImageToBase64(currentUserImages.first())
                    ChatApiMessage.withImage(role = "user", text = text, imageBase64 = base64)
                } catch (e: Exception) {
                    text.takeIf(String::isNotBlank)?.let { ChatApiMessage.text("user", it) }
                }
            } else {
                text.takeIf(String::isNotBlank)?.let { ChatApiMessage.text("user", it) }
            }
        }
        val narrativeEcho = NarrativeHistoryEcho.forDispatchedRequest(
            requestNarrativeMode,
            renderedFormatCardContent,
            modelConfig.formatPromptPosition,
            hasCurrentUser = currentUserApiMessage != null,
        )
        val latestMessageId = when {
            persistUserMessage -> userMsg.id
            regenTargetUserMsg != null -> regenTargetUserMsg.id
            else -> null
        }
        val promptMessageGroups = contextWindowManager.getPromptMessageGroups(
            contextMessages = contextMsgs,
            latestMessageId = latestMessageId
        )
        val requirementsSystemPrompt =
            PromptTemplates.currentTurnOutputRequirementsSystemPrompt(
                formatCardContent = renderedFormatCardContent,
                replyLength = replyLength,
                includeFormatHistoryContinuityNotice =
                    ChatHistoryPromptPolicy.shouldIncludeFormatContinuityNotice(
                        excludeAssistantStatusFromHistory =
                            appSettings.excludeAssistantStatusFromHistory,
                        formatCardContent = renderedFormatCardContent,
                        earlierHistoryMessages = promptMessageGroups.historyMessages
                    )
            )
        fun assemblePromptLayers() =
            promptAssembler.assembleCachePromptLayers(
                characterCard = charCard,
                playerSetting = activePlayerSetting,
                playerName = activePlayerName.takeIf { it.isNotBlank() },
                supplementarySetting = currentSession.supplementarySetting?.takeIf { it.isNotBlank() },
                ragResults = ragResults,
                ragInjectionMode = appSettings.ragInjectionMode,
                replyLength = replyLength,
                replyLanguage = currentSession.replyLanguage?.takeIf { it.isNotBlank() },
                memoryArchive = null,
                memoryHeadAndTimeline = null,
                worldBookPrompt = wbPrompt,
                worldBookOutlets = wbOutlets,
                narrativeMode = requestNarrativeMode,
                stableSeed = environment.stablePromptSeed,
                stableTimestampMillis = environment.stablePromptTimestamp
            )
        val memoryView = if (currentSession.longTermMemoryEnabled) {
            longTermMemoryService.promptView(sessionId).also { view ->
                check(view.usedArchiveChars == 0 || view.archive.isNotBlank()) {
                    "长期记忆Archive有正文，但请求快照为空"
                }
            }
        } else {
            null
        }
        val renderedMemoryArchive = memoryView?.archive?.let(renderSessionText)
        val renderedMemoryHeadAndTimeline = memoryView?.headAndTimeline?.let(renderSessionText)
        val promptLayers = assemblePromptLayers()
        val positionedRequirementsSystemPrompt = joinPromptParts(
            requirementsSystemPrompt,
            promptLayers.replyConstraintsSystemPrompt,
            PromptTemplates.replyTailSystemPrompt(
                replyLength = replyLength,
                roleplaySpeakerFormatEnabled = _assistantSegmentedBubblesEnabled.value,
                characterNames = charCard.characters.map { it.name }
            )
        )
        val stablePrefixMessages = buildCcbStablePrefixMessages(
            coreSystemPrompt = promptLayers.coreSystemPrompt,
            stableContextSystemPrompt = promptLayers.stableContextSystemPrompt,
            positionedRequirementsSystemPrompt = positionedRequirementsSystemPrompt,
            formatPromptPosition = modelConfig.formatPromptPosition,
            settingReferenceSystemPrompt = promptLayers.settingReferenceSystemPrompt,
            playerSystemPrompt = promptLayers.playerSystemPrompt,
            supplementarySystemPrompt = promptLayers.supplementarySystemPrompt,
            narrativeModeSystemPrompt = promptLayers.narrativeModeSystemPrompt
        )
        val promptCacheKey = stablePrefixMessages
            .takeIf { promptLayers.stablePrefixCacheable && it.isNotEmpty() }
            ?.let(PromptCacheKeyFactory::cacheKey)

        val apiMessages = stablePrefixMessages.toMutableList()
        narrativeEcho.recordDispatchedCharacterCore(
            promptLayers.coreSystemPrompt,
            hasCustomInstructions = charCard.systemPrompt.isNotBlank(),
        )
        narrativeEcho.recordDispatchedCharacterSettingsHeadings(promptLayers.stableContextSystemPrompt)
        promptLayers.recordDispatchedWorldBookHeadings(narrativeEcho)
        narrativeEcho.recordDispatchedSupplementarySettings(promptLayers.supplementarySystemPrompt)
        narrativeEcho.recordDispatchedPlayerSettings(promptLayers.playerSystemPrompt)

        suspend fun addContextMessage(
            msg: ChatMessage,
            zone: ChatHistoryPromptZone
        ) {
            val role = msg.role.name.lowercase()
            val rawSourceText = actionProjection.sourceForHistory(
                msg, stripStatus = appSettings.excludeAssistantStatusFromHistory &&
                    zone == ChatHistoryPromptZone.EARLIER_HISTORY,
            )
            val sourceText = if (appSettings.stripHistoryThinkingEnabled && msg.role == MessageRole.ASSISTANT) {
                ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(rawSourceText)
            } else {
                rawSourceText
            }
            val renderedBody = renderSessionText(sourceText)
            val hasSupportedImage = msg.images.isNotEmpty() &&
                modelConfig.isMultimodal &&
                msg.role == MessageRole.USER
            val payloadText = ChatHistoryPromptPolicy.payloadText(
                renderedBody = renderedBody,
                hasSupportedImage = hasSupportedImage
            ) ?: return
            val history = ChatHistoryPromptPolicy.renderedHistory(
                msg, payloadText,
                narrativeModesEnabled = requestNarrativeMode != null,
                legacyHistoryWrapperDeclaredAsOutput = narrativeEcho.declaresLegacyHistoryWrapper,
            )
            val text = history.text
            if (hasSupportedImage) {
                try {
                    val base64 = encodeImageToBase64(msg.images.first())
                    apiMessages.add(
                        ChatApiMessage.withImage(
                            role = role,
                            text = text,
                            imageBase64 = base64
                        )
                    )
                } catch (e: Exception) {
                    if (renderedBody.isBlank()) return
                    apiMessages.add(ChatApiMessage.text(role, text))
                }
            } else {
                apiMessages.add(ChatApiMessage.text(role, text))
            }
            when (msg.role) {
                MessageRole.ASSISTANT -> narrativeEcho.recordHistoryProjection(
                    payloadText, text, history.retainsLegacyFraming,
                )
                MessageRole.USER -> narrativeEcho.recordNarrativePrompt("", text)
                else -> Unit
            }
        }

        fun addHistorySectionHeading(section: String) {
            val heading = PromptTemplates.sectionHeading(section)
            apiMessages.add(ChatApiMessage.text("system", heading))
            narrativeEcho.recordDispatchedHistoryHeading(heading)
        }

        // Archive 位于设定确认之后、原始聊天历史之前。
        ChatRequestMemoryPolicy.archiveMessage(renderedMemoryArchive)?.let(apiMessages::add)
        if (promptMessageGroups.historyMessages.isNotEmpty()) {
            addHistorySectionHeading(PromptTemplates.SECTION_CHAT_HISTORY)
        }
        for (msg in promptMessageGroups.historyMessages) {
            addContextMessage(
                msg = msg,
                zone = ChatHistoryPromptZone.EARLIER_HISTORY
            )
        }

        // 记忆召回紧接历史，HEAD 保持在上一轮之前。
        val outlineMessage = outlineSnapshot.injection(renderSessionText)
        ChatRequestMemoryPolicy.orderedDynamicMessages(
            worldBookAndRag = promptLayers.memoryRagSystemPrompt,
            archive = null,
            headAndTimeline = memoryView?.headAndTimeline,
            playerName = activePlayerNameOrNull,
            botName = charCard.effectiveBotName,
            storyOutline = outlineMessage
        ).forEach(apiMessages::add)
        if (promptMessageGroups.previousTurnMessages.isNotEmpty()) {
            addHistorySectionHeading(PromptTemplates.SECTION_PREVIOUS_TURN)
        }
        for (msg in promptMessageGroups.previousTurnMessages) {
            addContextMessage(
                msg = msg,
                zone = ChatHistoryPromptZone.PREVIOUS_TURN
            )
        }

        apiMessages.add(ChatApiMessage.text(
            "system", PromptTemplates.CCB_CONTINUATION_SYSTEM_PROMPT.trimIndent().trim()
        ))
        val postUserSystemPrompt = buildCcbFinalTailSystemPrompt(
            postHistorySystemPrompt = promptLayers.tailSystemPrompt,
            positionedRequirementsSystemPrompt = positionedRequirementsSystemPrompt,
            formatPromptPosition = modelConfig.formatPromptPosition
        )

        // 3. 本次用户输入；随后加入可选强提示 System 和 CCB assistant 开写尾缀。
        narrativeEcho.recordNarrativePrompt(promptLayers.narrativeModeSystemPrompt, null)
        var directorPrefixSize = apiMessages.size
        if (currentUserApiMessage != null && outlineOnly) {
            apiMessages.add(currentUserApiMessage)
            directorPrefixSize = apiMessages.size
        } else if (currentUserApiMessage != null) {
            val strongPromptSystemSuffix = FormatCardUserToolPolicy.strongPromptSystemSuffix(
                activeFormatCard?.userTools.orEmpty()
            )
            val narrativeModeTail = ChatHistoryPromptPolicy.narrativeTailDispatch(
                requestNarrativeMode,
                contextMsgs,
                alternativeTargetMessageId?.let { chatRepository.getMessage(it, sessionId) },
            )
            directorPrefixSize = appendCurrentUserAndCcbTailMessages(
                messages = apiMessages,
                userMessage = currentUserApiMessage,
                strongPromptSystemSuffix = strongPromptSystemSuffix,
                postUserSystemPrompt = postUserSystemPrompt,
                narrativeModeSystemPrompt = narrativeModeTail.text
            )
            narrativeModeTail.record(narrativeEcho, requestUserContent)
            narrativeEcho.recordCurrentLiteralTags(currentUserContent)
            narrativeEcho.recordDispatchedPostHistory(
                promptLayers.tailSystemPrompt,
                hasCustomInstructions = charCard.postHistoryInstructions.isNotBlank(),
            )
            narrativeEcho.recordAuthoredOutput(strongPromptSystemSuffix)
        }

        ChatRequestMemoryPolicy.requireArchiveIncluded(apiMessages, renderedMemoryArchive)
        val promptSystemDebug = apiMessages
            .asSequence()
            .filter { it.role == "system" }
            .mapNotNull { (it.content as? JsonPrimitive)?.contentOrNull }
            .filter(String::isNotBlank)
            .joinToString("\n\n")

        return PreparedChatRequest(
            messages = apiMessages,
            narrativeEcho = narrativeEcho,
            promptCacheKey = promptCacheKey,
            ragDebugLogs = ragDebugLogs,
            promptSystemDebug = promptSystemDebug,
            directorForkPrefix = if (outlineSnapshot.enabled) apiMessages.take(directorPrefixSize) else emptyList(),
            hasExistingOutline = outlineMessage != null
        )
    }

    private suspend fun persistGeneratedAssistantMessage(
        generatedMessage: ChatMessage,
        regenerationTarget: RegenerationTarget?
    ): ChatMessage? {
        if (regenerationTarget == null) {
            return chatRepository.addMessage(generatedMessage)
        }

        val old = regenerationTarget.message
        val updated = MessageAlternativeVersionPolicy.append(
            message = old,
            content = generatedMessage.content,
            newVersionId = MessageAlternativeVersionPolicy.newVersionId(old),
            narrativeMode = generatedMessage.narrativeMode,
            actionOptionsFormat = generatedMessage.actionOptionsFormat
        ).copy(reasoningContent = generatedMessage.reasoningContent)
        longTermMemoryService.preserveActionProjectionBeforeMutation(old, updated)
        return fishAudioCoordinator.switchDisplayedVersion(old, updated, regenerationTarget.timelineRevision)?.also {
            invalidateActionMemoryDependingOn(old.id)
        }
    }

    /**
     * 删除特定消息
     */
    private fun updateLongTermMemoryAfterReply(
        session: ChatSession,
        modelConfig: ModelConfig,
        contextWindowSize: Int
    ) {
        if (!session.longTermMemoryEnabled) return
        ChatBarApp.instance.longTermMemoryAutoMaintenanceCoordinator.enqueue(
            sessionId,
            MemoryMaintenanceTrigger.REPLY_PERSISTED
        )
    }

    fun deleteMessage(messageId: String) =
        deleteMessage(messageId, _messages.value.firstOrNull { it.id == messageId })

    fun deleteMessage(expected: ChatMessage) = deleteMessage(expected.id, expected)

    private fun deleteMessage(messageId: String, expected: ChatMessage?) {
        viewModelScope.launch {
            commitDeletion("删除消息失败") {
                if (expected == null) {
                    if (!chatRepository.deleteMessageIfUnchanged(messageId, sessionId, null)) throw ReplyRemovalConflict()
                } else {
                    longTermMemoryService.preserveActionProjectionBeforeMutation(expected)
                    replyRemovalCoordinator.remove(expected, replacement = null, versionId = null)
                    fishAudioCoordinator.cancelForMessage(sessionId, messageId)
                }
                Unit
            } ?: return@launch
            publishMessageDeletion(messageId, replacement = null)
            updateMemoryAfterDeletion {
                if (expected == null) clearRemovedReplyMemory(messageId, sourceTurnId = null)
                else if (ChatMemoryIndexPolicy.contributesToIndex(expected)) refreshMemoryAfterMessageDeletion(expected)
            }
        }
    }

    private fun publishMessageDeletion(messageId: String, replacement: ChatMessage?) {
        if (replacement == null) selectNeighborWindowAnchor(messageId)
        messageRefreshSequence.incrementAndGet()
        _messages.update { messages ->
            messages.mapNotNull { if (it.id == messageId) replacement else it }
        }
        refreshMessages()
    }

    private fun updateMemoryAfterDeletion(update: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                update()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(CHAT_VIEW_MODEL_TAG, "Post-deletion RAG refresh failed: ${error.javaClass.name}")
            }
        }
    }

    private fun observeMemorySourceRepairProgress() {
        viewModelScope.launch {
            var observedTask = false
            longTermMemoryAutoMaintenanceCoordinator.sourceRepairProgress.collect { tasks ->
                val progress = tasks[sessionId]
                memorySourceRepairProgress = progress
                if (progress != null) {
                    observedTask = true
                    _longTermMemoryUiState.update { current ->
                        current.copy(
                            sourceRepairProgress = progress,
                            memoryState = current.memoryState?.copy(
                                sourceRepair = current.memoryState.sourceRepair.copy(
                                    status = MemorySourceRepairStatus.RUNNING,
                                    error = null
                                )
                            ),
                            error = null
                        )
                    }
                } else if (observedTask) {
                    observedTask = false
                    refreshMemoryAfterAction(null)
                }
            }
        }
    }

    fun deleteImage(messageId: String, imagePath: String) {
        viewModelScope.launch {
            val message = commitDeletion("删除图片失败") {
                chatRepository.getMessageForDeletion(messageId, sessionId)
            } ?: return@launch
            if (imagePath !in message.images) return@launch
            val remaining = message.images.filterNot { it == imagePath }
            val commit = commitDeletion("删除图片失败") {
                val wholeRemoval = if (remaining.isEmpty() && message.displayContent.isBlank() &&
                    MessageAlternativeVersionPolicy.versions(message).none { it.content.isNotBlank() }
                ) {
                    longTermMemoryService.preserveActionProjectionBeforeMutation(message)
                    replyRemovalCoordinator.removeIfUnvoiced(message)?.also {
                        fishAudioCoordinator.cancelForMessage(sessionId, messageId)
                    }
                } else null
                wholeRemoval ?: ReplyRemovalCoordinator.RemovalCommit(
                    replyRemovalCoordinator.commitRetainedReply(
                        message,
                        message.copy(
                            images = remaining,
                            generatedImageMetadata = message.generatedImageMetadata.filter { it.imagePath in remaining }
                        ),
                        listOf(imagePath)
                    )
                )
            } ?: return@launch
            publishMessageDeletion(messageId, commit.replacement)
        }
    }

    /**
     */
    fun editMessage(messageId: String, content: String, imagePaths: List<String>) {
        viewModelScope.launch {
            if (content.isBlank() && imagePaths.isEmpty()) return@launch
            val oldMessage = commitDeletion("读取待编辑的消息失败") {
                chatRepository.getMessageForDeletion(messageId, sessionId)
            } ?: return@launch

            applyMessageEdit(
                oldMessage = oldMessage,
                content = content,
                imagePaths = imagePaths,
                deleteRemovedImages = true
            )
        }
    }

    fun editMessageSegment(
        expected: ChatMessage,
        start: Int,
        endExclusive: Int,
        replacement: String
    ) {
        viewModelScope.launch {
            val deletingSegment = replacement.isEmpty()
            if (_isResponding.value || _saveSlotOperation.value.busy) {
                val message = "请等待回复或读档完成后再编辑片段"
                if (deletingSegment) _deletionNotices.tryEmit(message) else _messageActionError.value = message
                return@launch
            }
            val messageId = expected.id
            val current = if (deletingSegment) {
                commitDeletion("删除片段失败") {
                    chatRepository.getMessageForDeletion(messageId, sessionId)
                } ?: return@launch
            } else chatRepository.getMessage(messageId, sessionId)
            if (current != expected || start !in expected.displayContent.indices ||
                endExclusive <= start || endExclusive > expected.displayContent.length) {
                if (deletingSegment) showDeletionConflict()
                else _messageActionError.value = "回复片段已变化，请重新打开片段操作"
                return@launch
            }
            val oldMessage = expected
            val editOutcome = editRoleplayMessageSegment(
                message = oldMessage,
                start = start,
                endExclusive = endExclusive,
                replacement = replacement
            )
            val updatedMessage = editOutcome.message
            if (updatedMessage == null) {
                deleteMessage(messageId, oldMessage)
                return@launch
            }

            val oldVersionId = MessageAlternativeVersionPolicy.activeVersionId(oldMessage)
            if (MessageAlternativeVersionPolicy.activeVersionId(updatedMessage) != oldVersionId) {
                commitReplyAlternativeRemoval(oldMessage, oldVersionId, updatedMessage)
                return@launch
            }
            applyMessageEdit(
                oldMessage = oldMessage,
                content = updatedMessage.content,
                imagePaths = updatedMessage.images,
                deleteRemovedImages = false,
                deletingSegment = deletingSegment
            )
        }
    }

    private suspend fun applyMessageEdit(
        oldMessage: ChatMessage,
        content: String,
        imagePaths: List<String>,
        deleteRemovedImages: Boolean,
        deletingSegment: Boolean = false
    ) {
        val edited = MessageAlternativeVersionPolicy.editCurrentContent(
            message = oldMessage,
            content = content
        ).copy(
            images = imagePaths,
            generatedImageMetadata = oldMessage.generatedImageMetadata
                .filter { it.imagePath in imagePaths }
        )
        val updatedMessage = MessageFormatRepairPolicy.updateCurrentNotice(edited, null)

        val removedImages = if (deleteRemovedImages) oldMessage.images.filterNot(imagePaths::contains) else emptyList()
        val deletingText = deletingSegment || (oldMessage.displayContent.isNotBlank() && content.isBlank())
        if (deletingText || removedImages.isNotEmpty()) {
            val saved = commitDeletion(if (deletingText) "删除内容失败" else "删除图片失败") {
                longTermMemoryService.preserveActionProjectionBeforeMutation(oldMessage, updatedMessage)
                replyRemovalCoordinator.commitRetainedReply(oldMessage, updatedMessage, removedImages)
            } ?: return
            publishMessageDeletion(saved.id, saved)
            if (oldMessage.displayContent != saved.displayContent ||
                oldMessage.displayActionOptionsFormat != saved.displayActionOptionsFormat) {
                updateMemoryAfterDeletion { refreshMemoryAfterMessageEdit(saved, cleanupSupersededMemory = false) }
            }
        } else {
            longTermMemoryService.preserveActionProjectionBeforeMutation(oldMessage, updatedMessage)
            if (chatRepository.updateMessageIfUnchanged(oldMessage, updatedMessage) == null) {
                _messageActionError.value = "消息已变化，请重新操作"
                return
            }
            refreshMessages()
            refreshMemoryAfterMessageEdit(updatedMessage)
        }
    }

    private suspend fun refreshMemoryAfterMessageEdit(
        updatedMessage: ChatMessage,
        cleanupSupersededMemory: Boolean = true
    ) {
        val messageId = updatedMessage.id
        if (cleanupSupersededMemory && updatedMessage.role == MessageRole.ASSISTANT) {
            invalidateActionMemoryDependingOn(messageId)
        }
        val revision = chatRepository.ragSourceRevision(sessionId)
        val contextSize = effectiveContextWindowSize()
        val recentAndTurn = chatRepository.getContextCandidateMessages(
            sessionId = sessionId,
            recentTurnCount = contextSize + 8,
            includeSourceTurnIds = setOfNotNull(updatedMessage.sourceTurnId)
        )
        val allMessages = if (recentAndTurn.any { it.id == messageId }) {
            recentAndTurn
        } else {
            (recentAndTurn + chatRepository.getInitialMessagePage(sessionId, messageId).messages)
                .distinctBy(ChatMessage::id)
                .sortedWith(ChatMessage.TimelineComparator)
        }
        val live = allMessages.firstOrNull { it.id == updatedMessage.id } ?: return
        val sourceMessages = live.sourceTurnId?.let { id -> allMessages.filter { it.sourceTurnId == id } }
        val renderContext = placeholderRenderContext()
        val renderedMessages = allMessages.renderWith(renderContext)
        val turn = ChatMemoryIndexPolicy.buildTurns(renderedMessages)
            .firstOrNull { messageId in it.messageIds || live.sourceTurnId != null && live.sourceTurnId == it.sourceTurnId }
        val activeIds = contextWindowManager
            .getRecentMessages(allMessages, contextSize)
            .mapTo(mutableSetOf()) { it.id }
        val indexableTurn = turn?.takeIf { it.messageIds.none { id -> id in activeIds } }
        if (indexableTurn != null) {
            val embeddingConfig = modelResolver.embeddingModel(settingsRepository.getAppSettings())
            if (embeddingConfig != null) {
                try {
                    AiBackgroundWorkManager.run(sessionId) {
                        indexTimelineTurnMemory(indexableTurn, embeddingConfig, revision, sourceMessages,
                            cleanupSupersededMemory)
                    }
                    return
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // A failed embedding must not leave the old reply text searchable.
                }
            }
        }
        if (cleanupSupersededMemory) {
            replyRemovalCoordinator.publishReplyMemory(
                sessionId, revision, live.sourceTurnId, turn?.messageIds.orEmpty() + messageId, emptyList(),
                sourceMessages = sourceMessages,
                keepCurrent = turn?.let(::ChatMemoryProjection)
            )
        }
    }

    private suspend fun refreshMemoryAfterMessageDeletion(deletedMessage: ChatMessage) {
        val remainingTurnMessage = deletedMessage.sourceTurnId?.let { sourceTurnId ->
            chatRepository.getMessagesForSourceTurn(sessionId, sourceTurnId).firstOrNull()
        }
        if (remainingTurnMessage != null) {
            refreshMemoryAfterMessageEdit(remainingTurnMessage, cleanupSupersededMemory = false)
        }
    }

    private suspend fun invalidateActionMemoryDependingOn(messageId: String) =
        replyRemovalCoordinator.withStoredReplyMemory {
            ChatBarApp.instance.ragRepository.deleteChatMemoryDependingOnActionReply(sessionId, messageId)
        }

    private suspend fun clearRemovedReplyMemory(messageId: String, sourceTurnId: String?) {
        val revision = chatRepository.ragSourceRevision(sessionId)
        if (chatRepository.getMessage(messageId, sessionId) == null) {
            replyRemovalCoordinator.publishReplyMemory(sessionId, revision, sourceTurnId, setOf(messageId), emptyList())
        }
    }

    fun switchAssistantAlternative(messageId: String, direction: Int) {
        viewModelScope.launch {
            try {
                val message = _messages.value.find { it.id == messageId }
                    ?: chatRepository.getMessage(messageId, sessionId)
                    ?: return@launch
                if (message.role != MessageRole.ASSISTANT || message.alternatives.size <= 1) return@launch
                val isRecent = contextWindowManager
                    .getRecentMessages(_messages.value, effectiveContextWindowSize())
                    .any { it.id == messageId }
                if (!isRecent) return@launch
                val nextIndex = (message.currentAlternativeIndex + direction)
                    .coerceIn(0, message.alternatives.lastIndex)
                if (nextIndex == message.currentAlternativeIndex) return@launch
                val updated = MessageAlternativeVersionPolicy.select(message, nextIndex)
                longTermMemoryService.preserveActionProjectionBeforeMutation(message, updated)
                val committed = fishAudioCoordinator.switchDisplayedVersion(message, updated)
                replaceMessagesFromRepository()
                check(committed != null) { "消息已变化，请重新操作" }
                invalidateActionMemoryDependingOn(messageId)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _messageActionError.value = error.message ?: "切换备选失败" }
        }
    }

    private suspend fun isMessageInActiveContextWindow(messageId: String): Boolean {
        val contextWindowSize = effectiveContextWindowSize()
        val messages = chatRepository.getContextCandidateMessages(
            sessionId,
            recentTurnCount = contextWindowSize + 4
        )
        return contextWindowManager.getRecentMessages(messages, contextWindowSize).any { it.id == messageId }
    }

    private suspend fun indexMessagesLeavingContextWindow(
        contextWindowSize: Int,
        embeddingConfig: EmbeddingConfig
    ) {
        val revision = chatRepository.ragSourceRevision(sessionId)
        val allMessages = chatRepository.getContextCandidateMessages(
            sessionId,
            recentTurnCount = contextWindowSize + 8
        )
        if (!replyRemovalCoordinator.withCurrentRagSources(sessionId, revision) {
                ChatBarApp.instance.ragRepository.pruneChatMemory(
                    sessionId = sessionId,
                    liveMessageIds = chatRepository.getMessageIds(sessionId)
                )
            }) return
        if (chatRepository.getMessageTurnCount(sessionId) <= contextWindowSize) return
        val activeMessages = contextWindowManager.getRecentMessages(allMessages, contextWindowSize)
        val activeIds = activeMessages.map { it.id }.toSet()
        val embeddingKey = ragManager.embeddingKey(embeddingConfig)
        val storedChunks = ChatBarApp.instance.ragRepository
            .getAllChunksForSession(sessionId)
        val manualChunkIds = storedChunks.filter(ChatMemoryIndexPolicy::isManualChunk).mapTo(mutableSetOf()) { it.id }
        val currentAutomaticChunks = storedChunks
            .filter(ChatMemoryIndexPolicy::isAutomaticChunk)
            .filterNot(ChatMemoryIndexPolicy::needsAutomaticRebuild)
            .associateBy { it.id }
        val renderContext = placeholderRenderContext()
        val sourceMessages = allMessages.groupBy(ChatMessage::sourceTurnId)
        val turnsToIndex = ChatMemoryIndexPolicy.buildIndexableTurns(
            messages = allMessages.renderWith(renderContext),
            activeMessageIds = activeIds
        )
            .filter { turn ->
                val expectedContentsById = ChatMemoryIndexPolicy.contentsForIndex(turn)
                    .mapIndexed { chunkIndex, content ->
                        chatMemoryChunkId(sessionId, turn.identityKey, chunkIndex) to content
                    }
                    .toMap()
                    .minus(manualChunkIds)
                val currentTurnChunkIds = currentAutomaticChunks.values
                    .filter { chunk ->
                        val sameTurn = turn.sourceTurnId != null &&
                            chunk.metadata["sourceTurnId"] == turn.sourceTurnId
                        sameTurn || chunk.messageIds().any { it in turn.messageIds }
                    }
                    .mapTo(mutableSetOf()) { it.id }
                currentTurnChunkIds != expectedContentsById.keys ||
                    expectedContentsById.any { (chunkId, content) ->
                        val existing = currentAutomaticChunks[chunkId]
                        existing == null ||
                            existing.messageIds() != turn.messageIds ||
                            existing.metadata["embeddingKey"] != embeddingKey ||
                            existing.metadata["sourceHash"] != ragManager.hashContent(content)
                    }
            }
            .takeLast(2)
        for (turn in turnsToIndex) {
            if (!indexTimelineTurnMemory(turn, embeddingConfig, revision, sourceMessages[turn.sourceTurnId])) return
        }
    }

    private suspend fun indexTimelineTurnMemory(
        turn: ChatMemoryTurn,
        embeddingConfig: EmbeddingConfig,
        revision: ChatRagSourceRevision,
        sourceMessages: List<ChatMessage>?,
        cleanupSuperseded: Boolean = true
    ): Boolean {
        val chunks = ragManager.embedTimelineTurnMemory(turn, sessionId, embeddingConfig)
        return replyRemovalCoordinator.publishReplyMemory(
            sessionId, revision, turn.sourceTurnId, turn.messageIds, chunks,
            sourceMessages = sourceMessages.takeIf { turn.confirmedChoices.isEmpty() },
            cleanupSuperseded = cleanupSuperseded
        )
    }

    fun clearHistoryAndMemory() {
        viewModelScope.launch {
            // 1. 删除所有聊天消息
            chatRepository.forEachMessage(sessionId) { message ->
                message.images.forEach { deleteDisposableChatImage(it) }
            }
            storyOutlineCoordinator.cancelAndJoin(sessionId)
            recentStoryOutlineFork.set(null)
            fishAudioCoordinator.cancelAndJoinForSession(sessionId)
            voiceMessageRepository.deleteForSession(sessionId).forEach { voice ->
                ChatBarApp.instance.fishAudioStorage.deleteIfOwned(voice.audioPath)
            }
            chatRepository.deleteMessagesForSession(sessionId)
            chatRepository.deleteScrollPosition(sessionId)
            
            // 2. 清空 RAG 向量库对应的 CHAT_MEMORY 类型
            ChatBarApp.instance.ragRepository.deleteChunksBySource(ChunkSourceType.CHAT_MEMORY, sessionId)
            longTermMemoryService.clear(sessionId)
            
            // 3. 重置 session 预览信息
            chatRepository.getSession(sessionId)?.let { session ->
                val resetSession = session.copy(
                    longTermMemory = "",
                    longTermMemoryUpdatedThroughMessageId = null,
                    nextTimelineTurn = 1,
                    timelineTombstones = emptySet(),
                    memoryHeadCommitId = null,
                    memoryUpdateStatus = MemoryUpdateStatus.IDLE,
                    memoryUpdateError = null,
                    lastMessagePreview = null,
                    lastMessageTime = null
                )
                chatRepository.updateSession(resetSession)
                _session.value = resetSession
            }

            _characterCard.value?.greeting?.takeIf { it.isNotBlank() }?.let { greeting ->
                chatRepository.addMessage(
                    ChatMessage.create(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = greeting
                    )
                )
            }
             
            loadSessionData()
        }
    }

    /** 重新生成指定 AI 文本回复，保留其消息 ID 与时间轴位置。 */
    fun regenerateResponse(messageId: String) {
        if (_isResponding.value || _isArchived.value || _saveSlotOperation.value.busy) return
        val requestNarrativeMode = snapshotNarrativeMode()
        val outlineSnapshot = snapshotStoryOutline()

        viewModelScope.launch {
            val timelineRevision = chatRepository.messageTimelineRevision(sessionId)
            val currentMessages = _messages.value
            val selectedMessage = chatRepository.getMessage(messageId, sessionId) ?: return@launch
            val nearbyMessages = chatRepository.getInitialMessagePage(sessionId, messageId).messages
            val targetMessage = when {
                selectedMessage.role == MessageRole.ASSISTANT && selectedMessage.displayContent.isNotBlank() -> {
                    selectedMessage
                }
                selectedMessage.isRetryableGenerationError() -> {
                    val targetId = regenerationTargetAssistantMessageId(nearbyMessages, selectedMessage.id)
                        ?: return@launch
                    nearbyMessages.firstOrNull { it.id == targetId } ?: return@launch
                }
                else -> return@launch
            }

            if (!chatRepository.isCurrentMessageSnapshot(targetMessage, timelineRevision)) return@launch
            // Repository reads above can suspend while a save-slot operation starts.
            if (_isResponding.value || _isArchived.value || _saveSlotOperation.value.busy) return@launch
            _isResponding.value = true
            val retryErrorMessageId = selectedMessage.id.takeIf { selectedMessage.id != targetMessage.id }
            val generationMessages = currentMessages.filterNot { it.id == retryErrorMessageId }
            hiddenRegenerationMessageId.set(targetMessage.id)
            _messages.value = generationMessages.filterNot { it.id == targetMessage.id }
            _streamingMessage.value = null

            if (!isMessageInActiveContextWindow(targetMessage.id)) {
                _streamingMessage.value = null
                _isResponding.value = false
                hiddenRegenerationMessageId.compareAndSet(targetMessage.id, null)
                _messages.value = currentMessages
                addSystemMessage("This reply is already in long-term memory. Multi-reply regeneration is disabled.")
                return@launch
            }

            if (retryErrorMessageId != null &&
                !chatRepository.deleteMessageIfUnchanged(selectedMessage, timelineRevision)
            ) {
                hiddenRegenerationMessageId.compareAndSet(targetMessage.id, null)
                _isResponding.value = false
                replaceMessagesFromRepository()
                return@launch
            }

            sendMessageInternal(
                content = "",
                requestNarrativeMode = requestNarrativeMode,
                outlineSnapshot = outlineSnapshot,
                imagePaths = emptyList(),
                persistUserMessage = false,
                regenerationTarget = RegenerationTarget(targetMessage, timelineRevision),
                respondingAlreadyStarted = true
            )
        }
    }

    /**
     * 保存会话特定的配置参数
     */
    fun setPersonEnabled(personId: String, enabled: Boolean, onComplete: (Result<Unit>) -> Unit) {
        val cardId = _session.value?.characterCardId
        if (cardId == null || _saveSlotOperation.value.busy) {
            onComplete(Result.failure(IllegalStateException("请等待当前存档操作完成后再修改人物")))
            return
        }
        viewModelScope.launch {
            val result = runCatching {
                val updated = chatRepository.setSessionPersonEnabled(
                    sessionId, cardId, personId, enabled, characterRepository
                )
                _session.value = updated
            }
            onComplete(result)
        }
    }

    fun updateSessionConfig(
        modelId: String?,
        thinkingOverride: String? = _session.value?.thinkingOverride,
        imageModelId: String?,
        novelAiImageModel: NovelAiImageModel?,
        novelAiNaturalLanguageMode: Boolean,
        automaticImageGenerationEnabled: Boolean,
        formatCardId: String?,
        replyLength: Int,
        replyLanguage: String?,
        supplementarySetting: String?,
        playerName: String?,
        playerSetting: String?,
        playerVisualOverrides: com.example.chatbar.data.local.entity.PlayerVisualOverrides? = null,
        playerAvatarSaveLease: com.example.chatbar.domain.chat.PlayerAvatarDraftResources.SaveLease? = null,
        chatBackground: String?,
        audiobookModeEnabled: Boolean?,
        voiceLanguage: String?,
        longTermMemoryEnabled: Boolean,
        longTermMemory: String,
        extraWorldBookIds: List<String> = _session.value?.extraWorldBookIds ?: emptyList(),
        baseline: ChatSession? = null,
        characterParticipation: List<com.example.chatbar.data.local.entity.SessionCharacterParticipation>? = null,
        onComplete: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch(start = if (playerAvatarSaveLease != null) kotlinx.coroutines.CoroutineStart.UNDISPATCHED else kotlinx.coroutines.CoroutineStart.DEFAULT) {
            val result = runCatching {
                val persist: suspend () -> Unit = {
                val s = _session.value ?: error("当前会话尚未加载")
                if ((baseline ?: s).longTermMemoryEnabled != longTermMemoryEnabled) {
                    longTermMemoryService.setEnabled(sessionId, longTermMemoryEnabled)
                }
                val edited = (baseline ?: s).copy(
                    modelId = modelId,
                    thinkingOverride = thinkingOverride,
                    imageModelId = imageModelId,
                    novelAiImageModel = novelAiImageModel,
                    novelAiNaturalLanguageMode = novelAiNaturalLanguageMode,
                    automaticImageGenerationEnabled = automaticImageGenerationEnabled,
                    formatCardId = formatCardId,
                    replyLength = replyLength,
                    replyLanguage = replyLanguage?.takeIf { it.isNotBlank() },
                    supplementarySetting = supplementarySetting?.takeIf { it.isNotBlank() },
                    playerName = playerName?.takeIf { it.isNotBlank() },
                    playerSetting = playerSetting?.takeIf { it.isNotBlank() },
                    playerAvatar = if (playerVisualOverrides != null) playerVisualOverrides.avatar else s.playerAvatar,
                    playerImageProfile = if (playerVisualOverrides != null) playerVisualOverrides.imageProfile else s.playerImageProfile,
                    chatBackground = chatBackground?.takeIf { it.isNotBlank() },
                    characterParticipation = characterParticipation ?: (baseline ?: s).characterParticipation,
                    audiobookModeEnabled = audiobookModeEnabled,
                    voiceLanguage = voiceLanguage?.trim()?.takeIf { it.isNotBlank() },
                    longTermMemoryEnabled = longTermMemoryEnabled,
                    extraWorldBookIds = extraWorldBookIds.distinct()
                )
                val updated = chatRepository.saveSessionSettingsDraft(baseline ?: s, edited) { persisted ->
                    playerAvatarSaveLease?.committed(persisted.playerAvatar)
                }
                _session.value = updated
                }
                if (playerAvatarSaveLease != null) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { persist() }
                else persist()
            }
            playerAvatarSaveLease?.failed()
            onComplete(result)
        }
    }

    /**
     * 创建当前对话的存档
     */
    private suspend fun captureSaveSlot(
        name: String, description: String?, imagePolicy: SaveSlotImagePolicy, includeAudio: Boolean, cancellable: Boolean = true
    ): Pair<SaveSlot, ChatSession> = replyRemovalCoordinator.withSettledSession(sessionId) {
        var packagedSlot: SaveSlot? = null
        var committed = false
        try {
            narrativeModeSaveMutex.withLock { }
            storyOutlineCoreToneSaveMutex.withLock { }
            val memorySnapshot = longTermMemoryService.snapshot(sessionId)
            val curSession = chatRepository.getSession(sessionId) ?: error("当前会话尚未加载")
            val voiceSnapshot = if (includeAudio) voiceMessageRepository.snapshotForSaveSlot(sessionId) else null
            val baseSlot = SaveSlot.create(
                sessionId = sessionId,
                name = NamePolicy.normalize(name),
                description = description?.trim()?.takeIf(String::isNotBlank)
            ).copy(
                schemaVersion = com.example.chatbar.domain.chat.SaveSlotPackageStorage.SCHEMA_VERSION,
                playerSetting = curSession.playerSetting,
                playerAvatar = curSession.playerAvatar,
                playerImageProfile = curSession.playerImageProfile,
                playerName = curSession.playerName,
                supplementarySetting = curSession.supplementarySetting,
                modelId = curSession.modelId,
                imageModelId = curSession.imageModelId,
                novelAiImageModel = curSession.novelAiImageModel,
                novelAiNaturalLanguageMode = curSession.novelAiNaturalLanguageMode,
                automaticImageGenerationEnabled = curSession.automaticImageGenerationEnabled,
                formatCardId = curSession.formatCardId,
                replyLength = curSession.replyLength,
                replyLanguage = curSession.replyLanguage,
                roleplayStyle = curSession.roleplayStyle,
                narrativeMode = curSession.narrativeMode,
                storyOutlineEnabled = curSession.storyOutlineEnabled,
                storyOutline = curSession.storyOutline?.withoutRunningTask(),
                storyOutlineCoreTone = curSession.storyOutlineCoreTone,
                chatBackground = curSession.chatBackground,
                characterParticipation = curSession.characterParticipation,
                autoPauseAbsentPeople = curSession.autoPauseAbsentPeople,
                thinkingOverride = curSession.thinkingOverride,
                audiobookModeEnabled = curSession.audiobookModeEnabled,
                voiceLanguage = curSession.voiceLanguage,
                longTermMemoryEnabled = curSession.longTermMemoryEnabled,
                longTermMemory = curSession.longTermMemory,
                longTermMemoryUpdatedThroughMessageId = curSession.longTermMemoryUpdatedThroughMessageId,
                nextSourceTurnOrder = curSession.nextSourceTurnOrder,
                sourceTurnTombstones = curSession.sourceTurnTombstones,
                nextTimelineTurn = curSession.nextTimelineTurn,
                timelineTombstones = curSession.timelineTombstones,
                memoryLimitChars = curSession.memoryLimitChars,
                memorySnapshot = memorySnapshot,
                contextWindowSize = curSession.contextWindowSize,
                extraWorldBookIds = curSession.extraWorldBookIds,
                timedWorldInfo = curSession.timedWorldInfo,
                imagePolicy = imagePolicy,
                includeAudio = includeAudio
            )
            packagedSlot = ChatBarApp.instance.saveSlotPackageStorage.createPackage(
                baseSlot = baseSlot,
                imagePolicy = imagePolicy,
                includeAudio = includeAudio,
                messageSource = { emit -> chatRepository.forEachMessage(sessionId, action = emit) },
                ragSource = { emit ->
                    ChatBarApp.instance.ragRepository.forEachChunkForSession(sessionId, emit)
                },
                voices = voiceSnapshot?.voices.orEmpty(),
                voiceAnchors = voiceSnapshot?.anchors.orEmpty(),
                onProgress = { status ->
                    _saveSlotOperation.value = SaveSlotOperationState(true, status, cancellable)
                }
            )
            saveSlotRepository.save(packagedSlot)
            committed = true
            refreshSaveSlots()
            requireNotNull(packagedSlot) to curSession
        } catch (error: Throwable) {
            if (!committed) packagedSlot?.let(ChatBarApp.instance.saveSlotPackageStorage::delete)
            throw error
        }
    }

    fun createSaveSlot(
        name: String,
        description: String?,
        imagePolicy: SaveSlotImagePolicy = SaveSlotImagePolicy.NONE,
        includeAudio: Boolean = true
    ) {
        if (saveSlotOperationJob?.isActive == true || _saveSlotOperation.value.busy) return
        saveSlotOperationJob = viewModelScope.launch {
            com.example.chatbar.domain.backup.LocalDataMaintenance.access {
                var packagedSlot: SaveSlot? = null
                try {
                    _saveSlotOperation.value = SaveSlotOperationState(
                        busy = true,
                        status = "正在准备存档…",
                        cancellable = true
                    )
                    packagedSlot = captureSaveSlot(name, description, imagePolicy, includeAudio).first
                    _saveSlotOperation.value = SaveSlotOperationState(status = "存档已创建。")
                } catch (error: Throwable) {
                    packagedSlot?.let(ChatBarApp.instance.saveSlotPackageStorage::delete)
                    if (error is CancellationException) {
                        _saveSlotOperation.value = SaveSlotOperationState(status = "已取消创建存档。")
                        throw error
                    }
                    _saveSlotOperation.value = SaveSlotOperationState(
                        status = "创建失败：${error.message ?: error::class.simpleName}"
                    )
                }
            }
        }
    }

    fun cancelSaveSlotOperation() {
        if (_saveSlotOperation.value.cancellable) saveSlotOperationJob?.cancel()
    }

    /**
     * 读取存档并覆盖当前对话状态
     */
    fun loadSaveSlot(summary: SaveSlotSummary) {
        if (saveSlotOperationJob?.isActive == true || _saveSlotOperation.value.busy) return
        saveSlotOperationJob = viewModelScope.launch {
            formatRepairCommitMutex.withLock {
                try {
                    _saveSlotOperation.value = SaveSlotOperationState(true, "正在读取存档…", true, restoring = true)
                    narrativeModeSaveMutex.withLock { }
                    storyOutlineCoreToneSaveMutex.withLock { }
                    storyOutlineCoordinator.cancelAndJoin(sessionId)
                    recentStoryOutlineFork.set(null)
                    fishAudioCoordinator.cancelAndJoinForSession(sessionId)
                    longTermMemoryAutoMaintenanceCoordinator.pauseForSaveSlotRestore(sessionId)
                    val status = LocalDataMaintenance.restoreSessionExclusively {
                        val session = chatRepository.getSession(sessionId) ?: error("当前会话尚未加载")
                        val slot = saveSlotRepository.getById(summary.id) ?: error("存档不存在")
                        val renderContext = placeholderRenderContext(session.copy(playerName = slot.playerName))
                        replyRemovalCoordinator.withRestoredReplyMemory(sessionId, { it.renderWith(renderContext) }) { prepareChunk ->
                            restoreSaveSlot(slot, prepareChunk)
                        }
                    }
                    loadSessionData()
                    _saveSlotOperation.value = SaveSlotOperationState(status = status)
                } catch (error: CancellationException) {
                    _saveSlotOperation.value = SaveSlotOperationState(status = "已取消读档。")
                    throw error
                } catch (error: Exception) {
                    Log.w(CHAT_VIEW_MODEL_TAG, "Save slot restore failed", error)
                    if (error is SaveSlotRecoveryRequired) ChatBarApp.instance.backupStartupError.value = error.message
                    _saveSlotOperation.value = SaveSlotOperationState(status = "读档失败：${error.message ?: error::class.simpleName}")
                }
            }
        }
    }

    private suspend fun restoreSaveSlot(
        slot: SaveSlot,
        prepareChunk: suspend (VectorChunk) -> VectorChunk?
    ): String {
        val app = ChatBarApp.instance
        val session = chatRepository.getSession(sessionId) ?: error("当前会话尚未加载")
        val currentImages = linkedSetOf<String>()
        chatRepository.forEachMessage(sessionId) { message ->
            currentImages += message.images
            message.generatedImageMetadata.mapTo(currentImages) { it.imagePath }
        }
        session.chatBackground?.let(currentImages::add)
        val currentVoices = voiceMessageRepository.listForSession(sessionId)
        SaveSlotRestoreJournal.run(app, refreshAfterRecovery = { entityTypes ->
            app.jsonFileStorage.invalidateRecoveredEntities(entityTypes)
            chatRepository.refreshAfterSaveSlotRecovery(sessionId)
            voiceMessageRepository.refreshAfterSaveSlotRecovery()
        }) {
            when {
                slot.schemaVersion >= SaveSlotPackageStorage.SCHEMA_VERSION && slot.packageRef != null ->
                    app.saveSlotPackageStorage.openReader(slot).use { reader -> loadPackagedSaveSlot(slot, reader, prepareChunk) }
                else -> loadLegacySaveSlot(slot, prepareChunk)
            }
        }
        return finishSaveSlotMediaCleanup(currentImages, currentVoices)
    }

    private suspend fun loadPackagedSaveSlot(
        slot: SaveSlot,
        reader: SaveSlotPackageStorage.Reader,
        prepareChunk: suspend (VectorChunk) -> VectorChunk?
    ) {
        val app = ChatBarApp.instance
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在校验存档…", true, restoring = true)
        reader.validate()
        val sourceSessionId = withContext(Dispatchers.IO) { reader.originalSessionId() }
        val background = reader.materializeBackground()
        val restoredPlayerAvatar = reader.materializePlayerAvatar()
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在恢复语音…", true, restoring = true)
        val voices = reader.restoreVoices(sessionId, app.fishAudioStorage)
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在恢复消息…", true, restoring = true)
        fishAudioCoordinator.stopPlaybackForRestore()
        chatRepository.replaceMessagesForSessionStreaming(sessionId) { emit -> reader.streamMessages(sessionId, emit) }
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在提交会话状态…", false, restoring = true)
        voiceMessageRepository.restorePackagedForSession(sessionId, voices) { emit ->
            reader.streamVoiceAnchors(sessionId, emit)
        }
        chatRepository.withStableMessageTimeline {
            app.ragRepository.replaceChunksForSessionStreaming(sessionId) { emit ->
                reader.streamRag(sessionId) { chunk -> prepareChunk(chunk)?.let { emit(it) } }
            }
        }
        applySaveSlotSettings(slot.copy(playerAvatar = restoredPlayerAvatar), background, sourceSessionId)
    }

    private suspend fun loadLegacySaveSlot(slot: SaveSlot, prepareChunk: suspend (VectorChunk) -> VectorChunk?) {
        val app = ChatBarApp.instance
        val restored = materializeSaveSlotAudio(materializeSaveSlotImages(slot))
        val messages = restored.messages.map { it.copy(sessionId = sessionId) }
        val latest = messages.lastOrNull()
        val voices = restored.voiceMessages.map { it.copy(id = UUID.randomUUID().toString()) }
        longTermMemoryService.ensureMigrated(sessionId)
        fishAudioCoordinator.stopPlaybackForRestore()
        chatRepository.replaceMessagesForSessionStreaming(sessionId) { emit -> messages.forEach { emit(it) } }
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在提交会话状态…", false, restoring = true)
        voiceMessageRepository.restoreForSession(sessionId, voices, messages)
        chatRepository.withStableMessageTimeline {
            app.ragRepository.replaceChunksForSessionStreaming(sessionId) { emit ->
                restored.vectorChunks.forEach { chunk ->
                    val id = SaveSlotJsonTransfer.restoredEntityId(sessionId, chunk.id)
                    prepareChunk(chunk.copy(id = id))?.let { emit(it) }
                }
            }
        }
        val messageState = checkNotNull(chatRepository.getSession(sessionId))
        applySaveSlotSettings(
            restored, restored.chatBackground, SaveSlotJsonTransfer.sourceSessionIdForRestore(restored),
            messageState.copy(
                lastMessagePreview = latest?.saveSlotPreviewText(),
                lastMessageTime = latest?.createdAt,
                lastMessageRole = latest?.role
            )
        )
    }

    private suspend fun applySaveSlotSettings(
        slot: SaveSlot,
        background: String?,
        sourceSessionId: String?,
        messageState: ChatSession? = null
    ) {
        val session = messageState ?: checkNotNull(chatRepository.getSession(sessionId))
        chatRepository.updateSession(session.copy(
            playerSetting = slot.playerSetting,
            playerAvatar = slot.playerAvatar,
            playerImageProfile = slot.playerImageProfile,
            playerName = slot.playerName,
            supplementarySetting = slot.supplementarySetting,
            modelId = slot.modelId,
            imageModelId = slot.imageModelId,
            novelAiImageModel = slot.novelAiImageModel,
            novelAiNaturalLanguageMode = slot.novelAiNaturalLanguageMode,
            automaticImageGenerationEnabled = slot.automaticImageGenerationEnabled,
            formatCardId = slot.formatCardId,
            replyLength = slot.replyLength,
            replyLanguage = slot.replyLanguage,
            roleplayStyle = slot.roleplayStyle,
            narrativeMode = slot.narrativeMode,
            storyOutlineEnabled = slot.storyOutlineEnabled,
            storyOutline = slot.storyOutline?.withoutRunningTask(),
            storyOutlineCoreTone = slot.storyOutlineCoreTone,
            chatBackground = background,
            characterParticipation = slot.characterParticipation,
            autoPauseAbsentPeople = slot.autoPauseAbsentPeople,
            thinkingOverride = slot.thinkingOverride,
            audiobookModeEnabled = slot.audiobookModeEnabled,
            voiceLanguage = slot.voiceLanguage,
            longTermMemoryEnabled = slot.longTermMemoryEnabled,
            longTermMemory = slot.longTermMemory,
            longTermMemoryUpdatedThroughMessageId = slot.longTermMemoryUpdatedThroughMessageId,
            nextSourceTurnOrder = slot.nextSourceTurnOrder,
            sourceTurnTombstones = slot.sourceTurnTombstones,
            nextTimelineTurn = slot.nextTimelineTurn,
            timelineTombstones = slot.timelineTombstones,
            memoryLimitChars = slot.memoryLimitChars,
            contextWindowSize = slot.contextWindowSize ?: session.contextWindowSize,
            extraWorldBookIds = slot.extraWorldBookIds,
            timedWorldInfo = slot.timedWorldInfo
        ), restoreNarrativeMode = true)
        longTermMemoryService.loadSnapshot(sessionId, slot.memorySnapshot, sourceSessionId)
    }

    private suspend fun finishSaveSlotMediaCleanup(
        imagePaths: Collection<String>,
        voices: List<GeneratedVoiceMessage>
    ): String = withContext(NonCancellable) {
        _saveSlotOperation.value = SaveSlotOperationState(true, "正在核对旧附件…", false, restoring = true)
        var complete = true
        try {
            chatRepository.deleteUnreferencedChatImages(imagePaths) { path ->
                check(novelAiImageStorage.deleteChatAttachmentIfOwned(path))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            complete = false
        }
        try {
            voiceMessageRepository.deleteUnownedReplyAudio(
                voices.map(GeneratedVoiceMessage::audioPath),
                ChatBarApp.instance.fishAudioStorage::deleteIfOwned
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            complete = false
        }
        if (complete) "读档完成。" else "读档完成，部分旧附件未清理。"
    }

    /**
     * 删除一个存档
     */
    fun deleteSaveSlot(slotId: String) {
        viewModelScope.launch {
            try {
                saveSlotRepository.delete(slotId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _saveSlotOperation.value = SaveSlotOperationState(status = "删除存档失败：${error.message}")
            } finally {
                refreshSaveSlots()
            }
        }
    }

    suspend fun exportSaveSlotJson(slotId: String, output: OutputStream) = withContext(Dispatchers.IO) {
        val summary = saveSlotRepository.getSummaryById(slotId) ?: error("存档不存在")
        if (summary.schemaVersion >= com.example.chatbar.domain.chat.SaveSlotPackageStorage.SCHEMA_VERSION) {
            val slot = saveSlotRepository.getById(slotId) ?: error("存档不存在")
            require(slot.packageRef != null) { "存档包引用缺失" }
            ChatBarApp.instance.saveSlotPackageStorage.export(slot, output)
        } else {
            // 旧存档已经把可移植资源内联在 JSON 中；原样流复制，不物化 Base64 字符串。
            saveSlotRepository.exportLegacyRaw(slotId, output)
        }
    }

    suspend fun importSaveSlotJson(input: InputStream): SaveSlot {
        return com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            val currentNames = saveSlotRepository.getBySessionId(sessionId).map { it.name }
            fun importedName(requested: String): String {
                val candidate = requested.ifBlank { "导入存档" }
                return if (currentNames.any { NamePolicy.isSame(it, candidate) }) {
                    NamePolicy.nextCopyName(candidate, currentNames)
                } else {
                    NamePolicy.normalize(candidate)
                }
            }
            val source = PushbackInputStream(input.buffered(), 4)
            if (ChatBarApp.instance.saveSlotPackageStorage.isPackageStream(source)) {
                val imported = ChatBarApp.instance.saveSlotPackageStorage.importPackage(
                    input = source,
                    targetSessionId = sessionId,
                    targetName = ::importedName
                ).slot
                try {
                    saveSlotRepository.save(imported)
                } catch (error: Throwable) {
                    ChatBarApp.instance.saveSlotPackageStorage.delete(imported)
                    throw error
                }
                _availableSaveSlots.value = saveSlotRepository.getBySessionId(sessionId)
                return imported
            }

            val decoded = withContext(Dispatchers.IO) { SaveSlotJsonTransfer.read(source) }
            validateSaveSlotImport(decoded)
            val requestedName = decoded.name.ifBlank { "导入存档" }
            val importedVoiceResources = linkedMapOf<String, SaveSlotAudioResource>()
            val importedVoices = decoded.voiceMessages.map { voice ->
                val newVoiceId = UUID.randomUUID().toString()
                val oldResourceId = when {
                    voice.audioPath in decoded.audioResources -> voice.audioPath
                    voice.id in decoded.audioResources -> voice.id
                    else -> null
                }
                oldResourceId?.let { resourceId ->
                    importedVoiceResources[newVoiceId] = decoded.audioResources.getValue(resourceId)
                }
                voice.copy(
                    id = newVoiceId,
                    sessionId = sessionId,
                    audioPath = if (oldResourceId == null) voice.audioPath else newVoiceId
                )
            }
            val imported = decoded.copy(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                name = importedName(requestedName),
                messages = decoded.messages.map { it.copy(sessionId = sessionId) },
                voiceMessages = importedVoices,
                audioResources = importedVoiceResources,
                vectorChunks = decoded.vectorChunks.map { it.copy(sourceId = sessionId) },
                createdAt = System.currentTimeMillis()
            )
            saveSlotRepository.save(imported)
            _availableSaveSlots.value = saveSlotRepository.getBySessionId(sessionId)
            return imported
        }
    }

    private suspend fun materializeSaveSlotImages(slot: SaveSlot): SaveSlot = withContext(Dispatchers.IO) {
        if (slot.imageResources.isEmpty()) return@withContext slot
        val pathsByResourceId = slot.imageResources.mapValues { (resourceId, image) ->
            val file = createSaveSlotImageFile(slot.id, resourceId, image.fileName)
            SaveSlotRestoreJournal.captureNewMedia(file)
            file.writeBytes(Base64.decode(image.data, Base64.DEFAULT))
            file.absolutePath
        }
        slot.copy(
            chatBackground = slot.chatBackground?.let { pathsByResourceId[it] ?: it },
            messages = slot.messages.map { message ->
                message.copy(
                    images = message.images.map { pathsByResourceId[it] ?: it },
                    generatedImageMetadata = message.generatedImageMetadata.map { metadata ->
                        metadata.copy(imagePath = pathsByResourceId[metadata.imagePath] ?: metadata.imagePath)
                    }
                )
            }
        )
    }

    private suspend fun materializeSaveSlotAudio(slot: SaveSlot): SaveSlot {
        if (slot.audioResources.isEmpty()) return slot
        val voices = slot.voiceMessages.map { voice ->
            val resource = slot.audioResources[voice.audioPath] ?: slot.audioResources[voice.id] ?: return@map voice
            val audio = ChatBarApp.instance.fishAudioStorage.restoreArchivedAudio(
                sessionId = sessionId,
                resourceId = if (voice.audioPath in slot.audioResources) voice.audioPath else voice.id,
                data = Base64.decode(resource.data, Base64.DEFAULT)
            )
            voice.copy(
                sessionId = sessionId,
                audioPath = audio.path,
                durationMs = audio.durationMs,
                byteLength = audio.byteLength,
                updatedAt = System.currentTimeMillis()
            )
        }
        return slot.copy(voiceMessages = voices)
    }

    private fun createSaveSlotImageFile(slotId: String, resourceId: String, fileName: String): File {
        val directory = File(ChatBarApp.instance.filesDir, "images/save_slots/${safeFileSegment(slotId)}")
            .also(File::mkdirs)
        val extension = File(fileName).extension
            .lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) }
            ?: "jpg"
        return File(directory, "${safeFileSegment(resourceId)}_${UUID.randomUUID()}.$extension")
    }

    private fun validateSaveSlotImport(slot: SaveSlot) {
        require(slot.schemaVersion in 1..7) { "不支持的存档 schemaVersion：${slot.schemaVersion}" }
        require(slot.name.isNotBlank()) { "存档名称不能为空" }
        require(slot.messages.all { it.id.isNotBlank() }) { "存档包含空消息 ID" }
        require(slot.messages.map { it.id }.distinct().size == slot.messages.size) { "存档包含重复消息 ID" }
        require(slot.imageResources.all { (id, image) -> id.isNotBlank() && image.fileName.isNotBlank() && image.data.isNotBlank() }) {
            "图片资源 ID、文件名和数据不能为空"
        }
        require(slot.voiceMessages.map { it.id }.distinct().size == slot.voiceMessages.size) {
            "存档包含重复语音 ID"
        }
        require(slot.audioResources.all { (id, audio) ->
            id.isNotBlank() && audio.fileName.isNotBlank() && audio.data.isNotBlank()
        }) {
            "语音资源 ID、文件名和数据不能为空"
        }
        val missingAudio = if (slot.schemaVersion >= 5) {
            slot.voiceMessages.filterNot { voice ->
                voice.audioPath in slot.audioResources || voice.id in slot.audioResources
            }.map(GeneratedVoiceMessage::id)
        } else {
            emptyList()
        }
        require(missingAudio.isEmpty()) { "存档缺少语音资源：${missingAudio.joinToString()}" }
    }

    private fun deleteDisposableChatImage(path: String): Boolean {
        return com.example.chatbar.domain.backup.LocalDataMaintenance.access {
            if (novelAiImageStorage.deleteIfOwned(path)) return true
            val file = File(path)
            return runCatching {
                val imagesRoot = File(ChatBarApp.instance.filesDir, "images").canonicalFile
                val saveSlotRoot = File(imagesRoot, "save_slots").canonicalFile
                val canonicalFile = file.canonicalFile
                val parent = canonicalFile.parentFile?.canonicalFile
                val owned = canonicalFile.path.startsWith(saveSlotRoot.path + File.separator) ||
                    (parent == imagesRoot && canonicalFile.name.startsWith("chat_img_"))
                owned && (!file.exists() || file.delete())
            }.getOrDefault(false)
        }
    }

    private fun safeFileSegment(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "image" }

    private fun ChatMessage.saveSlotPreviewText(): String =
        displayContent.takeIf { it.isNotBlank() }?.take(100)
            ?: if (images.isNotEmpty()) "[图片]" else ""

    /**
     * 重建当前角色卡的 RAG 索引
     * @return 状态信息，供 UI 展示
     */
    suspend fun rebuildRagIndex(): String = withContext(Dispatchers.IO) {
        val loadedCard = _characterCard.value ?: return@withContext "错误：未加载角色卡"
        val charCard = ChatBarApp.instance.presetCatalogService.repairPresetCharacterResources(loadedCard)
        _characterCard.value = charCard
        if (charCard.customDocuments.isEmpty()) {
            ChatBarApp.instance.ragRepository.deleteChunksBySource(ChunkSourceType.DOCUMENT, charCard.id)
            return@withContext "无参考文档，已跳过文档 RAG。"
        }
        val appSettings = settingsRepository.getAppSettings()
        val embeddingConfig = modelResolver.embeddingModel(appSettings)
            ?: return@withContext "错误：当前配置层级没有可用向量模型"
        
        AiBackgroundWorkManager.run(sessionId) {
        val logs = StringBuilder()
        logs.appendLine("开始重建 RAG 索引...")
        
        // 仅重建参考文档索引。角色设定直接进入系统提示词。
        charCard.customDocuments.forEach { doc ->
            try {
                logs.append("正在索引文档 [${doc.fileName}]... ")
                val file = File(doc.filePath)
                if (file.exists()) {
                    val content = file.readText()
                    ragManager.indexDocument(doc, content, charCard.id, embeddingConfig)
                    logs.appendLine("成功")
                } else {
                    logs.appendLine("失败: 本地文件不存在")
                }
            } catch (e: Exception) {
                logs.appendLine("失败: ${e.message}")
            }
        }
        
        logs.appendLine("重建完成。")
        logs.toString()
        }
    }

    private suspend fun addSystemMessage(text: String) {
        val sysMsg = ChatMessage.create(
            sessionId = sessionId,
            role = MessageRole.SYSTEM,
            content = text
        )
        chatRepository.addMessage(sysMsg)
        _messages.value = _messages.value + sysMsg
    }

    fun replaceCharacterCardAvatarFromImage(imagePath: String, onResult: (Boolean, String) -> Unit) {
        replaceCharacterCardImage(imagePath, CharacterCardImageTarget.AVATAR, onResult)
    }

    fun replaceCharacterCardBackgroundFromImage(imagePath: String, onResult: (Boolean, String) -> Unit) {
        replaceCharacterCardImage(imagePath, CharacterCardImageTarget.BACKGROUND, onResult)
    }

    private fun replaceCharacterCardImage(
        imagePath: String,
        target: CharacterCardImageTarget,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val loadedCard = _characterCard.value
                    ?: throw IllegalStateException("当前会话没有可更新的角色卡")
                val currentCard = characterRepository.getById(loadedCard.id)
                    ?: throw IllegalStateException("当前会话没有可更新的角色卡")
                val persisted = CharacterCardImageUpdater.replace(
                    context = ChatBarApp.instance,
                    characterRepository = characterRepository,
                    cardId = currentCard.id,
                    sourcePath = imagePath,
                    target = target
                )
                _characterCard.value = persisted
                if (target == CharacterCardImageTarget.BACKGROUND) {
                    syncSessionBackgroundOverride(
                        previousCardBackground = currentCard.chatBackground,
                        newCardBackground = persisted.chatBackground.orEmpty()
                    )
                }
                onResult(
                    true,
                    when (target) {
                        CharacterCardImageTarget.AVATAR -> "已替换角色卡头像"
                        CharacterCardImageTarget.BACKGROUND -> "已替换角色卡背景"
                    }
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                onResult(false, error.message ?: "替换图片失败")
            }
        }
    }

    private suspend fun syncSessionBackgroundOverride(
        previousCardBackground: String?,
        newCardBackground: String
    ) {
        val currentSession = _session.value ?: return
        val nextBackground = CharacterCardImagePolicy.sessionBackgroundOverrideAfterCardBackgroundChange(
            sessionBackground = currentSession.chatBackground,
            previousCardBackground = previousCardBackground,
            newCardBackground = newCardBackground
        )
        if (nextBackground != currentSession.chatBackground) {
            val updatedSession = currentSession.copy(chatBackground = nextBackground)
            chatRepository.updateSession(updatedSession)
            _session.value = updatedSession
        }
    }

    fun copyUriToLocalFile(uri: Uri, onSuccess: (String) -> Unit) {
        viewModelScope.launch {
            com.example.chatbar.domain.backup.LocalDataMaintenance.access {
                try {
                    val context = ChatBarApp.instance
                    val contentResolver = context.contentResolver
                    val filesDir = context.filesDir
                    val imagesDir = File(filesDir, "images")
                    if (!imagesDir.exists()) imagesDir.mkdirs()

                    val mimeType = contentResolver.getType(uri)
                    val extension = when (mimeType) {
                        "image/png" -> "png"
                        "image/gif" -> "gif"
                        "image/webp" -> "webp"
                        else -> "jpg"
                    }

                    val localFile = File(imagesDir, "chat_img_${System.currentTimeMillis()}.$extension")
                    withContext(Dispatchers.IO) {
                        contentResolver.openInputStream(uri)?.use { inputStream ->
                            localFile.outputStream().use { outputStream ->
                                inputStream.copyTo(outputStream)
                            }
                        }
                    }
                    onSuccess(localFile.absolutePath)
                } catch (e: Exception) {
                    addSystemMessage("拷贝图片文件失败: ${e.message}")
                }
            }
        }
    }

    private suspend fun encodeImageToBase64(path: String): String = withContext(Dispatchers.IO) {
        ImageFileEncoder.encodeToJpegBase64(path)
    }
}

private fun VectorChunk.messageIds(): Set<String> {
    val metadataIds = metadata["messageIds"]
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        .orEmpty()
    return (metadataIds + listOfNotNull(messageId)).toSet()
}

private const val DOCUMENT_LEXICAL_ACCEPT_THRESHOLD = 0.24f
private const val MEMORY_LEXICAL_ACCEPT_THRESHOLD = 0.18f
private const val RRF_K = 60f
private const val MULTIMODAL_PROMPT_TOKEN_RESERVE = 1024

internal data class DocumentRank(
    val chunk: VectorChunk,
    val vectorScore: Float?,
    val lexicalScore: Float,
    val combinedScore: Float,
    val vectorRank: Int? = null,
    val lexicalRank: Int? = null,
    val rrfScore: Float = 0f
)

private fun routeCandidateLimit(topK: Int, totalSize: Int): Int {
    if (totalSize <= 0) return 0
    return maxOf(topK * 6, 30).coerceAtMost(totalSize)
}

internal fun rankChunksByMultiRoute(
    chunks: List<VectorChunk>,
    queryEmbedding: List<Float>,
    ragQuery: String,
    embeddingKey: String,
    routeLimit: Int
): List<DocumentRank> {
    if (chunks.isEmpty() || routeLimit <= 0) return emptyList()

    val vectorSearchEngine = VectorSearchEngine()
    val vectorScores = chunks.filter { chunk ->
        chunk.metadata["embeddingKey"] == embeddingKey &&
            queryEmbedding.isNotEmpty() && chunk.embedding.size == queryEmbedding.size
    }.associateWith { chunk ->
        vectorSearchEngine.cosineSimilarity(queryEmbedding, chunk.embedding)
    }
    val lexicalScores = chunks.associateWith { chunk -> chunk.lexicalScore(ragQuery) }

    val vectorRanks = vectorScores.entries
        .sortedByDescending { it.value }
        .take(routeLimit)
        .mapIndexed { index, entry -> entry.key.id to index + 1 }
        .toMap()

    val lexicalRanks = lexicalScores.entries
        .filter { it.value > 0f }
        .sortedByDescending { it.value }
        .take(routeLimit)
        .mapIndexed { index, entry -> entry.key.id to index + 1 }
        .toMap()

    val chunksById = chunks.associateBy { it.id }
    val candidateIds = (vectorRanks.keys + lexicalRanks.keys).distinct()
    return candidateIds.mapNotNull { id ->
        val chunk = chunksById[id] ?: return@mapNotNull null
        val vectorRank = vectorRanks[id]
        val lexicalRank = lexicalRanks[id]
        val vectorScore = vectorScores[chunk]
        val lexicalScore = lexicalScores[chunk] ?: 0f
        DocumentRank(
            chunk = chunk,
            vectorScore = vectorScore,
            lexicalScore = lexicalScore,
            combinedScore = (vectorScore ?: 0f) + lexicalScore,
            vectorRank = vectorRank,
            lexicalRank = lexicalRank,
            rrfScore = vectorRank.rrfScore() + lexicalRank.rrfScore()
        )
    }.sortedWith(
        compareByDescending<DocumentRank> { it.rrfScore }
            .thenByDescending { it.combinedScore }
    )
}

private fun Int?.rrfScore(): Float {
    return this?.let { 1f / (RRF_K + it) } ?: 0f
}

private fun List<DocumentRank>.withSourceDiversity(topK: Int): List<DocumentRank> {
    if (topK <= 0 || isEmpty()) return emptyList()
    val sourceCap = maxOf(1, (topK + 1) / 2)
    val selected = mutableListOf<DocumentRank>()
    val sourceCounts = mutableMapOf<String, Int>()

    for (rank in this) {
        val source = rank.chunk.sourceDiversityKey()
        val count = sourceCounts[source] ?: 0
        if (count < sourceCap) {
            selected += rank
            sourceCounts[source] = count + 1
            if (selected.size >= topK) return selected
        }
    }

    for (rank in this) {
        if (rank !in selected) {
            selected += rank
            if (selected.size >= topK) break
        }
    }
    return selected
}

private fun VectorChunk.sourceDiversityKey(): String {
    return metadata["sourceLabel"]
        ?.substringBefore(" > ")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: metadata["fileName"]?.trim()?.takeIf { it.isNotBlank() }
        ?: metadata["originalDocId"]?.trim()?.takeIf { it.isNotBlank() }
        ?: sourceId
}

internal fun buildRagRetrievalCredentialMessages(
    contextMsgs: List<ChatMessage>,
    currentUserMessageId: String? = null,
    currentUserContent: String = ""
): List<ChatMessage> {
    val lastAssistant = contextMsgs.asReversed().firstOrNull { msg ->
        msg.role == MessageRole.ASSISTANT &&
            msg.id != currentUserMessageId &&
            msg.displayContent.isNotBlank() &&
            msg.displayContent != currentUserContent
    }
    return listOfNotNull(lastAssistant)
}

internal fun buildRagQuery(currentUserContent: String, contextMsgs: List<ChatMessage>): String {
    val lastAssistant = contextMsgs
        .lastOrNull { it.role == MessageRole.ASSISTANT && it.displayContent.isNotBlank() }

    return buildString {
        appendLine("Current user message:")
        appendLine(currentUserContent.trim().take(800))
        if (lastAssistant != null) {
            appendLine()
            appendLine("Last assistant reply:")
            val text = lastAssistant.displayContent.replace(Regex("\\s+"), " ").trim().take(600)
            if (text.isNotBlank()) {
                appendLine("assistant: $text")
            }
        }
    }.trim().take(2400)
}

private fun RetrievalPlan.toRagQuery(
    currentUserContent: String,
    contextMsgs: List<ChatMessage>
): String {
    val plannedTopics = topic
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
    val plannedQueries = queries
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
    val plannedEntities = entities
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    return buildString {
        if (plannedTopics.isNotEmpty()) {
            appendLine("Topic: ${plannedTopics.joinToString(", ")}")
        }
        if (plannedEntities.isNotEmpty()) {
            appendLine("Entities: ${plannedEntities.joinToString(", ")}")
        }
        if (plannedQueries.isNotEmpty()) {
            appendLine("Queries:")
            plannedQueries.take(8).forEach { appendLine(it) }
        }
        if (isBlank()) {
            appendLine(buildRagQuery(currentUserContent, contextMsgs))
        }
    }.trim().take(3200)
}

private fun RetrievalPlan.toDebugLog(): String {
    return buildString {
        appendLine("--- Retrieval Planner ---")
        appendLine("topic=$topic")
        appendLine("queries=$queries")
        appendLine("entities=$entities")
        appendLine("should_recall=$shouldRecall")
    }.trim()
}

private fun VectorChunk.contentSourceLabel(): String? {
    val firstLine = content.lineSequence().firstOrNull()?.trim().orEmpty()
    return firstLine
        .removePrefix("【来源】")
        .takeIf { it != firstLine && it.isNotBlank() }
}

private fun VectorChunk.hasMismatchedSourceLabel(): Boolean {
    val contentSource = contentSourceLabel() ?: return false
    val contentFile = contentSource.substringBefore(" > ").trim()
    val metadataFile = metadata["fileName"]?.trim()
    val metadataSource = metadata["sourceLabel"]?.substringBefore(" > ")?.trim()
    return listOfNotNull(metadataFile, metadataSource).any { it.isNotBlank() && it != contentFile }
}

private fun VectorChunk.lexicalScore(query: String): Float {
    val tokens = query.searchTokens()
    if (tokens.isEmpty()) return 0f

    val haystack = buildString {
        append(content)
        append('\n')
        metadata.values.forEach {
            append(it)
            append('\n')
        }
    }.lowercase(Locale.ROOT)

    var score = 0f
    for (token in tokens) {
        if (haystack.contains(token)) {
            score += when {
                token.length >= 5 -> 0.34f
                token.length == 4 -> 0.26f
                token.length == 3 -> 0.16f
                else -> 0.08f
            }
        }
    }
    return score.coerceAtMost(0.72f)
}

private fun String.searchTokens(): Set<String> {
    val normalized = lowercase(Locale.ROOT)
    val tokens = linkedSetOf<String>()

    Regex("[a-z0-9_!！?？-]{2,}").findAll(normalized).forEach { match ->
        tokens.add(match.value)
    }

    Regex("\\p{IsHan}+").findAll(normalized).forEach { match ->
        val run = match.value
        val maxGram = minOf(6, run.length)
        for (size in 2..maxGram) {
            for (start in 0..run.length - size) {
                val token = run.substring(start, start + size)
                if (token !in RAG_LEXICAL_STOPWORDS) {
                    tokens.add(token)
                }
            }
        }
    }

    return tokens.take(240).toSet()
}

private val RAG_LEXICAL_STOPWORDS = setOf(
    "当前", "用户", "消息", "最近", "上下", "文中", "什么", "还有", "值得", "注意",
    "一下", "一个", "这个", "那个", "哪些", "怎么", "如何", "我们", "你们",
    "他们", "她们", "关于", "提到", "讨论", "对话", "内容", "相关"
)
