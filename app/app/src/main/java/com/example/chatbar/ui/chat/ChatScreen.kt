package com.example.chatbar.ui.chat

import com.example.chatbar.ui.kit.AppIcons

import android.Manifest
import android.net.Uri
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import com.example.chatbar.ChatBarApp
import com.example.chatbar.DebugConfig
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.ChatScrollPosition
import com.example.chatbar.data.local.entity.GeneratedVoiceMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.entity.MessageFormatRepairNoticeKind
import com.example.chatbar.data.local.entity.MemoryUpdateStatus
import com.example.chatbar.data.local.entity.MemoryDecisionTier
import com.example.chatbar.data.local.entity.AppSettings
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.domain.chat.ChatContextGroupPolicy
import com.example.chatbar.domain.chat.ChatScrollPositionPolicy
import com.example.chatbar.domain.chat.MessageAlternativeVersionPolicy
import com.example.chatbar.domain.chat.PlaceholderRenderer
import com.example.chatbar.domain.chat.SessionDisplayTitlePolicy
import com.example.chatbar.domain.chat.MessageFormatRepairPolicy
import com.example.chatbar.domain.image.NovelAiImageRegenerationDraft
import com.example.chatbar.domain.image.parseNovelAiBatchSize
import com.example.chatbar.ui.components.ChatBubble
import com.example.chatbar.ui.components.ChatBubbleCharacterAvatar
import com.example.chatbar.ui.components.ChatBubbleSegmentAction
import com.example.chatbar.ui.components.ChatImageRenderRuntime
import com.example.chatbar.ui.components.ImagePreviewDialog
import com.example.chatbar.ui.components.ImagePreviewItem
import com.example.chatbar.ui.components.LocalChatImageRenderRuntime
import com.example.chatbar.ui.components.NovelAiImageRegenerationDialog
import com.example.chatbar.ui.components.chatImageMemoryCacheKey
import com.example.chatbar.ui.components.createChatImageLoader
import com.example.chatbar.ui.components.isOmittedSaveSlotImage
import com.example.chatbar.ui.components.TypingIndicator
import com.example.chatbar.ui.components.saveImageToGallery
import com.example.chatbar.ui.components.shareImage
import com.example.chatbar.domain.chat.roleplayScreenshotBlockIds
import com.example.chatbar.domain.chat.RoleplaySegmentKind
import com.example.chatbar.domain.voice.VoiceGenerationBatchState
import com.example.chatbar.domain.voice.VoiceGenerationPhase
import com.example.chatbar.domain.voice.saveGeneratedVoiceToDownloads
import com.example.chatbar.domain.voice.qq.QqVoiceTransferFailureCode
import com.example.chatbar.domain.voice.qq.QqVoiceTransferPolicy
import com.example.chatbar.domain.voice.qq.QqVoiceTransferPreflight
import com.example.chatbar.domain.voice.qq.QqVoiceTransferRequest
import com.example.chatbar.domain.voice.qq.QqVoiceTransferService
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.domain.chat.RoleplayActionOptionsPolicy
import com.example.chatbar.domain.chat.insertActionOption
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbField
import com.example.chatbar.ui.kit.CbIcon
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbAnchoredActionPopup
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbProgress
import com.example.chatbar.ui.kit.CbSelect
import com.example.chatbar.ui.kit.CbSpinner
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarTheme
import com.example.chatbar.ui.kit.FullscreenTextEditor
import com.example.chatbar.utils.diagnostics.CrashReportManager
import java.io.File
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val ChatContentMaxWidth = 840.dp

private data class PendingVoiceGeneration(
    val message: ChatMessage,
    val segmentIndex: Int? = null
)

private data class PendingVoiceDownload(
    val voice: GeneratedVoiceMessage,
    val chatName: String
)

internal fun canUseChatImageLongPress(
    isResponding: Boolean,
    screenshotSelectionMode: Boolean
): Boolean = !screenshotSelectionMode

private class ChatReadingInputAttempt(val jumpSerial: Int, val before: Pair<String?, Int>)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    sessionId: String,
    onBack: () -> Unit,
    onEditCharacter: (String) -> Unit = {},
    initialMessageId: String? = null,
    modifier: Modifier = Modifier,
    viewModel: ChatViewModel = viewModel(key = sessionId, factory = ChatViewModelFactory(sessionId))
) {
    val session by viewModel.session.collectAsState()
    val searchReady by viewModel.initialMessageLoadCompleted.collectAsState()
    val characterCard by viewModel.characterCard.collectAsState()
    val isArchived by viewModel.isArchived.collectAsState()
    val relinkCards by viewModel.relinkCharacterCards.collectAsState(initial = emptyList())
    var searchOpen by remember(sessionId) { mutableStateOf(false) }
    var searchTarget by rememberSaveable(sessionId, initialMessageId) { mutableStateOf(initialMessageId) }
    var searchJumpSerial by remember(sessionId) { mutableStateOf(0) }
    var relinkOpen by remember(sessionId) { mutableStateOf(false) }
    var relinkSelectedId by remember(sessionId) { mutableStateOf<String?>(null) }
    var relinkBusy by remember(sessionId) { mutableStateOf(false) }
    var relinkError by remember(sessionId) { mutableStateOf<String?>(null) }
    val isModelUsable by viewModel.isModelUsable.collectAsState()
    val bubbleFontScale by viewModel.chatBubbleFontScale.collectAsState()
    val assistantSegmentedBubblesEnabled by viewModel.assistantSegmentedBubblesEnabled.collectAsState()
    val audiobookModeEnabled by viewModel.audiobookModeEnabled.collectAsState()
    val modelConfigurationErrors by viewModel.modelConfigurationErrors.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val hasOlderMessages by viewModel.hasOlderMessages.collectAsState()
    val hasNewerMessages by viewModel.hasNewerMessages.collectAsState()
    val messagePageLoading by viewModel.messagePageLoading.collectAsState()
    val isResponding by viewModel.isResponding.collectAsState()
    val streamingMessage by viewModel.streamingMessage.collectAsState()
    val timelineMessages = remember(messages, streamingMessage) {
        mergeStreamingMessageIntoTimeline(messages, streamingMessage)
    }
    val messageFormatRepairState by viewModel.messageFormatRepairState.collectAsState()
    val contextWindowSize by viewModel.contextWindowSize.collectAsState()
    val novelAiConfigured by viewModel.novelAiConfigured.collectAsState()
    val imageGenerations by viewModel.imageGenerations.collectAsState()
    val voicePlacements by viewModel.voicePlacements.collectAsState()
    val voiceGenerationBatches by viewModel.voiceGenerationBatches.collectAsState()
    val voicePlaybackState by viewModel.voicePlaybackState.collectAsState()
    val fishAudioConfigured by viewModel.fishAudioConfigured.collectAsState()
    val voiceGenerationAvailabilityError by
        viewModel.voiceGenerationAvailabilityError.collectAsState()
    val showBatteryOptimizationHint by viewModel.showBatteryOptimizationHint.collectAsState()
    val draftInput by viewModel.draftInput.collectAsState()
    val draftLoaded by viewModel.draftLoaded.collectAsState()
    val narrativeMode by viewModel.narrativeMode.collectAsState()
    val activeResponseNarrativeMode by viewModel.activeResponseNarrativeMode.collectAsState()
    val narrativeModeError by viewModel.narrativeModeError.collectAsState()
    val saveSlotOperation by viewModel.saveSlotOperation.collectAsState()
    val longTermMemoryUiState by viewModel.longTermMemoryUiState.collectAsState()
    val appSettings by ChatBarApp.instance.settingsRepository.appSettings.collectAsState(initial = AppSettings())
    val playerSetting by ChatBarApp.instance.settingsRepository.playerSetting.collectAsState(initial = PlayerSetting())
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(viewModel, context) {
        viewModel.deletionNotices.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboardManager = LocalClipboardManager.current
    val rootView = LocalView.current
    val chatImageLoader = remember(context, sessionId) { createChatImageLoader(context) }
    var activeChatImagePaths by remember(sessionId) { mutableStateOf<Set<String>>(emptySet()) }
    var retainedChatImagePaths by remember(sessionId) { mutableStateOf<Set<String>>(emptySet()) }
    val chatImageLastSeen = remember(sessionId) { mutableMapOf<String, Long>() }
    var previousViewportFirst by remember(sessionId) { mutableStateOf(0) }

    DisposableEffect(chatImageLoader) {
        onDispose {
            activeChatImagePaths = emptySet()
            retainedChatImagePaths = emptySet()
            chatImageLastSeen.clear()
            chatImageLoader.shutdown()
        }
    }

    DisposableEffect(viewModel, sessionId, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.setVoiceScreenForeground(true)
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> viewModel.setVoiceScreenForeground(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        viewModel.setVoiceScreenForeground(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        )
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setVoiceScreenForeground(false)
            viewModel.stopVoicePlayback()
        }
    }

    LaunchedEffect(viewModel, context) {
        viewModel.messageFormatRepairEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(narrativeModeError) {
        narrativeModeError?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(viewModel, context) {
        viewModel.automaticImageEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(viewModel, context) {
        viewModel.drainMemoryCompressionEvents()
        viewModel.memoryCompressionEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    var input by remember(sessionId) { mutableStateOf(TextFieldValue("")) }
    var inputTouched by remember(sessionId) { mutableStateOf(false) }
    val selectedImages = remember { mutableStateListOf<String>() }
    var settingsOpen by remember { mutableStateOf(false) }
    var debugOpen by remember { mutableStateOf(false) }
    var peopleOpen by remember(sessionId) { mutableStateOf(false) }
    var peopleSaving by remember(sessionId) { mutableStateOf(false) }
    var peopleError by remember(sessionId) { mutableStateOf<String?>(null) }
    var clearConfirm by remember { mutableStateOf(false) }
    var fullComposer by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var actionSegment by remember(sessionId) { mutableStateOf<MessageSegmentTarget?>(null) }
    var pendingVoiceGeneration by remember(sessionId) {
        mutableStateOf<PendingVoiceGeneration?>(null)
    }
    var voiceActionTarget by remember { mutableStateOf<GeneratedVoiceMessage?>(null) }
    var qqVoiceTransferTarget by remember { mutableStateOf<GeneratedVoiceMessage?>(null) }
    var pendingVoiceDownload by remember { mutableStateOf<PendingVoiceDownload?>(null) }
    var voiceTextConfirmationBatchId by remember(sessionId) {
        mutableStateOf<String?>(null)
    }
    var dismissedVoiceTextConfirmationIds by remember(sessionId) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var expandedImageIndex by remember(sessionId) { mutableStateOf<Int?>(null) }
    var imageActionTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var imageRegenerationDraft by remember(sessionId) { mutableStateOf<NovelAiImageRegenerationDraft?>(null) }
    var imageRegenerationLoading by remember(sessionId) { mutableStateOf(false) }
    var imageRegenerationError by remember(sessionId) { mutableStateOf<String?>(null) }
    var imageRegenerationBatchSizeInput by remember(sessionId) { mutableStateOf("1") }
    var deleteImageTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteSegmentTarget by remember(sessionId) { mutableStateOf<MessageSegmentTarget?>(null) }
    var deleteMessageTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var deleteAlternativeTarget by remember { mutableStateOf<Pair<ChatMessage, String>?>(null) }
    val messageActionError by viewModel.messageActionError.collectAsState()
    val deletionFailure by viewModel.deletionFailure.collectAsState()
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editingText by remember { mutableStateOf(TextFieldValue("")) }
    val editingImages = remember { mutableStateListOf<String>() }
    var editingSegment by remember(sessionId) { mutableStateOf<MessageSegmentTarget?>(null) }
    var editingSegmentText by remember { mutableStateOf(TextFieldValue("")) }
    var viewportAnchor by remember { mutableStateOf(0 to 0) }
    var restoringViewport by remember { mutableStateOf(false) }
    val searchViewportGuard = remember(sessionId) { com.example.chatbar.domain.chat.ChatSearchViewportGuard() }
    val searchNavigationActive by searchViewportGuard.active.collectAsState()
    val viewportRestorationActive = restoringViewport || searchNavigationActive
    var initialScrollDone by remember(sessionId) { mutableStateOf(false) }
    // A failed jump may leave a usable window without confirming its reading position.
    // Permit paging there while keeping the durable bookmark uncommitted.
    var unconfirmedSearchViewport by remember(sessionId) { mutableStateOf(false) }
    var readingInputAttempt by remember(sessionId) { mutableStateOf<ChatReadingInputAttempt?>(null) }
    var searchFallbackPosition by remember(sessionId) { mutableStateOf<ChatScrollPosition?>(null) }
    var imeBottomAnchor by remember(sessionId) { mutableStateOf(false) }
    var previousImeBottomPx by remember(sessionId) { mutableStateOf(0) }
    var screenshotSelectionMode by remember(sessionId) { mutableStateOf(false) }
    var selectedScreenshotBlockIds by remember(sessionId) { mutableStateOf<Set<String>>(emptySet()) }
    var screenshotHeightPx by remember(sessionId) { mutableStateOf(0) }
    var screenshotHeightMeasuring by remember(sessionId) { mutableStateOf(false) }
    var screenshotGenerating by remember(sessionId) { mutableStateOf(false) }
    var screenshotPreviewPath by remember(sessionId) { mutableStateOf<String?>(null) }
    var screenshotPreviewName by remember(sessionId) { mutableStateOf<String?>(null) }
    var statusBlockExpansionOverrides by remember(sessionId) {
        mutableStateOf<Map<String, Boolean>>(emptyMap())
    }
    var imagePromptTargetId by remember(sessionId) { mutableStateOf<String?>(null) }
    var imageContentHintDraft by remember(sessionId) { mutableStateOf("") }
    var imagePromptPreferenceDraft by remember(sessionId) { mutableStateOf("") }

    fun requestVoiceForSegment(message: ChatMessage, segmentIndex: Int) {
        if (viewModel.voiceCharacterSelectionRequiredForSegment(message, segmentIndex)) {
            pendingVoiceGeneration = PendingVoiceGeneration(message, segmentIndex)
        } else {
            viewModel.generateVoiceForSegment(message, segmentIndex)
        }
    }

    fun requestVoiceForMessage(message: ChatMessage) {
        if (viewModel.voiceCharacterSelectionRequiredForMessage(message)) {
            pendingVoiceGeneration = PendingVoiceGeneration(message)
        } else {
            viewModel.generateVoiceForMessage(message)
        }
    }

    fun downloadVoice(request: PendingVoiceDownload) {
        scope.launch {
            try {
                val fileName = saveGeneratedVoiceToDownloads(
                    context = context,
                    voice = request.voice,
                    chatName = request.chatName
                )
                Toast.makeText(
                    context,
                    "已下载到 Download/$fileName",
                    Toast.LENGTH_LONG
                ).show()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Toast.makeText(
                    context,
                    "语音下载失败: ${error.message ?: "未知错误"}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    var memoryLimitDialogDismissed by remember(
        sessionId,
        session?.memoryHeadCommitId,
        session?.memoryUpdateStatus
    ) { mutableStateOf(false) }
    val latestTimelineMessages by rememberUpdatedState(timelineMessages)

    fun captureScrollPosition() = ChatScrollPositionPolicy.capture(
        sessionId = sessionId,
        // Remembered input callbacks must capture from the latest rendered timeline,
        // not the empty snapshot from the composition that created the callback.
        messageIds = latestTimelineMessages.map { it.id },
        firstVisibleItemIndex = listState.firstVisibleItemIndex,
        firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset
    )

    fun commitViewport() {
        viewportAnchor = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        readingInputAttempt = null
        unconfirmedSearchViewport = false
        initialScrollDone = true
        searchFallbackPosition = null
    }

    fun canReadFailedSearchViewport() =
        unconfirmedSearchViewport && !restoringViewport && !searchViewportGuard.active.value

    fun confirmUserReading() {
        if (canReadFailedSearchViewport() && captureScrollPosition() != null) {
            commitViewport()
            searchTarget = null
        }
    }

    fun canPageMessages() =
        (initialScrollDone || unconfirmedSearchViewport) && !restoringViewport && !searchViewportGuard.active.value

    val latestConfirmUserReading by rememberUpdatedState(::confirmUserReading)
    val latestCanReadFailedViewport by rememberUpdatedState(::canReadFailedSearchViewport)
    fun visibleReadingPosition() =
        (listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String) to listState.firstVisibleItemScrollOffset
    val latestQueueReadingInput by rememberUpdatedState { before: Pair<String?, Int> ->
        if (canReadFailedSearchViewport() && before.first != null) {
            readingInputAttempt = ChatReadingInputAttempt(searchJumpSerial, before)
        }
    }

    // Consumption and the measured viewport need not be published in the same
    // input callback. Confirm only a real viewport change after that user input,
    // never a passive index shift caused by prepending a page.
    LaunchedEffect(readingInputAttempt) {
        val attempt = readingInputAttempt ?: return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        val previous = attempt.before
        if (readingInputAttempt === attempt && attempt.jumpSerial == searchJumpSerial &&
            latestCanReadFailedViewport() && previous.first != null &&
            latestTimelineMessages.any { it.id == previous.first } && visibleReadingPosition() != previous) {
            latestConfirmUserReading()
        }
        if (readingInputAttempt === attempt) readingInputAttempt = null
    }

    val readingInput = remember(sessionId, listState) {
        object : NestedScrollConnection {
            private var before: Pair<String?, Int>? = null
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                before = if (source == NestedScrollSource.UserInput && latestCanReadFailedViewport()) {
                    visibleReadingPosition()
                } else null
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val previous = before
                before = null
                if (source == NestedScrollSource.UserInput && consumed.y != 0f && previous != null) {
                    if (visibleReadingPosition() != previous) latestConfirmUserReading()
                    else if (listState.isScrollInProgress) latestQueueReadingInput(previous)
                }
                return Offset.Zero
            }
        }
    }

    suspend fun navigateForReading(scroll: suspend () -> Unit) {
        val mayConfirm = canReadFailedSearchViewport()
        val jumpSerial = searchJumpSerial
        val before = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key to listState.firstVisibleItemScrollOffset
        scroll()
        val after = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key to listState.firstVisibleItemScrollOffset
        if (mayConfirm && jumpSerial == searchJumpSerial && before != after) confirmUserReading()
    }

    DisposableEffect(viewModel, sessionId) {
        onDispose {
            if (initialScrollDone && !restoringViewport && !searchViewportGuard.active.value) {
                ChatScrollPositionPolicy.capture(
                    sessionId = sessionId,
                    messageIds = latestTimelineMessages.map { it.id },
                    firstVisibleItemIndex = listState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset
                )?.let(viewModel::persistChatScrollPosition)
            }
        }
    }

    LaunchedEffect(voiceGenerationBatches, sessionId) {
        val waitingIds = voiceGenerationBatches
            .filter {
                it.sessionId == sessionId &&
                    it.phase == VoiceGenerationPhase.AWAITING_TEXT_CONFIRMATION
            }
            .mapTo(linkedSetOf()) { it.id }
        dismissedVoiceTextConfirmationIds =
            dismissedVoiceTextConfirmationIds.intersect(waitingIds)
        if (voiceTextConfirmationBatchId !in waitingIds) {
            voiceTextConfirmationBatchId = waitingIds.firstOrNull {
                it !in dismissedVoiceTextConfirmationIds
            }
        }
    }

    LaunchedEffect(imageActionTarget) {
        val target = imageActionTarget
        imageRegenerationDraft = null
        imageRegenerationError = null
        imageRegenerationBatchSizeInput = "1"
        if (target == null) {
            imageRegenerationLoading = false
        } else {
            imageRegenerationLoading = true
            try {
                imageRegenerationDraft = viewModel.loadNovelAiImageRegenerationDraft(
                    messageId = target.first,
                    imagePath = target.second
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                imageRegenerationError = error.message ?: "读取图片提示词失败"
            } finally {
                imageRegenerationLoading = false
            }
        }
    }

    LaunchedEffect(draftLoaded, draftInput) {
        if (draftLoaded && !inputTouched && input.text != draftInput) {
            input = TextFieldValue(draftInput, selection = TextRange(draftInput.length))
        }
    }
    
    suspend fun scrollToBottom(animated: Boolean, expectedItemCount: Int = 0) {
        if (expectedItemCount > 0) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }
                .first { it >= expectedItemCount }
        }
        val last = listState.layoutInfo.totalItemsCount - 1
        if (last < 0) return
        if (animated) {
            listState.animateScrollToItem(last)
        } else {
            listState.scrollToItem(last)
        }
        val layoutInfo = listState.layoutInfo
        val lastItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == last } ?: return
        val remaining = lastItem.offset + lastItem.size - layoutInfo.viewportEndOffset
        if (remaining > 0) {
            if (animated) {
                listState.animateScrollBy(remaining.toFloat())
            } else {
                listState.scrollBy(remaining.toFloat())
            }
        }
    }

    suspend fun scrollToPreviousMessage() {
        val messageCount = timelineMessages.size
        if (messageCount <= 0) return
        val firstVisible = listState.firstVisibleItemIndex
        val lastMessageIndex = messageCount - 1
        val target = when {
            firstVisible > lastMessageIndex -> lastMessageIndex
            firstVisible > 0 -> firstVisible - 1
            listState.firstVisibleItemScrollOffset > 0 -> 0
            else -> 0
        }
        listState.animateScrollToItem(target)
    }

    suspend fun scrollToFirstMessage() {
        if (timelineMessages.isNotEmpty()) listState.animateScrollToItem(0)
    }

    val chatImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri?.let { viewModel.copyUriToLocalFile(it) { path -> selectedImages.add(path) } }
    }
    val editImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri?.let { viewModel.copyUriToLocalFile(it) { path -> editingImages.add(path) } }
    }
    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = pendingVoiceDownload
        pendingVoiceDownload = null
        if (granted && request != null) {
            downloadVoice(request)
        } else if (request != null) {
            Toast.makeText(context, "未授予存储权限，无法下载语音", Toast.LENGTH_SHORT).show()
        }
    }
    val qqNotificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Toast.makeText(
            context,
            if (granted) "通知权限已允许，请再次点继续" else "通知权限被拒绝，QQ 语音发送已停止",
            Toast.LENGTH_LONG
        ).show()
    }

    fun requestVoiceDownload(voice: GeneratedVoiceMessage, chatName: String) {
        val request = PendingVoiceDownload(voice, chatName)
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            downloadVoice(request)
        } else {
            pendingVoiceDownload = request
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun startQqVoiceTransfer(voice: GeneratedVoiceMessage) {
        val app = ChatBarApp.instance
        if (QqVoiceTransferPolicy.isActive(app.qqVoiceTransferCoordinator.state.value)) {
            Toast.makeText(context, "已有 QQ 语音发送任务", Toast.LENGTH_SHORT).show()
            return
        }
        val request = QqVoiceTransferRequest.from(voice)
        val preflight = QqVoiceTransferPreflight(context, app.qqVoiceGestureGateway)
        if (!preflight.isAccessibilityEnabled() || !app.qqVoiceGestureGateway.connected) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(
                context,
                "请启用“ChatBar QQ 语音实验助手”，返回后再次点继续",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            qqNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val failure = preflight.evaluate(request)
        if (failure != null) {
            if (failure.code == QqVoiceTransferFailureCode.NOTIFICATIONS_DISABLED) {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(
                        Settings.EXTRA_APP_PACKAGE,
                        context.packageName
                    )
                )
            }
            Toast.makeText(context, failure.message, Toast.LENGTH_LONG).show()
            return
        }
        val qqIntent = context.packageManager
            .getLaunchIntentForPackage(QqVoiceTransferPolicy.QQ_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (qqIntent == null) {
            Toast.makeText(context, "无法打开标准手机 QQ", Toast.LENGTH_LONG).show()
            return
        }
        viewModel.stopVoicePlayback()
        QqVoiceTransferService.start(context, request)
        context.startActivity(qqIntent)
        qqVoiceTransferTarget = null
    }

    BackHandler(enabled = editingMessage != null) { editingMessage = null; editingImages.clear() }
    BackHandler(enabled = editingSegment != null) { editingSegment = null }
    BackHandler(enabled = qqVoiceTransferTarget != null) { qqVoiceTransferTarget = null }
    BackHandler(enabled = fullComposer) { fullComposer = false }
    BackHandler(enabled = screenshotPreviewPath != null) {
        screenshotPreviewPath = null
        screenshotPreviewName = null
    }
    BackHandler(enabled = screenshotSelectionMode && screenshotPreviewPath == null) {
        screenshotSelectionMode = false
        selectedScreenshotBlockIds = emptySet()
    }

    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            info.totalItemsCount == 0 || (last != null && last.index == info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset + 16)
        }
    }
    val canJumpToEarlier by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }
    val latestComplete = !isResponding && streamingMessage == null && messages.isNotEmpty()
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val backgroundPath = session?.chatBackground ?: characterCard?.chatBackground
    val renderPlayerName = session?.playerName?.takeIf { it.isNotBlank() }
        ?: playerSetting.playerName.takeIf { it.isNotBlank() }
    val renderBotName = characterCard?.effectiveBotName ?: session?.title ?: ""
    val botAvatarPath = characterCard?.avatar
    val characterAvatars = remember(characterCard?.characters) {
        characterCard?.characters.orEmpty().map { character ->
            ChatBubbleCharacterAvatar(character.name, character.appearanceImage)
        }
    }
    val renderedTitle = PlaceholderRenderer.render(
        session?.let(SessionDisplayTitlePolicy::resolve) ?: characterCard?.name ?: "聊天",
        renderPlayerName,
        renderBotName
    )
    val alternativeIds = remember(messages, contextWindowSize) {
        ChatContextGroupPolicy.recentMessages(messages, contextWindowSize)
            .filter { it.role == MessageRole.ASSISTANT && it.alternatives.size > 1 }
            .map { it.id }
            .toSet()
    }
    val regenerableId = latestRegenerableAssistantMessageId(messages)
    val imageGenerationsByAnchor = remember(imageGenerations) {
        imageGenerations.groupBy { it.anchorMessageId }
    }
    val orphanedImageGenerations = remember(messages, imageGenerations) {
        val messageIds = messages.mapTo(mutableSetOf()) { it.id }
        imageGenerations.filterNot { it.anchorMessageId in messageIds }
    }
    val previewImages = remember(messages) {
        messages.flatMap { message ->
            message.images.filterNot(::isOmittedSaveSlotImage)
                .map { path -> ImagePreviewItem(message.id, path) }
        }
    }
    val activeVoicePlacements = remember(messages, voicePlacements) {
        messages.associate { message ->
            val versionId = MessageAlternativeVersionPolicy.activeVersionId(message)
            message.id to voicePlacements[message.id].orEmpty().filter {
                it.voice.messageVersionId == versionId
            }
        }
    }
    val selectableScreenshotIds = remember(
        messages,
        assistantSegmentedBubblesEnabled,
        activeVoicePlacements
    ) {
        messages.flatMap { message ->
            roleplayScreenshotBlockIds(
                message,
                assistantSegmentedBubblesEnabled,
                activeVoicePlacements[message.id].orEmpty().map { it.voice.id }
            )
        }.toSet()
    }
    val screenshotHeightLimitReached = screenshotHeightPx >= CHAT_LONG_SCREENSHOT_SELECTION_HEIGHT_LIMIT_PX

    fun screenshotWidthPx(): Int =
        rootView.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels

    fun screenshotMessages(ids: Set<String>): List<ChatMessage> =
        orderedChatScreenshotMessages(messages, ids, assistantSegmentedBubblesEnabled)

    val resolvedPlayerAvatarPath = com.example.chatbar.domain.chat.PlayerConfigurationPolicy.avatar(session, playerSetting, characterCard)

    suspend fun measureScreenshotHeight(ids: Set<String>): Int {
        val screenshotMessages = screenshotMessages(ids)
        if (screenshotMessages.isEmpty()) return 0
        return measureChatLongScreenshotHeight(
            context = context,
            request = ChatLongScreenshotRequest(
                title = renderedTitle,
                messages = screenshotMessages,
                backgroundPath = backgroundPath,
                widthPx = screenshotWidthPx(),
                fontScale = bubbleFontScale,
                fileName = "measure.png",
                playerAvatarPath = resolvedPlayerAvatarPath,
                playerName = renderPlayerName,
                botName = renderBotName,
                botAvatarPath = botAvatarPath,
                characterAvatars = characterAvatars,
                assistantSegmentedBubblesEnabled = assistantSegmentedBubblesEnabled,
                voicePlacementsByMessage = activeVoicePlacements,
                selectedBlockIds = ids,
                statusBlockExpansionOverrides = statusBlockExpansionOverrides
            )
        )
    }

    fun showScreenshotHeightLimitToast(heightPx: Int) {
        Toast.makeText(
            context,
            "已选高度 ${heightPx}px 超过上限 ${CHAT_LONG_SCREENSHOT_SELECTION_HEIGHT_LIMIT_PX}px，请少选一点",
            Toast.LENGTH_SHORT
        ).show()
    }

    fun applyScreenshotSelectionAfterHeightCheck(nextIds: Set<String>) {
        if (nextIds.isEmpty()) {
            selectedScreenshotBlockIds = emptySet()
            screenshotHeightPx = 0
            return
        }
        scope.launch {
            screenshotHeightMeasuring = true
            try {
                val height = measureScreenshotHeight(nextIds)
                if (height > CHAT_LONG_SCREENSHOT_SELECTION_HEIGHT_LIMIT_PX) {
                    showScreenshotHeightLimitToast(height)
                } else {
                    screenshotSelectionMode = true
                    selectedScreenshotBlockIds = nextIds
                    screenshotHeightPx = height
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Toast.makeText(context, "测量长截图高度失败: ${error.message}", Toast.LENGTH_SHORT).show()
            } finally {
                screenshotHeightMeasuring = false
            }
        }
    }

    fun toggleScreenshotSelection(blockId: String) {
        val nextIds = toggleChatScreenshotSelection(
            currentIds = selectedScreenshotBlockIds,
            blockId = blockId,
            selectableIds = selectableScreenshotIds
        )
        if (blockId in selectedScreenshotBlockIds) {
            selectedScreenshotBlockIds = nextIds
            if (nextIds.isEmpty()) screenshotHeightPx = 0
        } else {
            applyScreenshotSelectionAfterHeightCheck(nextIds)
        }
    }

    fun toggleMessageScreenshotSelection(messageBlockIds: Collection<String>) {
        val selectableMessageIds = messageBlockIds.filterTo(linkedSetOf()) { it in selectableScreenshotIds }
        val wasFullySelected = selectableMessageIds.isNotEmpty() &&
            selectableMessageIds.all(selectedScreenshotBlockIds::contains)
        val nextIds = toggleChatScreenshotMessageSelection(
            currentIds = selectedScreenshotBlockIds,
            messageBlockIds = selectableMessageIds,
            selectableIds = selectableScreenshotIds
        )
        if (wasFullySelected) {
            selectedScreenshotBlockIds = nextIds
            if (nextIds.isEmpty()) screenshotHeightPx = 0
        } else {
            applyScreenshotSelectionAfterHeightCheck(nextIds)
        }
    }

    fun enterScreenshotSelection(blockId: String) {
        if (blockId !in selectableScreenshotIds) {
            Toast.makeText(context, "这一段不能加入长截图", Toast.LENGTH_SHORT).show()
            return
        }
        applyScreenshotSelectionAfterHeightCheck(setOf(blockId))
    }

    fun enterMessageScreenshotSelection(message: ChatMessage) {
        val messageBlockIds = roleplayScreenshotBlockIds(
            message,
            assistantSegmentedBubblesEnabled,
            activeVoicePlacements[message.id].orEmpty().map { it.voice.id }
        )
            .filterTo(linkedSetOf()) { it in selectableScreenshotIds }
        if (messageBlockIds.isEmpty()) {
            Toast.makeText(context, "这条消息不能加入长截图", Toast.LENGTH_SHORT).show()
            return
        }
        applyScreenshotSelectionAfterHeightCheck(messageBlockIds)
    }

    fun exitScreenshotSelection() {
        screenshotSelectionMode = false
        selectedScreenshotBlockIds = emptySet()
        screenshotHeightPx = 0
        screenshotHeightMeasuring = false
        screenshotPreviewPath = null
        screenshotPreviewName = null
    }

    fun previewLongScreenshot() {
        val selectedMessages = orderedChatScreenshotMessages(
            messages,
            selectedScreenshotBlockIds,
            assistantSegmentedBubblesEnabled
        )
        if (selectedMessages.isEmpty()) {
            Toast.makeText(context, "请选择至少一个片段", Toast.LENGTH_SHORT).show()
            return
        }
        val selectedScreenshotMessages = screenshotMessages(selectedScreenshotBlockIds)
        val widthPx = screenshotWidthPx()
        val fileName = buildChatScreenshotFileName(renderedTitle)
        scope.launch {
            val heldAvatar = com.example.chatbar.domain.chat.PlayerAvatarMediaRetention.hold(java.io.File(context.filesDir, "images"), resolvedPlayerAvatarPath)
            screenshotGenerating = true
            try {
                val measuredHeight = measureScreenshotHeight(selectedScreenshotBlockIds)
                screenshotHeightPx = measuredHeight
                if (measuredHeight > CHAT_LONG_SCREENSHOT_SELECTION_HEIGHT_LIMIT_PX) {
                    showScreenshotHeightLimitToast(measuredHeight)
                    return@launch
                }
                val file = renderChatLongScreenshot(
                    context = context,
                    request = ChatLongScreenshotRequest(
                        title = renderedTitle,
                        messages = selectedScreenshotMessages,
                        backgroundPath = backgroundPath,
                        widthPx = widthPx,
                        fontScale = bubbleFontScale,
                        fileName = fileName,
                        playerAvatarPath = resolvedPlayerAvatarPath,
                        playerName = renderPlayerName,
                        botName = renderBotName,
                        botAvatarPath = botAvatarPath,
                        characterAvatars = characterAvatars,
                        assistantSegmentedBubblesEnabled = assistantSegmentedBubblesEnabled,
                        voicePlacementsByMessage = activeVoicePlacements,
                        selectedBlockIds = selectedScreenshotBlockIds,
                        statusBlockExpansionOverrides = statusBlockExpansionOverrides
                    )
                )
                screenshotPreviewPath = file.absolutePath
                screenshotPreviewName = file.name
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Toast.makeText(context, "长截图生成失败: ${error.message}", Toast.LENGTH_SHORT).show()
            } finally {
                heldAvatar.close()
                screenshotGenerating = false
            }
        }
    }

    LaunchedEffect(
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset,
        listState.isScrollInProgress,
        initialScrollDone,
        viewportRestorationActive,
        messages,
        streamingMessage?.id
    ) {
        if (!restoringViewport && !searchViewportGuard.active.value) {
            viewportAnchor = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            if (initialScrollDone && !listState.isScrollInProgress) {
                captureScrollPosition()?.let(viewModel::persistChatScrollPosition)
            }
        }
    }
    LaunchedEffect(messages, assistantSegmentedBubblesEnabled, activeVoicePlacements) {
        val cleaned = cleanChatScreenshotSelection(
            selectedScreenshotBlockIds,
            messages,
            assistantSegmentedBubblesEnabled,
            activeVoicePlacements.mapValues { (_, placements) -> placements.map { it.voice.id } }
        )
        if (cleaned != selectedScreenshotBlockIds) {
            selectedScreenshotBlockIds = cleaned
            if (cleaned.isEmpty()) screenshotSelectionMode = false
        }
    }
    LaunchedEffect(
        screenshotSelectionMode,
        selectedScreenshotBlockIds,
        messages,
        renderedTitle,
        backgroundPath,
        bubbleFontScale,
        renderPlayerName,
        resolvedPlayerAvatarPath,
        renderBotName,
        botAvatarPath,
        characterAvatars,
        assistantSegmentedBubblesEnabled,
        statusBlockExpansionOverrides
    ) {
        if (!screenshotSelectionMode || selectedScreenshotBlockIds.isEmpty()) {
            screenshotHeightPx = 0
            return@LaunchedEffect
        }
        screenshotHeightMeasuring = true
        try {
            screenshotHeightPx = measureScreenshotHeight(selectedScreenshotBlockIds)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Toast.makeText(context, "测量长截图高度失败: ${error.message}", Toast.LENGTH_SHORT).show()
        } finally {
            screenshotHeightMeasuring = false
        }
    }
    fun currentTimelineIds() = mergeStreamingMessageIntoTimeline(
        viewModel.messages.value, viewModel.streamingMessage.value
    ).map { it.id }

    suspend fun awaitRenderedTimeline(target: String): List<String> {
        withFrameNanos { }
        return snapshotFlow { latestTimelineMessages.map { it.id } to listState.layoutInfo.totalItemsCount }
            .first { (ids, count) ->
                target !in currentTimelineIds() || (ids == currentTimelineIds() && count >= ids.size)
            }.first
    }

    suspend fun restoreViewport(position: ChatScrollPosition?, isCurrent: () -> Boolean): Boolean {
        val ids = currentTimelineIds()
        if (ids.isEmpty()) return true
        val index = position?.let { ChatScrollPositionPolicy.restoreMessageIndex(it, ids) } ?: ids.lastIndex
        val target = ids[index]
        return com.example.chatbar.domain.chat.locateChatSearchResult(
            target = target,
            currentIds = ::currentTimelineIds,
            awaitRenderedIds = { awaitRenderedTimeline(target) },
            scroll = { renderedIndex ->
                if (!isCurrent()) throw CancellationException("Search jump superseded")
                listState.scrollToItem(renderedIndex, position?.scrollOffset ?: 0)
                withFrameNanos { }
            },
            isTargetVisible = { listState.layoutInfo.visibleItemsInfo.any { it.key == target } }
        ) == com.example.chatbar.domain.chat.ChatSearchLocation.FOUND
    }

    LaunchedEffect(messages.size, searchTarget, searchJumpSerial) {
        // A route jump owns initial restoration; never commit the default window first.
        if (!initialScrollDone && searchTarget == null && messages.isNotEmpty()) {
            restoringViewport = true
            try {
                snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it >= messages.size }
                val position = viewModel.loadChatScrollPosition()
                val restoredIndex = position?.let {
                    ChatScrollPositionPolicy.restoreMessageIndex(it, messages.map { message -> message.id })
                }
                if (position != null && restoredIndex != null) {
                    listState.scrollToItem(restoredIndex, position.scrollOffset)
                } else {
                    scrollToBottom(animated = false)
                }
                commitViewport()
            } finally {
                restoringViewport = false
            }
        }
    }
    LaunchedEffect(sessionId, searchTarget, searchJumpSerial) {
        val target = searchTarget ?: return@LaunchedEffect
        val requestSerial = searchJumpSerial
        fun isCurrentJump() = searchJumpSerial == requestSerial && searchTarget == target
        val viewportOwner = searchViewportGuard.acquire()
        if (initialScrollDone) searchFallbackPosition = captureScrollPosition()
        // Also blocks disposal if cancellation releases the guard before onDispose runs.
        initialScrollDone = false
        readingInputAttempt = null
        unconfirmedSearchViewport = false
        try {
            viewModel.awaitInitialMessageLoad()
            val fallback = searchFallbackPosition ?: viewModel.loadChatScrollPosition()
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!isCurrentJump()) return@LaunchedEffect
            searchFallbackPosition = fallback
            var failureMessage: String? = null
            val location = try {
                val found = viewModel.loadMessageWindowForSearch(target)
                if (!found) com.example.chatbar.domain.chat.ChatSearchLocation.MISSING
                else com.example.chatbar.domain.chat.locateChatSearchResult(
                    target = target,
                    currentIds = { viewModel.messages.value.map { it.id } },
                    awaitRenderedIds = { awaitRenderedTimeline(target) },
                    scroll = { index ->
                        if (!isCurrentJump()) throw CancellationException("Search jump superseded")
                        listState.scrollToItem(index)
                        withFrameNanos { }
                    },
                    isTargetVisible = { listState.layoutInfo.visibleItemsInfo.any { it.key == target } }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                failureMessage = "无法定位消息：${failure.message.orEmpty()}"
                null
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!isCurrentJump()) return@LaunchedEffect
            if (location == com.example.chatbar.domain.chat.ChatSearchLocation.INTERRUPTED) {
                // Let the drag win. Allow paging but keep the bookmark until the user reads here.
                unconfirmedSearchViewport = true
                return@LaunchedEffect
            }
            if (location == com.example.chatbar.domain.chat.ChatSearchLocation.FOUND) {
                commitViewport()
                searchTarget = null
            } else {
                val restored = try {
                    viewModel.restoreMessageWindowAfterSearch(searchFallbackPosition?.anchorMessageId)
                    restoreViewport(searchFallbackPosition, ::isCurrentJump)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    false
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!isCurrentJump()) return@LaunchedEffect
                if (restored) {
                    commitViewport()
                    searchTarget = null
                } else {
                    unconfirmedSearchViewport = true
                }
                val message = failureMessage ?: when (location) {
                    com.example.chatbar.domain.chat.ChatSearchLocation.MISSING -> "该消息已删除或无法定位，请重新查找"
                    else -> "消息布局尚未就绪，请重新定位"
                }
                Toast.makeText(context, message + if (restored) "" else "；原阅读位置已保留，请重试", Toast.LENGTH_LONG).show()
            }
        } finally {
            searchViewportGuard.release(viewportOwner)
        }
    }
    LaunchedEffect(
        listState,
        messages,
        hasOlderMessages,
        hasNewerMessages,
        messagePageLoading,
        initialScrollDone,
        unconfirmedSearchViewport,
        viewportRestorationActive
    ) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo
                .map { it.index }
                .filter { it in messages.indices }
            Triple(
                visible.minOrNull() ?: -1,
                visible.maxOrNull() ?: -1,
                listState.isScrollInProgress
            )
        }.collectLatest { (observedFirst, observedLast, scrolling) ->
            if (observedFirst < 0 || observedLast < 0 || !canPageMessages()) return@collectLatest
            messages.getOrNull(observedFirst)?.let { message ->
                viewModel.updateMessageWindowAnchor(message.id)
            }
            val directionForward = observedFirst >= previousViewportFirst
            previousViewportFirst = observedFirst
            if (scrolling) return@collectLatest
            delay(200)
            if (listState.isScrollInProgress || !canPageMessages()) return@collectLatest

            val visibleIndexes = listState.layoutInfo.visibleItemsInfo
                .map { it.index }
                .filter { it in messages.indices }
            val first = visibleIndexes.minOrNull() ?: return@collectLatest
            val last = visibleIndexes.maxOrNull() ?: return@collectLatest
            if (!messagePageLoading) {
                when {
                    first <= 2 && hasOlderMessages -> viewModel.loadOlderMessages()
                    last >= messages.lastIndex - 2 && hasNewerMessages ->
                        viewModel.loadNewerMessages()
                }
            }

            val visibleCount = (last - first + 1).coerceAtLeast(1)
            val loadBefore = if (directionForward) (visibleCount + 1) / 2 else visibleCount
            val loadAfter = if (directionForward) visibleCount else (visibleCount + 1) / 2
            val loadStart = (first - loadBefore).coerceAtLeast(0)
            val loadEnd = (last + loadAfter).coerceAtMost(messages.lastIndex)
            val center = (first + last) / 2f
            val candidates = (loadStart..loadEnd)
                .flatMap { index ->
                    messages[index].images.map { path -> path to kotlin.math.abs(index - center) }
                }
                .filter { (path, _) -> !isOmittedSaveSlotImage(path) && File(path).isFile }
                .sortedBy { it.second }
                .map { it.first }
                .distinct()
                .take(12)
                .toSet()
            activeChatImagePaths = candidates

            val retainStart = (first - visibleCount * 2).coerceAtLeast(0)
            val retainEnd = (last + visibleCount * 2).coerceAtMost(messages.lastIndex)
            retainedChatImagePaths = (retainStart..retainEnd)
                .flatMap { messages[it].images }
                .filterNot(::isOmittedSaveSlotImage)
                .toSet()
            val now = android.os.SystemClock.uptimeMillis()
            candidates.forEach { chatImageLastSeen[it] = now }
            chatImageLastSeen
                .filter { (path, seenAt) ->
                    path !in retainedChatImagePaths && now - seenAt >= 10_000L
                }
                .keys
                .toList()
                .forEach { path ->
                    chatImageLoader.memoryCache?.remove(
                        MemoryCache.Key(chatImageMemoryCacheKey(path))
                    )
                    chatImageLastSeen.remove(path)
                }
        }
    }
    LaunchedEffect(retainedChatImagePaths, activeChatImagePaths) {
        delay(10_000L)
        val now = android.os.SystemClock.uptimeMillis()
        chatImageLastSeen
            .filter { (path, seenAt) ->
                path !in retainedChatImagePaths && now - seenAt >= 10_000L
            }
            .keys
            .toList()
            .forEach { path ->
                chatImageLoader.memoryCache?.remove(MemoryCache.Key(chatImageMemoryCacheKey(path)))
                chatImageLastSeen.remove(path)
            }
    }
    LaunchedEffect(isAtBottom, imeBottomPx) {
        if (imeBottomPx == 0) imeBottomAnchor = isAtBottom
    }
    LaunchedEffect(imeBottomPx, initialScrollDone, searchNavigationActive) {
        if (!initialScrollDone || searchNavigationActive) {
            previousImeBottomPx = imeBottomPx
            return@LaunchedEffect
        }
        val imeChanged = imeBottomPx != previousImeBottomPx
        previousImeBottomPx = imeBottomPx
        if (imeChanged && imeBottomAnchor && listState.layoutInfo.totalItemsCount > 0) {
            withFrameNanos { }
            if (!searchViewportGuard.active.value) scrollToBottom(animated = false)
        }
    }
    LaunchedEffect(streamingMessage?.content?.length, streamingMessage?.reasoningContent?.length, searchNavigationActive) {
        if (initialScrollDone && streamingMessage != null && !listState.isScrollInProgress && !searchNavigationActive) {
            val totalItems = listState.layoutInfo.totalItemsCount
            if (totalItems == 0) return@LaunchedEffect
            val maxIndex = totalItems - 1
            restoringViewport = true
            try {
                if (!searchViewportGuard.active.value) {
                    listState.scrollToItem(viewportAnchor.first.coerceAtMost(maxIndex), viewportAnchor.second)
                }
            } finally {
                restoringViewport = false
            }
        }
    }

    if (editingMessage != null) {
        FullscreenTextEditor(
            title = "编辑消息",
            value = editingText,
            onValueChange = { editingText = it },
            images = editingImages,
            onAddImage = { editImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onRemoveImage = { editingImages.remove(it) },
            onDismiss = { editingMessage = null; editingImages.clear() },
            onConfirm = { finalValue ->
                editingMessage?.let { viewModel.editMessage(it.id, finalValue.text, editingImages.toList()) }
                editingMessage = null; editingImages.clear()
            },
            confirmIcon = AppIcons.Save,
            visible = true
        )
        return
    }
    if (editingSegment != null) {
        FullscreenTextEditor(
            title = "编辑片段",
            value = editingSegmentText,
            onValueChange = { editingSegmentText = it },
            images = emptyList(),
            onDismiss = { editingSegment = null },
            onConfirm = { finalValue ->
                editingSegment?.let { (expected, segment) ->
                    viewModel.editMessageSegment(
                        expected = expected,
                        start = segment.start,
                        endExclusive = segment.endExclusive,
                        replacement = finalValue.text
                    )
                }
                editingSegment = null
            },
            confirmIcon = AppIcons.Save,
            visible = true
        )
        return
    }
    if (fullComposer && !isArchived) {
        FullscreenTextEditor(
            title = "撰写消息",
            value = input,
            onValueChange = {
                input = it
                viewModel.updateDraftInput(it.text)
            },
            images = selectedImages,
            onAddImage = { chatImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onRemoveImage = { selectedImages.remove(it) },
            onDismiss = { fullComposer = false },
            onConfirm = { finalValue ->
                if (viewModel.sendMessage(finalValue.text, selectedImages.toList())) {
                    input = TextFieldValue(""); selectedImages.clear(); fullComposer = false
                }
            },
            confirmIcon = AppIcons.Send,
            confirmAccessory = if (appSettings.disableNarrativeModes) null else {
                {
                    ChatNarrativeModeToggle(
                        mode = narrativeMode,
                        activeMode = activeResponseNarrativeMode.takeIf { isResponding },
                        enabled = session != null && !saveSlotOperation.busy,
                        onSelect = viewModel::setNarrativeMode
                    )
                }
            },
            visible = true
        )
        return
    }

    if (searchOpen) com.example.chatbar.ui.components.ChatSearchDialog(
        sessionId = sessionId, onDismiss = { searchOpen = false }, onSelect = { hit ->
            searchOpen = false
            // A nonce permits locating the same result again after the user has scrolled away.
            hit.messageId?.let { searchTarget = it; searchJumpSerial++ }
        }
    )
    Column(
        modifier
            .fillMaxSize()
            .background(ChatBarTheme.colors.background)
            .windowInsetsPadding(WindowInsets.ime)
    ) {
        CbTopBar(
            title = renderedTitle,
            navigation = { CbIconButton(AppIcons.ArrowBack, "返回", onBack) },
            actions = {
                CbIconButton(AppIcons.Search, "搜索此会话", { searchOpen = true }, enabled = searchReady && (initialScrollDone || messages.isEmpty() || searchTarget != null))
                val peopleCard = characterCard
                val peopleSession = session
                if (peopleCard?.editMode == com.example.chatbar.data.local.entity.CharacterEditMode.STRUCTURED && peopleSession != null) {
                    ChatPeopleButton(peopleSession, peopleCard) { peopleError = null; peopleOpen = true }
                }
                if (DebugConfig.SHOW_DEBUG_UI) CbIconButton(AppIcons.BugReport, "调试日志", { debugOpen = true }, tint = ChatBarTheme.colors.primary)
                CbIconButton(AppIcons.Tune, "会话设置", { settingsOpen = true })
            }
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!backgroundPath.isNullOrBlank()) {
                AsyncImage(
                    model = File(backgroundPath),
                    contentDescription = "聊天背景",
                    modifier = Modifier.fillMaxSize().alpha(appSettings.chatBackgroundImageOpacity),
                    contentScale = ContentScale.Crop
                )
            }
            CompositionLocalProvider(
                LocalChatImageRenderRuntime provides ChatImageRenderRuntime(
                    imageLoader = chatImageLoader,
                    activePaths = activeChatImagePaths
                )
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = ChatContentMaxWidth)
                    .fillMaxSize()
                    .padding(horizontal = 12.dp)
                    .nestedScroll(readingInput)
                    .then(if (unconfirmedSearchViewport) Modifier.semantics {
                        // Instant accessibility index navigation need not expose a
                        // scrolling=true frame. Scroll the same real list, then confirm.
                        scrollToIndex { index ->
                            require(index in 0 until listState.layoutInfo.totalItemsCount)
                            scope.launch { navigateForReading { listState.scrollToItem(index) } }
                            true
                        }
                    } else Modifier)
            ) {
                itemsIndexed(timelineMessages, key = { _, message -> message.id }) { _, message ->
                    if (message.id == streamingMessage?.id) {
                        StreamingChatBubble(
                            message = message,
                            fontScale = bubbleFontScale,
                            renderPlayerName = renderPlayerName,
                            renderBotName = renderBotName,
                            botAvatarPath = botAvatarPath,
                            characterAvatars = characterAvatars,
                            assistantSegmentedBubblesEnabled = assistantSegmentedBubblesEnabled
                        )
                        return@itemsIndexed
                    }
                    val repairState = messageFormatRepairState?.takeIf { it.appliesTo(message) }
                    val displayedMessage = repairState?.let {
                        MessageFormatRepairPolicy.replaceCurrentDisplayContent(
                            message = message,
                            replacement = it.previewContent,
                            updatedAt = message.updatedAt
                        )
                    } ?: message
                    val actionBlocks = if (
                        message.role == MessageRole.ASSISTANT && !isArchived && !screenshotSelectionMode && repairState == null
                    ) {
                        remember(message.displayContent, message.displayActionOptionsFormat) {
                            RoleplayActionOptionsPolicy.blocks(message.displayContent, message.displayActionOptionsFormat)
                        }
                    } else emptyList()
                    val selectableForScreenshot = message.isSelectableForChatScreenshot(assistantSegmentedBubblesEnabled)
                    val messageVoices = activeVoicePlacements[message.id].orEmpty()
                    val messageBlockIds = remember(message, assistantSegmentedBubblesEnabled, messageVoices) {
                        roleplayScreenshotBlockIds(
                            message,
                            assistantSegmentedBubblesEnabled,
                            messageVoices.map { it.voice.id }
                        )
                    }
                    val selectedScreenshotBlockCount = messageBlockIds.count { it in selectedScreenshotBlockIds }
                    val selectedForScreenshot = selectedScreenshotBlockCount == messageBlockIds.size && messageBlockIds.isNotEmpty()
                    val partiallySelectedForScreenshot = selectedScreenshotBlockCount in 1 until messageBlockIds.size
                    val screenshotSelectionEnabled = selectedScreenshotBlockCount > 0 ||
                        (!screenshotHeightMeasuring && !screenshotHeightLimitReached)
                    ChatBubble(
                        playerAvatarPath = resolvedPlayerAvatarPath,
                        message = displayedMessage,
                        fontScale = bubbleFontScale,
                        renderPlayerName = renderPlayerName,
                        renderBotName = renderBotName,
                        botAvatarPath = botAvatarPath,
                        characterAvatars = characterAvatars,
                        assistantSegmentedBubblesEnabled = assistantSegmentedBubblesEnabled,
                        voicePlacements = messageVoices,
                        voicePlaybackState = voicePlaybackState,
                        onVoiceClick = if (screenshotSelectionMode || saveSlotOperation.busy) {
                            null
                        } else {
                            { voice ->
                                viewModel.playVoice(
                                    voice = voice,
                                    orderedVisibleVoices = messageVoices.map { it.voice }
                                )
                            }
                        },
                        onVoiceSeek = if (screenshotSelectionMode || saveSlotOperation.busy) null else viewModel::seekVoice,
                        onVoiceStop = if (screenshotSelectionMode) null else viewModel::stopVoicePlayback,
                        onVoiceLongPress = if (screenshotSelectionMode) null else ({ voice ->
                            voiceActionTarget = voice
                        }),
                        onLongPress = { if (!isResponding && !screenshotSelectionMode) actionMessage = message },
                        onSegmentLongPress = if (!isResponding && repairState == null && !screenshotSelectionMode) ({ segment ->
                            actionSegment = MessageSegmentTarget(message, segment)
                        }) else null,
                        onImageClick = if (screenshotSelectionMode) null else ({ path ->
                            expandedImageIndex = previewImages.indexOfFirst {
                                it.messageId == message.id && it.path == path
                            }.takeIf { it >= 0 }
                        }),
                        onImageLongPress = { path ->
                            if (canUseChatImageLongPress(isResponding, screenshotSelectionMode)) {
                                val reusable = message.generatedFromMessageId != null ||
                                    message.generatedImageMetadata.any { it.imagePath == path }
                                if (reusable) {
                                    imageActionTarget = message.id to path
                                } else {
                                    deleteImageTarget = message.id to path
                                }
                            }
                        },
                        onPreviousAlternative = if (!screenshotSelectionMode && message.id in alternativeIds) ({ viewModel.switchAssistantAlternative(message.id, -1) }) else null,
                        onNextAlternative = if (!screenshotSelectionMode && message.id in alternativeIds) ({ viewModel.switchAssistantAlternative(message.id, 1) }) else null,
                        onGenerateImage = if (
                            !screenshotSelectionMode &&
                            novelAiConfigured &&
                            !isArchived &&
                            isModelUsable &&
                            message.role == MessageRole.ASSISTANT &&
                            message.displayContent.isNotBlank()
                        ) ({ viewModel.generateNovelAiImage(message.id) }) else null,
                        onGenerateImageLongPress = if (
                            !screenshotSelectionMode &&
                            novelAiConfigured &&
                            !isArchived &&
                            isModelUsable &&
                            message.role == MessageRole.ASSISTANT &&
                            message.displayContent.isNotBlank()
                        ) ({
                            imagePromptTargetId = message.id
                            imageContentHintDraft = ""
                            imagePromptPreferenceDraft = session?.imagePromptPreference.orEmpty()
                        }) else null,
                        selectionMode = screenshotSelectionMode && selectableForScreenshot,
                        selected = selectedForScreenshot,
                        partiallySelected = partiallySelectedForScreenshot,
                        selectionEnabled = screenshotSelectionEnabled,
                        onToggleSelected = if (selectableForScreenshot) ({
                            toggleMessageScreenshotSelection(messageBlockIds)
                        }) else null,
                        selectedBlockIds = selectedScreenshotBlockIds,
                        onToggleBlockSelected = if (selectableForScreenshot) ({ blockId -> toggleScreenshotSelection(blockId) }) else null,
                        statusBlockExpansionOverrides = statusBlockExpansionOverrides,
                        onStatusExpandedChange = { blockId, expanded ->
                            statusBlockExpansionOverrides =
                                statusBlockExpansionOverrides + (blockId to expanded)
                        },
                        showActions = !screenshotSelectionMode,
                        actionBlocks = actionBlocks
                    )
                    actionBlocks.forEach { block ->
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CbText("行动选项", style = ChatBarTheme.typography.caption)
                            block.options.forEach { option ->
                                val text = PlaceholderRenderer.render(option.text, renderPlayerName, renderBotName)
                                CbSurface(
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(
                                        enabled = !isResponding,
                                        role = Role.Button
                                    ) {
                                        val inserted = insertActionOption(input.text, input.selection.end, text)
                                        input = TextFieldValue(inserted.text, TextRange(inserted.cursor))
                                        inputTouched = true
                                        viewModel.updateDraftInput(input.text)
                                    },
                                    border = BorderStroke(1.dp, ChatBarTheme.colors.border)
                                ) {
                                    CbText("${option.label}. $text", Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                                }
                            }
                        }
                    }
                    MessageFormatRepairNoticeRow(
                        message = message,
                        checking = repairState != null,
                        onRestore = { viewModel.restoreMessageFormatOriginal(message.id, message) },
                        onRedo = { viewModel.redoMessageFormatRepair(message.id, message) }
                    )
                    imageGenerationsByAnchor[message.id].orEmpty().forEach { generation ->
                        key(generation.taskId) {
                            NovelAiGenerationCard(generation,
                                onRetry = {
                                    viewModel.retryNovelAiImageGeneration(generation.taskId)
                                },
                                onDismiss = { viewModel.dismissNovelAiImageGeneration(generation.taskId) },
                                onCancel = { viewModel.cancelNovelAiImageGeneration(generation.taskId) }
                            )
                        }
                    }
                }
                orphanedImageGenerations.forEach { generation ->
                    item(key = "novelai-generation-${generation.taskId}") {
                        NovelAiGenerationCard(generation,
                            onRetry = {
                                viewModel.retryNovelAiImageGeneration(generation.taskId)
                            },
                            onDismiss = { viewModel.dismissNovelAiImageGeneration(generation.taskId) },
                            onCancel = { viewModel.cancelNovelAiImageGeneration(generation.taskId) }
                        )
                    }
                }
                if (isResponding && streamingMessage == null) item(key = "typing") {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        CbSurface(color = ChatBarTheme.colors.card, shape = RoundedCornerShape(10.dp, 10.dp, 10.dp, 3.dp)) { TypingIndicator() }
                    }
                }
            }
            }
            Box(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = ChatContentMaxWidth)
                    .fillMaxSize()
            ) {
                if (messages.isNotEmpty()) {
                    ChatJumpControls(
                        canJump = canJumpToEarlier,
                        onPreviousMessage = { scope.launch { navigateForReading { scrollToPreviousMessage() } } },
                        onFirstMessage = { scope.launch { navigateForReading { scrollToFirstMessage() } } },
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 8.dp)
                    )
                }
                if (!isAtBottom) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(16.dp).size(48.dp).clip(CircleShape).background(ChatBarTheme.colors.primary).clickable {
                            scope.launch { navigateForReading { scrollToBottom(animated = true) } }
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        CbIcon(AppIcons.KeyboardArrowDown, "跳到底部", tint = ChatBarTheme.colors.primaryForeground)
                        if (latestComplete) {
                            Box(Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(ChatBarTheme.colors.success), contentAlignment = Alignment.Center) {
                                CbIcon(AppIcons.Check, "最新消息已完成", Modifier.size(11.dp), Color.White)
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = ChatContentMaxWidth).fillMaxWidth()) {
                if (isArchived) {
                    CbSurface(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        color = ChatBarTheme.colors.muted,
                        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CbText("角色卡不存在，本对话已被封存", color = ChatBarTheme.colors.mutedForeground)
                            CbButton("重新关联角色卡", {
                                relinkSelectedId = null
                                relinkError = null
                                relinkOpen = true
                            }, enabled = !isResponding)
                        }
                    }
                }
                if (!isArchived && !isModelUsable) {
                    CbSurface(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        color = ChatBarTheme.colors.muted,
                        border = BorderStroke(1.dp, ChatBarTheme.colors.destructive)
                    ) {
                        CbText(
                            modelConfigurationErrors.firstOrNull() ?: "模型配置不可用，请联系管理员",
                            Modifier.padding(12.dp),
                            color = ChatBarTheme.colors.destructive
                        )
                    }
                }
                val currentVoiceBatches = voiceGenerationBatches.filter {
                    it.sessionId == sessionId
                }
                if (currentVoiceBatches.isNotEmpty()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        currentVoiceBatches.forEach { generation ->
                            key(generation.id) {
                                FishAudioGenerationCard(
                                    state = generation,
                                    onCancel = {
                                        viewModel.cancelVoiceGeneration(generation.id)
                                    },
                                    onReviewText = {
                                        dismissedVoiceTextConfirmationIds -= generation.id
                                        voiceTextConfirmationBatchId = generation.id
                                    },
                                    onDismiss = {
                                        viewModel.dismissVoiceGeneration(generation.id)
                                    }
                                )
                            }
                        }
                    }
                }
                if (screenshotSelectionMode) {
                    ChatScreenshotSelectionBar(
                        selectedHeightPx = screenshotHeightPx,
                        heightLimitPx = CHAT_LONG_SCREENSHOT_SELECTION_HEIGHT_LIMIT_PX,
                        generating = screenshotGenerating,
                        onPreview = { previewLongScreenshot() },
                        onCancel = { exitScreenshotSelection() },
                        previewEnabled = selectedScreenshotBlockIds.isNotEmpty() &&
                            screenshotHeightPx in 1..CHAT_LONG_SCREENSHOT_SELECTION_HEIGHT_LIMIT_PX &&
                            !screenshotHeightMeasuring
                    )
                } else {
                    if (selectedImages.isNotEmpty()) ImageStrip(selectedImages, { selectedImages.remove(it) })
                    ChatComposer(
                        input = input,
                        onInput = {
                            input = it
                            inputTouched = true
                            viewModel.updateDraftInput(it.text)
                        },
                        responding = isResponding,
                        enabled = !isArchived && isModelUsable,
                        disabledPlaceholder = if (isArchived) {
                            "本对话已封存"
                        } else {
                            modelConfigurationErrors.firstOrNull() ?: "模型配置不可用，请联系管理员"
                        },
                        onImage = { chatImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        onFull = { fullComposer = true },
                        modeAction = {
                            if (!appSettings.disableNarrativeModes) {
                                ChatNarrativeModeToggle(
                                    mode = narrativeMode,
                                    activeMode = activeResponseNarrativeMode.takeIf { isResponding },
                                    enabled = session != null && !isArchived && !saveSlotOperation.busy,
                                    onSelect = viewModel::setNarrativeMode
                                )
                            }
                        },
                        onCancel = viewModel::cancelResponseGeneration,
                        onSend = {
                            if (viewModel.sendMessage(input.text, selectedImages.toList())) {
                                input = TextFieldValue(""); selectedImages.clear()
                            }
                        }
                    )
                }
            }
        }
    }

    if (relinkOpen) {
        CbDialog(
            onDismissRequest = { if (!relinkBusy) relinkOpen = false },
            title = if (isArchived) "重新关联角色卡" else "更换对话角色卡",
            dismiss = {
                CbButton("取消", { relinkOpen = false }, enabled = !relinkBusy, variant = ButtonVariant.Ghost)
            },
            confirm = {
                CbButton(
                    if (relinkBusy) "正在关联…" else "确认关联",
                    {
                        val selectedId = relinkSelectedId ?: return@CbButton
                        relinkBusy = true
                        relinkError = null
                        scope.launch {
                            try {
                                viewModel.relinkCharacterCard(selectedId)
                                relinkOpen = false
                                Toast.makeText(context, "已重新关联，可以继续聊天", Toast.LENGTH_SHORT).show()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                relinkError = error.message ?: "重新关联失败，请重试"
                            } finally {
                                relinkBusy = false
                            }
                        }
                    },
                    enabled = !relinkBusy && relinkCards.any { it.id == relinkSelectedId && it.id != characterCard?.id }
                )
            }
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CbText("选择另一张角色卡。更换前会创建恢复存档，聊天记录、长期记忆和会话设置保留；后续回复使用新卡，世界书的临时计时状态会重新开始。", color = ChatBarTheme.colors.mutedForeground)
                if (relinkCards.isEmpty()) {
                    CbText("暂无角色卡，请先到管理页导入角色卡。")
                }
                relinkCards.forEach { card ->
                    CbButton(
                        text = card.name.ifBlank { "未命名角色卡" },
                        onClick = { relinkSelectedId = card.id },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !relinkBusy,
                        variant = if (relinkSelectedId == card.id) ButtonVariant.Default else ButtonVariant.Outline
                    )
                }
                relinkError?.let { CbText(it, color = ChatBarTheme.colors.destructive) }
            }
        }
    }

    imagePromptTargetId?.let { targetId ->
        CbDialog(
            onDismissRequest = { imagePromptTargetId = null },
            title = "生图要求",
            dismiss = {
                CbButton(
                    "取消",
                    { imagePromptTargetId = null },
                    variant = ButtonVariant.Ghost
                )
            },
            confirm = {
                CbButton(
                    "生图",
                    {
                        val contentHint = imageContentHintDraft
                        val preference = imagePromptPreferenceDraft
                        imagePromptTargetId = null
                        viewModel.generateNovelAiImage(
                            anchorMessageId = targetId,
                            imageContentHint = contentHint,
                            imagePromptPreference = preference,
                            persistPreference = true
                        )
                    }
                )
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CbText(
                    "点击消息旁的生图按钮可直接生图，并会使用当前会话保存的生图偏好；长按可输入本次生图要求。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                CbField("图片内容提示") {
                    CbInput(
                        value = imageContentHintDraft,
                        onValueChange = { imageContentHintDraft = it },
                        placeholder = "本次画面要额外强调的场景、镜头、构图或取舍",
                        singleLine = false,
                        minLines = 3
                    )
                }
                CbField("生图偏好") {
                    CbInput(
                        value = imagePromptPreferenceDraft,
                        onValueChange = { imagePromptPreferenceDraft = it },
                        placeholder = "对最终 NovelAI Prompt 的格式、标签、权重或风格要求",
                        singleLine = false,
                        minLines = 3
                    )
                }
            }
        }
    }

    if (settingsOpen) ChatSettingsDialog(
        viewModel = viewModel,
        onRebindCharacter = {
            settingsOpen = false
            relinkSelectedId = null
            relinkError = null
            relinkOpen = true
        },
        onDismiss = { settingsOpen = false },
        onClearHistory = { clearConfirm = true },
        onJumpToSource = { sourceTurnId ->
            settingsOpen = false
            scope.launch {
                navigateForReading reading@{
                    val messageId = viewModel.loadSourceTurnWindow(sourceTurnId) ?: return@reading
                    val index = viewModel.messages.value.indexOfFirst { it.id == messageId }
                    if (index >= 0) {
                        withFrameNanos { }
                        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > index }
                        listState.animateScrollToItem(index)
                    }
                }
            }
        }
    )
    val peopleCard = characterCard
    val peopleSession = session
    if (peopleOpen && peopleCard?.editMode == com.example.chatbar.data.local.entity.CharacterEditMode.STRUCTURED && peopleSession != null) {
        ChatPeopleDialog(
            session = peopleSession, card = peopleCard, enabled = !peopleSaving && !saveSlotOperation.busy,
            error = peopleError,
            onPersonEnabled = { personId, enabled ->
                peopleSaving = true
                peopleError = null
                viewModel.setPersonEnabled(personId, enabled) { result ->
                    peopleSaving = false
                    peopleError = result.exceptionOrNull()?.message
                }
            },
            onEditCard = { peopleOpen = false; onEditCharacter(peopleCard.id) },
            onDismiss = { peopleOpen = false }
        )
    }
    if (debugOpen) DebugLogDialog(sessionId, viewModel, { debugOpen = false })
    if (session?.memoryUpdateStatus == MemoryUpdateStatus.LIMIT_DECISION_REQUIRED &&
        !memoryLimitDialogDismissed
    ) {
        MemoryLimitDecisionDialog(
            currentLimitChars = session?.memoryLimitChars ?: 2000,
            decisionTier = longTermMemoryUiState.memoryState?.pendingDecision?.tier,
            onDismiss = { memoryLimitDialogDismissed = true },
            onIncrease = {
                viewModel.resolveMemoryCompressionDecision(true)
                memoryLimitDialogDismissed = true
            },
            onCompress = {
                viewModel.resolveMemoryCompressionDecision(false)
                memoryLimitDialogDismissed = true
            }
        )
    }
    if (clearConfirm) {
        CbDialog(
            onDismissRequest = { clearConfirm = false },
            title = "清空记录",
            dismiss = { CbButton("取消", { clearConfirm = false }, variant = ButtonVariant.Ghost) },
            confirm = { CbButton("删除", { viewModel.clearHistoryAndMemory(); clearConfirm = false; settingsOpen = false }, variant = ButtonVariant.Destructive) }
        ) {
            CbText(
                "确定删除全部聊天记录、RAG记忆和本会话长期记忆历史？此操作不可撤销；旧SaveSlot仍可能恢复其中保存的数据。",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
    if (showBatteryOptimizationHint) {
        val context = LocalContext.current
        CbDialog(
            onDismissRequest = { viewModel.dismissBatteryOptimizationHint() },
            title = "后台生成稳定性",
            dismiss = { CbButton("知道了", { viewModel.dismissBatteryOptimizationHint() }, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton("去设置", {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                    viewModel.dismissBatteryOptimizationHint()
                })
            }
        ) {
            CbText("当前开启了电池优化，切换到后台时 AI 生成可能被系统中断。建议关闭本应用的电池优化以获得稳定的后台生成体验。", color = ChatBarTheme.colors.mutedForeground)
        }
    }
    expandedImageIndex?.let { initialIndex ->
        CompositionLocalProvider(
            LocalChatImageRenderRuntime provides ChatImageRenderRuntime(
                imageLoader = chatImageLoader,
                activePaths = null
            )
        ) {
        ImagePreviewDialog(
            items = previewImages,
            initialIndex = initialIndex,
            onDismiss = { expandedImageIndex = null },
            onLocateMessage = { messageId ->
                expandedImageIndex = null
                messages.indexOfFirst { it.id == messageId }.takeIf { it >= 0 }?.let { index ->
                    scope.launch { navigateForReading { listState.animateScrollToItem(index) } }
                }
            },
            onSetCardAvatar = if (!isArchived && characterCard != null) ({ path ->
                viewModel.replaceCharacterCardAvatarFromImage(path) { _, message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }) else null,
            onSetCardBackground = if (!isArchived && characterCard != null) ({ path ->
                viewModel.replaceCharacterCardBackgroundFromImage(path) { _, message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }) else null
        )
        }
    }
    screenshotPreviewPath?.let { path ->
        ChatLongScreenshotPreviewDialog(
            path = path,
            onDismiss = {
                screenshotPreviewPath = null
                screenshotPreviewName = null
            },
            onSave = { saveImageToGallery(context, path, screenshotPreviewName) },
            onShare = { shareImage(context, path, "分享长截图") }
        )
    }
    imageActionTarget?.let { (messageId, path) ->
        NovelAiImageRegenerationDialog(
            draft = imageRegenerationDraft,
            loading = imageRegenerationLoading,
            errorMessage = imageRegenerationError,
            onDraftChange = { imageRegenerationDraft = it },
            onDismiss = { imageActionTarget = null },
            batchSizeInput = imageRegenerationBatchSizeInput,
            onBatchSizeInputChange = { imageRegenerationBatchSizeInput = it },
            onRegenerate = { draft ->
                val batchSize = parseNovelAiBatchSize(imageRegenerationBatchSizeInput)
                    ?: return@NovelAiImageRegenerationDialog
                imageActionTarget = null
                viewModel.regenerateNovelAiImage(messageId, path, draft, batchSize)
            },
            onDeleteImage = {
                imageActionTarget = null
                deleteImageTarget = messageId to path
            }
        )
    }
    deleteImageTarget?.let { (messageId, path) ->
        CbDialog(
            onDismissRequest = { deleteImageTarget = null },
            title = "删除图片",
            dismiss = {
                CbButton("取消", { deleteImageTarget = null }, variant = ButtonVariant.Ghost)
            },
            confirm = {
                CbButton(
                    "删除",
                    {
                        viewModel.deleteImage(messageId, path)
                        deleteImageTarget = null
                    },
                    variant = ButtonVariant.Destructive
                )
            }
        ) {
            CbText("确定删除这张图片？此操作不可撤销。", color = ChatBarTheme.colors.mutedForeground)
        }
    }
    deleteSegmentTarget?.let { (expected, segment) ->
        CbDialog(
            onDismissRequest = { deleteSegmentTarget = null },
            title = "删除此段",
            dismiss = {
                CbButton("取消", { deleteSegmentTarget = null }, variant = ButtonVariant.Ghost)
            },
            confirm = {
                CbButton(
                    "删除",
                    {
                        viewModel.editMessageSegment(
                            expected = expected,
                            start = segment.start,
                            endExclusive = segment.endExclusive,
                            replacement = ""
                        )
                        deleteSegmentTarget = null
                    },
                    variant = ButtonVariant.Destructive
                )
            }
        ) {
            CbText("只删除这个片段，不会删除同条消息的其他片段或图片。", color = ChatBarTheme.colors.mutedForeground)
        }
    }
    messageActionError?.let { error ->
        CbDialog(onDismissRequest = viewModel::clearMessageActionError, title = "操作未完成",
            confirm = { CbButton("知道了", viewModel::clearMessageActionError) }) { CbText(error) }
    }
    deletionFailure?.let { report ->
        CbDialog(
            onDismissRequest = viewModel::clearDeletionFailure,
            title = report.title,
            dismiss = { CbButton("关闭", viewModel::clearDeletionFailure, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton("分享诊断", {
                    CrashReportManager.shareOperationDiagnostic(context, report).onFailure {
                        Toast.makeText(context, "无法打开系统分享，可复制诊断日志", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        ) {
            SelectionContainer {
                CbText(
                    report.content,
                    modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    style = ChatBarTheme.typography.caption
                )
            }
        }
    }
    deleteAlternativeTarget?.let { (target, versionId) ->
        ReplyDeletionConfirmation(target.id, versionId,
            hasOtherAlternatives = target.alternatives.size > 1,
            onDismiss = { deleteAlternativeTarget = null },
            onDeleteAlternative = {
                viewModel.deleteMessageAlternative(target, versionId)
                deleteAlternativeTarget = null
            },
            onDeleteWholeMessage = {
                viewModel.deleteMessage(target)
                deleteAlternativeTarget = null
            })
    }
    deleteMessageTarget?.let { target ->
        WholeMessageDeletionConfirmation(
            onDismiss = { deleteMessageTarget = null },
            onDelete = { viewModel.deleteMessage(target); deleteMessageTarget = null })
    }
    actionSegment?.let { selection ->
        val segment = selection.segment
        val canMutateSegment = !isResponding && !saveSlotOperation.busy
        val target = messages.find { it.id == segment.messageId }
        val canRegenerate = target?.id == regenerableId && !isResponding && !saveSlotOperation.busy
        val segmentActions = mutableListOf(
            SegmentMenuAction("复制", "复制本段", AppIcons.ContentCopy, onClick = {
                clipboardManager.setText(AnnotatedString(segment.copyText))
                Toast.makeText(context, "已复制本段", Toast.LENGTH_SHORT).show()
                actionSegment = null
            }),
            SegmentMenuAction("编辑", "编辑本段", AppIcons.Edit, enabled = canMutateSegment, onClick = {
                editingSegment = selection
                editingSegmentText = TextFieldValue(segment.rawText, selection = TextRange(segment.rawText.length))
                actionSegment = null
            }),
            SegmentMenuAction("截图", "本段加入长截图", AppIcons.PhotoCamera, onClick = {
                enterScreenshotSelection(segment.blockId)
                actionSegment = null
            }),
            SegmentMenuAction("删除", "删除本段", AppIcons.Delete, enabled = canMutateSegment, destructive = true, onClick = {
                deleteSegmentTarget = selection
                actionSegment = null
            })
        )
        val messageActions = mutableListOf(
            SegmentMenuAction("复制", "复制整条消息", AppIcons.ContentCopy, enabled = target != null, onClick = {
                target?.let {
                    clipboardManager.setText(AnnotatedString(PlaceholderRenderer.render(it.displayContent, renderPlayerName, renderBotName)))
                    Toast.makeText(context, "已复制整条消息", Toast.LENGTH_SHORT).show()
                }
                actionSegment = null
            }),
            SegmentMenuAction("编辑", "编辑整条消息", AppIcons.Edit, enabled = target != null, onClick = {
                target?.let {
                    editingMessage = it
                    editingText = TextFieldValue(it.displayContent)
                    editingImages.clear()
                    editingImages.addAll(it.images)
                }
                actionSegment = null
            }),
            SegmentMenuAction("截图", "整条消息加入长截图", AppIcons.PhotoCamera,
                enabled = target?.isSelectableForChatScreenshot(assistantSegmentedBubblesEnabled) == true, onClick = {
                    target?.let(::enterMessageScreenshotSelection)
                    actionSegment = null
                }),
            SegmentMenuAction("删除", "删除消息或当前备选", AppIcons.Delete, enabled = target != null, destructive = true, onClick = {
                target?.let {
                    if (it.role == MessageRole.ASSISTANT)
                        deleteAlternativeTarget = it to MessageAlternativeVersionPolicy.activeVersionId(it)
                    else deleteMessageTarget = it
                }
                actionSegment = null
            })
        )
        val replyActions = mutableListOf<SegmentMenuAction>()
        if (canRegenerate) {
            replyActions += SegmentMenuAction("重新生成", "重新生成整条回复", AppIcons.Refresh, onClick = {
                actionSegment = null
                target?.id?.let(viewModel::regenerateResponse)
            })
        }
        if (target?.role == MessageRole.ASSISTANT) {
            replyActions += SegmentMenuAction(if (MessageFormatRepairPolicy.applicableNotice(target!!) != null) "重新修复" else "修复格式", "重新请求 AI 修复整条消息格式", AppIcons.Tools, onClick = {
                actionSegment = null
                viewModel.repairMessageFormat(target.id)
            })
        }
        val showVoiceActions = fishAudioConfigured &&
            (segment.kind == RoleplaySegmentKind.DIALOGUE ||
                segment.kind == RoleplaySegmentKind.THOUGHT ||
                (audiobookModeEnabled && segment.kind == RoleplaySegmentKind.NARRATION)) &&
            viewModel.hasVoiceTargetForSegment(selection.message, segment.segmentIndex)
        if (showVoiceActions) {
            segmentActions += SegmentMenuAction("语音", "为本段生成语音", AppIcons.Volume,
                enabled = voiceGenerationAvailabilityError == null, onClick = {
                    requestVoiceForSegment(selection.message, segment.segmentIndex)
                    actionSegment = null
                })
            messageActions += SegmentMenuAction("语音", "为整条生成语音", AppIcons.Volume,
                enabled = voiceGenerationAvailabilityError == null && viewModel.hasVoiceTargetForMessage(selection.message), onClick = {
                    requestVoiceForMessage(selection.message)
                    actionSegment = null
                })
        }
        CbAnchoredActionPopup(
            anchor = segment.anchorBounds,
            onDismissRequest = { actionSegment = null },
            title = "片段操作"
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (replyActions.isNotEmpty()) {
                    SegmentActionRow(null, replyActions)
                    CbDivider()
                }
                SegmentActionRow(SegmentActionScope.Segment, segmentActions)
                CbDivider()
                SegmentActionRow(SegmentActionScope.Message, messageActions)
                if (showVoiceActions) {
                    voiceGenerationAvailabilityError?.let { error ->
                        CbText(error, color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
                    }
                }
            }
        }
    }
    actionMessage?.let { displayed ->
        val target = messages.find { it.id == displayed.id }
        val canRegenerate = regenerationTargetAssistantMessageId(messages, target?.id) != null && !isResponding && !saveSlotOperation.busy
        CbDialog(
            onDismissRequest = { actionMessage = null },
            title = "消息操作",
            dismiss = { CbButton("关闭", { actionMessage = null }, variant = ButtonVariant.Ghost) }
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                CbButton("编辑", {
                    target?.let { editingMessage = it; editingText = TextFieldValue(it.displayContent); editingImages.clear(); editingImages.addAll(it.images) }
                    actionMessage = null
                }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Secondary)
                target?.takeIf { it.isSelectableForChatScreenshot(assistantSegmentedBubblesEnabled) }?.let {
                    Spacer(Modifier.size(8.dp))
                    CbButton("多选", {
                        roleplayScreenshotBlockIds(it, assistantSegmentedBubblesEnabled)
                            .firstOrNull()
                            ?.let(::enterScreenshotSelection)
                        actionMessage = null
                    }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
                }
                if (target?.role == MessageRole.ASSISTANT) {
                    if (fishAudioConfigured && viewModel.hasVoiceTargetForMessage(displayed)) {
                        Spacer(Modifier.size(8.dp))
                        CbButton(
                            if (audiobookModeEnabled && !assistantSegmentedBubblesEnabled) {
                                "朗读整条消息"
                            } else {
                                "为整条生成语音"
                            },
                            {
                                actionMessage = null
                                requestVoiceForMessage(displayed)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            variant = ButtonVariant.Outline,
                            enabled = voiceGenerationAvailabilityError == null
                        )
                        voiceGenerationAvailabilityError?.let { error ->
                            CbText(
                                error,
                                color = ChatBarTheme.colors.destructive,
                                style = ChatBarTheme.typography.caption
                            )
                        }
                    }
                    Spacer(Modifier.size(8.dp))
                    CbButton(if (MessageFormatRepairPolicy.applicableNotice(target) != null) "重新修复格式（AI）" else "AI 修复格式", {
                        actionMessage = null
                        viewModel.repairMessageFormat(target.id)
                    }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
                }
                Spacer(Modifier.size(8.dp))
                target?.let {
                    CbButton("删除", {
                        if (it.role == MessageRole.ASSISTANT)
                            deleteAlternativeTarget = it to MessageAlternativeVersionPolicy.activeVersionId(it)
                        else deleteMessageTarget = it
                        actionMessage = null
                    }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Destructive)
                }
                if (canRegenerate) {
                    Spacer(Modifier.size(8.dp))
                    CbButton("重新生成", {
                        actionMessage = null
                        target?.id?.let(viewModel::regenerateResponse)
                    }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
                }
            }
        }
    }
    pendingVoiceGeneration?.let { request ->
        val voiceCharacters = characterCard?.characters
            .orEmpty()
            .filter { it.fishAudioVoice != null }
        var selectedCharacterId by remember(request, voiceCharacters) {
            mutableStateOf(voiceCharacters.firstOrNull()?.id)
        }
        val selectedCharacter = voiceCharacters.firstOrNull {
            it.id == selectedCharacterId
        }
        CbDialog(
            onDismissRequest = { pendingVoiceGeneration = null },
            title = "选择朗读音色",
            dismiss = {
                CbButton(
                    "取消",
                    { pendingVoiceGeneration = null },
                    variant = ButtonVariant.Ghost
                )
            },
            confirm = {
                CbButton(
                    "生成",
                    {
                        selectedCharacter?.let { character ->
                            request.segmentIndex?.let { segmentIndex ->
                                viewModel.generateVoiceForSegment(
                                    request.message,
                                    segmentIndex,
                                    character.id
                                )
                            } ?: viewModel.generateVoiceForMessage(
                                request.message,
                                character.id
                            )
                        }
                        pendingVoiceGeneration = null
                    },
                    enabled = selectedCharacter != null
                )
            }
        ) {
            CbText(
                "多角色卡需指定旁白或整条消息使用的角色音色。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            Spacer(Modifier.size(8.dp))
            selectedCharacter?.let {
                CbField("角色音色") {
                    CbSelect(
                        it,
                        voiceCharacters,
                        { character ->
                            "${character.name} · ${character.fishAudioVoice?.title.orEmpty()}"
                        },
                        { character -> selectedCharacterId = character.id }
                    )
                }
            } ?: CbText(
                "当前角色卡没有已绑定音色。",
                color = ChatBarTheme.colors.destructive,
                style = ChatBarTheme.typography.caption
            )
        }
    }
    voiceGenerationBatches.firstOrNull {
        it.id == voiceTextConfirmationBatchId &&
            it.phase == VoiceGenerationPhase.AWAITING_TEXT_CONFIRMATION
    }?.let { batch ->
        CbDialog(
            onDismissRequest = {
                dismissedVoiceTextConfirmationIds += batch.id
                voiceTextConfirmationBatchId = null
            },
            title = "确认 AI 标签文本",
            dismiss = {
                CbButton(
                    "稍后决定",
                    {
                        dismissedVoiceTextConfirmationIds += batch.id
                        voiceTextConfirmationBatchId = null
                    },
                    variant = ButtonVariant.Ghost
                )
            },
            confirm = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton(
                        "不使用改写",
                        {
                            voiceTextConfirmationBatchId = null
                            viewModel.resolveVoiceTextConfirmation(batch.id, false)
                        },
                        variant = ButtonVariant.Outline
                    )
                    CbButton(
                        "使用 AI 文本",
                        {
                            voiceTextConfirmationBatchId = null
                            viewModel.resolveVoiceTextConfirmation(batch.id, true)
                        }
                    )
                }
            }
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CbText(
                    "AI 输出改变了口播文字。确认后才会发送给 Fish Audio；本次确认会应用到下列全部差异段。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                batch.textConfirmations.forEach { confirmation ->
                    CbSurface(
                        modifier = Modifier.fillMaxWidth(),
                        color = ChatBarTheme.colors.muted,
                        border = BorderStroke(1.dp, ChatBarTheme.colors.border),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CbText(
                                confirmation.characterName,
                                style = ChatBarTheme.typography.label
                            )
                            CbText(
                                if (batch.translationRequested) "翻译后口播" else "原文",
                                color = ChatBarTheme.colors.mutedForeground,
                                style = ChatBarTheme.typography.caption
                            )
                            CbText(confirmation.originalText)
                            CbText(
                                "AI 标签文本",
                                color = ChatBarTheme.colors.mutedForeground,
                                style = ChatBarTheme.typography.caption
                            )
                            CbText(confirmation.proposedTaggedText)
                        }
                    }
                }
            }
        }
    }
    voiceActionTarget?.let { voice ->
        var taggedText by remember(voice.id) { mutableStateOf(voice.taggedText) }
        CbDialog(
            onDismissRequest = { voiceActionTarget = null },
            title = "语音消息",
            dismiss = {
                CbButton("取消", { voiceActionTarget = null }, variant = ButtonVariant.Ghost)
            },
            confirm = {
                CbButton(
                    "重新生成",
                    {
                        viewModel.regenerateVoice(voice.id, taggedText)
                        voiceActionTarget = null
                    },
                    enabled = taggedText.isNotBlank() && fishAudioConfigured
                )
            }
        ) {
            CbField(
                "发送给 Fish Audio 的标签后文本",
                description = "重新生成沿用历史音色与 Fish 模型，不再调用标签模型。文字内容不可被改写。"
            ) {
                CbInput(
                    taggedText,
                    { taggedText = it },
                    singleLine = false,
                    minLines = 3
                )
            }
            if (!fishAudioConfigured) {
                CbText(
                    "Fish Audio API Key 未配置；仍可播放、实验性发送到 QQ、下载或删除本地语音。",
                    color = ChatBarTheme.colors.destructive,
                    style = ChatBarTheme.typography.caption
                )
            }
            Spacer(Modifier.size(10.dp))
            CbButton(
                "发送为 QQ 语音（实验）",
                {
                    qqVoiceTransferTarget = voice
                    voiceActionTarget = null
                },
                modifier = Modifier.fillMaxWidth(),
                variant = ButtonVariant.Outline
            )
            Spacer(Modifier.size(10.dp))
            CbButton(
                "下载语音",
                {
                    requestVoiceDownload(voice, renderedTitle)
                    voiceActionTarget = null
                },
                modifier = Modifier.fillMaxWidth(),
                variant = ButtonVariant.Secondary
            )
            Spacer(Modifier.size(10.dp))
            CbButton(
                "删除语音",
                {
                    viewModel.deleteVoice(voice.id)
                    voiceActionTarget = null
                },
                modifier = Modifier.fillMaxWidth(),
                variant = ButtonVariant.Destructive
            )
        }
    }
    qqVoiceTransferTarget?.let { voice ->
        val clipped = voice.durationMs > QqVoiceTransferPolicy.MAX_CLIP_DURATION_MS
        CbDialog(
            onDismissRequest = { qqVoiceTransferTarget = null },
            title = "发送为 QQ 语音（实验）",
            dismiss = {
                CbButton(
                    "取消",
                    { qqVoiceTransferTarget = null },
                    variant = ButtonVariant.Ghost
                )
            },
            confirm = {
                CbButton("继续并打开 QQ", { startQqVoiceTransfer(voice) })
            }
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CbText(
                    "这是扬声器外放、QQ 麦克风重录，不是文件分享。声音会被周围人听见，环境噪声和系统回声消除会影响音质。",
                    color = ChatBarTheme.colors.mutedForeground
                )
                CbText(
                    if (clipped) {
                        "该语音超过 50 秒，只会发送前 50 秒，后续内容直接舍弃。"
                    } else {
                        "最多发送前 50 秒；本条语音将完整播放。"
                    },
                    color = if (clipped) {
                        ChatBarTheme.colors.destructive
                    } else {
                        ChatBarTheme.colors.mutedForeground
                    },
                    style = ChatBarTheme.typography.caption
                )
                CbText(
                    "继续后：① 在 QQ 选择聊天；② 切换到“按住说话”；③ 下拉通知栏，点“开始”。ChatBar 会倒计时 3 秒，再自动按住录音键、播放并松开。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                CbText(
                    "开始前请断开耳机、蓝牙和 USB 音频设备，并确认媒体音量不为零。可在通知栏点“取消”。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                CbText(
                    "需要敏感的无障碍权限。服务仅在标准 QQ 中查找固定录音按钮并执行按住手势，不读取或记录聊天文字、联系人、QQ 号。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
    }
}

@Composable
internal fun MemoryLimitDecisionDialog(
    currentLimitChars: Int,
    decisionTier: MemoryDecisionTier? = null,
    onDismiss: () -> Unit,
    onIncrease: () -> Unit,
    onCompress: () -> Unit
) {
    val title = when (decisionTier) {
        MemoryDecisionTier.EPISODE -> "近期流程准备压缩为事件总结"
        MemoryDecisionTier.ARC -> "事件总结准备压缩为故事进程"
        MemoryDecisionTier.ERA -> "故事进程准备再次有损压缩"
        null -> "长期记忆已达本会话上限"
    }
    val guidance = when (decisionTier) {
        MemoryDecisionTier.EPISODE -> "保持上限将开始压缩近期流程。"
        MemoryDecisionTier.ARC -> "事件总结继续压缩会损失更多细节，建议优先扩容。"
        MemoryDecisionTier.ERA -> "故事进程将被重复有损压缩，强烈建议优先扩容。"
        null -> "保持上限才会开始压缩。"
    }
    CbDialog(
        onDismissRequest = onDismiss,
        title = title,
        dismiss = {
            CbButton("稍后决定", onDismiss, variant = ButtonVariant.Ghost)
        }
    ) {
        CbText(
            "当前上限 $currentLimitChars 字。扩容会放弃本次压缩；$guidance 已经完成的旧压缩不会恢复。",
            color = ChatBarTheme.colors.mutedForeground
        )
        Spacer(Modifier.size(12.dp))
        CbButton("增加 2000 字", onIncrease, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.size(8.dp))
        CbButton(
            "保持上限并压缩",
            onCompress,
            variant = ButtonVariant.Outline,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun MessageFormatRepairNoticeRow(
    message: ChatMessage,
    checking: Boolean,
    onRestore: () -> Unit,
    onRedo: () -> Unit
) {
    val notice = MessageFormatRepairPolicy.applicableNotice(message)
    if (!checking && notice == null) return
    val hasError = notice?.let { it.kind == MessageFormatRepairNoticeKind.ERROR || it.errorMessage != null } == true
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (checking) CbSpinner(Modifier.size(14.dp))
        CbText(
            text = when {
                checking -> "正在检查格式…"
                hasError -> "格式修复失败：${notice?.errorMessage ?: "未知错误"}"
                notice?.restored == true -> "已撤销格式修复，可重做"
                notice?.kind == MessageFormatRepairNoticeKind.STOPPED -> "格式修复已停止"
                else -> "格式已修复"
            },
            modifier = Modifier.weight(1f),
            color = if (hasError) {
                ChatBarTheme.colors.destructive
            } else {
                ChatBarTheme.colors.mutedForeground
            },
            style = ChatBarTheme.typography.caption
        )
        if (!checking && notice?.originalContent != null) {
            CbButton(if (notice.restored) "重做修复" else "撤销修复", if (notice.restored) onRedo else onRestore, variant = ButtonVariant.Ghost)
        }
    }
}

@Composable
private fun StreamingChatBubble(
    message: ChatMessage?,
    fontScale: Float,
    renderPlayerName: String?,
    renderBotName: String,
    botAvatarPath: String?,
    characterAvatars: List<ChatBubbleCharacterAvatar>,
    assistantSegmentedBubblesEnabled: Boolean
) {
    message ?: return
    if (message.content == "..." && message.reasoningContent.isNullOrBlank()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            CbSurface(
                color = ChatBarTheme.colors.card,
                shape = RoundedCornerShape(10.dp, 10.dp, 10.dp, 3.dp)
            ) {
                TypingIndicator()
            }
        }
    } else {
        ChatBubble(
            message = message,
            fontScale = fontScale,
            renderPlayerName = renderPlayerName,
            renderBotName = renderBotName,
            botAvatarPath = botAvatarPath,
            characterAvatars = characterAvatars,
            assistantSegmentedBubblesEnabled = assistantSegmentedBubblesEnabled,
            showActions = false
        )
    }
}

private data class MessageSegmentTarget(val message: ChatMessage, val segment: ChatBubbleSegmentAction)

private data class SegmentMenuAction(
    val label: String,
    val description: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

private enum class SegmentActionScope { Segment, Message }

@Composable
private fun SegmentActionRow(
    scope: SegmentActionScope?,
    actions: List<SegmentMenuAction>,
    modifier: Modifier = Modifier
) {
    val scopeColor = if (scope == SegmentActionScope.Message) ChatBarTheme.colors.primary else ChatBarTheme.colors.mutedForeground
    CbSurface(
        modifier = modifier.fillMaxWidth(),
        color = when (scope) {
            SegmentActionScope.Segment -> ChatBarTheme.colors.muted
            SegmentActionScope.Message -> ChatBarTheme.colors.accent
            null -> Color.Transparent
        }
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (scope != null) {
                Column(Modifier.width(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CbIcon(if (scope == SegmentActionScope.Message) AppIcons.Layers else AppIcons.Article, null, Modifier.size(18.dp), scopeColor)
                    CbText(if (scope == SegmentActionScope.Message) "整条" else "本段", style = ChatBarTheme.typography.caption, color = scopeColor)
                }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val actionWidth = ((maxWidth - 4.dp * (actions.size - 1)) / actions.size).coerceAtLeast(48.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    actions.forEach { action ->
                        CbButton(
                            action.description,
                            action.onClick,
                            modifier = Modifier.width(actionWidth).height(48.dp),
                            enabled = action.enabled,
                            variant = ButtonVariant.Ghost,
                            contentColor = when {
                                action.destructive -> ChatBarTheme.colors.destructive
                                scope == SegmentActionScope.Message -> ChatBarTheme.colors.primary
                                else -> null
                            },
                            supportingText = action.label,
                            autoSizeText = true,
                            icon = action.icon
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatJumpControls(
    canJump: Boolean,
    onPreviousMessage: () -> Unit,
    onFirstMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    CbSurface(
        modifier = modifier,
        color = ChatBarTheme.colors.card.copy(alpha = 0.48f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, ChatBarTheme.colors.border.copy(alpha = 0.46f))
    ) {
        Row(Modifier.padding(1.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatJumpIconButton(
                imageVector = AppIcons.ArrowUp,
                contentDescription = "跳到上一条消息",
                enabled = canJump,
                onClick = onPreviousMessage
            )
            ChatJumpIconButton(
                imageVector = AppIcons.ArrowUpToLine,
                contentDescription = "跳到第一条消息",
                enabled = canJump,
                onClick = onFirstMessage
            )
        }
    }
}

@Composable
private fun ChatJumpIconButton(
    imageVector: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val tint = if (enabled) {
        ChatBarTheme.colors.mutedForeground
    } else {
        ChatBarTheme.colors.mutedForeground.copy(alpha = 0.36f)
    }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(5.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CbIcon(imageVector, contentDescription, Modifier.size(15.dp), tint)
    }
}

@Composable
private fun ChatScreenshotSelectionBar(
    selectedHeightPx: Int,
    heightLimitPx: Int,
    generating: Boolean,
    onPreview: () -> Unit,
    onCancel: () -> Unit,
    previewEnabled: Boolean
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(ChatBarTheme.colors.card)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (generating) CbSpinner(Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            CbText(
                "已选高度 ${formatScreenshotHeightPx(selectedHeightPx)} / ${formatScreenshotHeightPx(heightLimitPx)}",
                style = ChatBarTheme.typography.label
            )
            if (selectedHeightPx >= heightLimitPx) {
                CbText("已达高度上限", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            }
        }
        CbButton(
            "取消",
            onCancel,
            enabled = !generating,
            variant = ButtonVariant.Ghost
        )
        CbButton(
            "预览长截图",
            onPreview,
            enabled = previewEnabled && !generating
        )
    }
}

private fun formatScreenshotHeightPx(heightPx: Int): String = "${heightPx.coerceAtLeast(0)}px"

@Composable
private fun ChatLongScreenshotPreviewDialog(
    path: String,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                model = File(path),
                contentDescription = "长截图预览",
                modifier = Modifier.fillMaxSize().padding(bottom = 76.dp),
                contentScale = ContentScale.Fit
            )
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(ChatBarTheme.colors.card)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CbButton("保存", onSave, modifier = Modifier.weight(1f))
                CbButton("分享", onShare, modifier = Modifier.weight(1f), variant = ButtonVariant.Secondary)
                CbButton("关闭", onDismiss, modifier = Modifier.weight(1f), variant = ButtonVariant.Ghost)
            }
        }
    }
}

@Composable
private fun FishAudioGenerationCard(
    state: VoiceGenerationBatchState,
    onCancel: () -> Unit,
    onReviewText: () -> Unit,
    onDismiss: () -> Unit
) {
    val terminal = state.phase == VoiceGenerationPhase.FAILED ||
        state.phase == VoiceGenerationPhase.CANCELLED
    val label = when (state.phase) {
        VoiceGenerationPhase.QUEUED -> "准备语音任务"
        VoiceGenerationPhase.TRANSLATING -> "阶段 1 · AI 正在翻译语音文本"
        VoiceGenerationPhase.TAGGING ->
            if (state.translationRequested) {
                "阶段 2/3 · AI 正在设计 Fish Audio 标签"
            } else {
                "阶段 1/2 · AI 正在设计 Fish Audio 标签"
            }
        VoiceGenerationPhase.AWAITING_TEXT_CONFIRMATION ->
            "${state.textConfirmations.size} 段 AI 标签文本与口播输入不同，等待确认"
        VoiceGenerationPhase.SYNTHESIZING ->
            if (state.taggingSkipped) {
                if (state.translationRequested) {
                    "阶段 2/2 · Fish Audio 正在生成 ${state.completedCount}/${state.totalCount}"
                } else {
                    "Fish Audio 正在直接生成 ${state.completedCount}/${state.totalCount}"
                }
            } else if (state.translationRequested) {
                "阶段 3/3 · Fish Audio 正在生成 ${state.completedCount}/${state.totalCount}"
            } else {
                "阶段 2/2 · Fish Audio 正在生成 ${state.completedCount}/${state.totalCount}"
            }
        VoiceGenerationPhase.FAILED -> "语音生成部分或全部失败"
        VoiceGenerationPhase.CANCELLED -> "语音生成已取消；已完成项已保留"
    }
    val streamScrollState = rememberScrollState()
    LaunchedEffect(state.modelStreamText) {
        streamScrollState.scrollTo(streamScrollState.maxValue)
    }
    CbSurface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
        color = ChatBarTheme.colors.card,
        border = BorderStroke(
            1.dp,
            if (state.phase == VoiceGenerationPhase.FAILED) {
                ChatBarTheme.colors.destructive
            } else {
                ChatBarTheme.colors.border
            }
        )
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!terminal &&
                    state.phase != VoiceGenerationPhase.AWAITING_TEXT_CONFIRMATION
                ) {
                    CbSpinner(Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                CbText(label, Modifier.weight(1f), style = ChatBarTheme.typography.label)
                if (state.phase == VoiceGenerationPhase.AWAITING_TEXT_CONFIRMATION) {
                    CbButton(
                        "查看差异",
                        onReviewText,
                        variant = ButtonVariant.Secondary
                    )
                    CbButton("取消", onCancel, variant = ButtonVariant.Ghost)
                } else {
                    CbButton(
                        if (terminal) "关闭" else "取消",
                        if (terminal) onDismiss else onCancel,
                        variant = ButtonVariant.Ghost
                    )
                }
            }
            if (
                state.phase in setOf(
                    VoiceGenerationPhase.TRANSLATING,
                    VoiceGenerationPhase.TAGGING
                ) &&
                state.modelStreamText.isNotBlank()
            ) {
                CbSurface(
                    modifier = Modifier.fillMaxWidth(),
                    color = ChatBarTheme.colors.muted,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    CbText(
                        state.modelStreamText.takeLast(1_500),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 96.dp)
                            .verticalScroll(streamScrollState)
                            .padding(8.dp),
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
            if (state.phase == VoiceGenerationPhase.SYNTHESIZING) {
                CbProgress(
                    progress = if (state.totalCount > 0) {
                        state.completedCount.toFloat() / state.totalCount
                    } else {
                        0f
                    }
                )
                CbText(
                    "已接收 ${formatVoiceBytes(state.receivedBytes)}",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            state.errors.values.distinct().forEach { error ->
                CbText(
                    error,
                    color = ChatBarTheme.colors.destructive,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
    }
}

private fun formatVoiceBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024f * 1024f))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024f)
    else -> "$bytes B"
}

@Composable
private fun NovelAiGenerationCard(
    state: ImageGenerationState,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onCancel: () -> Unit
) {
    val label = when (state.phase) {
        ImageGenerationPhase.QUEUED -> "等待生图额度"
        ImageGenerationPhase.DESIGNING -> "正在设计 NovelAI Prompt"
        ImageGenerationPhase.GENERATING -> "NovelAI 正在生成"
        ImageGenerationPhase.STREAMING -> "流式预览 ${(state.progress * 100).toInt()}%"
        ImageGenerationPhase.SAVING -> "正在保存图片"
        ImageGenerationPhase.CANCELLED -> "已停止生图"
        ImageGenerationPhase.FAILED -> "生图失败"
    }
    CbSurface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        color = ChatBarTheme.colors.card,
        border = BorderStroke(1.dp, if (state.phase == ImageGenerationPhase.FAILED) ChatBarTheme.colors.destructive else ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.previewImage?.let { bytes ->
                AsyncImage(
                    model = bytes,
                    contentDescription = "NovelAI 流式生图预览",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Fit
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!state.isTerminal) CbSpinner(Modifier.size(18.dp))
                CbText(
                    label,
                    color = if (state.phase == ImageGenerationPhase.FAILED) ChatBarTheme.colors.destructive else ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            if (state.promptDraft.isNotBlank()) {
                CbSurface(
                    modifier = Modifier.fillMaxWidth(),
                    color = ChatBarTheme.colors.muted,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    CbText(
                        state.promptDraft.takeLast(1600),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 140.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
            state.error?.let { CbText(it, color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption) }
            if (state.isCancellable) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton("停止", onCancel, variant = ButtonVariant.Outline)
                }
            }
            if (state.isTerminal) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton("重试", onRetry, variant = ButtonVariant.Outline)
                    CbButton("关闭", onDismiss, variant = ButtonVariant.Ghost)
                }
            }
        }
    }
}

@Composable
private fun ChatComposer(
    input: TextFieldValue,
    onInput: (TextFieldValue) -> Unit,
    responding: Boolean,
    enabled: Boolean,
    disabledPlaceholder: String,
    onImage: () -> Unit,
    onFull: () -> Unit,
    modeAction: @Composable () -> Unit,
    onCancel: () -> Unit,
    onSend: () -> Unit
) {
    val placeholder = if (enabled) "发送消息…" else disabledPlaceholder

    Row(
        Modifier
            .fillMaxWidth()
            .background(ChatBarTheme.colors.card)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CbIconButton(
                AppIcons.AddPhotoAlternate, "添加图片", onImage,
                modifier = Modifier.size(28.dp), iconSize = 18.dp,
                enabled = enabled && !responding, tint = ChatBarTheme.colors.primary
            )
            modeAction()
            CbIconButton(
                AppIcons.OpenInFull, "全屏编辑", onFull,
                modifier = Modifier.size(28.dp), iconSize = 18.dp,
                enabled = enabled && !responding, tint = ChatBarTheme.colors.primary
            )
        }
        CbInput(
            input,
            onInput,
            Modifier.weight(1f).heightIn(min = 44.dp, max = 104.dp),
            placeholder = placeholder,
            enabled = enabled,
            minLines = 1
        )
        Spacer(Modifier.width(4.dp))
        CbIconButton(
            if (responding) AppIcons.Close else AppIcons.Send,
            if (responding) "中断生成" else "发送",
            if (responding) onCancel else onSend,
            modifier = Modifier.background(if (responding) ChatBarTheme.colors.destructive else ChatBarTheme.colors.primary, CircleShape),
            enabled = enabled || responding,
            tint = if (responding) ChatBarTheme.colors.destructiveForeground else ChatBarTheme.colors.primaryForeground
        )
    }
}

@Composable
private fun ImageStrip(images: List<String>, onRemove: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(ChatBarTheme.colors.card).horizontalScroll(rememberScrollState()).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        images.forEach { path ->
            Box(Modifier.size(60.dp).clip(RoundedCornerShape(8.dp))) {
                AsyncImage(File(path), "待发图片", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.align(Alignment.TopEnd).size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).clickable { onRemove(path) }, contentAlignment = Alignment.Center) {
                    CbIcon(AppIcons.Close, "删除图片", Modifier.size(14.dp), Color.White)
                }
            }
        }
    }
}
