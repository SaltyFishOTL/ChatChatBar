package com.example.chatbar.ui.chat

import com.example.chatbar.ui.kit.*

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.rememberCoroutineScope
import coil.compose.AsyncImage
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.AppSettings
import com.example.chatbar.data.local.entity.FormatCard
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.MemoryHead
import com.example.chatbar.data.local.entity.MemoryBackfillStatus
import com.example.chatbar.data.local.entity.MemorySourceRepairStatus
import com.example.chatbar.data.local.entity.MemoryAuthor
import com.example.chatbar.data.local.entity.MemoryDecisionTier
import com.example.chatbar.data.local.entity.MemoryNode
import com.example.chatbar.data.local.entity.MemoryRevisionOperation
import com.example.chatbar.data.local.entity.MemoryTier
import com.example.chatbar.data.local.entity.MemoryUpdateStatus
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.data.local.entity.SaveSlotSummary
import com.example.chatbar.data.local.entity.SaveSlotImagePolicy
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.StoryOutlineStatus
import com.example.chatbar.data.local.entity.DEFAULT_REPLY_LENGTH_CHARS
import com.example.chatbar.data.local.entity.DEFAULT_MEMORY_LIMIT_CHARS
import com.example.chatbar.data.local.entity.MAX_REPLY_LENGTH_CHARS
import com.example.chatbar.data.local.entity.MIN_REPLY_LENGTH_CHARS
import com.example.chatbar.data.local.entity.VectorChunk
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.domain.chat.PlaceholderRenderer
import com.example.chatbar.domain.chat.STORY_OUTLINE_ROLL_INTERVAL
import com.example.chatbar.domain.chat.StoryOutlineSnapshot
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.memory.MemoryTimelinePolicy
import com.example.chatbar.domain.memory.MemoryBackfillPhase
import com.example.chatbar.domain.memory.MemoryBudgetPolicy
import com.example.chatbar.domain.memory.MemoryHeadMaintenanceState
import com.example.chatbar.domain.memory.MemoryManualMaintenanceKind
import com.example.chatbar.domain.memory.MemorySourceRepairPhase
import com.example.chatbar.domain.rag.ChatMemoryIndexPolicy
import com.example.chatbar.ui.components.CreateOpenableDocument
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbChoiceChip
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbDirtySaveButton
import com.example.chatbar.ui.kit.CbField
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbNumberInput
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbSelect
import com.example.chatbar.ui.kit.CbSpinner
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbSwitch
import com.example.chatbar.ui.kit.CbTabs
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarTheme
import com.example.chatbar.ui.kit.FullscreenTextEditor
import com.example.chatbar.ui.kit.swipeToAdjacentTab
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

@Composable
fun ChatSettingsDialog(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onClearHistory: () -> Unit,
    onJumpToSource: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    onRebindCharacter: () -> Unit = {}
) {
    val session by viewModel.session.collectAsState()
    val models by viewModel.availableModels.collectAsState()
    val hiddenModelNames by viewModel.hiddenModelNames.collectAsState()
    val formats by viewModel.availableFormats.collectAsState()
    val worldBooks by viewModel.availableWorldBooks.collectAsState()
    val characterCard by viewModel.characterCard.collectAsState()
    val globalPlayerSetting by ChatBarApp.instance.settingsRepository.playerSetting.collectAsState(initial = PlayerSetting())
    val globalAppSettings by ChatBarApp.instance.settingsRepository.appSettings.collectAsState(initial = AppSettings())
    val defaultModelId by viewModel.effectiveDefaultModelId.collectAsState()
    val defaultImageModelId by viewModel.effectiveDefaultImageModelId.collectAsState()
    val defaultFormatId by viewModel.effectiveDefaultFormatCardId.collectAsState()
    val slots by viewModel.availableSaveSlots.collectAsState()
    val saveSlotOperation by viewModel.saveSlotOperation.collectAsState()
    val ragChunks by viewModel.ragMemoryChunks.collectAsState()
    val ragStatus by viewModel.ragMemoryStatus.collectAsState()
    val ragBusy by viewModel.ragMemoryBusy.collectAsState()
    val memoryUi by viewModel.longTermMemoryUiState.collectAsState()
    val storyOutlineError by viewModel.storyOutlineUiError.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var modelId by rememberSettingDraft(session?.modelId)
    var thinkingOverride by rememberSettingDraft(session?.thinkingOverride)
    var imageModelId by rememberSettingDraft(session?.imageModelId)
    var novelAiImageModel by rememberSettingDraft(session?.novelAiImageModel)
    var novelAiNaturalLanguageMode by rememberSettingDraft(session?.novelAiNaturalLanguageMode ?: false)
    var automaticImageGenerationEnabled by rememberSettingDraft(session?.automaticImageGenerationEnabled ?: false)
    var formatId by rememberSettingDraft(session?.formatCardId)
    var replyLength by rememberSettingDraft((session?.replyLength ?: DEFAULT_REPLY_LENGTH_CHARS).toString())
    var replyLanguage by rememberSettingDraft(session?.replyLanguage ?: "")
    var supplementary by rememberSettingDraft(session?.supplementarySetting ?: "")
    var playerName by rememberSettingDraft(session?.playerName ?: "")
    var playerSetting by rememberSettingDraft(session?.playerSetting ?: "")
    val playerAvatarResources = com.example.chatbar.ui.components.rememberPlayerAvatarDraftResources(session?.id.orEmpty())
    var playerAvatar by rememberSettingDraft(session?.playerAvatar)
    var playerImageProfile by rememberSettingDraft(session?.playerImageProfile)
    var background by rememberSettingDraft(session?.chatBackground ?: "")
    var participation by rememberSettingDraft(session?.characterParticipation.orEmpty())
    var audiobookModeEnabled by rememberSettingDraft(session?.audiobookModeEnabled)
    var voiceLanguage by rememberSettingDraft(session?.voiceLanguage ?: "")
    var longTermMemoryEnabled by rememberSettingDraft(session?.longTermMemoryEnabled ?: true)
    var longTermMemory by rememberSettingDraft(session?.longTermMemory ?: "")
    var extraWorldBookIds by rememberSettingDraft(session?.extraWorldBookIds ?: emptyList())
    var slotName by remember { mutableStateOf("") }
    var slotDescription by remember { mutableStateOf("") }
    var slotImagePolicy by remember { mutableStateOf(SaveSlotImagePolicy.NONE) }
    var slotIncludeAudio by remember { mutableStateOf(true) }
    var deleteSlot by remember { mutableStateOf<SaveSlotSummary?>(null) }
    var archiveStatus by remember { mutableStateOf<String?>(null) }
    var exportSlotId by remember { mutableStateOf<String?>(null) }
    var ragEditor by remember { mutableStateOf<RagChunkEditor?>(null) }
    var deleteRagChunk by remember { mutableStateOf<VectorChunk?>(null) }

    var fullscreenField by remember { mutableStateOf<Pair<String, String>?>(null) }
    var fullscreenOnChange by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var fullscreenConfirmIcon by remember { mutableStateOf(AppIcons.Check) }

    val backgroundPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.copyUriToLocalFile(it) { path -> background = path } }
    }
    val exportSaveSlot = rememberLauncherForActivityResult(CreateOpenableDocument("application/octet-stream")) { uri ->
        val slotId = exportSlotId.also { exportSlotId = null }
        if (uri != null && slotId != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        viewModel.exportSaveSlotJson(slotId, output)
                    } ?: error("无法写入文件")
                }.fold(
                    onSuccess = { archiveStatus = "存档已导出。" },
                    onFailure = { archiveStatus = "导出失败：${it.message}" }
                )
            }
        }
    }
    val importSaveSlot = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        viewModel.importSaveSlotJson(input)
                    } ?: error("文件为空")
                }.fold(
                    onSuccess = { archiveStatus = "已导入存档：${it.name}" },
                    onFailure = { archiveStatus = "导入失败：${it.message}" }
                )
            }
        }
    }
    LaunchedEffect(tab) {
        when (tab) {
            0 -> viewModel.refreshConfigurations()
            1 -> viewModel.refreshLongTermMemory()
            2 -> viewModel.refreshRagMemoryChunks()
            3 -> viewModel.refreshSaveSlots()
        }
    }
    fun resetDraft() {
        playerAvatarResources.discard()
        session?.let {
            modelId = it.modelId
            thinkingOverride = it.thinkingOverride
            imageModelId = it.imageModelId
            novelAiImageModel = it.novelAiImageModel
            novelAiNaturalLanguageMode = it.novelAiNaturalLanguageMode
            automaticImageGenerationEnabled = it.automaticImageGenerationEnabled
            formatId = it.formatCardId
            replyLength = it.replyLength.toString()
            replyLanguage = it.replyLanguage ?: ""
            supplementary = it.supplementarySetting ?: ""; playerName = it.playerName ?: ""
            playerSetting = it.playerSetting ?: ""; background = it.chatBackground ?: ""
            playerAvatar = it.playerAvatar; playerImageProfile = it.playerImageProfile
            participation = it.characterParticipation
            audiobookModeEnabled = it.audiobookModeEnabled
            voiceLanguage = it.voiceLanguage ?: ""
            longTermMemoryEnabled = it.longTermMemoryEnabled
            longTermMemory = it.longTermMemory
            extraWorldBookIds = it.extraWorldBookIds
        }
    }

    val parsedReplyLength = replyLength.toIntOrNull()
    val replyLengthError = when {
        replyLength.isBlank() -> "请输入正文目标字数"
        parsedReplyLength == null -> "正文目标字数必须是整数"
        parsedReplyLength !in MIN_REPLY_LENGTH_CHARS..MAX_REPLY_LENGTH_CHARS ->
            "请输入 $MIN_REPLY_LENGTH_CHARS–$MAX_REPLY_LENGTH_CHARS"
        else -> null
    }
    val settingsDirty = session?.let {
        modelId != it.modelId ||
            thinkingOverride != it.thinkingOverride ||
            imageModelId != it.imageModelId ||
            novelAiImageModel != it.novelAiImageModel ||
            novelAiNaturalLanguageMode != it.novelAiNaturalLanguageMode ||
            automaticImageGenerationEnabled != it.automaticImageGenerationEnabled ||
            formatId != it.formatCardId ||
            parsedReplyLength != it.replyLength ||
            replyLanguage.takeIf(String::isNotBlank) != it.replyLanguage ||
            supplementary.takeIf(String::isNotBlank) != it.supplementarySetting ||
            playerName.takeIf(String::isNotBlank) != it.playerName ||
            playerSetting.takeIf(String::isNotBlank) != it.playerSetting ||
            playerAvatar != it.playerAvatar || playerImageProfile != it.playerImageProfile ||
            background.takeIf(String::isNotBlank) != it.chatBackground ||
            participation != it.characterParticipation ||
            audiobookModeEnabled != it.audiobookModeEnabled ||
            voiceLanguage.trim().takeIf(String::isNotBlank) != it.voiceLanguage ||
            longTermMemoryEnabled != it.longTermMemoryEnabled ||
            extraWorldBookIds != it.extraWorldBookIds
    } ?: false
    val renderPlayerName = session?.playerName?.takeIf { it.isNotBlank() }
        ?: globalPlayerSetting.playerName.takeIf { it.isNotBlank() }
    val renderBotName = characterCard?.effectiveBotName ?: session?.title ?: ""

    fun renderSessionText(text: String): String =
        PlaceholderRenderer.render(text, renderPlayerName, renderBotName)

    fun openFullscreen(title: String, text: String, onChange: (String) -> Unit) {
        fullscreenField = title to text
        fullscreenOnChange = onChange
        fullscreenConfirmIcon = AppIcons.Check
    }

    fun closeFullscreen() {
        fullscreenField = null
        fullscreenOnChange = null
    }

    val browser = remember { SettingsBrowserState() }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var pendingLeave by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun save(after: () -> Unit = onDismiss) {
        if (saving) return
        if (replyLengthError != null) {
            tab = 0
            browser.open("reply", "length")
            saveError = replyLengthError
            pendingLeave = null
            return
        }
        saving = true
        saveError = null
        val avatarLease = playerAvatarResources.beginSave(playerAvatar)
        viewModel.updateSessionConfig(
                                modelId = modelId,
                                thinkingOverride = thinkingOverride,
                                imageModelId = imageModelId,
                                novelAiImageModel = novelAiImageModel,
                                novelAiNaturalLanguageMode = novelAiNaturalLanguageMode,
                                automaticImageGenerationEnabled = automaticImageGenerationEnabled,
                                formatCardId = formatId,
                                replyLength = parsedReplyLength ?: DEFAULT_REPLY_LENGTH_CHARS,
                                replyLanguage = replyLanguage.takeIf(String::isNotBlank),
                                supplementarySetting = supplementary.takeIf(String::isNotBlank),
                                playerName = playerName.takeIf(String::isNotBlank),
                                playerSetting = playerSetting.takeIf(String::isNotBlank),
                                playerVisualOverrides = com.example.chatbar.data.local.entity.PlayerVisualOverrides(playerAvatar, playerImageProfile),
                                playerAvatarSaveLease = avatarLease,
                                chatBackground = background.takeIf(String::isNotBlank),
                                characterParticipation = participation,
                                audiobookModeEnabled = audiobookModeEnabled,
                                voiceLanguage = voiceLanguage,
                                longTermMemoryEnabled = longTermMemoryEnabled,
                                longTermMemory = session?.longTermMemory.orEmpty(),
                                extraWorldBookIds = extraWorldBookIds,
                                baseline = session,
                                onComplete = { result ->
                                    saving = false
                                    result.onSuccess { pendingLeave = null; after() }
                                        .onFailure { saveError = "保存失败：${it.message}"; pendingLeave = null }
                                }
                            )
    }
    fun requestLeave(action: () -> Unit) {
        if (saving || saveSlotOperation.restoring) return
        if (settingsDirty) pendingLeave = action else action()
    }
    fun back() {
        if (fullscreenField != null) closeFullscreen()
        else if (tab == 0 && browser.category != null) browser.back()
        else requestLeave(onDismiss)
    }

    Dialog(
        onDismissRequest = {
            back()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(modifier.fillMaxSize().background(ChatBarTheme.colors.background)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                CbTopBar(
                    title = "会话设置",
                    statusBarInset = true,
                    navigation = { CbIconButton(AppIcons.Close, "关闭", { requestLeave(onDismiss) }, enabled = !saving && !saveSlotOperation.restoring) },
                    actions = {
                        CbDirtySaveButton(settingsDirty, { save() }, enabled = !saving && !saveSlotOperation.restoring, variant = ButtonVariant.Ghost)
                    }
                )
                if (saving) CbText("正在保存…", Modifier.padding(horizontal = 16.dp))
                saveError?.let { CbText(it, Modifier.padding(horizontal = 16.dp), color = ChatBarTheme.colors.destructive) }
                val tabs = buildList {
                    add("参数与设定")
                    add("长期记忆")
                    add("RAG 检索库")
                    add("存档")
                }
                if (tab >= tabs.size) tab = tabs.lastIndex
                CbTabs(tabs, tab, { if (!saveSlotOperation.restoring) tab = it })
                Box(
                    Modifier
                        .weight(1f)
                        .swipeToAdjacentTab(
                            enabled = tab != 0 && !saveSlotOperation.restoring,
                            selectedIndex = tab,
                            itemCount = tabs.size,
                            onSelected = { tab = it }
                        )
                ) {
                    when (tabs[tab]) {
                        "参数与设定" -> SessionSettingsContent(
                            browser, fullscreenField == null && ragEditor == null,
                            modelId, { modelId = it }, defaultModelId, models, hiddenModelNames,
                            thinkingOverride, { thinkingOverride = it },
                            imageModelId, { imageModelId = it }, defaultImageModelId,
                            novelAiImageModel, { novelAiImageModel = it },
                            characterCard?.defaultNovelAiImageModel ?: globalAppSettings.novelAiImageModel,
                            characterCard?.defaultNovelAiImageModel != null,
                            novelAiNaturalLanguageMode, { novelAiNaturalLanguageMode = it },
                            automaticImageGenerationEnabled, { automaticImageGenerationEnabled = it },
                            formatId, { formatId = it }, defaultFormatId, formats,
                            worldBooks, characterCard?.worldBookIds.orEmpty(), extraWorldBookIds, { extraWorldBookIds = it },
                            replyLength,
                            { value -> if (value.all(Char::isDigit)) replyLength = value },
                            replyLengthError,
                            replyLanguage, { replyLanguage = it },
                            supplementary, { supplementary = it },
                            playerName, { playerName = it }, playerSetting, { playerSetting = it },
                            globalPlayerSetting.playerName, globalPlayerSetting.globalPersona,
                            background, { backgroundPicker.launch("image/*") }, { background = "" },
                            audiobookModeEnabled, { audiobookModeEnabled = it },
                            globalAppSettings.audiobookModeEnabled,
                            voiceLanguage, { voiceLanguage = it },
                            longTermMemoryEnabled, { longTermMemoryEnabled = it }, { tab = 1 }, { tab = 2 },
                            { requestLeave(onClearHistory) },
                            ::openFullscreen,
                            backgroundImages = (listOfNotNull(characterCard?.chatBackground) + characterCard?.chatBackgroundImages.orEmpty()).distinct(),
                            onSelectBackground = { background = it },
                            peopleCard = characterCard,
                            playerAvatar = playerAvatar, onPlayerAvatar = { playerAvatar = it },
                            playerImageProfile = playerImageProfile, onPlayerImageProfile = { playerImageProfile = it },
                            playerEditorKey = session?.id.orEmpty(), playerAvatarResources = playerAvatarResources,
                            participation = participation,
                            onPersonEnabled = { personId, checked ->
                                val current = session
                                val card = characterCard
                                if (current != null && card != null) {
                                    participation = com.example.chatbar.domain.chat.SessionCharacterParticipationPolicy.change(
                                        current.copy(characterParticipation = participation), card, personId, checked
                                    ).characterParticipation
                                }
                            },
                            autoPauseAbsentPeople = session?.autoPauseAbsentPeople ?: false,
                            onRebindCharacter = { requestLeave(onRebindCharacter) }
                        )
                        "长期记忆" -> LongTermMemoryContent(
                            session = session,
                            state = memoryUi,
                            storyOutlineAvailable = globalAppSettings.storyOutlineEnabled,
                            storyOutlineError = storyOutlineError,
                            renderSessionText = ::renderSessionText,
                            onEnableOutline = viewModel::setStoryOutlineEnabled,
                            onUpdateCoreTone = viewModel::setStoryOutlineCoreTone,
                            onOpenCoreToneEditor = { draft, save ->
                                openFullscreen("编辑核心基调", draft, save)
                                fullscreenConfirmIcon = AppIcons.Save
                            },
                            onRerunOutline = viewModel::rerunStoryOutline,
                            onCancelOutline = viewModel::cancelStoryOutline,
                            onEditOutline = viewModel::editStoryOutline,
                            onClearOutline = viewModel::clearStoryOutline,
                            onRefresh = viewModel::refreshLongTermMemory,
                            onEditNode = viewModel::editMemoryNode,
                            onRegenerateNode = viewModel::regenerateMemoryNodeCandidate,
                            onOpenNodeEditor = ::openFullscreen,
                            onEditHead = viewModel::editMemoryHead,
                            onJumpToSource = onJumpToSource,
                            onRepairChangedSources = viewModel::repairChangedMemorySources,
                            onPauseSourceRepair = viewModel::pauseChangedMemorySourceRepair,
                            onRebuildFromOriginal = viewModel::rebuildMemoryFromOriginal,
                            onPauseBackfill = viewModel::pauseMemoryUpdates,
                            onAbortFullRegeneration = viewModel::abortFullRegeneration,
                            onIncreaseLimit = viewModel::increaseMemoryLimit,
                            onRetryMaintenance = viewModel::retryMemoryMaintenance,
                            onRetryHead = viewModel::retryMemoryHead,
                            onFullRegeneration = viewModel::fullyRegenerateLongTermMemory,
                            onHeadRegeneration = viewModel::regenerateHeadFromCurrentMemory,
                            onRestoreVersion = viewModel::restoreMemoryVersion,
                            onLoadMoreHistory = viewModel::loadMoreMemoryHistory,
                            onResolveDecision = viewModel::resolveMemoryCompressionDecision
                        )
                        "RAG 检索库" -> RagMemoryContent(
                            chunks = ragChunks,
                            status = ragStatus,
                            busy = ragBusy,
                            onRefresh = viewModel::refreshRagMemoryChunks,
                            onRebuildLegacy = {
                                scope.launch { viewModel.rebuildLegacyRagMemoryChunks() }
                            },
                            onCreate = {
                                viewModel.clearRagMemoryStatus()
                                ragEditor = RagChunkEditor(chunkId = null, content = "")
                            },
                            onEdit = { chunk ->
                                viewModel.clearRagMemoryStatus()
                                ragEditor = RagChunkEditor(chunkId = chunk.id, content = chunk.content)
                            },
                            onDelete = { deleteRagChunk = it }
                        )
                        else -> SavesContent(
                            slots = slots,
                            name = slotName,
                            onName = { slotName = it },
                            description = slotDescription,
                            onDescription = { slotDescription = it },
                            imagePolicy = slotImagePolicy,
                            onImagePolicy = { slotImagePolicy = it },
                            includeAudio = slotIncludeAudio,
                            onIncludeAudio = { slotIncludeAudio = it },
                            status = archiveStatus ?: saveSlotOperation.status,
                            busy = saveSlotOperation.busy,
                            cancellable = saveSlotOperation.cancellable,
                            onCreate = {
                                archiveStatus = null
                                viewModel.createSaveSlot(
                                    slotName,
                                    slotDescription,
                                    slotImagePolicy,
                                    slotIncludeAudio
                                )
                                slotName = ""; slotDescription = ""
                            },
                            onCancel = viewModel::cancelSaveSlotOperation,
                            onImport = { importSaveSlot.launch(arrayOf("*/*")) },
                            onLoad = {
                                val slot = it
                                requestLeave {
                                    archiveStatus = null
                                    resetDraft()
                                    viewModel.loadSaveSlot(slot)
                                }
                            },
                            onDelete = { deleteSlot = it },
                            onExport = { slot ->
                                exportSlotId = slot.id
                                val extension = if (slot.schemaVersion >= 8) "cbsave" else "json"
                                exportSaveSlot.launch(
                                    "${safeArchiveFileName(renderSessionText(slot.name))}.$extension"
                                )
                            },
                            renderText = ::renderSessionText
                        )
                    }
                }
            }


            fullscreenField?.let { (title, text) ->
                FullscreenTextEditor(
                    title = title,
                    text = text,
                    onTextChange = { newValue ->
                        fullscreenOnChange?.invoke(newValue)
                        fullscreenField = title to newValue
                    },
                    visible = true,
                    onDismiss = ::closeFullscreen,
                    confirmIcon = fullscreenConfirmIcon
                )
            }
            ragEditor?.let { editor ->
                FullscreenTextEditor(
                    title = if (editor.chunkId == null) "新建 RAG 块" else "编辑 RAG 块",
                    text = editor.content,
                    onTextChange = { ragEditor = editor.copy(content = it) },
                    visible = true,
                    onDismiss = { if (!ragBusy) ragEditor = null },
                    onConfirm = { finalContent ->
                        scope.launch {
                            if (viewModel.saveRagMemoryChunk(editor.chunkId, finalContent)) {
                                ragEditor = null
                            }
                        }
                    },
                    placeholder = "输入需要参与检索的记忆文本…",
                    confirmIcon = AppIcons.Save,
                    confirmEnabled = !ragBusy,
                    canConfirm = { it.isNotBlank() }
                )
            }

        }
    }

    pendingLeave?.let { action ->
        UnsavedSettingsDialog(onSave = { save(action) },
            onDiscard = { resetDraft(); pendingLeave = null; action() },
            onContinue = { pendingLeave = null }, busy = saving)
    }

    if (saving) SettingsSavingDialog()

    deleteSlot?.let { slot ->
        CbDialog(
            onDismissRequest = { deleteSlot = null },
            title = "删除存档",
            dismiss = { CbButton("取消", { deleteSlot = null }, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton("删除", { viewModel.deleteSaveSlot(slot.id); deleteSlot = null }, variant = ButtonVariant.Destructive)
            }
        ) { CbText("确定删除\u201c${renderSessionText(slot.name)}\u201d？此操作不可撤销。", color = ChatBarTheme.colors.mutedForeground) }
    }

    deleteRagChunk?.let { chunk ->
        CbDialog(
            onDismissRequest = { if (!ragBusy) deleteRagChunk = null },
            title = "删除 RAG 块",
            dismiss = {
                CbButton("取消", { deleteRagChunk = null }, variant = ButtonVariant.Ghost, enabled = !ragBusy)
            },
            confirm = {
                CbButton(
                    "删除",
                    {
                        scope.launch {
                            if (viewModel.deleteRagMemoryChunk(chunk.id)) {
                                deleteRagChunk = null
                            }
                        }
                    },
                    variant = ButtonVariant.Destructive,
                    enabled = !ragBusy
                )
            }
        ) {
            CbText("确定删除此 RAG 块？删除后不会自动恢复。", color = ChatBarTheme.colors.mutedForeground)
        }
    }

}

@Composable
internal fun MemoryManualRegenerationActions(
    blocked: Boolean,
    activeTask: MemoryManualMaintenanceKind?,
    fullRegenerationPending: Boolean,
    maintenanceAttention: Boolean = false,
    onRefresh: () -> Unit = {},
    onOpenMaintenance: () -> Unit = {},
    onFullRegeneration: () -> Unit,
    onHeadRegeneration: () -> Unit
) {
    var confirmation by remember { mutableStateOf<MemoryManualMaintenanceKind?>(null) }
    val enabled = !blocked && activeTask == null && !fullRegenerationPending

    Row(
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CbIconButton(
            AppIcons.Tune,
            "查看长期记忆维护状态",
            onOpenMaintenance,
            modifier = Modifier.padding(4.dp),
            dirty = maintenanceAttention
        )
        CbIconButton(
            AppIcons.DeleteSweep,
            "完全重新生成长期记忆",
            { confirmation = MemoryManualMaintenanceKind.FULL_REGENERATION },
            modifier = Modifier.padding(4.dp),
            enabled = enabled,
            tint = ChatBarTheme.colors.destructive
        )
        CbIconButton(
            AppIcons.Restore,
            "根据现有长期记忆重新生成 HEAD",
            { confirmation = MemoryManualMaintenanceKind.HEAD_REGENERATION },
            modifier = Modifier.padding(4.dp),
            enabled = enabled,
            tint = ChatBarTheme.colors.mutedForeground
        )
        CbIconButton(
            AppIcons.Refresh,
            "刷新长期记忆页面",
            onRefresh,
            modifier = Modifier.padding(4.dp),
            tint = ChatBarTheme.colors.mutedForeground
        )
    }

    when (confirmation) {
        MemoryManualMaintenanceKind.FULL_REGENERATION -> CbDialog(
            onDismissRequest = { confirmation = null },
            title = "完全重新生成长期记忆？",
            dismiss = {
                CbButton("取消", { confirmation = null }, variant = ButtonVariant.Outline)
            },
            confirm = {
                CbButton(
                    "确认完全重建",
                    {
                        confirmation = null
                        onFullRegeneration()
                    },
                    variant = ButtonVariant.Destructive
                )
            }
        ) {
            CbText(
                "将删除并替换当前 Archive、HEAD、各级历史版本和手动记忆编辑，然后把仍可归档的原始聊天交给后台流程重新生成。聊天原文与长期记忆字数上限保留。页面会显示处理轮数、当前阶段和流式摘要，可在当前步骤后暂停。聊天仍可继续，但可能消耗大量 Token。",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
        MemoryManualMaintenanceKind.HEAD_REGENERATION -> CbDialog(
            onDismissRequest = { confirmation = null },
            title = "重新生成 HEAD？",
            dismiss = {
                CbButton("取消", { confirmation = null }, variant = ButtonVariant.Outline)
            },
            confirm = {
                CbButton("确认重新生成", {
                    confirmation = null
                    onHeadRegeneration()
                })
            }
        ) {
            CbText(
                "将保留现有 Archive，根据当前长期记忆与最新稳定剧情重新生成并替换 HEAD。此操作会调用模型，可能消耗较多 Token；如果生成失败，旧 HEAD 会保留。",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
        null -> Unit
    }
}

@Composable
private fun MemoryMaintenanceDialog(
    session: ChatSession?,
    state: LongTermMemoryUiState,
    onDismiss: () -> Unit,
    onRequestSourceRepair: () -> Unit,
    onPauseSourceRepair: () -> Unit,
    onRequestBackfill: () -> Unit,
    onPauseBackfill: () -> Unit,
    onAbortBackfill: () -> Unit,
    onIncreaseLimit: () -> Unit,
    onRetryMaintenance: () -> Unit,
    onRetryHead: () -> Unit,
    onResolveDecision: (Boolean) -> Unit
) {
    CbDialog(
        onDismissRequest = onDismiss,
        title = "长期记忆维护",
        dismiss = { CbButton("关闭", onDismiss, variant = ButtonVariant.Ghost) }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CbText(
                "Archive ${(session?.memoryArchiveStatus ?: MemoryUpdateStatus.IDLE).memoryDisplayName()} · " +
                    "HEAD ${(session?.memoryHeadStatus ?: MemoryUpdateStatus.IDLE).memoryDisplayName()}",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            if (state.manualMaintenance == MemoryManualMaintenanceKind.HEAD_REGENERATION) {
                CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                    Row(
                        Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CbSpinner(Modifier.size(20.dp))
                        CbText("正在根据现有长期记忆重新生成 HEAD")
                    }
                }
            }
            state.memoryState?.pendingDecision?.let { pending ->
                CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CbText(
                            "长期记忆上限选择待处理：${pending.tier.memoryDisplayName()}",
                            style = ChatBarTheme.typography.label
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CbButton("增加 2000 字", { onResolveDecision(true) })
                            CbButton(
                                "保持上限并压缩",
                                { onResolveDecision(false) },
                                variant = ButtonVariant.Outline
                            )
                        }
                    }
                }
            }
            session?.memoryArchiveError?.let {
                CbText("Archive：$it", color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
            }
            session?.memoryHeadError?.let {
                CbText("HEAD：$it", color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
            }
            state.error?.let {
                CbText(it, color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
            }
            MemoryArchiveMaintenanceAction(
                status = session?.memoryArchiveStatus ?: MemoryUpdateStatus.IDLE,
                retryRunning = state.archiveMaintenanceRunning,
                onRetry = onRetryMaintenance
            )
            if (session?.memoryHeadStatus == MemoryUpdateStatus.ERROR) {
                CbButton(
                    "重试 HEAD 更新",
                    onRetryHead,
                    variant = ButtonVariant.Outline,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            MemorySourceRepairAction(
                state = state,
                onStart = onRequestSourceRepair,
                onPause = onPauseSourceRepair
            )
            MemoryBackfillAction(
                state = state,
                onStart = onRequestBackfill,
                onPause = onPauseBackfill,
                onAbort = onAbortBackfill
            )
            MemoryLimitAction(
                currentLimitChars = session?.memoryLimitChars ?: DEFAULT_MEMORY_LIMIT_CHARS,
                onIncrease = onIncreaseLimit
            )
            if (state.trailingPendingSourceTurns > 0) {
                CbText(
                    "近期记忆等待凑满 ${state.episodeTargetSourceTurns} 轮（已有 ${state.trailingPendingSourceTurns} 轮）",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            state.warnings.forEach {
                CbText("⚠ $it", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            }
        }
    }
}

@Composable
internal fun MemoryLimitAction(
    currentLimitChars: Int,
    onIncrease: () -> Unit
) {
    if (MemoryBudgetPolicy.canIncrease(currentLimitChars)) {
        CbButton(
            "增加 2000 字",
            onIncrease,
            variant = ButtonVariant.Outline,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private enum class MemorySettingsPage(val label: String, val tier: MemoryTier? = null) {
    HEAD("当前状态"),
    OUTLINE("剧情大纲"),
    EPISODE("近期流程", MemoryTier.EPISODE),
    ARC("事件总结", MemoryTier.ARC),
    ERA("故事进程", MemoryTier.ERA),
    PREVIEW("注入预览")
}

@Composable
private fun LongTermMemoryContent(
    session: ChatSession?,
    state: LongTermMemoryUiState,
    storyOutlineAvailable: Boolean,
    storyOutlineError: String?,
    renderSessionText: (String) -> String,
    onEnableOutline: (Boolean) -> Unit,
    onUpdateCoreTone: (String, (Boolean) -> Unit) -> Unit,
    onOpenCoreToneEditor: (String, (String) -> Unit) -> Unit,
    onRerunOutline: () -> Unit,
    onCancelOutline: () -> Unit,
    onEditOutline: (String) -> Unit,
    onClearOutline: () -> Unit,
    onRefresh: () -> Unit,
    onEditNode: (String, String) -> Unit,
    onRegenerateNode: suspend (String, (String) -> Unit) -> Result<String>,
    onOpenNodeEditor: (String, String, (String) -> Unit) -> Unit,
    onEditHead: (MemoryHead) -> Unit,
    onJumpToSource: (String) -> Unit,
    onRepairChangedSources: () -> Unit,
    onPauseSourceRepair: () -> Unit,
    onRebuildFromOriginal: () -> Unit,
    onPauseBackfill: () -> Unit,
    onAbortFullRegeneration: () -> Unit,
    onIncreaseLimit: () -> Unit,
    onRetryMaintenance: () -> Unit,
    onRetryHead: () -> Unit,
    onFullRegeneration: () -> Unit,
    onHeadRegeneration: () -> Unit,
    onRestoreVersion: (String) -> Unit,
    onLoadMoreHistory: (MemoryTier) -> Unit,
    onResolveDecision: (Boolean) -> Unit
) {
    var page by remember { mutableStateOf(MemorySettingsPage.HEAD) }
    val pages = MemorySettingsPage.entries.filter { storyOutlineAvailable || it != MemorySettingsPage.OUTLINE }
    val activePage = page.takeIf { it in pages } ?: MemorySettingsPage.HEAD
    LaunchedEffect(activePage) { if (page != activePage) page = activePage }
    var tierSection by remember { mutableIntStateOf(0) }
    var showBackfillConfirm by remember { mutableStateOf(false) }
    var showSourceRepairConfirm by remember { mutableStateOf(false) }
    var showMaintenance by remember { mutableStateOf(false) }
    if (showBackfillConfirm) {
        val estimate = state.backfillEstimate
        CbDialog(
            onDismissRequest = { showBackfillConfirm = false },
            title = "补录长期记忆",
            dismiss = {
                CbButton("取消", { showBackfillConfirm = false }, variant = ButtonVariant.Outline)
            },
            confirm = {
                CbButton("开始补录", {
                    showBackfillConfirm = false
                    showMaintenance = true
                    onRebuildFromOriginal()
                })
            }
        ) {
            CbText(
                buildString {
                    if ((estimate?.missingSourceTurns ?: 0) > 0) {
                        append("将从聊天记录中补齐 ${estimate?.missingSourceTurns ?: 0} 轮尚未生成长期记忆的对话。")
                        append("预计调用模型 ${estimate?.episodeCallsMin ?: 0}–${estimate?.episodeCallsMax ?: 0} 次；")
                        append("如果空间不足，还可能触发 ${estimate?.compressionCallsMin ?: 0}–${estimate?.compressionCallsMax ?: 0} 次压缩。")
                        append("待处理原文约 ${estimate?.sourceCharacters ?: 0} 字。")
                    }
                    append("补录会在后台运行；聊天可继续使用最近一次有效记忆快照。可以随时暂停。不同模型耗时和额度消耗不同。")
                },
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
    if (showSourceRepairConfirm) {
        val memoryState = state.memoryState
        val affectedSources = memoryState?.staleSourcesByNodeId?.values
            .orEmpty()
            .flatten()
            .distinct()
        CbDialog(
            onDismissRequest = { showSourceRepairConfirm = false },
            title = "修复变更后的长期记忆",
            dismiss = {
                CbButton("取消", { showSourceRepairConfirm = false }, variant = ButtonVariant.Outline)
            },
            confirm = {
                CbButton("开始修复", {
                    showSourceRepairConfirm = false
                    showMaintenance = true
                    onRepairChangedSources()
                })
            }
        ) {
            CbText(
                buildString {
                    append("检测到 ${memoryState?.staleSourcesByNodeId?.size ?: 0} 个活跃记忆节点受历史消息修改或删除影响")
                    if (affectedSources.isNotEmpty()) append("，涉及 ${affectedSources.size} 个剧情轮")
                    append("。将只重新生成受影响Episode及其必要祖先，未变化节点保持不动。")
                    if (memoryState?.head?.stale == true) append("完成Archive后还会重建HEAD。")
                    append("修复会在后台运行；聊天可继续使用未受影响的记忆。可以暂停。模型调用次数取决于受影响节点层级。")
                },
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
    val archiveBusy = state.archiveMaintenanceRunning ||
        session?.memoryArchiveStatus == MemoryUpdateStatus.UPDATING
    val manualMaintenanceBlocked = state.loading ||
        archiveBusy ||
        state.backfillProgress != null ||
        state.sourceRepairProgress != null ||
        state.memoryState?.backfill?.status == MemoryBackfillStatus.RUNNING ||
        state.memoryState?.sourceRepair?.status == MemorySourceRepairStatus.RUNNING ||
        session?.memoryArchiveStatus == MemoryUpdateStatus.UPDATING ||
        session?.memoryHeadStatus == MemoryUpdateStatus.UPDATING
    val sourceRepairNeedsAction = state.needsSourceRepair() &&
        state.memoryState?.sourceRepair?.status != MemorySourceRepairStatus.RUNNING
    val backfillNeedsAction = state.memoryState?.backfill?.status in setOf(
        MemoryBackfillStatus.PAUSED,
        MemoryBackfillStatus.ERROR
    )
    val fullRegenerationNeedsAction = state.memoryState?.fullRegenerationPending == true &&
        state.backfillProgress == null &&
        state.memoryState.backfill.status != MemoryBackfillStatus.RUNNING
    val gapNeedsAction = (state.backfillEstimate?.missingSourceTurns ?: 0) > 0 &&
        state.backfillProgress == null &&
        state.memoryState?.backfill?.status != MemoryBackfillStatus.RUNNING
    val maintenanceAttention = sourceRepairNeedsAction ||
        backfillNeedsAction ||
        fullRegenerationNeedsAction ||
        gapNeedsAction ||
        state.memoryState?.pendingDecision != null ||
        session?.memoryArchiveError != null ||
        session?.memoryHeadError != null ||
        state.error != null
    if (showMaintenance) {
        MemoryMaintenanceDialog(
            session = session,
            state = state,
            onDismiss = { showMaintenance = false },
            onRequestSourceRepair = {
                showMaintenance = false
                showSourceRepairConfirm = true
            },
            onPauseSourceRepair = onPauseSourceRepair,
            onRequestBackfill = {
                showMaintenance = false
                showBackfillConfirm = true
            },
            onPauseBackfill = onPauseBackfill,
            onAbortBackfill = onAbortFullRegeneration,
            onIncreaseLimit = onIncreaseLimit,
            onRetryMaintenance = onRetryMaintenance,
            onRetryHead = onRetryHead,
            onResolveDecision = onResolveDecision
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .windowInsetsPadding(WindowInsets.ime)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CbText(
                    "长期记忆",
                    style = ChatBarTheme.typography.label
                )
                CbText(
                    "${state.usedArchiveChars}/${session?.memoryLimitChars ?: 2000} 字 · " +
                        "Archive ${(session?.memoryArchiveStatus ?: MemoryUpdateStatus.IDLE).memoryDisplayName()} · " +
                        "HEAD ${(session?.memoryHeadStatus ?: MemoryUpdateStatus.IDLE).memoryDisplayName()}",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            MemoryManualRegenerationActions(
                blocked = manualMaintenanceBlocked,
                activeTask = state.manualMaintenance,
                fullRegenerationPending = state.memoryState?.fullRegenerationPending == true,
                maintenanceAttention = maintenanceAttention,
                onRefresh = onRefresh,
                onOpenMaintenance = { showMaintenance = true },
                onFullRegeneration = {
                    showMaintenance = true
                    page = MemorySettingsPage.HEAD
                    onFullRegeneration()
                },
                onHeadRegeneration = {
                    showMaintenance = true
                    page = MemorySettingsPage.HEAD
                    onHeadRegeneration()
                }
            )
        }
        CbTabs(pages.map { it.label }, pages.indexOf(activePage), { page = pages[it] })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activePage) {
                MemorySettingsPage.HEAD -> MemoryHeadPage(
                    state,
                    onEditHead
                )
                MemorySettingsPage.OUTLINE -> if (session != null) {
                    key(session.id) {
                        StoryOutlinePage(
                            session, storyOutlineError, onEnableOutline, onUpdateCoreTone,
                            onOpenCoreToneEditor, onRerunOutline, onCancelOutline, onEditOutline, onClearOutline
                        )
                    }
                }
                MemorySettingsPage.EPISODE, MemorySettingsPage.ARC, MemorySettingsPage.ERA -> {
                    val tier = checkNotNull(activePage.tier)
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CbTabs(listOf("当前", "编辑", "历史"), tierSection, { tierSection = it })
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (tierSection) {
                                0 -> MemoryTierCurrent(
                                    state,
                                    tier,
                                    onJumpToSource = onJumpToSource
                                )
                                1 -> MemoryTierEditor(
                                    state = state,
                                    tier = tier,
                                    onEditNode = onEditNode,
                                    onRegenerateNode = onRegenerateNode,
                                    onOpenNodeEditor = onOpenNodeEditor
                                )
                                else -> MemoryVersionHistory(
                                    state,
                                    tier,
                                    onRestoreVersion,
                                    onLoadMore = { onLoadMoreHistory(tier) }
                                )
                            }
                        }
                    }
                }
                MemorySettingsPage.PREVIEW -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MemoryReadOnlyCard("Archive + HEAD", state.preview.ifBlank { "（空）" })
                    val outline = StoryOutlineSnapshot.capture(
                        storyOutlineAvailable, session?.storyOutlineEnabled == true, session?.storyOutline
                    ).injection(renderSessionText)
                    (outline?.content as? JsonPrimitive)?.let {
                        MemoryReadOnlyCard("剧情大纲", it.content)
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryOutlinePage(
    session: ChatSession,
    actionError: String?,
    onEnabled: (Boolean) -> Unit,
    onUpdateCoreTone: (String, (Boolean) -> Unit) -> Unit,
    onOpenCoreToneEditor: (String, (String) -> Unit) -> Unit,
    onRerun: () -> Unit,
    onCancel: () -> Unit,
    onEdit: (String) -> Unit,
    onClear: () -> Unit
) {
    val outline = session.storyOutline
    val content = outline?.content.orEmpty()
    val running = outline?.status == StoryOutlineStatus.UPDATING
    var draft by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var coreToneDraft by remember { mutableStateOf(session.storyOutlineCoreTone) }
    var savedCoreTone by remember { mutableStateOf(session.storyOutlineCoreTone) }
    var pendingCoreToneSave by remember { mutableStateOf<Pair<String, Any>?>(null) }
    val updateCoreTone by rememberUpdatedState(onUpdateCoreTone)

    fun flushCoreTone(afterSave: (() -> Unit)? = null) {
        val normalized = coreToneDraft.trim()
        val pending = pendingCoreToneSave
        if (normalized == (pending?.first ?: savedCoreTone) && (afterSave == null || pending == null)) {
            afterSave?.invoke()
            return
        }
        val request = normalized to Any()
        pendingCoreToneSave = request
        updateCoreTone(normalized) { saved ->
            if (pendingCoreToneSave === request) {
                if (saved) savedCoreTone = normalized
                pendingCoreToneSave = null
            }
            if (saved) afterSave?.invoke()
        }
    }

    LaunchedEffect(session.storyOutlineCoreTone) {
        if (pendingCoreToneSave == null) {
            val stored = session.storyOutlineCoreTone
            if (stored != savedCoreTone && coreToneDraft.trim() == savedCoreTone) coreToneDraft = stored
            savedCoreTone = stored
        }
    }
    LaunchedEffect(coreToneDraft) {
        delay(400)
        flushCoreTone()
    }
    DisposableEffect(Unit) {
        onDispose { flushCoreTone() }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CbText("本会话启用剧情大纲", modifier = Modifier.weight(1f), style = ChatBarTheme.typography.label)
            SettingsSwitch(session.storyOutlineEnabled, onEnabled, label = "本会话启用剧情大纲")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) CbSpinner(Modifier.size(16.dp))
            val status = when (outline?.status) {
                StoryOutlineStatus.UPDATING -> "推演中"
                StoryOutlineStatus.ERROR -> "推演失败"
                else -> "空闲"
            }
            val turns = outline?.turnsSinceUpdate ?: 0
            val progress = if (outline?.stale == true || turns >= STORY_OUTLINE_ROLL_INTERVAL) "待重演"
                else "已进行 $turns/$STORY_OUTLINE_ROLL_INTERVAL 轮"
            CbText("$status · $progress", style = ChatBarTheme.typography.caption)
        }
        (actionError ?: outline?.lastError)?.let {
            CbText(it, color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
        }
        CbField(
            label = "核心基调",
            description = "留空按剧情自然推演；填写后将围绕此主轴循序推进",
            onFullscreenEdit = if (session.storyOutlineEnabled) {
                {
                    onOpenCoreToneEditor(coreToneDraft) { text ->
                        coreToneDraft = text
                        flushCoreTone()
                    }
                }
            } else null
        ) {
            CbInput(
                value = coreToneDraft,
                onValueChange = { coreToneDraft = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "例如：勇者之路逐个击败魔王爪牙，或逐步与众人升温关系…",
                enabled = session.storyOutlineEnabled,
                singleLine = false,
                minLines = 2,
                maxLines = 4
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CbButton(
                if (running) "取消推演" else "立即重演",
                if (running) onCancel else ({ flushCoreTone(onRerun) }),
                enabled = running || session.storyOutlineEnabled
            )
            CbButton("编辑", { draft = content }, variant = ButtonVariant.Outline)
            CbButton("清空", { confirmClear = true }, enabled = content.isNotBlank(), variant = ButtonVariant.Outline)
        }
        MemoryReadOnlyCard(
            if (outline?.isUserEdited == true) "当前大纲 · 手动编辑" else "当前大纲",
            content.ifBlank { "完整回复后自动推演。也可立即重演或手动编辑。" }
        )
    }
    draft?.let {
        FullscreenTextEditor(
            title = "编辑剧情大纲",
            text = it,
            onTextChange = { draft = it },
            visible = true,
            onDismiss = { draft = null },
            onConfirm = { text -> onEdit(text); draft = null },
            confirmIcon = AppIcons.Save
        )
    }
    if (confirmClear) {
        CbDialog(
            onDismissRequest = { confirmClear = false },
            title = "清空剧情大纲",
            dismiss = { CbButton("取消", { confirmClear = false }, variant = ButtonVariant.Outline) },
            confirm = {
                CbButton("清空", {
                    onClear()
                    confirmClear = false
                })
            }
        ) {
            CbText("仅清空当前推演大纲，保留核心基调。启用时，下一次完整回复后会重新推演。")
        }
    }
}

@Composable
internal fun MemoryArchiveMaintenanceAction(
    status: MemoryUpdateStatus,
    retryRunning: Boolean,
    onRetry: () -> Unit
) {
    val running = retryRunning || status == MemoryUpdateStatus.UPDATING
    when {
        running -> {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Row(
                    Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CbSpinner(Modifier.size(20.dp))
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CbText("正在维护历史归档", style = ChatBarTheme.typography.label)
                        CbText(
                            if (retryRunning) {
                                "重试已提交。正在等待或调用模型生成 Episode，并在需要时压缩记忆；耗时取决于模型响应。"
                            } else {
                                "正在扫描旧对话并生成或压缩长期记忆；聊天可继续使用。"
                            },
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                    }
                }
            }
        }
        status == MemoryUpdateStatus.ERROR -> {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Column(
                    Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CbText("历史归档维护失败", style = ChatBarTheme.typography.label)
                    CbText(
                        "重试会扫描尚未归档的旧对话，生成 Episode，并在空间不足时压缩已有记忆；不会修改聊天原文。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbButton(
                        "重新维护历史归档",
                        onRetry,
                        variant = ButtonVariant.Outline,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

private fun LongTermMemoryUiState.needsSourceRepair(): Boolean {
    val state = memoryState ?: return false
    return state.staleSourcesByNodeId.isNotEmpty() ||
        state.head.stale ||
        state.sourceRepair.pendingRootNodeIds.isNotEmpty() ||
        state.sourceRepair.repairHead
}

@Composable
internal fun MemorySourceRepairAction(
    state: LongTermMemoryUiState,
    onStart: () -> Unit,
    onPause: () -> Unit
) {
    val repair = state.memoryState?.sourceRepair ?: return
    val needsRepair = state.needsSourceRepair()
    if (!needsRepair && repair.status == MemorySourceRepairStatus.IDLE) return
    when (repair.status) {
        MemorySourceRepairStatus.RUNNING -> {
            val runtime = state.sourceRepairProgress
            val completedRoots = runtime?.completedRoots ?: repair.completedRootCount
            val totalRoots = runtime?.totalRoots ?: repair.totalRootCount
            val fraction = runtime?.fraction ?: if (totalRoots <= 0) {
                if (repair.repairHead) 0f else 1f
            } else {
                (completedRoots.toFloat() / totalRoots).coerceIn(0f, 1f)
            }
            val phaseText = when (runtime?.phase) {
                MemorySourceRepairPhase.WAITING_FOR_ARCHIVE -> "来源修复已排队"
                MemorySourceRepairPhase.PREPARING -> "正在准备下一个受影响记忆节点"
                MemorySourceRepairPhase.GENERATING_EPISODE ->
                    "正在修复近期流程${runtime.currentRangeLabel.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()}"
                MemorySourceRepairPhase.REBUILDING_PARENT ->
                    "正在更新上层记忆${runtime.currentRangeLabel.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()}"
                MemorySourceRepairPhase.SAVING_ROOT -> "正在保存本批修复"
                MemorySourceRepairPhase.UPDATING_HEAD -> "正在重建当前状态"
                null -> "正在准备来源修复"
            }
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText(phaseText, style = ChatBarTheme.typography.label)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(ChatBarTheme.colors.border)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(6.dp)
                                .background(ChatBarTheme.colors.primary)
                        )
                    }
                    CbText(
                        if (totalRoots == 0) "Archive无需修复，正在处理HEAD" else "已处理 $completedRoots/$totalRoots 个受影响根节点",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    if (runtime?.phase == MemorySourceRepairPhase.GENERATING_EPISODE ||
                        runtime?.phase == MemorySourceRepairPhase.REBUILDING_PARENT
                    ) {
                        CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
                            CbText(
                                runtime.streamingSummary.ifBlank { "模型正在生成摘要…" },
                                modifier = Modifier.padding(8.dp),
                                color = ChatBarTheme.colors.mutedForeground,
                                style = ChatBarTheme.typography.caption
                            )
                        }
                    }
                    CbText("修复期间聊天暂时不可用。", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
                    CbButton(
                        "完成当前节点后暂停",
                        onPause,
                        variant = ButtonVariant.Outline,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        MemorySourceRepairStatus.ERROR -> {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText(
                        "来源修复失败：${repair.error ?: "未知错误"}",
                        color = ChatBarTheme.colors.destructive
                    )
                    if (needsRepair) {
                        CbButton(
                            "重试来源修复",
                            onStart,
                            modifier = Modifier.fillMaxWidth(),
                            variant = ButtonVariant.Outline
                        )
                    }
                }
            }
        }

        MemorySourceRepairStatus.PAUSED -> {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText("来源修复已暂停，受影响旧摘要仍不会注入。", style = ChatBarTheme.typography.label)
                    if (needsRepair) {
                        CbButton("继续来源修复", onStart, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }

        MemorySourceRepairStatus.IDLE -> if (needsRepair) {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText(
                        "历史消息已修改或删除。受影响旧摘要与HEAD已停止注入。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbButton("修复变更后的长期记忆", onStart, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
internal fun MemoryBackfillAction(
    state: LongTermMemoryUiState,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onAbort: () -> Unit
) {
    if (state.needsSourceRepair()) return
    val backfill = state.memoryState?.backfill
    val fullRegeneration = state.manualMaintenance == MemoryManualMaintenanceKind.FULL_REGENERATION ||
        state.memoryState?.fullRegenerationPending == true
    val blockedByDecision = state.memoryState?.pendingDecision != null
    val missingCount = state.backfillEstimate?.missingSourceTurns ?: 0
    val needsBackfill = missingCount > 0 || fullRegeneration
    val runtime = state.backfillProgress
    if (runtime != null || backfill?.status == MemoryBackfillStatus.RUNNING) {
        val waitingForArchive = runtime?.phase == MemoryBackfillPhase.WAITING_FOR_ARCHIVE
        val completedTurns = runtime?.completedSourceTurns
            ?: backfill?.completedSourceTurnIds?.size
            ?: 0
        val totalTurns = runtime?.totalSourceTurns
            ?: ((backfill?.completedSourceTurnIds?.size ?: 0) +
                (backfill?.pendingSourceTurnIds?.size ?: 0))
        val fraction = if (totalTurns == 0) {
            if (runtime?.phase == MemoryBackfillPhase.UPDATING_HEAD) 1f else 0f
        } else {
            runtime?.fraction ?: (completedTurns.toFloat() / totalTurns).coerceIn(0f, 1f)
        }
        val phaseText = when (runtime?.phase) {
            MemoryBackfillPhase.WAITING_FOR_ARCHIVE -> if (fullRegeneration) "完整重建已排队" else "补录已排队"
            MemoryBackfillPhase.PREPARING -> if (fullRegeneration) "正在准备完整重建" else "正在准备下一条近期流程"
            MemoryBackfillPhase.GENERATING_EPISODE ->
                "正在${if (fullRegeneration) "重建" else "生成"}${runtime.currentRangeLabel.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()}"
            MemoryBackfillPhase.CHECKING_SPACE -> "正在检查长期记忆空间"
            MemoryBackfillPhase.SAVING_EPISODE -> if (fullRegeneration) "正在保存重建结果" else "正在保存近期流程"
            MemoryBackfillPhase.UPDATING_HEAD -> if (fullRegeneration) "正在重建当前状态" else "正在生成当前状态"
            null -> if (fullRegeneration) "正在准备完整重建" else "正在准备补录"
        }
        CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
            Column(
                Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CbText(phaseText, style = ChatBarTheme.typography.label)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(ChatBarTheme.colors.border)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(6.dp)
                            .background(ChatBarTheme.colors.primary)
                    )
                }
                CbText(
                    if (waitingForArchive) {
                        "历史归档当前步骤完成后开始；聊天仍可使用"
                    } else if (totalTurns == 0) {
                        if (runtime?.phase == MemoryBackfillPhase.PREPARING) {
                            "正在读取待补录范围"
                        } else {
                            "近期流程无需补录"
                        }
                    } else {
                        "已${if (fullRegeneration) "重建" else "处理"} $completedTurns/$totalTurns 轮 · " +
                            "已生成 ${runtime?.completedEpisodes ?: backfill?.completedEpisodeCount ?: 0} 条近期流程"
                    },
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                if (runtime?.phase == MemoryBackfillPhase.GENERATING_EPISODE) {
                    CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
                        CbText(
                            runtime.streamingSummary.ifBlank { "模型正在生成摘要…" },
                            modifier = Modifier.padding(8.dp),
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                    }
                }
                if (!waitingForArchive) {
                    CbText(
                        "${if (fullRegeneration) "完整重建" else "补录"}期间聊天暂时不可用。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbButton(
                        "完成当前步骤后暂停",
                        onPause,
                        variant = ButtonVariant.Outline,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    } else if (backfill?.status == MemoryBackfillStatus.ERROR) {
        CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
            Column(
                Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CbText(
                    "${if (fullRegeneration) "完整重建" else "补录"}失败：${backfill.error ?: "未知错误"}",
                    color = ChatBarTheme.colors.destructive
                )
                if (needsBackfill && !blockedByDecision) {
                    CbButton(
                        if (fullRegeneration) "继续完整重建" else "重试补录",
                        onStart,
                        modifier = Modifier.fillMaxWidth(),
                        variant = ButtonVariant.Outline
                    )
                    if (fullRegeneration) {
                        CbButton(
                            "停止完整重建并保留已完成部分",
                            onAbort,
                            modifier = Modifier.fillMaxWidth(),
                            variant = ButtonVariant.Ghost
                        )
                    }
                }
            }
        }
    } else if (needsBackfill && !blockedByDecision) {
        CbButton(
            if (fullRegeneration) "继续完整重建" else "一键补录长期记忆",
            onStart,
            modifier = Modifier.fillMaxWidth()
        )
        if (fullRegeneration) {
            CbButton(
                "停止完整重建并保留已完成部分",
                onAbort,
                modifier = Modifier.fillMaxWidth(),
                variant = ButtonVariant.Ghost
            )
        }
    }
}

@Composable
internal fun MemoryTierCurrent(
    state: LongTermMemoryUiState,
    tier: MemoryTier,
    onJumpToSource: (String) -> Unit = {}
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (tier == MemoryTier.EPISODE) {
            state.nodes.filter { it.tier == MemoryTier.LEGACY_REFERENCE }.forEach { legacy ->
                MemoryReadOnlyCard(
                    "旧版记忆参考｜时间未知",
                    "不代表当前进展。补录完成前继续注入。\n\n${legacy.body}"
                )
            }
        }
        state.nodes.filter { it.tier == tier }.forEach { node ->
            MemoryReadOnlyCard(
                node.memoryRangeLabel(state),
                node.body
            )
            state.memoryState?.staleSourcesByNodeId?.get(node.id)?.let { sourceIds ->
                val labels = sourceIds.mapNotNull { sourceId ->
                    state.memoryState.timeline.firstOrNull { it.sourceTurnId == sourceId }
                        ?.let { "T${it.displayT}" }
                }
                CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CbText(
                            "来源已变化${labels.takeIf { it.isNotEmpty() }?.joinToString(prefix = "：") ?: ""}。旧正文已停止注入，请从维护菜单整体修复。",
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                        sourceIds.firstOrNull()?.let { sourceId ->
                            CbButton(
                                "跳转来源",
                                { onJumpToSource(sourceId) },
                                variant = ButtonVariant.Ghost,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MemoryHeadPage(
    state: LongTermMemoryUiState,
    onEditHead: (MemoryHead) -> Unit
) {
    val head = state.head ?: return
    if (!state.headPresent) {
        CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
            CbText(
                if (state.headInitializationPending) {
                    "当前状态将在第三轮对话开始时生成。"
                } else {
                    "当前状态正在等待后台维护生成；聊天可继续。"
                },
                modifier = Modifier.padding(12.dp),
                color = ChatBarTheme.colors.mutedForeground
            )
        }
        return
    }
    var headDraft by remember(head) { mutableStateOf(head) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CbText("HEAD｜截至 ${head.memoryThroughLabel(state)}", style = ChatBarTheme.typography.heading)
                CbField("位置") { CbInput(headDraft.location, { headDraft = headDraft.copy(location = it) }) }
                CbField("人物状态") { CbInput(headDraft.participants, { headDraft = headDraft.copy(participants = it) }, singleLine = false, minLines = 2) }
                CbField("关系") { CbInput(headDraft.relationships, { headDraft = headDraft.copy(relationships = it) }, singleLine = false, minLines = 2) }
                CbField("目标") { CbInput(headDraft.goals, { headDraft = headDraft.copy(goals = it) }, singleLine = false, minLines = 2) }
                CbField("未解决") { CbInput(headDraft.unresolved, { headDraft = headDraft.copy(unresolved = it) }, singleLine = false, minLines = 2) }
                CbField("世界状态") { CbInput(headDraft.worldState, { headDraft = headDraft.copy(worldState = it) }, singleLine = false, minLines = 2) }
            }
        }
        if (!head.stale && state.headMaintenanceState in setOf(
                MemoryHeadMaintenanceState.ROLL_FORWARD,
                MemoryHeadMaintenanceState.REBUILD
            )
        ) {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                CbText(
                    "后台正在追赶较新的剧情轮；当前聊天继续使用上方截至点的有效状态。",
                    modifier = Modifier.padding(10.dp),
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
        if (head.stale) {
            CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CbText(
                        "HEAD来源已变化。旧状态已停止注入，请从维护菜单整体修复；也可手工修改后保存。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
        }
        CbButton("保存当前状态", { onEditHead(headDraft) }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun MemoryTierEditor(
    state: LongTermMemoryUiState,
    tier: MemoryTier,
    onEditNode: (String, String) -> Unit,
    onRegenerateNode: suspend (String, (String) -> Unit) -> Result<String>,
    onOpenNodeEditor: (String, String, (String) -> Unit) -> Unit
) {
    val scope = rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        state.nodes.filter { it.tier == tier }.forEach { node ->
            var draft by remember(node.id, node.body) { mutableStateOf(node.body) }
            var regenerating by remember(node.id) { mutableStateOf(false) }
            var regenerationStatus by remember(node.id) { mutableStateOf<Pair<Boolean, String>?>(null) }
            val hasUnsavedChanges = draft != node.body
            CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText(node.memoryRangeLabel(state), style = ChatBarTheme.typography.heading)
                    CbText(
                        "AI会从原始聊天轮或直接子节点重新生成；当前错误正文不会作为依据。覆盖范围和来源关系不会改变。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbField(
                        label = "正文",
                        onFullscreenEdit = if (regenerating) null else {
                            {
                                onOpenNodeEditor(
                                    "${when (tier) {
                                        MemoryTier.EPISODE -> "近期流程"
                                        MemoryTier.ARC -> "事件总结"
                                        MemoryTier.ERA -> "故事进程"
                                        MemoryTier.LEGACY_REFERENCE -> "旧版记忆参考"
                                    }}正文",
                                    draft
                                ) { draft = it }
                            }
                        }
                    ) {
                        CbInput(
                            draft,
                            { draft = it },
                            enabled = !regenerating,
                            singleLine = false,
                            minLines = 4
                        )
                    }
                    CbText(
                        if (hasUnsavedChanges) {
                            "有未保存修改，离开此页面会丢失。"
                        } else {
                            "当前内容已保存到Checkpoint。"
                        },
                        color = if (hasUnsavedChanges) {
                            ChatBarTheme.colors.destructive
                        } else {
                            ChatBarTheme.colors.mutedForeground
                        },
                        style = ChatBarTheme.typography.label
                    )
                    regenerationStatus?.let { (failed, message) ->
                        CbText(
                            message,
                            color = if (failed) {
                                ChatBarTheme.colors.destructive
                            } else {
                                ChatBarTheme.colors.mutedForeground
                            },
                            style = ChatBarTheme.typography.caption
                        )
                    }
                    CbButton(
                        if (regenerating) "正在从原始依据重新生成…" else "AI重新生成此节点",
                        {
                            scope.launch {
                                val originalDraft = draft
                                regenerating = true
                                regenerationStatus = false to "AI正在流式生成候选；校验失败会自动重试。"
                                try {
                                    onRegenerateNode(node.id) { streamedSummary ->
                                        draft = streamedSummary
                                    }.fold(
                                        onSuccess = { candidate ->
                                            draft = candidate
                                            regenerationStatus = false to "AI候选已写入正文；确认后再保存Checkpoint。"
                                        },
                                        onFailure = { error ->
                                            draft = originalDraft
                                            regenerationStatus = true to
                                                (error.message ?: "AI重新生成失败")
                                        }
                                    )
                                } finally {
                                    regenerating = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !regenerating,
                        variant = ButtonVariant.Outline
                    )
                    CbButton(
                        if (hasUnsavedChanges) {
                            "保存修改到Checkpoint（未保存）"
                        } else {
                            "当前内容已保存到Checkpoint"
                        },
                        { onEditNode(node.id, draft) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !regenerating && hasUnsavedChanges && draft.isNotBlank(),
                        variant = if (hasUnsavedChanges) ButtonVariant.Default else ButtonVariant.Outline
                    )
                }
            }
        }
    }
}

@Composable
internal fun MemoryVersionHistory(
    state: LongTermMemoryUiState,
    tier: MemoryTier,
    onRestoreVersion: (String) -> Unit,
    onLoadMore: () -> Unit = {}
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(state.versionsByTier[tier].orEmpty(), key = { it.revision.id }) { version ->
            CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText(
                        "${version.revision.operation.memoryDisplayName()} · ${version.revision.author.memoryDisplayName()}",
                        style = ChatBarTheme.typography.heading
                    )
                    CbText(
                        "${formatRagTime(version.revision.createdAt)} · 模型 ${version.revision.modelId ?: "—"} · ${version.affectedRangeLabel}",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    version.diffs.forEach { diff ->
                        CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted) {
                            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                CbText(diff.label, style = ChatBarTheme.typography.label)
                                diff.before?.let { CbText("− $it", color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption) }
                                diff.after?.let { CbText("+ $it", color = ChatBarTheme.colors.foreground, style = ChatBarTheme.typography.caption) }
                            }
                        }
                    }
                    CbButton(
                        if (version.isCurrent) "当前Checkpoint" else "恢复此分页",
                        { onRestoreVersion(version.revision.id) },
                        variant = ButtonVariant.Outline,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !version.isCurrent
                    )
                    version.restoreBeforeRevisionId?.let { beforeRevisionId ->
                        CbButton(
                            "恢复到本次变化前",
                            { onRestoreVersion(beforeRevisionId) },
                            variant = ButtonVariant.Ghost,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
        if (state.historyHasMoreByTier[tier] == true) {
            item(key = "load-more-${tier.name}") {
                CbButton(
                    "加载更早Checkpoint",
                    onLoadMore,
                    variant = ButtonVariant.Outline,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun MemoryRevisionOperation.memoryDisplayName(): String = when (this) {
    MemoryRevisionOperation.MIGRATE -> "迁移"
    MemoryRevisionOperation.PURE_APPEND_SYNC -> "纯新增同步"
    MemoryRevisionOperation.COMPRESSION_SOURCE -> "压缩来源"
    MemoryRevisionOperation.COMPRESSION_TARGET -> "压缩结果"
    MemoryRevisionOperation.USER_EDIT -> "用户修改"
    MemoryRevisionOperation.PRE_RESTORE_CHECKPOINT -> "恢复前备份"
    MemoryRevisionOperation.RESTORE -> "恢复历史"
    MemoryRevisionOperation.LOAD_SAVE -> "载入存档"
    MemoryRevisionOperation.SOURCE_TURN_DELETE -> "删除来源整理"
    MemoryRevisionOperation.SOURCE_MUTATION_REPAIR -> "来源修复"
    MemoryRevisionOperation.DEBUG_REBUILD -> "Debug重新补录"
}

private fun MemoryAuthor.memoryDisplayName(): String = when (this) {
    MemoryAuthor.AI -> "AI"
    MemoryAuthor.USER -> "用户"
    MemoryAuthor.RESTORE -> "恢复操作"
    MemoryAuthor.MIGRATION -> "迁移"
}

private fun MemoryUpdateStatus.memoryDisplayName(): String = when (this) {
    MemoryUpdateStatus.IDLE -> "空闲"
    MemoryUpdateStatus.UPDATING -> "更新中"
    MemoryUpdateStatus.WAITING_FOR_NETWORK -> "等待网络"
    MemoryUpdateStatus.ERROR -> "失败"
    MemoryUpdateStatus.LIMIT_DECISION_REQUIRED -> "等待选择"
    MemoryUpdateStatus.PAUSED -> "已暂停"
}

private fun MemoryDecisionTier.memoryDisplayName(): String = when (this) {
    MemoryDecisionTier.EPISODE -> "近期流程 → 事件总结"
    MemoryDecisionTier.ARC -> "事件总结 → 故事进程"
    MemoryDecisionTier.ERA -> "故事进程再次压缩"
}

@Composable
private fun MemoryReadOnlyCard(title: String, content: String) {
    CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CbText(title, style = ChatBarTheme.typography.heading)
            CbText(content.ifBlank { "（空）" }, color = ChatBarTheme.colors.mutedForeground)
        }
    }
}

private fun MemoryNode.memoryRangeLabel(state: LongTermMemoryUiState): String {
    val range = state.memoryState?.timeline?.let { MemoryTimelinePolicy.range(this, it) }
    return if (range == null) "${tier.name}｜时间未知" else "${tier.name} T${range.startT}-T${range.endT}"
}

private fun MemoryHead.memoryThroughLabel(state: LongTermMemoryUiState): String {
    val id = throughSourceTurnId ?: return "T?"
    return state.memoryState?.timeline?.firstOrNull { it.sourceTurnId == id }
        ?.let { "T${it.displayT}" }
        ?: "T?"
}

@Composable
private fun SavesContent(
    slots: List<SaveSlotSummary>,
    name: String,
    onName: (String) -> Unit,
    description: String,
    onDescription: (String) -> Unit,
    imagePolicy: SaveSlotImagePolicy,
    onImagePolicy: (SaveSlotImagePolicy) -> Unit,
    includeAudio: Boolean,
    onIncludeAudio: (Boolean) -> Unit,
    status: String?,
    busy: Boolean,
    cancellable: Boolean,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onLoad: (SaveSlotSummary) -> Unit,
    onDelete: (SaveSlotSummary) -> Unit,
    onExport: (SaveSlotSummary) -> Unit,
    renderText: (String) -> String
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CbText("创建存档", style = ChatBarTheme.typography.heading)
                CbField("名称") { CbInput(name, onName, placeholder = "大战前夕") }
                CbField("备注") { CbInput(description, onDescription, placeholder = "可选") }
                CbField("图片") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CbChoiceChip(
                            "不保存",
                            imagePolicy == SaveSlotImagePolicy.NONE,
                            { if (!busy) onImagePolicy(SaveSlotImagePolicy.NONE) },
                            Modifier.weight(1f)
                        )
                        CbChoiceChip(
                            "压缩",
                            imagePolicy == SaveSlotImagePolicy.COMPRESSED,
                            { if (!busy) onImagePolicy(SaveSlotImagePolicy.COMPRESSED) },
                            Modifier.weight(1f)
                        )
                        CbChoiceChip(
                            "原图",
                            imagePolicy == SaveSlotImagePolicy.ORIGINAL,
                            { if (!busy) onImagePolicy(SaveSlotImagePolicy.ORIGINAL) },
                            Modifier.weight(1f)
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        CbText("保存生成语音", style = ChatBarTheme.typography.label)
                        CbText(
                            "图片默认不保存；消息中的图片位置仍会保留。",
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                    }
                    CbSwitch(includeAudio, onIncludeAudio, enabled = !busy)
                }
                status?.let {
                    CbText(it, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton("创建", onCreate, enabled = name.isNotBlank() && !busy)
                    CbButton("导入存档", onImport, variant = ButtonVariant.Outline, enabled = !busy)
                    if (busy && cancellable) {
                        CbButton("取消", onCancel, variant = ButtonVariant.Ghost)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (slots.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CbText("暂无存档", color = ChatBarTheme.colors.mutedForeground)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(slots, key = { it.id }) { slot ->
                    SaveSlotItem(
                        slot = slot,
                        enabled = !busy,
                        onLoad = { onLoad(slot) },
                        onExport = { onExport(slot) },
                        onDelete = { onDelete(slot) },
                        renderText = renderText
                    )
                }
            }
        }
    }
}

@Composable
private fun RagMemoryContent(
    chunks: List<VectorChunk>,
    status: String?,
    busy: Boolean,
    onRefresh: () -> Unit,
    onRebuildLegacy: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (VectorChunk) -> Unit,
    onDelete: (VectorChunk) -> Unit
) {
    val legacyCount = chunks.count(ChatMemoryIndexPolicy::needsAutomaticRebuild)
    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp)
            .windowInsetsPadding(WindowInsets.navigationBars),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CbText("当前会话 · ${chunks.size} 块", style = ChatBarTheme.typography.heading)
                CbText(
                    "展示当前会话 CHAT_MEMORY；待更新自动记忆重建前不会参与检索。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            CbIconButton(AppIcons.Refresh, "刷新", onRefresh, enabled = !busy)
            CbIconButton(AppIcons.Add, "新建 RAG 块", onCreate, tint = ChatBarTheme.colors.primary, enabled = !busy)
        }
        status?.let {
            CbText(it, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
        }
        if (legacyCount > 0) {
            CbSurface(
                Modifier.fillMaxWidth(),
                color = ChatBarTheme.colors.muted,
                border = BorderStroke(1.dp, ChatBarTheme.colors.border)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CbText(
                        "发现 $legacyCount 个旧版自动块。重建会按完整T轮次边界重新索引已滑出上下文的原始对话，超过600字的轮次会拆成300–400字左右的卡片，并补上旧版遗漏的T；手动块不受影响。",
                        modifier = Modifier.weight(1f),
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbButton("重建RAG索引", onRebuildLegacy, variant = ButtonVariant.Outline, enabled = !busy)
                }
            }
        }
        if (chunks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CbText("暂无 RAG 检索块", color = ChatBarTheme.colors.mutedForeground)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(chunks, key = { it.id }) { chunk ->
                    RagMemoryChunkCard(
                        chunk = chunk,
                        enabled = !busy,
                        onEdit = { onEdit(chunk) },
                        onDelete = { onDelete(chunk) }
                    )
                }
            }
        }
    }
}

@Composable
private fun RagMemoryChunkCard(
    chunk: VectorChunk,
    enabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val mode = when (chunk.metadata["indexMode"]) {
        "manual" -> "手动"
        "message_pair" -> "旧版用户—助手消息组"
        "memory_node" -> "旧版长期记忆耦合块"
        "timeline_turn" -> "原始 T 轮次"
        "single_message" -> "旧版单消息记忆"
        "single_message_contextual" -> "旧版上下文记忆"
        else -> chunk.metadata["indexMode"] ?: "旧版"
    }
    val metadataText = chunk.metadata.toSortedMap().entries
        .joinToString("\n") { (key, value) -> "$key = $value" }
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.card,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    CbText(mode, style = ChatBarTheme.typography.label)
                    CbText(
                        "${chunk.content.length} 字符 · ${chunk.embedding.size} 维 · ${formatRagTime(chunk.createdAt)}",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
                CbIconButton(AppIcons.Edit, "编辑 RAG 块", onEdit, enabled = enabled)
                CbIconButton(AppIcons.Delete, "删除 RAG 块", onDelete, tint = ChatBarTheme.colors.destructive, enabled = enabled)
            }
            CbDivider()
            CbText(chunk.content)
            CbDivider()
            CbText("ID: ${chunk.id}", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            chunk.messageId?.let {
                CbText("消息 ID: $it", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            }
            if (metadataText.isNotBlank()) {
                CbText(metadataText, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            }
        }
    }
}

@Composable
fun SaveSlotItem(
    slot: SaveSlotSummary,
    enabled: Boolean = true,
    onLoad: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    renderText: (String) -> String = { it }
) {
    CbSurface(Modifier.fillMaxWidth(), color = ChatBarTheme.colors.muted, border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CbText(renderText(slot.name), style = ChatBarTheme.typography.heading)
                slot.description?.takeIf(String::isNotBlank)?.let {
                    CbText(renderText(it), color = ChatBarTheme.colors.mutedForeground)
                }
                CbText(
                    "${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(slot.createdAt))} . ${slot.messageCount} 条消息",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                CbText(
                    "图片：${slot.imagePolicy.displayLabel()}（${slot.imageCount}） · 语音：${if (slot.includeAudio) "保存 ${slot.audioCount}" else "不保存"}",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            CbIconButton(AppIcons.Restore, "读档", onLoad, tint = ChatBarTheme.colors.primary, enabled = enabled)
            CbIconButton(AppIcons.Export, "导出存档", onExport, tint = ChatBarTheme.colors.primary, enabled = enabled)
            CbIconButton(AppIcons.Delete, "删除", onDelete, tint = ChatBarTheme.colors.destructive, enabled = enabled)
        }
    }
}

private fun SaveSlotImagePolicy.displayLabel(): String = when (this) {
    SaveSlotImagePolicy.NONE -> "不保存"
    SaveSlotImagePolicy.COMPRESSED -> "压缩"
    SaveSlotImagePolicy.ORIGINAL -> "原图"
}

private data class RagChunkEditor(val chunkId: String?, val content: String)

private fun formatRagTime(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private fun safeArchiveFileName(value: String): String =
    value.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "chat-save-slot" }
