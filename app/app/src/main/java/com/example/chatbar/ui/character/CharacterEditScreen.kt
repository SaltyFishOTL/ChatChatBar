package com.example.chatbar.ui.character

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

import com.example.chatbar.domain.chat.AiStreamProgress
import com.example.chatbar.ui.components.NovelAiGuidanceSlider
import com.example.chatbar.ui.components.NovelAiCfgRescaleSlider
import com.example.chatbar.ui.components.AiStreamProgressPanel
import com.example.chatbar.ui.components.NovelAiTagInput
import com.example.chatbar.ui.components.NovelAiTagAssistanceBar
import com.example.chatbar.ui.components.NovelAiFullscreenTagEditor
import androidx.compose.ui.text.input.TextFieldValue

import com.example.chatbar.ui.kit.AppIcons
import com.example.chatbar.ChatBarApp
import com.example.chatbar.ui.kit.CbSlider

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.chatbar.data.local.entity.CharacterResearchSourceMode
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.data.local.entity.CharacterEditMode
import com.example.chatbar.data.local.entity.DocumentInfo
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.WorldBookEntry
import com.example.chatbar.data.local.entity.WorldBookPosition
import com.example.chatbar.domain.card.CharacterAutoFillDraft
import com.example.chatbar.domain.card.CharacterSectionImportPolicy
import com.example.chatbar.domain.card.copyText
import com.example.chatbar.domain.card.CharacterAutoFillService
import com.example.chatbar.domain.card.CharacterSectionSelection
import com.example.chatbar.domain.card.CharacterTextSection
import com.example.chatbar.domain.draft.CharacterOpenModalKind
import com.example.chatbar.domain.draft.CharacterOpenModalState
import com.example.chatbar.domain.image.ImageCropFractionRect
import com.example.chatbar.domain.image.ImageCropOffset
import com.example.chatbar.domain.image.ImageCropSize
import com.example.chatbar.domain.image.NovelAiStyleCatalogLoadResult
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiStyleModelFilter
import com.example.chatbar.domain.image.NovelAiStylePreset
import com.example.chatbar.domain.image.clampCropOffset
import com.example.chatbar.domain.image.coverDisplaySize
import com.example.chatbar.domain.image.imageCropFractionRect
import com.example.chatbar.domain.search.CharacterReferenceDocument
import com.example.chatbar.domain.search.CharacterResearchOptions
import com.example.chatbar.domain.search.ManualResearchUrlValidation
import com.example.chatbar.domain.search.ResearchDebugSnapshot
import com.example.chatbar.domain.search.usesManualUrls
import com.example.chatbar.domain.search.validateManualResearchUrls
import com.example.chatbar.domain.voice.FishAudioLibrary
import com.example.chatbar.domain.voice.FishAudioModel
import com.example.chatbar.domain.voice.FishAudioModelQuery
import com.example.chatbar.domain.voice.FishAudioModelSort
import com.example.chatbar.ui.components.saveImageToGallery
import com.example.chatbar.ui.home.CharacterAvatar
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.ButtonSize
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbCheckbox
import com.example.chatbar.ui.kit.CbChoiceChip
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbField
import com.example.chatbar.ui.kit.CbFullscreenTextArea
import com.example.chatbar.ui.kit.CbIcon
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbNumberInput
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbProgress
import com.example.chatbar.ui.kit.CbScaffold
import com.example.chatbar.ui.kit.CbSelect
import com.example.chatbar.ui.kit.CbSpinner
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbSwitch
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarTheme
import com.example.chatbar.ui.kit.ChatBarShape
import com.example.chatbar.ui.kit.FullscreenTextEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import com.example.chatbar.ui.components.ImagePreviewDialog
import java.util.Date
import java.util.Locale

private data class PendingImagePick(
    val cropTarget: CharacterImageCropTarget?,
    val onImage: (String) -> Unit
)

@Composable
private fun CharacterResourcePicker(
    title: String,
    options: List<Pair<String, String>>,
    selectedIds: Set<String>,
    multiple: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val visibleOptions = options.filter { (id, name) ->
        id.isEmpty() || name.contains(query.trim(), ignoreCase = true)
    }
    CbDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirm = { CbButton("完成", onDismiss) }
    ) {
        CbInput(value = query, onValueChange = { query = it }, placeholder = "搜索名称", modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (visibleOptions.isEmpty()) {
                item { CbText(if (options.isEmpty()) "暂无可选内容" else "没有匹配结果", color = ChatBarTheme.colors.mutedForeground) }
            }
            items(visibleOptions, key = { it.first }) { (id, name) ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(
                            selected = id in selectedIds,
                            role = if (multiple) Role.Checkbox else Role.RadioButton,
                            onClick = { onSelect(id) }
                        )
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CbText(if (id in selectedIds) "✓" else "○", color = ChatBarTheme.colors.primary)
                    CbText(name, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private data class DefaultNovelAiImageModelOption(
    val model: NovelAiImageModel?,
    val label: String
)

private data class PendingImageCrop(
    val uri: Uri,
    val target: CharacterImageCropTarget,
    val keepAsCoverCandidate: Boolean = false,
    val onImage: (String) -> Unit
)

private enum class CharacterImageCropTarget(
    val title: String,
    val aspectRatio: Float,
    val outputWidth: Int,
    val outputHeight: Int,
    val circular: Boolean
) {
    Avatar("裁剪头像", 1f, 512, 512, true),
    Background("裁剪聊天背景", 9f / 16f, 1080, 1920, false)
}

private sealed class PendingCoverImageGeneration {
    object Current : PendingCoverImageGeneration()
    object AutoFill : PendingCoverImageGeneration()
    object Rewrite : PendingCoverImageGeneration()
}

@Composable
fun CharacterEditScreen(
    characterId: String?,
    draftId: String = "",
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CharacterEditViewModel = viewModel(
        key = characterId?.let { "edit:$it" } ?: "new:${draftId.ifBlank { "default" }}",
        factory = CharacterEditViewModelFactory(characterId, draftId)
    )
) {
    val isSaving by viewModel.isSaving.collectAsState()
    val card by viewModel.characterCard.collectAsState()
    val indexingStatus by viewModel.indexingStatus.collectAsState()
    val autoFillState by viewModel.autoFillState.collectAsState()
    val rewriteState by viewModel.rewriteState.collectAsState()
    val coverImageState by viewModel.coverImageState.collectAsState()
    val avatarImageState by viewModel.avatarImageState.collectAsState()
    val appearanceImageState by viewModel.appearanceImageState.collectAsState()
    val fishAudioConfigured by viewModel.fishAudioConfigured.collectAsState()
    val voicePickerState by viewModel.voicePickerState.collectAsState()
    val autoFillModels by viewModel.autoFillModels.collectAsState()
    val novelAiStyleCatalog by viewModel.novelAiStyleCatalog.collectAsState()
    val autoFillDefaultModelId by viewModel.autoFillDefaultModelId.collectAsState()
    val autoFillResearchSourceMode by viewModel.autoFillResearchSourceMode.collectAsState()
    val rewriteResearchSourceMode by viewModel.rewriteResearchSourceMode.collectAsState()
    val availableWorldBooks by viewModel.availableWorldBooks.collectAsState()
    val availableFormatCards by viewModel.availableFormatCards.collectAsState()
    val availableCharacterCards by viewModel.availableCharacterCards.collectAsState()
    val context = LocalContext.current

    var editCharacter by remember { mutableStateOf<CharacterInfo?>(null) }
    var characterDialogDraft by remember { mutableStateOf<CharacterInfo?>(null) }
    val characterDialogScroll = remember(characterDialogDraft?.id) { ScrollState(0) }
    var showCharacterDialog by remember { mutableStateOf(false) }
    var showAutoFillDialog by remember { mutableStateOf(false) }
    var showRewriteDialog by remember { mutableStateOf(false) }
    var showDocumentDialog by remember { mutableStateOf(false) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var deleteCharacter by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var deleteDocument by remember { mutableStateOf<DocumentInfo?>(null) }
    var confirmClearDocuments by remember { mutableStateOf(false) }
    var pendingImagePick by remember { mutableStateOf<PendingImagePick?>(null) }
    var pendingReferenceImagesPick by remember {
        mutableStateOf<((Result<List<String>>) -> Unit)?>(null)
    }
    var pendingReferenceDocumentPick by remember {
        mutableStateOf<((Result<CharacterReferenceDocument>) -> Unit)?>(null)
    }
    var pendingImageCrop by remember { mutableStateOf<PendingImageCrop?>(null) }
    var pendingEditMode by remember { mutableStateOf<CharacterEditMode?>(null) }
    var confirmSplitCharacterInfo by remember { mutableStateOf(false) }
    var confirmConvertToFreeform by remember { mutableStateOf(false) }
    var fullscreenField by remember { mutableStateOf<Pair<String, String>?>(null) }
    var fullscreenOnChange by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var charDlgFullscreen by remember { mutableStateOf<Triple<String, String, (String) -> Unit>?>(null) }
    var editDocument by remember { mutableStateOf<DocumentInfo?>(null) }
    var editDocName by remember { mutableStateOf("") }
    var editDocContent by remember { mutableStateOf("") }
    var editWorldBookEntryIndex by remember { mutableStateOf<Int?>(null) }
    var deleteWorldBookEntryIndex by remember { mutableStateOf<Int?>(null) }
    var showWorldBookEntryDialog by remember { mutableStateOf(false) }
    var pendingCoverImageGeneration by remember { mutableStateOf<PendingCoverImageGeneration?>(null) }
    var showExitDialog by remember { mutableStateOf(false) }
    var showCharacterImportDialog by remember { mutableStateOf(false) }
    var showFormatPicker by remember { mutableStateOf(false) }
    var showWorldBookPicker by remember { mutableStateOf(false) }

    fun cropCoverAvatar(path: String) {
        pendingImageCrop = PendingImageCrop(
            Uri.fromFile(java.io.File(path)),
            CharacterImageCropTarget.Avatar,
            keepAsCoverCandidate = true
        ) { croppedPath -> viewModel.setCoverCandidateAvatar(path, croppedPath) }
    }

    fun requestExit() {
        viewModel.requestExit(onUnsavedChanges = { showExitDialog = true }, onDone = onBack)
    }

    BackHandler {
        requestExit()
    }

    LaunchedEffect(viewModel.restoredOpenModalState) {
        val state = viewModel.restoredOpenModalState ?: return@LaunchedEffect
        when (state.kind) {
            CharacterOpenModalKind.CHARACTER -> {
                editCharacter = state.character?.let { draft ->
                    viewModel.charactersList.firstOrNull { it.id == draft.id }
                }
                characterDialogDraft = state.character
                showCharacterDialog = state.character != null
            }
            CharacterOpenModalKind.NEW_DOCUMENT -> {
                editDocName = state.documentName
                editDocContent = state.documentContent
                showDocumentDialog = true
            }
            CharacterOpenModalKind.EDIT_DOCUMENT -> {
                val doc = state.documentId?.let { id -> viewModel.documentsList.firstOrNull { it.id == id } }
                if (doc != null) {
                    editDocument = doc
                    editDocName = state.documentName
                    editDocContent = state.documentContent
                }
            }
        }
        viewModel.consumeRestoredOpenModalState()
    }

    LaunchedEffect(viewModel) {
        var readySeen = false
        snapshotFlow { characterDraftSnapshot(viewModel) }.collect {
            if (!viewModel.draftReady) return@collect
            if (!readySeen) {
                readySeen = true
                return@collect
            }
            viewModel.scheduleDraftSave()
        }
    }

    LaunchedEffect(indexingStatus) {
        indexingStatus?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val pick = pendingImagePick
        pendingImagePick = null
        if (uri != null && pick != null) {
            val target = pick.cropTarget
            if (target == null) {
                viewModel.copyUriToLocalFile(uri, pick.onImage)
            } else {
                pendingImageCrop = PendingImageCrop(uri, target, onImage = pick.onImage)
            }
        }
    }
    val backgroundsPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        viewModel.addChatBackgroundImages(uris)
    }
    val referenceImagesPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        val callback = pendingReferenceImagesPick
        pendingReferenceImagesPick = null
        if (callback != null) viewModel.copyReferenceImages(uris, callback)
    }
    val directoryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let(viewModel::importDocumentsFromFolder)
    }
    val referenceDocumentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val callback = pendingReferenceDocumentPick
        pendingReferenceDocumentPick = null
        if (uri != null && callback != null) {
            viewModel.readReferenceDocument(uri, callback)
        }
    }
    fun pickImage(callback: (String) -> Unit) {
        pendingImagePick = PendingImagePick(null, callback)
        imagePicker.launch("image/*")
    }
    fun pickCroppedImage(target: CharacterImageCropTarget, callback: (String) -> Unit) {
        pendingImagePick = PendingImagePick(target, callback)
        imagePicker.launch("image/*")
    }
    fun pickReferenceDocument(callback: (Result<CharacterReferenceDocument>) -> Unit) {
        pendingReferenceDocumentPick = callback
        referenceDocumentPicker.launch(
            arrayOf("text/*", "application/json", "application/octet-stream")
        )
    }
    fun openAutoFillDialog() {
        if (viewModel.editMode == CharacterEditMode.STRUCTURED) {
            showAutoFillDialog = true
        } else {
            Toast.makeText(context, "AI 自动填充仅支持分段模式", Toast.LENGTH_SHORT).show()
        }
    }
    fun openRewriteDialog() {
        showRewriteDialog = true
    }
    fun convertStructuredToFreeform() {
        if (viewModel.convertStructuredToFreeform()) {
            Toast.makeText(context, "已转换为自由模式", Toast.LENGTH_SHORT).show()
        }
    }

    CbScaffold(
        modifier = modifier,
        topBar = {
            CbTopBar(
                title = if (characterId == null) "新建角色卡" else "编辑角色卡",
                statusBarInset = true,
                navigation = { CbIconButton(AppIcons.ArrowBack, "返回", ::requestExit) },
                actions = {
                    CbIconButton(
                        AppIcons.Star,
                        "AI 自动填充",
                        { openAutoFillDialog() },
                        enabled = !isSaving,
                        tint = ChatBarTheme.colors.primary
                    )
                    CbIconButton(
                        AppIcons.Edit,
                        "AI 自动改写",
                        { openRewriteDialog() },
                        enabled = !isSaving,
                        tint = ChatBarTheme.colors.primary
                    )
                    CbIconButton(
                        AppIcons.Save,
                        "保存",
                        {
                            val errors = viewModel.validateForSave()
                            if (errors.isEmpty()) viewModel.saveCharacterCard(onBack) else validationErrors = errors
                        },
                        enabled = !isSaving,
                        tint = ChatBarTheme.colors.primary,
                        dirty = viewModel.hasLocalChanges
                    )
                }
            )
        }
    ) { bottomInset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ChatBarTheme.colors.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionTitle("角色卡信息")
            viewModel.draftSavedAt?.let { savedAt ->
                CbText(
                    "草稿已保存 ${formatDraftSavedAt(savedAt)}",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton(
                        if (viewModel.editMode == CharacterEditMode.STRUCTURED) "AI 自动填充" else "AI 自动填充（仅分段模式）",
                        { openAutoFillDialog() },
                        modifier = Modifier.weight(1f),
                        enabled = !isSaving && viewModel.editMode == CharacterEditMode.STRUCTURED,
                        variant = if (viewModel.editMode == CharacterEditMode.STRUCTURED) ButtonVariant.Default else ButtonVariant.Outline
                    )
                    CbButton(
                        "AI 自动改写",
                        { openRewriteDialog() },
                        modifier = Modifier.weight(1f),
                        enabled = !isSaving,
                        variant = ButtonVariant.Secondary
                    )
                }
                CbButton(
                    "AI设计封面",
                    { pendingCoverImageGeneration = PendingCoverImageGeneration.Current },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSaving && !coverImageState.isGenerating,
                    variant = ButtonVariant.Outline
                )
            }
            CoverImagePreview(
                state = coverImageState,
                title = "当前封面候选",
                onCancel = viewModel::cancelCoverImageGeneration,
                onApply = viewModel::applyCurrentCoverImageCandidate,
                onDiscard = viewModel::clearCurrentCoverImageCandidate,
                onCropAvatar = ::cropCoverAvatar
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(64.dp).clickable {
                        pickCroppedImage(CharacterImageCropTarget.Avatar) { viewModel.avatar = it }
                    },
                    contentAlignment = Alignment.Center
                ) {
                    CharacterAvatar(viewModel.avatar, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.Black.copy(alpha = 0.28f)), contentAlignment = Alignment.Center) {
                        CbIcon(AppIcons.PhotoCamera, "更换头像", Modifier.size(18.dp), Color.White)
                    }
                }
                Spacer(Modifier.width(16.dp))
                CbField(
                    "角色卡名称",
                    Modifier.weight(1f),
                    description = "用于角色卡列表与管理显示；Bot 名称留空时也用于占位符替换。"
                ) {
                    CbInput(viewModel.name, { viewModel.name = it }, placeholder = "例如：西幻冒险小队")
                }
            }
            CbField(
                "Bot 名称",
                description = "留空时使用角色卡名称；填写后所有 ${'$'}botname 及兼容别名均替换为此内容。",
                onFullscreenEdit = {
                    fullscreenField = "Bot 名称" to viewModel.botName
                    fullscreenOnChange = { viewModel.botName = it }
                }
            ) {
                CbInput(
                    viewModel.botName,
                    { viewModel.botName = it },
                    placeholder = "留空则使用角色卡名称"
                )
            }
            CbField("起始台词", description = "创建新会话时由角色发送。", onFullscreenEdit = {
                fullscreenField = "起始台词" to viewModel.greeting; fullscreenOnChange = { viewModel.greeting = it }
            }) {
                CbInput(viewModel.greeting, { viewModel.greeting = it }, placeholder = "输入开场白…", singleLine = false, minLines = 2)
            }
            CbField("聊天背景图库", description = "可以保存多张图片；默认背景用于新会话，每个会话也可单独选择。") {
                com.example.chatbar.ui.components.ChatBackgroundGallery(
                    (listOfNotNull(viewModel.chatBackground) + viewModel.chatBackgroundImages).distinct(),
                    viewModel.chatBackground, viewModel::setDefaultChatBackground,
                    viewModel::removeChatBackground, enabled = !isSaving
                )
                CbButton("添加背景图片", { backgroundsPicker.launch("image/*") }, enabled = !isSaving, variant = ButtonVariant.Outline)
            }
            CbField("默认聊天背景") {
                ImagePickerPanel(
                    imagePath = viewModel.chatBackground,
                    height = 112.dp,
                    onPick = {
                        pickCroppedImage(CharacterImageCropTarget.Background, viewModel::setDefaultChatBackground)
                    },
                    onClear = { viewModel.chatBackground = null },
                    onDownload = {
                        viewModel.chatBackground?.let { path ->
                            saveImageToGallery(context, path)
                        }
                    }
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    CbText("启用朋友圈", style = ChatBarTheme.typography.label)
                    CbText(
                        "默认关闭；开启后全局朋友圈会为此角色预排动态。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
                CbSwitch(viewModel.momentsEnabled, { viewModel.momentsEnabled = it })
            }
            CharacterAlternateGreetingsEditor(
                greetings = viewModel.alternateGreetings,
                onChange = { viewModel.alternateGreetings = it },
                onFullscreenEdit = { index, value ->
                    // Do not apply a fullscreen draft to a changed or reordered source list.
                    val expected = viewModel.alternateGreetings
                    fullscreenField = "备用开场 ${index + 1}" to value
                    fullscreenOnChange = { next ->
                        if (viewModel.alternateGreetings == expected) {
                            viewModel.alternateGreetings = expected.toMutableList().also { it[index] = next }
                        }
                    }
                }
            )
            CbField("对话示例", modifier = Modifier.testTag("character-dialogue-examples"),
                description = "作为人物对话示例加入模型输入；留空不添加示例，不替换系统提示词。", onFullscreenEdit = {
                fullscreenField = "对话示例" to viewModel.mesExample
                fullscreenOnChange = { viewModel.mesExample = it }
            }) {
                CbInput(viewModel.mesExample, { viewModel.mesExample = it }, singleLine = false, minLines = 4)
            }
            CbField("基本设定", description = "世界观、扮演要求等共同设定；两种编辑模式均会生效。", onFullscreenEdit = {
                fullscreenField = "基本设定" to viewModel.basicSetting; fullscreenOnChange = { viewModel.basicSetting = it }
            }) {
                CbInput(
                    viewModel.basicSetting,
                    { viewModel.basicSetting = it },
                    placeholder = "输入不属于具体人物字段的设定…",
                    singleLine = false,
                    minLines = 4
                )
            }
            CbField(
                "NovelAI 默认风格提示词",
                description = "英文标签或自然语言。会固定加入每次生图的基础 Prompt；自由模式可在此直接写角色提示词。",
                onFullscreenEdit = {
                    fullscreenField = "NovelAI 默认风格提示词" to viewModel.defaultImagePrompt
                    fullscreenOnChange = viewModel::updateDefaultImagePrompt
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovelAiStylePresetGallery(
                        catalog = novelAiStyleCatalog,
                        currentPrompt = viewModel.defaultImagePrompt,
                        onApply = viewModel::applyNovelAiStylePreset
                    )
                    viewModel.defaultImagePromptUndo?.let { undo ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CbText(
                                "已填充 ${undo.displayName} · 已应用${
                                    if (undo.appliedCustomNegativePrompt) "专用负面词" else "默认负面词"
                                }",
                                color = ChatBarTheme.colors.mutedForeground,
                                style = ChatBarTheme.typography.caption
                            )
                            CbButton(
                                "撤销",
                                viewModel::undoNovelAiStylePreset,
                                variant = ButtonVariant.Ghost,
                                size = ButtonSize.Sm
                            )
                        }
                    }
                    CbInput(
                        viewModel.defaultImagePrompt,
                        viewModel::updateDefaultImagePrompt,
                        placeholder = "例如：anime screencap, cinematic lighting, detailed background",
                        singleLine = false,
                        minLines = 3
                    )
                }
            }
            var imageAdvancedExpanded by remember { mutableStateOf(false) }
            CbButton(if (imageAdvancedExpanded) "收起高级设置" else "高级设置", { imageAdvancedExpanded = !imageAdvancedExpanded }, variant = ButtonVariant.Ghost)
            if (imageAdvancedExpanded) {
            CbField(
                "默认 NAI 模型",
                description = "朋友圈、聊天与生图工作室未单独指定模型时使用；留空则跟随全局系统配置。"
            ) {
                val options = listOf(DefaultNovelAiImageModelOption(null, "跟随全局")) +
                    NovelAiImageModel.entries.map { model ->
                        DefaultNovelAiImageModelOption(model, model.displayName)
                    }
                CbSelect(
                    value = options.first { it.model == viewModel.defaultNovelAiImageModel },
                    options = options,
                    optionLabel = DefaultNovelAiImageModelOption::label,
                    onValueChange = { viewModel.defaultNovelAiImageModel = it.model }
                )
            }
                val imageModel = viewModel.defaultNovelAiImageModel ?: ChatBarApp.instance.settingsRepository.currentAppSettings.novelAiImageModel
                val imageSettings = viewModel.defaultImageGenerationSettings ?: com.example.chatbar.domain.image.NovelAiCharacterImageSettings()
                CbButton("使用 NovelAI 默认采样参数", {
                    viewModel.defaultImageGenerationSettings = imageSettings.withDefaultSampling(imageModel)
                }, variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
                val effectiveImageSettings = imageSettings.applyTo(com.example.chatbar.domain.image.NovelAiGenerationSettings(model = imageModel))
                if (imageModel == NovelAiImageModel.V5_FULL) {
                    CbField("Effort", description = "Medium 固定 14 Steps、Euler Ancestral、Heavy 负面词与 Rescale 0。自定义值保留，切回 High 后生效。") {
                        CbSelect(imageSettings.effort, com.example.chatbar.domain.image.NovelAiEffort.entries.toList(), { it.displayName }, {
                            viewModel.defaultImageGenerationSettings = imageSettings.copy(effort = it)
                        })
                    }
                    CbField("透明背景", description = "让图片使用透明背景，仅 V5 支持。") {
                        CbSwitch(imageSettings.transparentBackground, {
                            viewModel.defaultImageGenerationSettings = imageSettings.copy(transparentBackground = it)
                        })
                    }
                }
                CbField("Sampler") {
                    com.example.chatbar.ui.components.NovelAiSamplerSelect(effectiveImageSettings) { sampler ->
                        viewModel.defaultImageGenerationSettings = imageSettings.copy(sampler = sampler)
                    }
                }
                CbField("Steps · ${effectiveImageSettings.effectiveSteps}") {
                    CbSlider(effectiveImageSettings.effectiveSteps.toFloat(), { viewModel.defaultImageGenerationSettings = imageSettings.copy(steps = it.toInt()) }, valueRange = 1f..50f, steps = 48, enabled = !effectiveImageSettings.isMediumEffort)
                }
                CbField("CFG · ${"%.1f".format(imageSettings.guidance)}") {
                    NovelAiGuidanceSlider(imageSettings.guidance, { viewModel.defaultImageGenerationSettings = imageSettings.copy(guidance = it) })
                }
                CbField("CFG Rescale · ${"%.2f".format(effectiveImageSettings.effectiveCfgRescale)}") {
                    NovelAiCfgRescaleSlider(effectiveImageSettings.effectiveCfgRescale, { viewModel.defaultImageGenerationSettings = imageSettings.copy(cfgRescale = it) }, enabled = !effectiveImageSettings.isMediumEffort)
                }
                if (imageModel.supportsVarietyPlus) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CbText("V+ · Variety+", Modifier.weight(1f))
                        CbSwitch(imageSettings.varietyPlus, { viewModel.defaultImageGenerationSettings = imageSettings.copy(varietyPlus = it) })
                    }
                }
                if (viewModel.defaultImageGenerationSettings != null) {
                    CbButton("恢复默认生图参数", { viewModel.defaultImageGenerationSettings = null }, variant = ButtonVariant.Ghost)
                }
            }
            CbField(
                "NovelAI 默认负面提示词",
                description = "用于排除质量问题、文字、水印等不想出现的标签。",
                onFullscreenEdit = {
                    fullscreenField = "NovelAI 默认负面提示词" to viewModel.defaultImageNegativePrompt; fullscreenOnChange = { viewModel.defaultImageNegativePrompt = it }
                }
            ) {
                CbInput(
                    viewModel.defaultImageNegativePrompt,
                    { viewModel.defaultImageNegativePrompt = it },
                    placeholder = "例如：low quality, watermark, logo, bad anatomy",
                    singleLine = false,
                    minLines = 3
                )
            }

            CbDivider()
            SectionTitle("人物编辑模式")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CbButton(
                    "分段模式",
                    { pendingEditMode = CharacterEditMode.STRUCTURED },
                    variant = if (viewModel.editMode == CharacterEditMode.STRUCTURED) ButtonVariant.Default else ButtonVariant.Outline
                )
                CbButton(
                    "自由模式",
                    { pendingEditMode = CharacterEditMode.FREEFORM },
                    variant = if (viewModel.editMode == CharacterEditMode.FREEFORM) ButtonVariant.Default else ButtonVariant.Outline
                )
            }
            if (viewModel.editMode == CharacterEditMode.STRUCTURED) {
                val changeMergeMode: (Boolean) -> Unit = { enabled ->
                    if (!enabled && viewModel.charactersList.any { it.unifiedInfo.isNotBlank() }) {
                        confirmSplitCharacterInfo = true
                    } else {
                        viewModel.updateMergeCharacterInfo(enabled)
                    }
                }
                CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(viewModel.mergeCharacterInfo, role = Role.Switch, onValueChange = changeMergeMode)
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            CbText("合并人物信息", style = ChatBarTheme.typography.label)
                            CbText(
                                "将每位人物的简介、外貌、服装、能力、习惯、背景等合并为单个【角色信息】栏位，保留头像、识图、音色与生图提示词。",
                                style = ChatBarTheme.typography.caption,
                                color = ChatBarTheme.colors.mutedForeground
                            )
                        }
                        CbSwitch(viewModel.mergeCharacterInfo, onCheckedChange = null)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CbButton(
                        "导入其他角色卡角色",
                        { showCharacterImportDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = availableCharacterCards.isNotEmpty(),
                        variant = ButtonVariant.Outline
                    )
                    if (availableCharacterCards.isEmpty()) {
                        CbText(
                            "暂无其他可导入的分段角色卡。",
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                    }
                    CbButton(
                        "一键转换自由模式",
                        {
                            if (viewModel.freeformCharacterText.isBlank()) {
                                convertStructuredToFreeform()
                            } else {
                                confirmConvertToFreeform = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = viewModel.canConvertStructuredToFreeform,
                        variant = ButtonVariant.Outline
                    )
                    CbText(
                        if (viewModel.mergeCharacterInfo) "按人物名称和角色信息整理为自由文本；原分段数据继续保留。"
                        else "按姓名、简介、外貌等字段整理为清晰自由文本；原分段数据继续保留。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("人物设定 (${viewModel.charactersList.size})")
                    CbButton("添加人物", {
                        editCharacter = null
                        characterDialogDraft = CharacterInfo.create("")
                        viewModel.updateOpenModalState(
                            CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = characterDialogDraft)
                        )
                        showCharacterDialog = true
                    }, variant = ButtonVariant.Ghost)
                }
                viewModel.charactersList.forEachIndexed { index, character ->
                    CharacterRow(
                        character = character,
                        canDelete = true,
                        mergeCharacterInfo = viewModel.mergeCharacterInfo,
                        onEnabledChange = { checked ->
                            viewModel.charactersList[index] = character.copy(enabled = checked)
                            viewModel.scheduleDraftSave()
                        },
                        onEdit = {
                            editCharacter = character
                            characterDialogDraft = character
                            viewModel.updateOpenModalState(
                                CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = character)
                            )
                            showCharacterDialog = true
                        },
                        onDelete = { deleteCharacter = index to (character.name.ifBlank { "未命名角色" }) }
                    )
                }
            } else {
                CbField("自由人物设定", description = "原文替换整个结构化人物设定部分。", onFullscreenEdit = {
                    fullscreenField = "自由人物设定" to viewModel.freeformCharacterText; fullscreenOnChange = { viewModel.freeformCharacterText = it }
                }) {
                    CbInput(
                        viewModel.freeformCharacterText,
                        { viewModel.freeformCharacterText = it },
                        placeholder = "自由编写人物名称、简介、外貌、服装、能力、习惯、经历、人际关系等…",
                        singleLine = false,
                        minLines = 10
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("人物头像册 (${viewModel.charactersList.size})")
                    CbButton("添加人物", {
                        editCharacter = null
                        characterDialogDraft = CharacterInfo.create("")
                        viewModel.updateOpenModalState(
                            CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = characterDialogDraft)
                        )
                        showCharacterDialog = true
                    }, variant = ButtonVariant.Ghost)
                }
                viewModel.charactersList.forEachIndexed { index, character ->
                    CharacterRow(
                        character = character,
                        canDelete = true,
                        showProfile = false,
                        onEdit = {
                            editCharacter = character
                            characterDialogDraft = character
                            viewModel.updateOpenModalState(
                                CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = character)
                            )
                            showCharacterDialog = true
                        },
                        onDelete = { deleteCharacter = index to (character.name.ifBlank { "未命名角色" }) }
                    )
                }
            }

            CbDivider()
            SectionTitle("高级设定")
            CbField(
                "覆盖系统提示词",
                description = "仅覆盖主系统提示词中间正文，固定开头和结尾始终保留。留空使用默认正文；{{original}} 插入默认正文。",
                onFullscreenEdit = { fullscreenField = "覆盖系统提示词" to viewModel.systemPrompt; fullscreenOnChange = { viewModel.systemPrompt = it } }
            ) {
                CbInput(viewModel.systemPrompt, { viewModel.systemPrompt = it }, placeholder = "留空使用默认…", singleLine = false, minLines = 3)
            }
            CbField(
                "后置强制指令 (Jailbreak)",
                description = "沉底于系统提示词最底部，对模型有最强的约束效果。为空时使用全局默认。",
                onFullscreenEdit = { fullscreenField = "后置强制指令" to viewModel.postHistoryInstructions; fullscreenOnChange = { viewModel.postHistoryInstructions = it } }
            ) {
                CbInput(viewModel.postHistoryInstructions, { viewModel.postHistoryInstructions = it }, placeholder = "留空使用默认…", singleLine = false, minLines = 3)
            }
            CharacterCardMetadataEditor(
                tags = viewModel.tags,
                onTagsChange = { viewModel.tags = it },
                creator = viewModel.creator,
                onCreatorChange = { viewModel.creator = it },
                version = viewModel.characterVersion,
                onVersionChange = { viewModel.characterVersion = it },
                extensions = viewModel.extensions
            )
            CbField("作者备注", description = "仅供用户参考，不会注入AI提示词。", onFullscreenEdit = {
                fullscreenField = "作者备注" to viewModel.creatorNotes; fullscreenOnChange = { viewModel.creatorNotes = it }
            }) {
                CbInput(viewModel.creatorNotes, { viewModel.creatorNotes = it }, placeholder = "例如：推荐温度 1.4", singleLine = false, minLines = 2)
            }

            CbDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("参考文档 (${viewModel.documentsList.size})")
                Row {
                    CbIconButton(AppIcons.Add, "新建文档", {
                        editDocName = ""
                        editDocContent = ""
                        viewModel.updateOpenModalState(CharacterOpenModalState(CharacterOpenModalKind.NEW_DOCUMENT))
                        showDocumentDialog = true
                    }, tint = ChatBarTheme.colors.primary)
                    CbIconButton(AppIcons.UploadFile, "批量导入", { directoryPicker.launch(null) }, tint = ChatBarTheme.colors.primary)
                    if (viewModel.documentsList.isNotEmpty()) {
                        CbIconButton(AppIcons.DeleteSweep, "清空文档", { confirmClearDocuments = true }, tint = ChatBarTheme.colors.destructive)
                    }
                }
            }
            card?.let {
                val progress = if (it.ragIndexTotal > 0) it.ragIndexDone.toFloat() / it.ragIndexTotal else if (it.ragIndexStatus == "COMPLETE") 1f else 0f
                CbProgress(progress, error = it.ragIndexStatus == "FAILED")
                CbText(
                    ragStatusText(it.ragIndexStatus, it.ragIndexDone, it.ragIndexTotal, it.ragIndexMessage),
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            viewModel.documentsList.forEach { document ->
                DocumentRow(
                    document = document,
                    onEdit = {
                        editDocument = document
                        editDocName = document.fileName
                        editDocContent = try { java.io.File(document.filePath).readText() } catch (_: Exception) { "" }
                        viewModel.updateOpenModalState(
                            CharacterOpenModalState(
                                kind = CharacterOpenModalKind.EDIT_DOCUMENT,
                                documentId = document.id,
                                documentName = editDocName,
                                documentContent = editDocContent
                            )
                        )
                    },
                    onDelete = { deleteDocument = document }
                )
            }

            CbDivider()
            SectionTitle("默认格式卡")
            CbText(
                "最多绑定一张，随角色卡导入导出。新对话优先使用此卡，仍可在会话设置中修改；不绑定则沿用默认格式卡。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            CbButton(
                text = availableFormatCards.firstOrNull { it.id == viewModel.selectedDefaultFormatCardId }?.name
                    ?: if (viewModel.selectedDefaultFormatCardId == null) "不绑定（沿用默认格式卡）" else "绑定的格式卡已不存在",
                onClick = { showFormatPicker = true },
                variant = ButtonVariant.Outline,
                modifier = Modifier.fillMaxWidth()
            )
            if (viewModel.selectedDefaultFormatCardId != null &&
                availableFormatCards.none { it.id == viewModel.selectedDefaultFormatCardId }
            ) {
                CbText("绑定的格式卡已不存在，请重新选择或取消绑定。", color = ChatBarTheme.colors.destructive)
            }
            if (availableFormatCards.isEmpty()) {
                CbText("暂无格式卡，可在管理页导入或新建。", color = ChatBarTheme.colors.mutedForeground)
            }
            CbDivider()
            SectionTitle("世界书装配 (${viewModel.selectedWorldBookIds.size})")
            CbText(
                "从独立世界书模块选择，创建新对话和生成回复时自动注入。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            if (availableWorldBooks.isEmpty()) {
                CbText("暂无世界书，可在管理页导入或新建。", color = ChatBarTheme.colors.mutedForeground)
            }
            CbButton(
                text = "选择世界书 · 已选 ${viewModel.selectedWorldBookIds.size}",
                onClick = { showWorldBookPicker = true },
                variant = ButtonVariant.Outline,
                modifier = Modifier.fillMaxWidth()
            )
            if (viewModel.selectedWorldBookIds.isNotEmpty()) {
                CbText(
                    viewModel.selectedWorldBookIds.joinToString("、") { id ->
                        availableWorldBooks.firstOrNull { it.id == id }?.name ?: "已失效世界书"
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = ChatBarTheme.colors.mutedForeground
                )
            }
            Spacer(Modifier.height(bottomInset))
        }
    }

    if (showFormatPicker) {
        CharacterResourcePicker(
            title = "选择默认格式卡",
            options = listOf("" to "不绑定（沿用默认格式卡）") + availableFormatCards.map { it.id to it.name },
            selectedIds = setOf(viewModel.selectedDefaultFormatCardId.orEmpty()),
            multiple = false,
            onSelect = { id ->
                viewModel.selectedDefaultFormatCardId = id.takeIf { it.isNotEmpty() }
                showFormatPicker = false
            },
            onDismiss = { showFormatPicker = false }
        )
    }
    if (showWorldBookPicker) {
        CharacterResourcePicker(
            title = "选择世界书 · 已选 ${viewModel.selectedWorldBookIds.size}",
            options = availableWorldBooks.map { it.id to it.name } +
                viewModel.selectedWorldBookIds.filter { id -> availableWorldBooks.none { it.id == id } }
                    .map { it to "已失效世界书（点击移除）" },
            selectedIds = viewModel.selectedWorldBookIds.toSet(),
            multiple = true,
            onSelect = viewModel::toggleWorldBookBinding,
            onDismiss = { showWorldBookPicker = false }
        )
    }

    fullscreenField?.let { (title, text) ->
        BackHandler { fullscreenField = null; fullscreenOnChange = null }
        FullscreenTextEditor(
            title = title,
            text = text,
            onTextChange = { newValue ->
                fullscreenOnChange?.invoke(newValue)
                fullscreenField = title to newValue
            },
            visible = true,
            onDismiss = { fullscreenField = null; fullscreenOnChange = null }
        )
    }

    charDlgFullscreen?.let { (title, text, setter) ->
        Dialog(onDismissRequest = { charDlgFullscreen = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            FullscreenTextEditor(
                title = title,
                text = text,
                onTextChange = { newValue ->
                    setter(newValue)
                    charDlgFullscreen = Triple(title, newValue, setter)
                },
                visible = true,
                onDismiss = { charDlgFullscreen = null }
            )
        }
    }

    editDocument?.let { doc ->
        DocumentEditScreen(
            title = "编辑参考文档",
            name = editDocName,
            onNameChange = {
                editDocName = it
                viewModel.updateOpenModalState(
                    CharacterOpenModalState(
                        kind = CharacterOpenModalKind.EDIT_DOCUMENT,
                        documentId = doc.id,
                        documentName = editDocName,
                        documentContent = editDocContent
                    )
                )
            },
            content = editDocContent,
            onContentChange = {
                editDocContent = it
                viewModel.updateOpenModalState(
                    CharacterOpenModalState(
                        kind = CharacterOpenModalKind.EDIT_DOCUMENT,
                        documentId = doc.id,
                        documentName = editDocName,
                        documentContent = editDocContent
                    )
                )
            },
            onDismiss = {
                editDocument = null
                viewModel.updateOpenModalState(null)
            },
            onSave = {
                viewModel.updateDocument(doc, editDocName, editDocContent) {
                    editDocument = null
                    viewModel.updateOpenModalState(null)
                }
            }
        )
    }

    if (showCharacterDialog && charDlgFullscreen == null) {
        val characterDraft = characterDialogDraft ?: editCharacter ?: CharacterInfo.create("")
        CharacterDialog(
            original = editCharacter,
            value = characterDraft,
            nameConflict = viewModel.charactersList.any { existing ->
                existing.id != characterDraft.id &&
                    existing.name.trim().equals(characterDraft.name.trim(), ignoreCase = true)
            },
            structured = viewModel.editMode == CharacterEditMode.STRUCTURED,
            mergeCharacterInfo = viewModel.mergeCharacterInfo,
            characterScrollState = characterDialogScroll,
            avatarImageState = avatarImageState,
            appearanceImageState = appearanceImageState,
            appearanceProgress = viewModel.appearanceProgress,
            fishAudioConfigured = fishAudioConfigured,
            voicePickerState = voicePickerState,
            freeformAvatarPrompt = viewModel.freeformAvatarPrompt(characterDraft.id),
            onValueChange = { updated ->
                characterDialogDraft = updated
                viewModel.updateOpenModalState(
                    CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = updated)
                )
            },
            onDismiss = {
                viewModel.clearCharacterAvatarCandidate(characterDraft.id)
                viewModel.clearCharacterAppearanceImageCandidate(characterDraft.id)
                viewModel.discardTransientGeneratedAvatar(
                    characterDialogDraft?.appearanceImage,
                    editCharacter?.appearanceImage
                )
                showCharacterDialog = false
                characterDialogDraft = null
                viewModel.updateOpenModalState(null)
            },
            onPickImage = { callback ->
                pickCroppedImage(CharacterImageCropTarget.Avatar) { path ->
                    viewModel.discardTransientGeneratedAvatar(
                        characterDialogDraft?.appearanceImage,
                        editCharacter?.appearanceImage
                    )
                    callback(path)
                }
            },
            onPickAppearanceImage = {
                pickImage { path ->
                    val current = characterDialogDraft
                    if (showCharacterDialog && current?.id == characterDraft.id) {
                        viewModel.generateCharacterAppearanceFromImage(current, path)
                    } else {
                        viewModel.deleteTransientImage(path)
                    }
                }
            },
            onRetryAppearanceImage = {
                viewModel.retryCharacterAppearanceFromImage(characterDialogDraft ?: characterDraft)
            },
            onEditAppearanceImage = { appearance, clothing ->
                viewModel.updateCharacterAppearanceDraft(characterDraft.id, appearance, clothing)
            },
            onCancelAppearanceImage = viewModel::cancelCharacterAppearanceImageGeneration,
            onDiscardAppearanceImage = {
                viewModel.clearCharacterAppearanceImageCandidate(characterDraft.id)
            },
            onApplyAppearanceImage = {
                viewModel.applyCharacterAppearanceImageCandidate(characterDialogDraft ?: characterDraft)?.let { updated ->
                    characterDialogDraft = updated
                    viewModel.updateOpenModalState(
                        CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = updated)
                    )
                    val message = if (viewModel.mergeCharacterInfo) "已追加到角色信息" else "已应用外貌与服装"
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            },
            onClearAvatar = { currentPath ->
                viewModel.discardTransientGeneratedAvatar(currentPath, editCharacter?.appearanceImage)
            },
            onFreeformAvatarPromptChange = { value ->
                viewModel.updateFreeformAvatarPrompt(characterDraft.id, value)
            },
            onGenerateAvatar = viewModel::generateCharacterAvatar,
            onCancelAvatar = viewModel::cancelCharacterAvatarGeneration,
            onDiscardAvatar = { viewModel.clearCharacterAvatarCandidate(characterDraft.id) },
            onApplyAvatar = {
                viewModel.applyCharacterAvatarCandidate(characterDraft.id)?.let { path ->
                    val currentDraft = characterDialogDraft ?: characterDraft
                    viewModel.discardTransientGeneratedAvatar(
                        currentDraft.appearanceImage,
                        editCharacter?.appearanceImage
                    )
                    val updated = currentDraft.copy(appearanceImage = path)
                    characterDialogDraft = updated
                    viewModel.updateOpenModalState(
                        CharacterOpenModalState(CharacterOpenModalKind.CHARACTER, character = updated)
                    )
                }
            },
            onSaveAvatarToGallery = { path -> saveImageToGallery(context, path) },
            onSearchVoices = viewModel::searchFishAudioVoices,
            onPreviewVoice = viewModel::previewFishAudioVoice,
            onStopVoicePreview = viewModel::stopFishAudioPreview,
            onSave = { updated ->
                viewModel.clearCharacterAvatarCandidate(updated.id)
                viewModel.clearCharacterAppearanceImageCandidate(updated.id)
                val index = viewModel.charactersList.indexOfFirst { it.id == updated.id }
                if (index >= 0) viewModel.charactersList[index] = updated else viewModel.charactersList.add(updated)
                showCharacterDialog = false
                characterDialogDraft = null
                viewModel.updateOpenModalState(null)
            },
            onFullscreen = { title, text, setter ->
                charDlgFullscreen = Triple(title, text, setter)
            }
        )
    }
    if (showAutoFillDialog) {
        CharacterAutoFillDialog(
            dialogVisible = pendingCoverImageGeneration == null,
            onCropCoverAvatar = ::cropCoverAvatar,
            state = autoFillState,
            unifiedCurrentCharacters = viewModel.charactersList.toList().takeIf { viewModel.mergeCharacterInfo },
            progress = viewModel.autoFillProgress,
            models = autoFillModels,
            defaultModelId = autoFillDefaultModelId,
            researchSourceMode = autoFillResearchSourceMode,
            onResearchSourceModeChange = viewModel::setAutoFillResearchSourceMode,
            onDismiss = {
                showAutoFillDialog = false
                viewModel.clearAutoFillDraft()
            },
            onPickImages = { callback ->
                pendingReferenceImagesPick = callback
                referenceImagesPicker.launch("image/*")
            },
            onPickDocument = { callback -> pickReferenceDocument(callback) },
            onDeleteImage = viewModel::deleteTransientImage,
            onGenerate = { input, modelId, imagePaths, referenceDocument, researchOptions ->
                viewModel.generateAutoFillDraft(
                    input,
                    modelId,
                    imagePaths,
                    referenceDocument,
                    researchOptions = researchOptions
                )
            },
            onRegenerateFinal = { input, modelId, imagePaths, referenceDocument, researchOptions, regenerateFinal ->
                viewModel.generateAutoFillDraft(
                    input,
                    modelId,
                    imagePaths,
                    referenceDocument,
                    researchOptions = researchOptions,
                    reusePrepared = regenerateFinal
                )
            },
            onGenerateCover = {
                pendingCoverImageGeneration = PendingCoverImageGeneration.AutoFill
            },
            onCancel = viewModel::cancelAutoFillGeneration,
            onCancelCover = viewModel::cancelCoverImageGeneration,
            onApply = {
                viewModel.applyAutoFillDraft()
                showAutoFillDialog = false
            }
        )
    }
    if (showRewriteDialog) {
        CharacterRewriteDialog(
            dialogVisible = pendingCoverImageGeneration == null,
            onCropCoverAvatar = ::cropCoverAvatar,
            state = rewriteState,
            progress = viewModel.rewriteProgress,
            models = autoFillModels,
            defaultModelId = autoFillDefaultModelId,
            researchSourceMode = rewriteResearchSourceMode,
            onResearchSourceModeChange = viewModel::setRewriteResearchSourceMode,
            onDismiss = {
                showRewriteDialog = false
                viewModel.clearRewriteDraft()
            },
            onPickDocument = { callback -> pickReferenceDocument(callback) },
            onGenerate = { input, modelId, referenceDocument, researchOptions ->
                viewModel.generateRewriteDraft(
                    input,
                    modelId,
                    referenceDocument,
                    researchOptions = researchOptions
                )
            },
            onRegenerateFinal = { input, modelId, referenceDocument, researchOptions, regenerateFinal ->
                viewModel.generateRewriteDraft(
                    input,
                    modelId,
                    referenceDocument,
                    researchOptions = researchOptions,
                    reusePrepared = regenerateFinal
                )
            },
            onGenerateCover = {
                pendingCoverImageGeneration = PendingCoverImageGeneration.Rewrite
            },
            onCancel = viewModel::cancelRewriteGeneration,
            onCancelCover = viewModel::cancelCoverImageGeneration,
            onApply = {
                viewModel.applyRewriteDraft()
                showRewriteDialog = false
            }
        )
    }
    pendingCoverImageGeneration?.let { pending ->
        CharacterCoverRequestDialog(
            previous = when (pending) {
                PendingCoverImageGeneration.Current -> coverImageState
                PendingCoverImageGeneration.AutoFill -> autoFillState.coverImage
                PendingCoverImageGeneration.Rewrite -> rewriteState.coverImage
            },
            loadDefaultRequirement = viewModel::loadCoverImageRequirement,
            onDismiss = { pendingCoverImageGeneration = null },
            onGenerate = { content, requirement ->
                pendingCoverImageGeneration = null
                when (pending) {
                    PendingCoverImageGeneration.Current -> viewModel.generateCurrentCoverImage(content, requirement)
                    PendingCoverImageGeneration.AutoFill -> viewModel.generateAutoFillCoverImageCandidate(content, requirement)
                    PendingCoverImageGeneration.Rewrite -> viewModel.generateRewriteCoverImageCandidate(content, requirement)
                }
            }
        )
    }
    if (showDocumentDialog) {
        DocumentDialog(
            name = editDocName,
            content = editDocContent,
            onNameChange = {
                editDocName = it
                viewModel.updateOpenModalState(
                    CharacterOpenModalState(
                        kind = CharacterOpenModalKind.NEW_DOCUMENT,
                        documentName = editDocName,
                        documentContent = editDocContent
                    )
                )
            },
            onContentChange = {
                editDocContent = it
                viewModel.updateOpenModalState(
                    CharacterOpenModalState(
                        kind = CharacterOpenModalKind.NEW_DOCUMENT,
                        documentName = editDocName,
                        documentContent = editDocContent
                    )
                )
            },
            onDismiss = {
                showDocumentDialog = false
                viewModel.updateOpenModalState(null)
            },
            onSave = { name, content ->
                viewModel.addDocument(name, content) {
                    showDocumentDialog = false
                    viewModel.updateOpenModalState(null)
                }
            }
        )
    }
    if (showCharacterImportDialog) {
        CharacterCardCharacterImportDialog(
            cards = availableCharacterCards,
            onDismiss = { showCharacterImportDialog = false },
            onImport = { sourceCardId, selections ->
                val result = viewModel.importCharacterCardCharacters(sourceCardId, selections)
                if (result != null) {
                    Toast.makeText(
                        context,
                        "已新建 ${result.createdCount} 个角色，更新 ${result.updatedCount} 个角色",
                        Toast.LENGTH_LONG
                    ).show()
                    showCharacterImportDialog = false
                }
            }
        )
    }
    if (showWorldBookEntryDialog) {
        WorldBookEntryDialog(
            original = editWorldBookEntryIndex?.let { viewModel.worldBookEntries.getOrNull(it) },
            onDismiss = { showWorldBookEntryDialog = false; editWorldBookEntryIndex = null },
            onSave = { entry ->
                val idx = editWorldBookEntryIndex
                if (idx != null) viewModel.updateWorldBookEntry(idx, entry)
                else viewModel.addWorldBookEntry(entry)
                showWorldBookEntryDialog = false; editWorldBookEntryIndex = null
            }
        )
    }
    deleteWorldBookEntryIndex?.let { idx ->
        val name = viewModel.worldBookEntries.getOrNull(idx)?.name?.ifBlank { "未命名条目" } ?: "未命名条目"
        CbDialog(
            onDismissRequest = { deleteWorldBookEntryIndex = null },
            title = "删除世界书条目",
            dismiss = { CbButton("取消", { deleteWorldBookEntryIndex = null }, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton("删除", {
                    viewModel.deleteWorldBookEntry(idx)
                    deleteWorldBookEntryIndex = null
                }, variant = ButtonVariant.Destructive)
            }
        ) { CbText("确定删除[$name]？", color = ChatBarTheme.colors.mutedForeground) }
    }
    if (validationErrors.isNotEmpty()) {
        CbDialog(
            onDismissRequest = { validationErrors = emptyList() },
            title = "无法保存",
            confirm = { CbButton("知道了", { validationErrors = emptyList() }) }
        ) {
            validationErrors.forEach { CbText("• $it", color = ChatBarTheme.colors.mutedForeground) }
        }
    }
    pendingEditMode?.takeIf { it != viewModel.editMode }?.let { target ->
        CbDialog(
            onDismissRequest = { pendingEditMode = null },
            title = "切换编辑模式",
            confirm = {
                CbButton("确认切换", {
                    viewModel.switchEditMode(target)
                    pendingEditMode = null
                }, variant = ButtonVariant.Destructive)
            },
            dismiss = { CbButton("取消", { pendingEditMode = null }, variant = ButtonVariant.Ghost) }
        ) {
            CbText(
                if (target == CharacterEditMode.FREEFORM)
                    "切换到自由模式后，分段人物数据将保留但不会发送给AI。名称、开场白、基本设定、图片和参考文档不受影响。"
                else
                    "切换到分段模式后，自由人物数据将保留但不会发送给AI。名称、开场白、基本设定、图片和参考文档不受影响。",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
    if (confirmSplitCharacterInfo) {
        CbDialog(
            onDismissRequest = { confirmSplitCharacterInfo = false },
            title = "切回分项编辑？",
            dismiss = { CbButton("取消", { confirmSplitCharacterInfo = false }, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton("切回分项", {
                    viewModel.updateMergeCharacterInfo(false)
                    confirmSplitCharacterInfo = false
                })
            }
        ) {
            CbText("将恢复使用各分项原有内容，合并后的【角色信息】正文会保留但不参与发送。")
        }
    }
    if (confirmConvertToFreeform && viewModel.editMode == CharacterEditMode.STRUCTURED) {
        CbDialog(
            onDismissRequest = { confirmConvertToFreeform = false },
            title = "覆盖自由人物设定",
            confirm = {
                CbButton("覆盖并转换", {
                    convertStructuredToFreeform()
                    confirmConvertToFreeform = false
                }, variant = ButtonVariant.Destructive)
            },
            dismiss = {
                CbButton("取消", { confirmConvertToFreeform = false }, variant = ButtonVariant.Ghost)
            }
        ) {
            CbText(
                "现有自由人物设定将被分段人物信息替换，并切换到自由模式。原分段数据仍会保留。",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
    deleteCharacter?.let { (index, name) ->
        ConfirmDeleteDialog("删除人物设定", "确定删除“$name”的设定？", { deleteCharacter = null }) {
            viewModel.charactersList.getOrNull(index)?.let { character ->
                viewModel.removeCharacterTransientState(character.id)
            }
            viewModel.charactersList.removeAt(index)
            deleteCharacter = null
        }
    }
    deleteDocument?.let { document ->
        ConfirmDeleteDialog("删除参考文档", "确定从草稿中移除“${document.fileName}”？正式保存后才会清理文件和 RAG。", { deleteDocument = null }) {
            viewModel.deleteDocument(document)
            deleteDocument = null
        }
    }
    if (confirmClearDocuments) {
        ConfirmDeleteDialog("清空参考文档", "确定从草稿中清空全部文档？正式保存后才会清理文件和 RAG。", { confirmClearDocuments = false }) {
            viewModel.clearAllDocuments()
            confirmClearDocuments = false
        }
    }
    pendingImageCrop?.let { request ->
        CharacterImageCropDialog(
            uri = request.uri,
            target = request.target,
            onDismiss = { pendingImageCrop = null },
            onConfirm = { rect ->
                viewModel.cropUriToLocalFile(
                    uri = request.uri,
                    cropRect = rect,
                    outputWidth = request.target.outputWidth,
                    outputHeight = request.target.outputHeight,
                    keepAsCoverCandidate = request.keepAsCoverCandidate
                ) { path ->
                    request.onImage(path)
                    pendingImageCrop = null
                }
            }
        )
    }
    viewModel.restoreDraft?.let { draft ->
        CbDialog(
            onDismissRequest = viewModel::keepOriginal,
            title = "发现未保存草稿",
            dismissOnClickOutside = false
        ) {
            CbText(
                if (viewModel.restoreConflict) {
                    "“${draft.title}”有未保存草稿，且原角色卡在草稿创建后已更新。恢复草稿不会覆盖原角色卡，正式保存时需要选择覆盖或另存为新卡。"
                } else {
                    "“${draft.title}”有未保存草稿。恢复草稿不会覆盖原角色卡，只有点保存才会写入正式内容。"
                },
                color = ChatBarTheme.colors.mutedForeground
            )
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CbButton("恢复草稿", viewModel::restoreDraft, modifier = Modifier.fillMaxWidth())
                CbButton("查看原内容", viewModel::keepOriginal, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
                CbButton("清除草稿", { viewModel.discardDraft() }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Destructive)
            }
        }
    }
    if (showExitDialog) {
        CbDialog(
            onDismissRequest = { showExitDialog = false },
            title = "退出编辑",
            dismissOnClickOutside = false
        ) {
            CbText("当前修改已自动保存为草稿。", color = ChatBarTheme.colors.mutedForeground)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CbButton("保存草稿并退出", { viewModel.saveDraftAndExit(onBack) }, modifier = Modifier.fillMaxWidth())
                CbButton("继续编辑", { showExitDialog = false }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
                CbButton("清除草稿并退出", { viewModel.discardDraft(onBack) }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Destructive)
            }
        }
    }
    if (viewModel.saveConflict) {
        CbDialog(
            onDismissRequest = { viewModel.saveConflict = false },
            title = "原角色卡已更新",
            dismissOnClickOutside = false
        ) {
            CbText("草稿创建后，原角色卡已有新改动。请选择覆盖原卡或另存为新角色卡。", color = ChatBarTheme.colors.mutedForeground)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CbButton("覆盖原卡", { viewModel.saveConflict = false; viewModel.saveCharacterCard(onBack, forceOverwrite = true) }, modifier = Modifier.fillMaxWidth())
                CbButton("另存为新卡", { viewModel.saveConflict = false; viewModel.saveCharacterCard(onBack, saveAsNew = true) }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
                CbButton("取消", { viewModel.saveConflict = false }, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Ghost)
            }
        }
    }
    if (viewModel.isDraftCleanupPending && !isSaving) {
        CbDialog(
            onDismissRequest = {},
            title = "角色卡已保存",
            dismissOnClickOutside = false,
            dismiss = { CbButton("退出编辑", onBack, variant = ButtonVariant.Ghost) },
            confirm = { CbButton("重试清理", { viewModel.saveCharacterCard(onBack) }) }
        ) {
            CbText(
                if (viewModel.missingRetirementSnapshot) "无法确认暂存文件的原始版本。重试会清理旧草稿记录，保留暂存文件。"
                else "旧草稿的清理未完成。重试只会清理原清单中未被使用且版本未变的暂存文件。"
            )
        }
    }
    if (isSaving) {
        CbDialog(onDismissRequest = {}, title = "请稍候") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                CbSpinner()
                Spacer(Modifier.height(12.dp))
                CbText(indexingStatus ?: "正在保存…", color = ChatBarTheme.colors.mutedForeground)
            }
        }
    }
}

@Composable
private fun CharacterCardCharacterImportDialog(
    cards: List<CharacterCard>,
    onDismiss: () -> Unit,
    onImport: (String, List<CharacterSectionSelection>) -> Unit
) {
    var selectedCardId by remember(cards) { mutableStateOf(cards.firstOrNull()?.id) }
    val selectedCard = cards.firstOrNull { it.id == selectedCardId }
    val transferableSections = CharacterSectionImportPolicy.transferableSections(selectedCard?.usesUnifiedCharacterInfo == true)
    val availableSections = selectedCard?.characters.orEmpty().associate { character ->
        character.id to transferableSections.filter { section ->
            CharacterSectionImportPolicy.sectionValue(character, section).isNotBlank()
        }.toSet()
    }
    var selectedSections by remember(selectedCardId) { mutableStateOf(availableSections) }
    val selectedCount = selectedSections.values.count { it.isNotEmpty() }

    CbDialog(
        onDismissRequest = onDismiss,
        title = "导入其他角色卡角色",
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = {
            CbButton(
                "导入 $selectedCount 个角色",
                {
                    selectedCardId?.let { cardId ->
                        onImport(
                            cardId,
                            selectedSections.mapNotNull { (characterId, sections) ->
                                sections.takeIf { it.isNotEmpty() }?.let {
                                    CharacterSectionSelection(characterId, it)
                                }
                            }
                        )
                    }
                },
                enabled = selectedCardId != null && selectedCount > 0
            )
        }
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CbText(
                "选择角色及要覆盖的分段。空分段、头像和语音不会复制；来源角色卡不会修改。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            CbField("来源角色卡") {
                CbSelect(
                    value = selectedCard,
                    options = cards,
                    optionLabel = { it.name },
                    onValueChange = { selectedCardId = it.id },
                    placeholder = "选择分段角色卡"
                )
            }
            selectedCard?.characters.orEmpty().filter { it.name.isNotBlank() }.forEach { character ->
                val sections = availableSections[character.id].orEmpty()
                if (sections.isNotEmpty()) {
                    val selected = selectedSections[character.id].orEmpty()
                    CbSurface(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                CbCheckbox(
                                    checked = selected.containsAll(sections),
                                    onCheckedChange = { checked ->
                                        selectedSections = selectedSections + (character.id to if (checked) sections else emptySet())
                                    },
                                    contentDescription = "选择${character.name}全部分段"
                                )
                                CbText(character.name, style = ChatBarTheme.typography.heading)
                            }
                            sections.forEach { section ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    CbCheckbox(
                                        checked = section in selected,
                                        onCheckedChange = { checked ->
                                            val next = if (checked) selected + section else selected - section
                                            selectedSections = selectedSections + (character.id to next)
                                        },
                                        contentDescription = "选择${character.name}的${section.label}"
                                    )
                                    Column(Modifier.weight(1f)) {
                                        CbText(section.label, style = ChatBarTheme.typography.label)
                                        CbText(
                                            CharacterSectionImportPolicy.sectionValue(character, section),
                                            color = ChatBarTheme.colors.mutedForeground,
                                            style = ChatBarTheme.typography.caption,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) = CbText(text, color = ChatBarTheme.colors.primary, style = ChatBarTheme.typography.heading)

@Composable
internal fun NovelAiStylePresetGallery(
    catalog: NovelAiStyleCatalogLoadResult,
    currentPrompt: String,
    onApply: (NovelAiStylePreset) -> Unit
) {
    var showAllStyles by remember { mutableStateOf(false) }
    when {
        catalog.isLoading -> CbText(
            "正在加载内置画风…",
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption
        )

        catalog.fatalError != null -> CbText(
            catalog.fatalError,
            color = ChatBarTheme.colors.destructive,
            style = ChatBarTheme.typography.caption
        )

        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (catalog.styles.isEmpty()) {
                CbText(
                    if (catalog.errors.isEmpty()) "未配置内置画风" else "没有可用的内置画风",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CbText(
                        "内置画风 · ${catalog.styles.size} 项",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbButton(
                        "查看全部（${catalog.styles.size}）",
                        { showAllStyles = true },
                        variant = ButtonVariant.Ghost,
                        size = ButtonSize.Xs
                    )
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth().testTag("novel-ai-style-preview-row"),
                    contentPadding = PaddingValues(horizontal = 1.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(catalog.styles, key = NovelAiStylePreset::styleKey) { style ->
                        NovelAiStylePresetCard(
                            style = style,
                            isSelected = currentPrompt == style.prompt,
                            onClick = { onApply(style) },
                            modifier = Modifier.width(132.dp)
                        )
                    }
                }
            }
            if (catalog.errors.isNotEmpty()) {
                CbText(
                    catalog.errors.joinToString(separator = "\n"),
                    color = ChatBarTheme.colors.destructive,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
    }

    if (showAllStyles && catalog.styles.isNotEmpty()) {
        NovelAiStylePresetGalleryDialog(
            styles = catalog.styles,
            currentPrompt = currentPrompt,
            onApply = { style ->
                onApply(style)
                showAllStyles = false
            },
            onDismiss = { showAllStyles = false }
        )
    }
}

@Composable
private fun NovelAiStylePresetGalleryDialog(
    styles: List<NovelAiStylePreset>,
    currentPrompt: String,
    onApply: (NovelAiStylePreset) -> Unit,
    onDismiss: () -> Unit
) {
    var modelFilter by remember { mutableStateOf(NovelAiStyleModelFilter.ALL) }
    val filteredStyles = styles.filter { style -> style.modelSupport.supports(modelFilter) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        CbSurface(
            modifier = Modifier.fillMaxSize(),
            color = ChatBarTheme.colors.background,
            shape = RoundedCornerShape(0.dp)
        ) {
            Column(Modifier.fillMaxSize()) {
                CbTopBar(
                    title = "全部内置画风",
                    navigation = {
                        CbIconButton(
                            AppIcons.Close,
                            "关闭全部画风",
                            onDismiss,
                            modifier = Modifier.size(48.dp)
                        )
                    },
                    actions = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            NovelAiStyleModelFilterControl(
                                selected = modelFilter,
                                onSelected = { modelFilter = it }
                            )
                            CbText(
                                "${filteredStyles.size}/${styles.size}",
                                color = ChatBarTheme.colors.mutedForeground,
                                style = ChatBarTheme.typography.caption
                            )
                        }
                    }
                )
                if (filteredStyles.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .windowInsetsPadding(WindowInsets.navigationBars),
                        contentAlignment = Alignment.Center
                    ) {
                        CbText(
                            "没有支持 ${modelFilter.displayLabel} 的内置画风",
                            color = ChatBarTheme.colors.mutedForeground
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 148.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .windowInsetsPadding(WindowInsets.navigationBars),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        gridItems(filteredStyles, key = NovelAiStylePreset::styleKey) { style ->
                            NovelAiStylePresetCard(
                                style = style,
                                isSelected = currentPrompt == style.prompt,
                                onClick = { onApply(style) },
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
private fun NovelAiStyleModelFilterControl(
    selected: NovelAiStyleModelFilter,
    onSelected: (NovelAiStyleModelFilter) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val popupOffset = with(LocalDensity.current) { 48.dp.roundToPx() }
    Box {
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = true }
                .semantics {
                    contentDescription = "画风模型筛选：${selected.displayLabel}"
                }
                .testTag("novel-ai-style-filter"),
            contentAlignment = Alignment.Center
        ) {
            CbSurface(
                color = ChatBarTheme.colors.surfaceSubtle,
                shape = RoundedCornerShape(ChatBarShape.sm),
                border = BorderStroke(1.dp, ChatBarTheme.colors.border)
            ) {
                CbText(
                    "模型：${selected.displayLabel}",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption,
                    maxLines = 1
                )
            }
        }
        if (expanded) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, popupOffset),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                CbSurface(
                    modifier = Modifier.widthIn(min = 128.dp),
                    color = ChatBarTheme.colors.popover,
                    shape = RoundedCornerShape(ChatBarShape.md),
                    border = BorderStroke(1.dp, ChatBarTheme.colors.border),
                    elevation = 4.dp
                ) {
                    Column(Modifier.padding(4.dp)) {
                        NovelAiStyleModelFilter.entries.forEach { filter ->
                            val isSelected = selected == filter
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .background(
                                        if (isSelected) {
                                            ChatBarTheme.colors.accent
                                        } else {
                                            Color.Transparent
                                        },
                                        RoundedCornerShape(ChatBarShape.sm)
                                    )
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton
                                    ) {
                                        onSelected(filter)
                                        expanded = false
                                    }
                                    .padding(horizontal = 12.dp)
                                    .testTag("novel-ai-style-filter-option:${filter.name}"),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                CbText(
                                    filter.displayLabel,
                                    color = if (isSelected) {
                                        ChatBarTheme.colors.primary
                                    } else {
                                        ChatBarTheme.colors.foreground
                                    },
                                    style = ChatBarTheme.typography.label
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val NovelAiStyleModelFilter.displayLabel: String
    get() = when (this) {
        NovelAiStyleModelFilter.ALL -> "全部"
        NovelAiStyleModelFilter.V4_5 -> "V4.5"
        NovelAiStyleModelFilter.V5 -> "V5"
    }

@Composable
private fun NovelAiStylePresetCard(
    style: NovelAiStylePreset,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    CbSurface(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = buildString {
                    append("填充画风：${style.displayName}；支持 ${style.modelSupport.badgeLabel}")
                    if (style.hasCustomNegativePrompt) append("；含专用负面提示词")
                }
                selected = isSelected
            },
        border = BorderStroke(
            if (isSelected) 2.dp else 1.dp,
            if (isSelected) ChatBarTheme.colors.primary else ChatBarTheme.colors.border
        )
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) {
                if (style.previewAvailable) {
                    AsyncImage(
                        model = "file:///android_asset/${style.previewAssetPath}",
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("novel-ai-style-preview:${style.styleKey}"),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("novel-ai-style-preview:${style.styleKey}")
                            .background(ChatBarTheme.colors.muted),
                        contentAlignment = Alignment.Center
                    ) {
                        CbText(
                            "例图缺失",
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                    }
                }
                NovelAiStyleCornerBadge(
                    text = style.modelSupport.badgeLabel,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                )
                if (style.hasCustomNegativePrompt) {
                    NovelAiStyleCornerBadge(
                        text = "专用负面词",
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                        emphasized = false
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                CbText(
                    style.displayName,
                    style = ChatBarTheme.typography.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                CbText(
                    style.description,
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun NovelAiStyleCornerBadge(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = true
) {
    CbSurface(
        modifier = modifier,
        color = if (emphasized) ChatBarTheme.colors.primary else ChatBarTheme.colors.card,
        shape = RoundedCornerShape(ChatBarShape.sm),
        border = if (emphasized) null else BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        CbText(
            text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            color = if (emphasized) {
                ChatBarTheme.colors.primaryForeground
            } else {
                ChatBarTheme.colors.foreground
            },
            style = ChatBarTheme.typography.caption,
            maxLines = 1
        )
    }
}

private fun characterDraftSnapshot(viewModel: CharacterEditViewModel): String = buildString {
    append(viewModel.draftReady).append('|')
    append(viewModel.name).append('|')
    append(viewModel.botName).append('|')
    append(viewModel.greeting).append('|')
    append(viewModel.alternateGreetings.joinToString("\u001f")).append('|')
    append(viewModel.avatar.orEmpty()).append('|')
    append(viewModel.chatBackground.orEmpty()).append('|')
    append(viewModel.chatBackgroundImages.joinToString("\u001e")).append('|')
    append(viewModel.editMode.name).append('|')
    append(viewModel.mergeCharacterInfo).append('|')
    append(viewModel.basicSetting).append('|')
    append(viewModel.freeformCharacterText).append('|')
    append(viewModel.defaultImagePrompt).append('|')
    append(viewModel.defaultImageNegativePrompt).append('|')
    append(viewModel.systemPrompt).append('|')
    append(viewModel.postHistoryInstructions).append('|')
    append(viewModel.mesExample).append('|')
    append(viewModel.creatorNotes).append('|')
    append(viewModel.tags.size).append(':')
    viewModel.tags.forEach { append(it.length).append(':').append(it) }
    append(viewModel.creator.length).append(':').append(viewModel.creator)
    append(viewModel.characterVersion.length).append(':').append(viewModel.characterVersion)
    append(viewModel.momentsEnabled).append('|')
    append(viewModel.defaultImageGenerationSettings.toString())
    append(viewModel.defaultNovelAiImageModel?.name.orEmpty()).append('|')
    append(viewModel.charactersList.joinToString("\u001e") {
        listOf(
            it.id,
            it.enabled.toString(),
            it.name,
            it.profile,
            it.unifiedInfo,
            it.appearance,
            it.appearanceImage.orEmpty(),
            it.clothing,
            it.abilities,
            it.habits,
            it.background,
            it.relationships,
            it.speakingStyle,
            it.imagePrompt
        ).joinToString("\u001f")
    }).append('|')
    append(viewModel.documentsList.joinToString("\u001e") {
        listOf(it.id, it.fileName, it.filePath, it.fileType, it.ragStatus).joinToString("\u001f")
    }).append('|')
    append(viewModel.selectedWorldBookIds.joinToString("\u001f")).append('|')
    append(viewModel.selectedDefaultFormatCardId).append('|')
    append(viewModel.worldBookEntries.joinToString("\u001e") {
        listOf(it.id, it.name, it.keys.joinToString(","), it.content, it.enabled.toString()).joinToString("\u001f")
    })
}

private fun formatDraftSavedAt(timeMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timeMs))

@Composable
private fun CharacterImageCropDialog(
    uri: Uri,
    target: CharacterImageCropTarget,
    onDismiss: () -> Unit,
    onConfirm: (ImageCropFractionRect) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val colors = ChatBarTheme.colors
    var sourceSize by remember(uri) { mutableStateOf<ImageCropSize?>(null) }
    var loadFailed by remember(uri) { mutableStateOf(false) }
    var frameSize by remember(uri, target) { mutableStateOf(IntSize.Zero) }
    var scale by remember(uri, target) { mutableStateOf(1f) }
    var offset by remember(uri, target) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(uri) {
        loadFailed = false
        sourceSize = loadImageCropSize(context, uri)
        loadFailed = sourceSize == null
    }
    LaunchedEffect(sourceSize, frameSize.width, frameSize.height) {
        if (sourceSize != null && frameSize.width > 0 && frameSize.height > 0) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val size = sourceSize ?: return@rememberTransformableState
        if (frameSize.width <= 0 || frameSize.height <= 0) return@rememberTransformableState
        val nextScale = (scale * zoomChange).coerceIn(1f, 6f)
        val clamped = clampCropOffset(
            offset = ImageCropOffset(offset.x + panChange.x, offset.y + panChange.y),
            sourceWidth = size.width,
            sourceHeight = size.height,
            frameWidth = frameSize.width.toFloat(),
            frameHeight = frameSize.height.toFloat(),
            userScale = nextScale
        )
        scale = nextScale
        offset = Offset(clamped.x, clamped.y)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.background)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                CbIconButton(AppIcons.Close, "取消裁剪", onDismiss, tint = colors.foreground)
                CbText(target.title, style = ChatBarTheme.typography.heading)
                CbIconButton(
                    AppIcons.Check,
                    "确认裁剪",
                    {
                        val size = sourceSize ?: return@CbIconButton
                        if (frameSize.width <= 0 || frameSize.height <= 0) return@CbIconButton
                        onConfirm(
                            imageCropFractionRect(
                                sourceWidth = size.width,
                                sourceHeight = size.height,
                                frameWidth = frameSize.width.toFloat(),
                                frameHeight = frameSize.height.toFloat(),
                                userScale = scale,
                                offset = ImageCropOffset(offset.x, offset.y)
                            )
                        )
                    },
                    enabled = sourceSize != null && frameSize.width > 0 && frameSize.height > 0,
                    tint = colors.primary
                )
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val maxWidthPx = with(density) { maxWidth.toPx() }
                val maxHeightPx = with(density) { maxHeight.toPx() }
                val heightFromWidth = maxWidthPx / target.aspectRatio
                val cropWidthPx: Float
                val cropHeightPx: Float
                if (heightFromWidth <= maxHeightPx) {
                    cropWidthPx = maxWidthPx
                    cropHeightPx = heightFromWidth
                } else {
                    cropHeightPx = maxHeightPx
                    cropWidthPx = cropHeightPx * target.aspectRatio
                }
                val cropWidthDp = with(density) { cropWidthPx.toDp() }
                val cropHeightDp = with(density) { cropHeightPx.toDp() }
                val shape: Shape = if (target.circular) CircleShape else RoundedCornerShape(14.dp)
                Box(
                    Modifier
                        .size(width = cropWidthDp, height = cropHeightDp)
                        .clip(shape)
                        .background(Color.Black)
                        .border(1.dp, colors.border, shape)
                        .transformable(transformState)
                        .onSizeChanged { frameSize = it },
                    contentAlignment = Alignment.Center
                ) {
                    val size = sourceSize
                    if (size == null) {
                        if (loadFailed) {
                            CbText("图片无法读取", color = Color.White)
                        } else {
                            CbSpinner()
                        }
                    } else if (frameSize.width > 0 && frameSize.height > 0) {
                        val display = coverDisplaySize(
                            sourceWidth = size.width,
                            sourceHeight = size.height,
                            frameWidth = frameSize.width.toFloat(),
                            frameHeight = frameSize.height.toFloat()
                        )
                        AsyncImage(
                            model = uri,
                            contentDescription = null,
                            modifier = Modifier
                                .requiredSize(
                                    width = with(density) { display.width.toDp() },
                                    height = with(density) { display.height.toDp() }
                                )
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = offset.x
                                    translationY = offset.y
                                },
                            contentScale = ContentScale.FillBounds
                        )
                    } else {
                        CbSpinner()
                    }
                }
            }
        }
    }
}

private suspend fun loadImageCropSize(context: Context, uri: Uri): ImageCropSize? = withContext(Dispatchers.IO) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            try {
                ImageCropSize(bitmap.width.toFloat(), bitmap.height.toFloat())
            } finally {
                bitmap.recycle()
            }
        } else {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, options)
            }
            if (options.outWidth > 0 && options.outHeight > 0) {
                ImageCropSize(options.outWidth.toFloat(), options.outHeight.toFloat())
            } else {
                null
            }
        }
    }.getOrNull()
}

@Composable
private fun ImagePickerPanel(
    imagePath: String?,
    height: androidx.compose.ui.unit.Dp,
    onPick: () -> Unit,
    onClear: () -> Unit,
    onDownload: (() -> Unit)? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(10.dp)).background(ChatBarTheme.colors.muted).clickable(onClick = onPick),
            contentAlignment = Alignment.Center
        ) {
            if (!imagePath.isNullOrBlank()) {
                AsyncImage(imagePath, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
            }
            CbIcon(AppIcons.PhotoCamera, "选择图片", tint = Color.White)
        }
        if (!imagePath.isNullOrBlank()) {
            if (onDownload == null) {
                CbButton("清除图片", onClear, variant = ButtonVariant.Ghost)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton(
                        "清除图片",
                        onClear,
                        modifier = Modifier.weight(1f),
                        variant = ButtonVariant.Ghost
                    )
                    CbButton(
                        "下载图片",
                        onDownload,
                        modifier = Modifier.weight(1f),
                        variant = ButtonVariant.Outline
                    )
                }
            }
        }
    }
}

@Composable
private fun CharacterRow(
    character: CharacterInfo,
    canDelete: Boolean,
    showProfile: Boolean = true,
    mergeCharacterInfo: Boolean = false,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onEnabledChange: ((Boolean) -> Unit)? = null
) {
    CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!character.appearanceImage.isNullOrBlank()) {
                AsyncImage(character.appearanceImage, null, Modifier.size(42.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                CbText(character.name.ifBlank { "未命名角色" }, style = ChatBarTheme.typography.heading)
                val summary = if (mergeCharacterInfo) {
                    remember(character.unifiedInfo) {
                        character.unifiedInfo.lineSequence().map(String::trim)
                            .filter(String::isNotBlank).take(2).joinToString(" ")
                    }
                } else character.profile
                if (showProfile && summary.isNotBlank()) {
                    CbText(summary, color = ChatBarTheme.colors.mutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                character.fishAudioVoice?.let { voice ->
                    CbText("音色：${voice.title}", color = ChatBarTheme.colors.mutedForeground, maxLines = 1)
                }
            }
            if (onEnabledChange != null) {
                Box(Modifier.size(48.dp).semantics { contentDescription = "启用人物：${character.name}" }
                    .toggleable(character.enabled, role = Role.Switch, onValueChange = onEnabledChange),
                    contentAlignment = Alignment.Center) {
                    CbSwitch(character.enabled, onCheckedChange = null)
                }
            }
            CbIconButton(AppIcons.Edit, "编辑", onEdit, tint = ChatBarTheme.colors.primary)
            if (canDelete) CbIconButton(AppIcons.Delete, "删除", onDelete, tint = ChatBarTheme.colors.destructive)
        }
    }
}

@Composable
private fun DocumentRow(document: DocumentInfo, onEdit: () -> Unit, onDelete: () -> Unit) {
    CbSurface(Modifier.fillMaxWidth().clickable(onClick = onEdit), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CbIcon(AppIcons.Article, null, tint = ChatBarTheme.colors.mutedForeground)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                CbText(document.fileName, style = ChatBarTheme.typography.heading)
                CbText(document.filePath, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption, maxLines = 1)
            }
            CbIconButton(AppIcons.Edit, "编辑", onEdit, tint = ChatBarTheme.colors.primary)
            CbIconButton(AppIcons.Delete, "删除", onDelete, tint = ChatBarTheme.colors.destructive)
        }
    }
}

@Composable
private fun CharacterAutoFillDialog(
    dialogVisible: Boolean,
    onCropCoverAvatar: (String) -> Unit,
    state: CharacterAutoFillUiState,
    unifiedCurrentCharacters: List<CharacterInfo>?,
    progress: AiStreamProgress,
    models: List<ModelConfig>,
    defaultModelId: String?,
    researchSourceMode: CharacterResearchSourceMode,
    onResearchSourceModeChange: (CharacterResearchSourceMode) -> Unit,
    onDismiss: () -> Unit,
    onPickImages: (((Result<List<String>>) -> Unit) -> Unit),
    onPickDocument: (((Result<CharacterReferenceDocument>) -> Unit) -> Unit),
    onDeleteImage: (String?) -> Unit,
    onGenerate: (String, String?, List<String>, CharacterReferenceDocument?, CharacterResearchOptions) -> Unit,
    onRegenerateFinal: (
        String,
        String?,
        List<String>,
        CharacterReferenceDocument?,
        CharacterResearchOptions,
        Boolean
    ) -> Unit,
    onGenerateCover: (String?) -> Unit,
    onCancel: () -> Unit,
    onCancelCover: () -> Unit,
    onApply: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    var sourceImagePaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var importingImages by remember { mutableStateOf(false) }
    var imageImportError by remember { mutableStateOf<String?>(null) }
    var disposed by remember { mutableStateOf(false) }
    var referenceDocument by remember { mutableStateOf<CharacterReferenceDocument?>(null) }
    var referenceDocumentError by remember { mutableStateOf<String?>(null) }
    var manualUrlsText by remember { mutableStateOf("") }
    var selectedModelId by remember { mutableStateOf<String?>(null) }
    val modelOptions = remember(models, defaultModelId) {
        val defaultModelLabel = models.firstOrNull { it.id == defaultModelId }?.autoFillLabel()
        listOf(AutoFillModelOption(null, defaultModelLabel?.let { "默认模型：$it" } ?: "默认模型")) +
            models.map { AutoFillModelOption(it.id, it.autoFillLabel()) }
    }
    val selectedModel = modelOptions.firstOrNull { it.id == selectedModelId } ?: modelOptions.first()
    val bodyScroll = rememberScrollState()
    val busy = state.isGenerating || state.coverImage.isGenerating || importingImages
    val manualUrlValidation = remember(manualUrlsText) { validateManualResearchUrls(manualUrlsText) }
    val manualModeReady = !researchSourceMode.usesManualUrls() ||
        (manualUrlValidation.isValid && manualUrlValidation.urls.isNotEmpty())
    val researchOptions = CharacterResearchOptions(
        mode = researchSourceMode,
        urls = if (researchSourceMode.usesManualUrls()) {
            manualUrlValidation.urls
        } else {
            emptyList()
        }
    )
    fun clearSourceImage() {
        sourceImagePaths.forEach(onDeleteImage)
        sourceImagePaths = emptyList()
    }
    val retainedSourceImagePaths by rememberUpdatedState(sourceImagePaths)
    DisposableEffect(Unit) {
        onDispose {
            disposed = true
            retainedSourceImagePaths.forEach(onDeleteImage)
        }
    }
    LaunchedEffect(models) {
        if (selectedModelId != null && models.none { it.id == selectedModelId }) {
            selectedModelId = null
        }
    }
    if (!dialogVisible) return
    CbDialog(
        onDismissRequest = {
            if (!busy) {
                clearSourceImage()
                onDismiss()
            }
        },
        title = "AI 自动填充",
        modifier = Modifier.heightIn(max = 760.dp),
        dismiss = {
            if (state.isGenerating) {
                CbButton("取消生成", onCancel, variant = ButtonVariant.Destructive)
            } else if (state.coverImage.isGenerating) {
                CbButton("取消封面设计", onCancelCover, variant = ButtonVariant.Destructive)
            } else {
                CbButton(
                    "关闭",
                    {
                        clearSourceImage()
                        onDismiss()
                    },
                    variant = ButtonVariant.Ghost,
                    enabled = !importingImages
                )
            }
        },
        confirm = {
            CbButton(
                "应用",
                {
                    clearSourceImage()
                    onApply()
                },
                enabled = state.draft != null && !busy
            )
        },
        dismissOnClickOutside = false,
        dismissOnBackPress = false
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(bodyScroll),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CbField("本次使用模型") {
                CbSelect(
                    value = selectedModel,
                    options = modelOptions,
                    optionLabel = { it.label },
                    onValueChange = { selectedModelId = it.id },
                    placeholder = "本次使用模型"
                )
            }
            CharacterResearchSourceSelector(
                mode = researchSourceMode,
                onModeChange = onResearchSourceModeChange,
                manualUrlsText = manualUrlsText,
                onManualUrlsTextChange = { manualUrlsText = it },
                manualUrlValidation = manualUrlValidation,
                busy = busy
            )
            CbField("角色信息与扮演要求") {
                CbInput(
                    input,
                    { input = it },
                    placeholder = "写下想玩的角色、世界观、玩法偏好、互动要求……",
                    singleLine = false,
                    minLines = 6
                )
            }
            CbField("参考图片", description = "支持一次多选；AI 按下方编号顺序阅读图片。继续添加会排在末尾。") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sourceImagePaths, key = { it }) { path ->
                            Column(Modifier.width(112.dp)) {
                                CbText("第 ${sourceImagePaths.indexOf(path) + 1} 张", style = ChatBarTheme.typography.caption)
                                AsyncImage(
                                    model = path,
                                    contentDescription = "参考图片 ${sourceImagePaths.indexOf(path) + 1}",
                                    modifier = Modifier.size(112.dp),
                                    contentScale = ContentScale.Fit
                                )
                                CbButton(
                                    "移除",
                                    {
                                        sourceImagePaths = sourceImagePaths - path
                                        onDeleteImage(path)
                                    },
                                    enabled = !busy,
                                    variant = ButtonVariant.Ghost
                                )
                            }
                        }
                    }
                    CbButton(
                        if (importingImages) "正在导入图片…" else "添加图片（可多选）",
                        {
                            importingImages = true
                            imageImportError = null
                            onPickImages { result ->
                                importingImages = false
                                result.fold(
                                    onSuccess = { paths ->
                                        if (disposed) paths.forEach(onDeleteImage)
                                        else sourceImagePaths = sourceImagePaths + paths
                                    },
                                    onFailure = { imageImportError = "导入图片失败：${it.message ?: "未知错误"}" }
                                )
                            }
                        },
                        enabled = !busy,
                        variant = ButtonVariant.Outline
                    )
                    imageImportError?.let { CbText(it, color = ChatBarTheme.colors.destructive) }
                }
            }
            CbField("参考文档") {
                ReferenceDocumentPickerPanel(
                    document = referenceDocument,
                    error = referenceDocumentError,
                    busy = busy,
                    onPick = {
                        onPickDocument { result ->
                            result.fold(
                                onSuccess = { document ->
                                    referenceDocument = document
                                    referenceDocumentError = null
                                },
                                onFailure = { error ->
                                    referenceDocumentError = error.message ?: "读取参考文档失败"
                                }
                            )
                        }
                    },
                    onClear = {
                        referenceDocument = null
                        referenceDocumentError = null
                    }
                )
            }
            if (state.isGenerating) {
                CbButton(
                    "取消生成",
                    onCancel,
                    enabled = true,
                    variant = ButtonVariant.Destructive
                )
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton(
                        "生成候选",
                        {
                            onGenerate(
                                input,
                                selectedModel.id,
                                sourceImagePaths,
                                referenceDocument,
                                researchOptions
                            )
                        },
                        modifier = Modifier.weight(1f),
                        enabled = (
                            input.isNotBlank() ||
                                sourceImagePaths.isNotEmpty() ||
                                referenceDocument != null ||
                                researchOptions.urls.isNotEmpty()
                            ) && manualModeReady && !busy,
                        variant = ButtonVariant.Secondary
                    )
                    CbButton(
                        "AI设计封面",
                        { onGenerateCover(null) },
                        modifier = Modifier.weight(1f),
                        enabled = state.draft != null && !busy,
                        variant = ButtonVariant.Outline
                    )
                }
                if (state.checkpoint != null) {
                    CbButton(
                        if (state.draft != null) "仅重做最终结果" else "从断点继续",
                        {
                            onRegenerateFinal(
                                input,
                                selectedModel.id,
                                sourceImagePaths,
                                referenceDocument,
                                researchOptions,
                                state.draft != null
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = (
                            input.isNotBlank() ||
                                sourceImagePaths.isNotEmpty() ||
                                referenceDocument != null ||
                                researchOptions.urls.isNotEmpty()
                            ) && manualModeReady && !busy,
                        variant = ButtonVariant.Outline
                    )
                }
            }
            AiStreamProgressPanel(progress)
            if (state.progressLines.isNotEmpty()) {
                GenerationProgressPanel(
                    active = state.isGenerating,
                    statusText = state.statusText.ifBlank { "正在生成角色卡候选" },
                    progressLines = state.progressLines
                )
            }
            if (state.isGenerating) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbSpinner()
                    CbText(state.statusText.ifBlank { "正在生成角色卡候选" }, color = ChatBarTheme.colors.mutedForeground)
                }
            }
            state.draft?.let { draft ->
                AutoFillDraftPreview(draft, unifiedCurrentCharacters)
                CbDivider()
            }
            if (state.streamingText.isNotBlank() && state.draft == null) {
                AutoFillRawStreamPreview(state.streamingText)
            }
            state.error?.takeIf(String::isNotBlank)?.let { error ->
                CbSurface(
                    Modifier.fillMaxWidth(),
                    color = ChatBarTheme.colors.muted,
                    border = BorderStroke(1.dp, ChatBarTheme.colors.destructive)
                ) {
                    CbText(
                        error,
                        Modifier.padding(12.dp),
                        color = ChatBarTheme.colors.destructive
                    )
                }
            }
            CoverImagePreview(
                state = state.coverImage,
                title = "封面候选",
                onCancel = onCancelCover,
                onCropAvatar = onCropCoverAvatar
            )
            state.researchDebug?.takeIf(ResearchDebugSnapshot::hasContent)?.let { debug ->
                CbDivider()
                ResearchDebugPanel(debug)
            }
            state.visibleOutputs.asReversed().forEach { output ->
                DebugTextBlock(output.title, output.text)
            }
        }
    }
}

@Composable
private fun CharacterRewriteDialog(
    dialogVisible: Boolean,
    onCropCoverAvatar: (String) -> Unit,
    state: CharacterRewriteUiState,
    progress: AiStreamProgress,
    models: List<ModelConfig>,
    defaultModelId: String?,
    researchSourceMode: CharacterResearchSourceMode,
    onResearchSourceModeChange: (CharacterResearchSourceMode) -> Unit,
    onDismiss: () -> Unit,
    onPickDocument: (((Result<CharacterReferenceDocument>) -> Unit) -> Unit),
    onGenerate: (String, String?, CharacterReferenceDocument?, CharacterResearchOptions) -> Unit,
    onRegenerateFinal: (
        String,
        String?,
        CharacterReferenceDocument?,
        CharacterResearchOptions,
        Boolean
    ) -> Unit,
    onGenerateCover: (String?) -> Unit,
    onCancel: () -> Unit,
    onCancelCover: () -> Unit,
    onApply: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    var referenceDocument by remember { mutableStateOf<CharacterReferenceDocument?>(null) }
    var referenceDocumentError by remember { mutableStateOf<String?>(null) }
    var manualUrlsText by remember { mutableStateOf("") }
    var selectedModelId by remember { mutableStateOf<String?>(null) }
    val modelOptions = remember(models, defaultModelId) {
        val defaultModelLabel = models.firstOrNull { it.id == defaultModelId }?.autoFillLabel()
        listOf(AutoFillModelOption(null, defaultModelLabel?.let { "默认模型：$it" } ?: "默认模型")) +
            models.map { AutoFillModelOption(it.id, it.autoFillLabel()) }
    }
    val selectedModel = modelOptions.firstOrNull { it.id == selectedModelId } ?: modelOptions.first()
    val bodyScroll = rememberScrollState()
    val busy = state.isGenerating || state.coverImage.isGenerating
    val manualUrlValidation = remember(manualUrlsText) { validateManualResearchUrls(manualUrlsText) }
    val manualModeReady = !researchSourceMode.usesManualUrls() ||
        (manualUrlValidation.isValid && manualUrlValidation.urls.isNotEmpty())
    val researchOptions = CharacterResearchOptions(
        mode = researchSourceMode,
        urls = if (researchSourceMode.usesManualUrls()) {
            manualUrlValidation.urls
        } else {
            emptyList()
        }
    )
    LaunchedEffect(models) {
        if (selectedModelId != null && models.none { it.id == selectedModelId }) {
            selectedModelId = null
        }
    }
    if (!dialogVisible) return
    CbDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = "AI 自动改写",
        modifier = Modifier.heightIn(max = 760.dp),
        dismiss = {
            if (state.isGenerating) {
                CbButton("取消生成", onCancel, variant = ButtonVariant.Destructive)
            } else if (state.coverImage.isGenerating) {
                CbButton("取消封面设计", onCancelCover, variant = ButtonVariant.Destructive)
            } else {
                CbButton("关闭", onDismiss, variant = ButtonVariant.Ghost)
            }
        },
        confirm = {
            CbButton(
                "应用改写",
                onApply,
                enabled = state.draft != null && !busy
            )
        },
        dismissOnClickOutside = false,
        dismissOnBackPress = false
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(bodyScroll),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CbField("本次使用模型") {
                CbSelect(
                    value = selectedModel,
                    options = modelOptions,
                    optionLabel = { it.label },
                    onValueChange = { selectedModelId = it.id },
                    placeholder = "本次使用模型"
                )
            }
            CharacterResearchSourceSelector(
                mode = researchSourceMode,
                onModeChange = onResearchSourceModeChange,
                manualUrlsText = manualUrlsText,
                onManualUrlsTextChange = { manualUrlsText = it },
                manualUrlValidation = manualUrlValidation,
                busy = busy
            )
            CbField("改写要求") {
                CbInput(
                    input,
                    { input = it },
                    placeholder = "写下要如何基于当前角色卡改写，例如更冷淡、新增助手、删掉某个配角、清空背景经历……",
                    singleLine = false,
                    minLines = 6
                )
            }
            CbField("参考文档") {
                ReferenceDocumentPickerPanel(
                    document = referenceDocument,
                    error = referenceDocumentError,
                    busy = busy,
                    onPick = {
                        onPickDocument { result ->
                            result.fold(
                                onSuccess = { document ->
                                    referenceDocument = document
                                    referenceDocumentError = null
                                },
                                onFailure = { error ->
                                    referenceDocumentError = error.message ?: "读取参考文档失败"
                                }
                            )
                        }
                    },
                    onClear = {
                        referenceDocument = null
                        referenceDocumentError = null
                    }
                )
            }
            if (state.isGenerating) {
                CbButton(
                    "取消生成",
                    onCancel,
                    enabled = true,
                    variant = ButtonVariant.Destructive
                )
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton(
                        "生成改写",
                        { onGenerate(input, selectedModel.id, referenceDocument, researchOptions) },
                        modifier = Modifier.weight(1f),
                        enabled = input.isNotBlank() && manualModeReady && !state.coverImage.isGenerating,
                        variant = ButtonVariant.Secondary
                    )
                    CbButton(
                        "AI设计封面",
                        { onGenerateCover(null) },
                        modifier = Modifier.weight(1f),
                        enabled = state.draft != null && !state.coverImage.isGenerating,
                        variant = ButtonVariant.Outline
                    )
                }
                if (state.checkpoint != null) {
                    CbButton(
                        if (state.draft != null) "仅重做最终结果" else "从断点继续",
                        {
                            onRegenerateFinal(
                                input,
                                selectedModel.id,
                                referenceDocument,
                                researchOptions,
                                state.draft != null
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = input.isNotBlank() && manualModeReady && !state.coverImage.isGenerating,
                        variant = ButtonVariant.Outline
                    )
                }
            }
            AiStreamProgressPanel(progress)
            if (state.progressLines.isNotEmpty()) {
                GenerationProgressPanel(
                    active = state.isGenerating,
                    statusText = state.statusText.ifBlank { "正在改写角色卡候选" },
                    progressLines = state.progressLines
                )
            }
            if (state.isGenerating) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbSpinner()
                    CbText(state.statusText.ifBlank { "正在改写角色卡候选" }, color = ChatBarTheme.colors.mutedForeground)
                }
            }
            state.draft?.let {
                RewriteDiffPreview(state.diff)
                CbDivider()
            }
            if (state.streamingText.isNotBlank() && state.draft == null) {
                AutoFillRawStreamPreview(state.streamingText)
            }
            state.error?.takeIf(String::isNotBlank)?.let { error ->
                CbSurface(
                    Modifier.fillMaxWidth(),
                    color = ChatBarTheme.colors.muted,
                    border = BorderStroke(1.dp, ChatBarTheme.colors.destructive)
                ) {
                    CbText(
                        error,
                        Modifier.padding(12.dp),
                        color = ChatBarTheme.colors.destructive
                    )
                }
            }
            CoverImagePreview(
                state = state.coverImage,
                title = "封面候选",
                onCancel = onCancelCover,
                onCropAvatar = onCropCoverAvatar
            )
            state.researchDebug?.takeIf(ResearchDebugSnapshot::hasContent)?.let { debug ->
                CbDivider()
                ResearchDebugPanel(debug)
            }
            state.visibleOutputs.asReversed().forEach { output ->
                DebugTextBlock(output.title, output.text)
            }
        }
    }
}

@Composable
private fun ReferenceDocumentPickerPanel(
    document: CharacterReferenceDocument?,
    error: String?,
    busy: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit
) {
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(
            1.dp,
            if (error.isNullOrBlank()) ChatBarTheme.colors.border else ChatBarTheme.colors.destructive
        )
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (document == null) {
                CbText("未选择文档", color = ChatBarTheme.colors.mutedForeground)
            } else {
                CbText(document.fileName, style = ChatBarTheme.typography.heading)
                CbText(
                    "${document.content.length} 字符；生成时临时检索，不会加入角色卡文档库",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                if (document.content.length > CHARACTER_REFERENCE_DOCUMENT_WARNING_CHARS) {
                    CbText(
                        "文档超过 100 万字符；生成时向量化可能耗时较长，并产生较多嵌入调用。",
                        color = ChatBarTheme.colors.warning,
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
            CbText(
                "支持 TXT、MD、JSON，最多 500 万字符；RAG 检索 Top 20 卡片后按资料流程清洗整理。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CbButton(
                    if (document == null) "选择文档" else "更换文档",
                    onPick,
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    variant = ButtonVariant.Outline
                )
                if (document != null) {
                    CbButton(
                        "移除",
                        onClear,
                        enabled = !busy,
                        variant = ButtonVariant.Ghost
                    )
                }
            }
            error?.takeIf(String::isNotBlank)?.let {
                CbText(it, color = ChatBarTheme.colors.destructive)
            }
        }
    }
}

@Composable
private fun ResearchDebugPanel(debug: ResearchDebugSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CbText("资料调试", style = ChatBarTheme.typography.heading)
        debug.brief?.takeIf(ResearchBriefVisible::hasBriefText)?.let { brief ->
            DebugTextBlock(
                title = "整理后的资料",
                text = buildString {
                    if (brief.facts.isNotEmpty()) {
                        appendLine("facts:")
                        brief.facts.forEachIndexed { index, fact -> appendLine("${index + 1}. $fact") }
                    }
                    if (brief.notes.isNotEmpty()) {
                        if (brief.facts.isNotEmpty()) appendLine()
                        appendLine("notes:")
                        brief.notes.forEachIndexed { index, note -> appendLine("${index + 1}. $note") }
                    }
                }.trim()
            )
        }
        if (debug.briefFailureReason.isNotBlank() || debug.briefRawResponsePreview.isNotBlank()) {
            DebugTextBlock(
                title = "资料整理失败",
                text = buildString {
                    if (debug.briefFailureReason.isNotBlank()) {
                        appendLine("reason=${debug.briefFailureReason}")
                    }
                    if (debug.briefRawResponsePreview.isNotBlank()) {
                        if (isNotEmpty()) appendLine()
                        appendLine("raw:")
                        append(debug.briefRawResponsePreview)
                    }
                }.trim()
            )
        }
        if (debug.sources.isNotEmpty()) {
            CbText("获取并清洗后的内容", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            debug.sources.asReversed().forEach { source ->
                DebugTextBlock(
                    title = "[${source.sourceId}] ${source.title}",
                    text = buildString {
                        appendLine("type=${source.sourceType}; query=${source.query}")
                        appendLine(source.url)
                        appendLine()
                        append(source.excerpt)
                    }.trim()
                )
            }
        }
        debug.plan?.let { plan ->
            DebugTextBlock(
                title = "资料规划",
                text = buildString {
                    appendLine("needSearch=${plan.needSearch}")
                    if (plan.reason.isNotBlank()) appendLine("reason=${plan.reason}")
                    plan.queries.forEachIndexed { index, query ->
                        appendLine("${index + 1}. [P${query.priority}] ${query.query}")
                    }
                }.trim()
            )
        }
    }
}

private object ResearchBriefVisible {
    fun hasBriefText(brief: com.example.chatbar.domain.search.ResearchBrief): Boolean =
        brief.facts.isNotEmpty() || brief.notes.isNotEmpty()
}

@Composable
private fun rememberCopyHandler(): (String) -> Unit {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    return remember(context, clipboardManager) {
        { text ->
            clipboardManager.setText(AnnotatedString(text))
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun DebugTextBlock(title: String, text: String) {
    if (text.isBlank()) return
    val copy = rememberCopyHandler()
    val interactionSource = remember { MutableInteractionSource() }
    CbSurface(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
                onLongClick = { copy(text) }
            ),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CbText(title, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            CbText(text)
        }
    }
}

@Composable
private fun GenerationProgressPanel(
    active: Boolean,
    statusText: String,
    progressLines: List<String>
) {
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) CbSpinner()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CbText("执行进度", style = ChatBarTheme.typography.heading)
                    CbText(statusText, color = ChatBarTheme.colors.mutedForeground)
                }
            }
            progressLines.takeLast(8).forEachIndexed { index, line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText(
                        "${progressLines.size - progressLines.takeLast(8).size + index + 1}.",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                    CbText(
                        line,
                        modifier = Modifier.weight(1f),
                        color = if (index == progressLines.takeLast(8).lastIndex) {
                            ChatBarTheme.colors.foreground
                        } else {
                            ChatBarTheme.colors.mutedForeground
                        },
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
        }
    }
}

@Composable
private fun AutoFillRawStreamPreview(rawText: String) {
    val previewText = remember(rawText) {
        rawText.takeLast(LIVE_STREAM_PREVIEW_MAX_CHARS)
    }
    val omittedChars = rawText.length - previewText.length
    val copy = rememberCopyHandler()
    val interactionSource = remember { MutableInteractionSource() }
    CbSurface(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
                onLongClick = { copy(rawText) }
            ),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CbText("实时输出", style = ChatBarTheme.typography.heading)
            if (omittedChars > 0) {
                CbText(
                    "已省略前 ${omittedChars} 字，完整输出仍用于候选解析",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            CbText(previewText, color = ChatBarTheme.colors.mutedForeground)
        }
    }
}

private const val LIVE_STREAM_PREVIEW_MAX_CHARS = 4_000

@Composable
private fun CoverImagePreview(
    state: CharacterCoverImageUiState,
    title: String,
    onCancel: (() -> Unit)? = null,
    onApply: (() -> Unit)? = null,
    onDiscard: (() -> Unit)? = null,
    onCropAvatar: (String) -> Unit
) {
    var showFullImage by remember(state.path) { mutableStateOf(false) }
    val imageModel: Any? = state.preview ?: state.path
    val hasImageStatus = state.isGenerating ||
        imageModel != null ||
        state.error?.isNotBlank() == true ||
        state.promptText.isNotBlank()
    if (!hasImageStatus) return
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(
            1.dp,
            if (state.error.isNullOrBlank()) ChatBarTheme.colors.border else ChatBarTheme.colors.destructive
        )
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CbText(title, style = ChatBarTheme.typography.heading)
            imageModel?.let { model ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ChatBarTheme.colors.background),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model, "完整封面预览",
                        Modifier.fillMaxSize().clickable(enabled = state.path != null && !state.isGenerating) {
                            showFullImage = true
                        },
                        contentScale = ContentScale.Fit
                    )
                }
            }
            state.path?.takeIf { !state.isGenerating }?.let { path ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton("查看完整图片", { showFullImage = true }, Modifier.weight(1f), variant = ButtonVariant.Secondary)
                    CbButton("裁剪头像", { onCropAvatar(path) }, Modifier.weight(1f), variant = ButtonVariant.Secondary)
                }
                state.avatarPath?.let { avatarPath ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AsyncImage(avatarPath, "裁剪后的头像", Modifier.size(56.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                        CbText("头像裁剪已设置，应用封面时生效")
                    }
                }
            }
            if (state.isGenerating) {
                CbProgress(state.progress.coerceAtLeast(0.04f))
                CbText(
                    state.statusText.ifBlank { "正在生成封面" },
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                if (onCancel != null) {
                    CbButton(
                        "取消封面设计",
                        onCancel,
                        modifier = Modifier.fillMaxWidth(),
                        variant = ButtonVariant.Destructive
                    )
                }
            } else if (imageModel != null && onDiscard != null) {
                val hasSavedCandidate = !state.path.isNullOrBlank()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbButton(
                        "取消",
                        onDiscard,
                        modifier = Modifier.weight(1f),
                        variant = ButtonVariant.Ghost
                    )
                    if (onApply != null && hasSavedCandidate) {
                        CbButton(
                            "应用封面",
                            onApply,
                            modifier = Modifier.weight(1f),
                            variant = ButtonVariant.Default
                        )
                    }
                }
            }
            state.error?.takeIf(String::isNotBlank)?.let { error ->
                CbText(error, color = ChatBarTheme.colors.destructive)
            }
            if (imageModel == null && state.promptText.isNotBlank()) {
                CbText(state.promptText, color = ChatBarTheme.colors.mutedForeground)
            }
        }
    }
    if (showFullImage) {
        state.path?.let { path ->
            ImagePreviewDialog(path = path, onDismiss = { showFullImage = false })
        }
    }
}

@Composable
private fun AutoFillDraftPreview(draft: CharacterAutoFillDraft, unifiedCurrentCharacters: List<CharacterInfo>?) {
    val unifiedPreview = remember(draft, unifiedCurrentCharacters) {
        unifiedCurrentCharacters?.let { current ->
            var previewId = 0
            val byId = current.associateBy { it.id }
            CharacterAutoFillService.mergeCharacters(
                current,
                draft.characters,
                idFactory = { "__autofill_preview_${previewId++}" },
                mergeCharacterInfo = true
            ).filter { it != byId[it.id] }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CbText("候选预览", style = ChatBarTheme.typography.heading)
        PreviewField("角色卡名称", draft.name)
        PreviewField("开场白", draft.greeting)
        PreviewField("基本设定", draft.basicSetting)
        PreviewField("NovelAI 默认风格", draft.defaultImagePrompt)
        if (unifiedPreview != null) {
            unifiedPreview.forEachIndexed { index, character ->
                CandidateCharacterPreview(index, character.name) {
                    CharacterPreviewField("角色信息", character.unifiedInfo)
                    CharacterPreviewField("NAI 人物提示词", character.imagePrompt)
                }
            }
        } else draft.characters.forEachIndexed { index, character ->
            CandidateCharacterPreview(index, character.name) {
                CharacterPreviewField("简介", character.profile)
                CharacterPreviewField("外貌", character.appearance)
                CharacterPreviewField("服装", character.clothing)
                CharacterPreviewField("能力", character.abilities)
                CharacterPreviewField("习惯/爱好", character.habits)
                CharacterPreviewField("背景", character.background)
                CharacterPreviewField("关系", character.relationships)
                CharacterPreviewField("语气", character.speakingStyle)
                CharacterPreviewField("NAI 人物提示词", character.imagePrompt)
            }
        }
    }
}

@Composable
private fun CandidateCharacterPreview(index: Int, name: String, content: @Composable () -> Unit) {
    CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CbText("人物 ${index + 1}: ${name.ifBlank { "未命名" }}", style = ChatBarTheme.typography.heading)
            content()
        }
    }
}

@Composable
private fun PreviewPatchField(label: String, value: String?) {
    if (value == null) return
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CbText(label, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            CbText(value.ifEmpty { "（清空）" })
        }
    }
}

@Composable
private fun PreviewPatchInline(label: String, value: String?) {
    if (value == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        CbText(label, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
        CbText(value.ifEmpty { "（清空）" })
    }
}

@Composable
private fun PreviewField(label: String, value: String) {
    if (value.isBlank()) return
    val copy = rememberCopyHandler()
    val interactionSource = remember { MutableInteractionSource() }
    CbSurface(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
                onLongClick = { copy(value) }
            ),
        color = ChatBarTheme.colors.muted,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CbText(label, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            CbText(value)
        }
    }
}

@Composable
private fun CharacterPreviewField(label: String, value: String) {
    if (value.isBlank()) return
    val copy = rememberCopyHandler()
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
                onLongClick = { copy(value) }
            ),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        CbText(label, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
        CbText(value)
    }
}

@Composable
private fun CharacterResearchSourceSelector(
    mode: CharacterResearchSourceMode,
    onModeChange: (CharacterResearchSourceMode) -> Unit,
    manualUrlsText: String,
    onManualUrlsTextChange: (String) -> Unit,
    manualUrlValidation: ManualResearchUrlValidation,
    busy: Boolean
) {
    CbField(
        "资料来源",
        description = when (mode) {
            CharacterResearchSourceMode.NONE -> "不联网；仍可叠加上传参考文档。"
            CharacterResearchSourceMode.ENCYCLOPEDIA_SEARCH ->
                "自动判断是否需要检索萌娘百科/Wikipedia；仍可叠加上传参考文档。"
            CharacterResearchSourceMode.MANUAL_URLS ->
                "只读取输入页面，不搜索、不递归抓取链接；仍可叠加上传参考文档。"
            CharacterResearchSourceMode.ENCYCLOPEDIA_SEARCH_AND_MANUAL_URLS ->
                "同时执行 AI 百科搜索并读取输入页面；两类资料合并整理，仍可叠加上传参考文档。"
        }
    ) {
        CbSelect(
            value = mode,
            options = CharacterResearchSourceMode.entries,
            optionLabel = CharacterResearchSourceMode::displayLabel,
            onValueChange = onModeChange,
            placeholder = "选择资料来源",
            enabled = !busy
        )
    }
    if (mode.usesManualUrls()) {
        CbField(
            "指定网址",
            description = "每行一个 HTTP(S) 地址，最多 5 个。网址仅保留到当前对话框关闭。"
        ) {
            CbInput(
                value = manualUrlsText,
                onValueChange = onManualUrlsTextChange,
                placeholder = "https://example.com/page",
                enabled = !busy,
                singleLine = false,
                minLines = 4,
                isError = manualUrlValidation.errors.isNotEmpty()
            )
        }
        manualUrlValidation.errors.takeIf(List<String>::isNotEmpty)?.let { errors ->
            CbText(
                errors.joinToString("\n"),
                color = ChatBarTheme.colors.destructive,
                style = ChatBarTheme.typography.caption
            )
        }
        if (manualUrlValidation.hasCleartextHttp) {
            CbText(
                "HTTP 未加密，页面内容可能被中途篡改。建议优先使用 HTTPS。",
                color = ChatBarTheme.colors.destructive,
                style = ChatBarTheme.typography.caption
            )
        }
    }
}

private fun CharacterResearchSourceMode.displayLabel(): String = when (this) {
    CharacterResearchSourceMode.NONE -> "不联网"
    CharacterResearchSourceMode.ENCYCLOPEDIA_SEARCH -> "百科搜索"
    CharacterResearchSourceMode.MANUAL_URLS -> "指定网址"
    CharacterResearchSourceMode.ENCYCLOPEDIA_SEARCH_AND_MANUAL_URLS -> "百科搜索 + 指定网址"
}

@Composable
private fun CharacterAvatarEditor(
    character: CharacterInfo,
    structured: Boolean,
    state: CharacterAvatarImageUiState,
    freeformPrompt: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
    onDownloadCurrent: () -> Unit,
    onFreeformPromptChange: (String) -> Unit,
    onGenerate: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onApply: () -> Unit,
    onDownloadCandidate: (String) -> Unit
) {
    val stateBelongsToCharacter = state.characterId == character.id
    val anotherCandidatePending = state.characterId != null && !stateBelongsToCharacter &&
        (state.isGenerating || !state.path.isNullOrBlank())
    val promptReady = if (structured) character.imagePrompt.isNotBlank() else freeformPrompt.isNotBlank()
    CbField(
        "人物专属头像",
        description = "用于聊天对白、内心气泡与朋友圈，不会发送给对话 AI。"
    ) {
        CbSurface(
            Modifier.fillMaxWidth(),
            color = ChatBarTheme.colors.muted,
            border = BorderStroke(1.dp, ChatBarTheme.colors.border)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(88.dp).clip(CircleShape).background(ChatBarTheme.colors.background),
                    contentAlignment = Alignment.Center
                ) {
                    if (!character.appearanceImage.isNullOrBlank()) {
                        AsyncImage(
                            character.appearanceImage,
                            "${character.name.ifBlank { "人物" }}专属头像",
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        CbText(
                            character.name.trim().take(1).ifBlank { "?" },
                            style = ChatBarTheme.typography.heading,
                            color = ChatBarTheme.colors.mutedForeground
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CbButton(
                        if (character.appearanceImage.isNullOrBlank()) "上传头像" else "替换头像",
                        onPick,
                        modifier = Modifier.fillMaxWidth(),
                        variant = ButtonVariant.Outline
                    )
                    if (!character.appearanceImage.isNullOrBlank()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CbButton("移除", onClear, Modifier.weight(1f), variant = ButtonVariant.Ghost)
                            CbButton("保存相册", onDownloadCurrent, Modifier.weight(1f), variant = ButtonVariant.Ghost)
                        }
                    }
                }
            }
        }
    }
    if (!structured) {
        CbField(
            "本次头像正向 Prompt",
            description = "输入完整画风与人物 tags；仅保留到退出当前角色卡编辑页。"
        ) {
            CbInput(
                freeformPrompt,
                onFreeformPromptChange,
                placeholder = "输入完整 NovelAI 正向 Prompt",
                singleLine = false,
                minLines = 3
            )
        }
    }
    CbButton(
        "生成头像候选",
        onGenerate,
        modifier = Modifier.fillMaxWidth(),
        enabled = promptReady && !anotherCandidatePending &&
            !(stateBelongsToCharacter && (state.isGenerating || !state.path.isNullOrBlank())),
        variant = ButtonVariant.Secondary
    )
    if (!promptReady) {
        CbText(
            if (structured) "请先填写 NovelAI 人物提示词。" else "请先输入完整 NovelAI 正向 Prompt。",
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption
        )
    }
    if (anotherCandidatePending) {
        CbText(
            "另一人物仍有头像生成或候选，请先处理。",
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption
        )
    }
    if (stateBelongsToCharacter) {
        val candidateModel: Any? = state.preview ?: state.path
        if (candidateModel != null || state.isGenerating || !state.error.isNullOrBlank()) {
            CbSurface(
                Modifier.fillMaxWidth(),
                color = ChatBarTheme.colors.muted,
                border = BorderStroke(
                    1.dp,
                    if (state.error.isNullOrBlank()) ChatBarTheme.colors.border else ChatBarTheme.colors.destructive
                )
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CbText("头像候选", style = ChatBarTheme.typography.heading)
                    candidateModel?.let { model ->
                        Box(
                            Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(10.dp))
                                .background(ChatBarTheme.colors.background),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                    if (state.isGenerating) {
                        CbProgress(state.progress.coerceAtLeast(0.04f))
                        CbText(
                            state.statusText.ifBlank { "正在生成头像" },
                            color = ChatBarTheme.colors.mutedForeground,
                            style = ChatBarTheme.typography.caption
                        )
                        CbButton(
                            "取消生成",
                            onCancel,
                            modifier = Modifier.fillMaxWidth(),
                            variant = ButtonVariant.Destructive
                        )
                    } else if (!state.path.isNullOrBlank()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CbButton("丢弃", onDiscard, Modifier.weight(1f), variant = ButtonVariant.Ghost)
                            CbButton(
                                "保存相册",
                                { onDownloadCandidate(state.path) },
                                Modifier.weight(1f),
                                variant = ButtonVariant.Outline
                            )
                            CbButton("应用", onApply, Modifier.weight(1f))
                        }
                    }
                    CharacterAvatarPromptDebug(state)
                    state.error?.takeIf(String::isNotBlank)?.let { error ->
                        CbText(error, color = ChatBarTheme.colors.destructive)
                    }
                }
            }
        }
    }
}

@Composable
private fun CharacterAvatarPromptDebug(state: CharacterAvatarImageUiState) {
    val blocks = listOf(
        "最终送入 NovelAI 的正向 Prompt" to state.promptText
    ).filter { (_, text) -> text.isNotBlank() }
    if (blocks.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { (title, text) ->
            PromptDebugBlock(title, text)
        }
    }
}

@Composable
private fun PromptDebugBlock(title: String, text: String) {
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.background,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CbText(title, style = ChatBarTheme.typography.caption, color = ChatBarTheme.colors.mutedForeground)
            BasicText(
                text,
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                style = ChatBarTheme.typography.caption.copy(
                    color = ChatBarTheme.colors.foreground,
                    fontFamily = FontFamily.Monospace
                )
            )
        }
    }
}

@Composable
private fun CharacterAppearanceImageEditor(
    characterId: String,
    state: CharacterAppearanceImageUiState,
    mergeCharacterInfo: Boolean,
    progress: AiStreamProgress,
    onPick: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onApply: () -> Unit,
    onEdit: (String, String) -> Unit,
    onFullscreen: (String, String, (String) -> Unit) -> Unit
) {
    val active = state.takeIf { it.characterId == characterId }
    val sourcePath = active?.sourcePath
    if (active == null || sourcePath == null) {
        CbField(
            "从图片识别外貌与服装",
            description = "识别结果可先修改或复制，再决定是否应用。"
        ) {
            CbButton(
                "上传图片并识别",
                onPick,
                variant = ButtonVariant.Outline,
                icon = AppIcons.AddPhotoAlternate
            )
        }
        return
    }

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val currentState by rememberUpdatedState(active)
    val currentEdit by rememberUpdatedState(onEdit)
    fun copyText(text: String, message: String) {
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    var showImage by remember(sourcePath) { mutableStateOf(false) }
    val colors = ChatBarTheme.colors
    CbSurface(
        Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clickable(role = Role.Button) { showImage = true },
                    contentAlignment = Alignment.CenterStart
                ) {
                    AsyncImage(
                        model = sourcePath,
                        contentDescription = "预览识别参考图",
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(ChatBarShape.md)),
                        contentScale = ContentScale.Crop
                    )
                }
                Column(Modifier.weight(1f)) {
                    CbText(
                        if (active.isGenerating) "正在识别…" else active.statusText,
                        style = ChatBarTheme.typography.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    active.modelRoute?.let { route ->
                        val prefix = if (route.usesLinkedVisionModel) "视觉模型" else "对话模型"
                        CbText(
                            "$prefix · ${route.analysisModelLabel}",
                            color = colors.mutedForeground,
                            style = ChatBarTheme.typography.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (active.isGenerating) {
                    CbIconButton(AppIcons.Stop, "取消识别", onCancel, Modifier.size(48.dp), tint = colors.destructive)
                } else {
                    CbIconButton(AppIcons.Refresh, "重试识别", onRetry, Modifier.size(48.dp))
                    CbIconButton(AppIcons.AddPhotoAlternate, "更换图片并重新识别", onPick, Modifier.size(48.dp))
                    CbIconButton(AppIcons.Close, "关闭识别卡片", onDiscard, Modifier.size(48.dp))
                }
            }
            if (active.isGenerating) {
                CbProgress(0.2f)
                AiStreamProgressPanel(progress)
            }
            active.error?.let { CbText(it, color = colors.destructive, style = ChatBarTheme.typography.caption) }
            if (active.hasResult) {
                AppearanceResultField(
                    label = "外貌特征",
                    value = active.appearanceText,
                    placeholder = "未识别出外貌特征，可手动补充",
                    enabled = !active.isGenerating,
                    onChange = { currentEdit(it, currentState.clothingText) },
                    onCopy = { copyText(active.appearanceText, "已复制外貌特征") },
                    onFullscreen = onFullscreen
                )
                AppearanceResultField(
                    label = "服装",
                    value = active.clothingText,
                    placeholder = "未识别出服装，可手动补充",
                    enabled = !active.isGenerating,
                    onChange = { currentEdit(currentState.appearanceText, it) },
                    onCopy = { copyText(active.clothingText, "已复制服装") },
                    onFullscreen = onFullscreen
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    CbButton(
                        "全部复制",
                        { copyText(active.result.copyText(), "已复制外貌与服装") },
                        enabled = active.canApply,
                        variant = ButtonVariant.Outline,
                        size = ButtonSize.Sm,
                        icon = AppIcons.ContentCopy
                    )
                    CbButton(
                        if (mergeCharacterInfo) "追加" else "应用",
                        onApply,
                        enabled = active.canApply,
                        size = ButtonSize.Sm,
                        icon = AppIcons.Check
                    )
                }
            }
        }
    }
    if (showImage) ImagePreviewDialog(path = sourcePath, onDismiss = { showImage = false })
}

@Composable
private fun AppearanceResultField(
    label: String,
    value: String,
    placeholder: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onCopy: () -> Unit,
    onFullscreen: (String, String, (String) -> Unit) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CbText(label, Modifier.weight(1f), style = ChatBarTheme.typography.label)
        CbIconButton(AppIcons.ContentCopy, "复制$label", onCopy, Modifier.size(48.dp), enabled = value.isNotBlank())
        CbIconButton(
            AppIcons.OpenInFull,
            "全屏编辑$label",
            { onFullscreen(label, value, onChange) },
            Modifier.size(48.dp),
            enabled = enabled
        )
    }
    CbInput(
        value,
        onChange,
        placeholder = placeholder,
        enabled = enabled,
        singleLine = false,
        minLines = 3,
        maxLines = 6
    )
}

@Composable
internal fun CharacterDialog(
    original: CharacterInfo?,
    value: CharacterInfo,
    nameConflict: Boolean,
    structured: Boolean,
    mergeCharacterInfo: Boolean = false,
    characterScrollState: ScrollState = rememberScrollState(),
    avatarImageState: CharacterAvatarImageUiState,
    appearanceImageState: CharacterAppearanceImageUiState,
    appearanceProgress: AiStreamProgress,
    fishAudioConfigured: Boolean,
    voicePickerState: CharacterVoicePickerUiState,
    freeformAvatarPrompt: String,
    onValueChange: (CharacterInfo) -> Unit,
    onDismiss: () -> Unit,
    onPickImage: (((String) -> Unit) -> Unit),
    onPickAppearanceImage: () -> Unit,
    onRetryAppearanceImage: () -> Unit = {},
    onEditAppearanceImage: (String, String) -> Unit = { _, _ -> },
    onCancelAppearanceImage: () -> Unit,
    onDiscardAppearanceImage: () -> Unit,
    onApplyAppearanceImage: () -> Unit,
    onClearAvatar: (String?) -> Unit,
    onFreeformAvatarPromptChange: (String) -> Unit,
    onGenerateAvatar: (CharacterInfo) -> Unit,
    onCancelAvatar: () -> Unit,
    onDiscardAvatar: () -> Unit,
    onApplyAvatar: () -> Unit,
    onSaveAvatarToGallery: (String) -> Unit,
    onSearchVoices: (FishAudioModelQuery) -> Unit,
    onPreviewVoice: (FishAudioModel, String) -> Unit,
    onStopVoicePreview: () -> Unit,
    onSave: (CharacterInfo) -> Unit,
    onFullscreen: (String, String, (String) -> Unit) -> Unit
) {
    var showVoicePicker by remember { mutableStateOf(false) }
    var promptValue by remember(value.id) { mutableStateOf(TextFieldValue(value.imagePrompt)) }
    var promptFocused by remember(value.id) { mutableStateOf(false) }
    var promptFullscreen by remember(value.id) { mutableStateOf(false) }
    LaunchedEffect(value.imagePrompt) {
        if (promptValue.text != value.imagePrompt) promptValue = TextFieldValue(value.imagePrompt)
    }
    val avatarPending = avatarImageState.characterId == value.id &&
        (avatarImageState.isGenerating || !avatarImageState.path.isNullOrBlank())
    val appearancePending = appearanceImageState.characterId == value.id &&
        appearanceImageState.isGenerating
    if (promptFullscreen) {
        NovelAiFullscreenTagEditor(
            title = "NovelAI 人物提示词",
            initialValue = promptValue,
            onConfirm = {
                promptValue = it
                onValueChange(value.copy(imagePrompt = it.text))
            },
            onDismiss = { promptFullscreen = false }
        )
    } else CbDialog(
        onDismissRequest = onDismiss,
        title = when {
            structured && original == null -> "添加人物设定"
            structured -> "编辑人物设定"
            original == null -> "添加人物头像与语音"
            else -> "编辑人物头像与语音"
        },
        modifier = Modifier.heightIn(max = 760.dp),
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = {
            CbButton(
                "保存",
                { onSave(value) },
                enabled = value.name.isNotBlank() && !nameConflict && !avatarPending && !appearancePending
            )
        }
    ) {
        Column(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(characterScrollState), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CbField("人物名称") { CbInput(value.name, { onValueChange(value.copy(name = it)) }, placeholder = "例如：阿尔托莉雅") }
            if (nameConflict) {
                CbText("人物名称不能重复。", color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption)
            }
            if (structured && !mergeCharacterInfo) {
                CbField("简介", onFullscreenEdit = { onFullscreen("简介", value.profile, { onValueChange(value.copy(profile = it)) }) }) {
                    CbInput(value.profile, { onValueChange(value.copy(profile = it)) }, placeholder = "一句话概括身份设定", singleLine = false, minLines = 2)
                }
            }
            CharacterAvatarEditor(
                character = value,
                structured = structured,
                state = avatarImageState,
                freeformPrompt = freeformAvatarPrompt,
                onPick = { onPickImage { onValueChange(value.copy(appearanceImage = it)) } },
                onClear = {
                    onClearAvatar(value.appearanceImage)
                    onValueChange(value.copy(appearanceImage = null))
                },
                onDownloadCurrent = { value.appearanceImage?.let(onSaveAvatarToGallery) },
                onFreeformPromptChange = onFreeformAvatarPromptChange,
                onGenerate = { onGenerateAvatar(value) },
                onCancel = onCancelAvatar,
                onDiscard = onDiscardAvatar,
                onApply = onApplyAvatar,
                onDownloadCandidate = { path -> onSaveAvatarToGallery(path) }
            )
            if (structured) {
                CharacterAppearanceImageEditor(
                    characterId = value.id,
                    state = appearanceImageState,
                    mergeCharacterInfo = mergeCharacterInfo,
                    progress = appearanceProgress,
                    onPick = onPickAppearanceImage,
                    onRetry = onRetryAppearanceImage,
                    onCancel = onCancelAppearanceImage,
                    onDiscard = onDiscardAppearanceImage,
                    onApply = onApplyAppearanceImage,
                    onEdit = onEditAppearanceImage,
                    onFullscreen = onFullscreen
                )
            }
            if (structured && mergeCharacterInfo) {
                val updateInfo: (String) -> Unit = { onValueChange(value.copy(unifiedInfo = it)) }
                CbField(
                    "角色信息",
                    onFullscreenEdit = { onFullscreen("角色信息", value.unifiedInfo, updateInfo) },
                    fullscreenTouchSize = 48.dp
                ) {
                    CbInput(
                        value.unifiedInfo,
                        updateInfo,
                        placeholder = "自由编写该角色的简介、外貌、服装、能力、习惯爱好、背景经历、人际关系、语气与口癖…",
                        singleLine = false,
                        minLines = 8,
                        maxLines = 12
                    )
                }
            }
            if (structured && !mergeCharacterInfo) {
            CbField("外貌特征", onFullscreenEdit = { onFullscreen("外貌特征", value.appearance, { onValueChange(value.copy(appearance = it)) }) }) {
                CbInput(value.appearance, { onValueChange(value.copy(appearance = it)) }, singleLine = false, minLines = 2)
            }
            CbField("服装", onFullscreenEdit = { onFullscreen("服装", value.clothing, { onValueChange(value.copy(clothing = it)) }) }) {
                CbInput(value.clothing, { onValueChange(value.copy(clothing = it)) }, singleLine = false, minLines = 2)
            }
            CbField("能力", onFullscreenEdit = { onFullscreen("能力", value.abilities, { onValueChange(value.copy(abilities = it)) }) }) {
                CbInput(value.abilities, { onValueChange(value.copy(abilities = it)) }, singleLine = false, minLines = 2)
            }
            CbField("习惯，爱好", onFullscreenEdit = { onFullscreen("习惯，爱好", value.habits, { onValueChange(value.copy(habits = it)) }) }) {
                CbInput(value.habits, { onValueChange(value.copy(habits = it)) }, singleLine = false, minLines = 2)
            }
            CbField("背景经历", onFullscreenEdit = { onFullscreen("背景经历", value.background, { onValueChange(value.copy(background = it)) }) }) {
                CbInput(value.background, { onValueChange(value.copy(background = it)) }, singleLine = false, minLines = 3)
            }
            CbField("人际关系", onFullscreenEdit = { onFullscreen("人际关系", value.relationships, { onValueChange(value.copy(relationships = it)) }) }) {
                CbInput(value.relationships, { onValueChange(value.copy(relationships = it)) }, singleLine = false, minLines = 2)
            }
            CbField("语气与口癖", onFullscreenEdit = { onFullscreen("语气与口癖", value.speakingStyle, { onValueChange(value.copy(speakingStyle = it)) }) }) {
                CbInput(value.speakingStyle, { onValueChange(value.copy(speakingStyle = it)) }, singleLine = false, minLines = 2)
            }
            }
            if (fishAudioConfigured) {
                CbField(
                    "Fish Audio 音色",
                    description = value.fishAudioVoice?.let { voice ->
                        buildString {
                            append(voice.title)
                            voice.authorName?.takeIf(String::isNotBlank)?.let { append(" · $it") }
                            if (voice.visibility.equals("private", ignoreCase = true)) {
                                append(" · 私有音色；当前 Key 无权限时将显示不可用")
                            }
                        }
                    } ?: "为该人物绑定社区音色或自己的音色。更换只影响以后生成的语音。"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CbButton(
                            if (value.fishAudioVoice == null) "选择音色" else "更换音色",
                            {
                                showVoicePicker = true
                                onSearchVoices(FishAudioModelQuery())
                            },
                            variant = ButtonVariant.Outline
                        )
                        if (value.fishAudioVoice != null) {
                            CbButton(
                                "移除绑定",
                                { onValueChange(value.copy(fishAudioVoice = null)) },
                                variant = ButtonVariant.Ghost
                            )
                        }
                    }
                }
            }
            if (structured) {
            CbField(
                "NovelAI 人物提示词",
                description = "固定外貌与身份标签。当前服装、动作和表情会由对话 AI 按情景补充。",
                onFullscreenEdit = { promptFullscreen = true }
            ) {
                NovelAiTagInput(
                    value = promptValue,
                    onValueChange = { promptValue = it; onValueChange(value.copy(imagePrompt = it.text)) },
                    onFocusChanged = { promptFocused = it },
                    showInlineSuggestions = false
                )
            }
            }
        }
        if (structured && promptFocused) NovelAiTagAssistanceBar(
            value = promptValue, focused = true,
            onValueChange = { promptValue = it; onValueChange(value.copy(imagePrompt = it.text)) }
        )
        }
    }
    if (showVoicePicker) {
        FishAudioVoicePickerDialog(
            state = voicePickerState,
            onDismiss = {
                onStopVoicePreview()
                showVoicePicker = false
            },
            onSearch = onSearchVoices,
            onPreview = onPreviewVoice,
            onUse = { model ->
                onStopVoicePreview()
                onValueChange(value.copy(fishAudioVoice = model.toBinding()))
                showVoicePicker = false
            }
        )
    }
}

@Composable
private fun DocumentDialog(
    name: String,
    content: String,
    onNameChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    CbDialog(
        onDismissRequest = onDismiss,
        title = "新建参考文档",
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = { CbButton("保存", { onSave(name, content) }, enabled = name.isNotBlank() && content.isNotBlank()) }
    ) {
        CbField("文档名称") { CbInput(name, onNameChange, placeholder = "世界观设定.txt") }
        Spacer(Modifier.height(12.dp))
        CbField("文档内容") { CbInput(content, onContentChange, singleLine = false, minLines = 5) }
    }
}

@Composable
private fun ConfirmDeleteDialog(title: String, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    CbDialog(
        onDismissRequest = onDismiss,
        title = title,
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = { CbButton("确认", onConfirm, variant = ButtonVariant.Destructive) }
    ) { CbText(message, color = ChatBarTheme.colors.mutedForeground) }
}

@Composable
private fun DocumentEditScreen(
    title: String,
    name: String,
    onNameChange: (String) -> Unit,
    content: String,
    onContentChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    val localView = LocalView.current
    DisposableEffect(Unit) {
        val window = (localView.context as? Activity)?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, localView) }
        controller?.let {
            it.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    val colors = ChatBarTheme.colors
    Box(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            CbText(title, style = ChatBarTheme.typography.title)
            Spacer(Modifier.size(12.dp))
            CbField("文档名称") {
                CbInput(name, onNameChange, placeholder = "文档名称.txt")
            }
            Spacer(Modifier.height(8.dp))
            CbField("文档内容") {
                Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 200.dp)) {
                    CbFullscreenTextArea(
                        value = content,
                        onValueChange = onContentChange,
                        modifier = Modifier
                            .fillMaxSize(),
                        placeholder = "输入文档内容…"
                    )
                }
            }
        }
        CbIconButton(AppIcons.Close, "退出", onDismiss, Modifier.align(Alignment.BottomStart).padding(16.dp).size(56.dp).background(colors.card, CircleShape))
        CbIconButton(AppIcons.Check, "保存", onSave, Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp).background(colors.primary, CircleShape), enabled = name.isNotBlank() && content.isNotBlank(), tint = colors.primaryForeground)
    }
}

@Composable
private fun WorldBookEntryRow(entry: WorldBookEntry, onEdit: () -> Unit, onToggle: () -> Unit, onDelete: () -> Unit) {
    CbSurface(Modifier.fillMaxWidth(), border = BorderStroke(1.dp, ChatBarTheme.colors.border)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CbIcon(AppIcons.Article, null, tint = if (entry.enabled) ChatBarTheme.colors.primary else ChatBarTheme.colors.mutedForeground)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                CbText(entry.name.ifBlank { "未命名条目" }, style = ChatBarTheme.typography.heading)
                CbText(entry.keys.joinToString(", ").ifBlank { "无触发词" }, color = ChatBarTheme.colors.mutedForeground, maxLines = 1)
            }
            CbIconButton(AppIcons.Edit, "编辑", onEdit, tint = ChatBarTheme.colors.primary)
            CbIconButton(AppIcons.Delete, "删除", onDelete, tint = ChatBarTheme.colors.destructive)
        }
    }
}

@Composable
private fun WorldBookEntryDialog(
    original: WorldBookEntry?,
    onDismiss: () -> Unit,
    onSave: (WorldBookEntry) -> Unit
) {
    var name by remember { mutableStateOf(original?.name ?: "") }
    var keys by remember { mutableStateOf(original?.keys?.joinToString(", ") ?: "") }
    var content by remember { mutableStateOf(original?.content ?: "") }
    var order by remember { mutableStateOf((original?.insertionOrder ?: 100).toString()) }
    var enabled by remember { mutableStateOf(original?.enabled ?: true) }
    var constant by remember { mutableStateOf(original?.constant ?: false) }
    var probability by remember { mutableStateOf((original?.probability ?: 100).toString()) }
    var sticky by remember { mutableStateOf((original?.sticky ?: 0).toString()) }
    var cooldown by remember { mutableStateOf((original?.cooldown ?: 0).toString()) }
    var delay by remember { mutableStateOf((original?.delay ?: 0).toString()) }
    var useRegex by remember { mutableStateOf(original?.useRegex ?: false) }
    var outletName by remember { mutableStateOf(original?.outletName ?: "") }
    var charFilter by remember { mutableStateOf(original?.characterFilter?.joinToString(", ") ?: "") }
    var position by remember { mutableStateOf(original?.position ?: WorldBookPosition.BEFORE_CHAR) }
    var contentFullscreen by remember { mutableStateOf(false) }
    CbDialog(
        onDismissRequest = onDismiss,
        title = if (original == null) "添加世界书条目" else "编辑世界书条目",
        modifier = Modifier.heightIn(max = 700.dp),
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = {
            CbButton("保存", {
                onSave(
                    WorldBookEntry(
                        id = original?.id ?: java.util.UUID.randomUUID().toString(),
                        name = name,
                        keys = keys.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                        content = content,
                        enabled = enabled,
                        insertionOrder = order.toIntOrNull() ?: 100,
                        constant = constant,
                        position = position,
                        useRegex = useRegex,
                        outletName = outletName,
                        characterFilter = charFilter.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                        probability = probability.toIntOrNull() ?: 100,
                        sticky = sticky.toIntOrNull() ?: 0,
                        cooldown = cooldown.toIntOrNull() ?: 0,
                        delay = delay.toIntOrNull() ?: 0
                    )
                )
            }, enabled = keys.isNotBlank() && content.isNotBlank())
        }
    ) {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CbField("条目名称", description = "可选，仅供备忘") { CbInput(name, { name = it }, placeholder = "可选") }
            CbField("触发词", description = "逗号分隔，大小写不敏感。任一词出现在最近消息中即触发") {
                CbInput(keys, { keys = it }, placeholder = "关键词1, 关键词2")
            }
            CbField("条目内容", description = "触发后注入到系统提示词中", onFullscreenEdit = {
                contentFullscreen = true
            }) {
                CbInput(content, { content = it }, singleLine = false, minLines = 3)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CbField("插入顺序", Modifier.weight(1f), description = "数值越大越靠后，对生成影响越强") {
                    CbNumberInput(order, { order = it }, placeholder = "100", signed = true)
                }
                CbField("触发概率", Modifier.weight(1f), description = "100=必定触发，50=一半概率，0=禁用") {
                    CbNumberInput(probability, { probability = it }, placeholder = "100")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CbField("保持 (Sticky)", Modifier.weight(1f), description = "激活后持续N条消息，0=不保持") {
                    CbNumberInput(sticky, { sticky = it }, placeholder = "0")
                }
                CbField("冷却 (Cooldown)", Modifier.weight(1f), description = "激活后冷却N条消息，0=无冷却") {
                    CbNumberInput(cooldown, { cooldown = it }, placeholder = "0")
                }
            }
            CbField("延迟轮数", description = "聊天消息数达到N后才允许激活，0=无延迟") {
                CbNumberInput(delay, { delay = it }, placeholder = "0")
            }
            CbField("出口名称 (Outlet)", description = "非空时条目不自动注入，通过 {{outlet::名称}} 宏手动放置") {
                CbInput(outletName, { outletName = it }, placeholder = "留空则自动注入")
            }
            CbField("角色过滤", description = "逗号分隔的角色名称。为空则对所有角色生效") {
                CbInput(charFilter, { charFilter = it }, placeholder = "角色A, 角色B")
            }
            CbField("插入位置", description = "BEFORE=角色设定前, AFTER=角色设定后, OUTLET=通过宏手动放置") {
                CbSelect(
                    value = position,
                    options = listOf(WorldBookPosition.BEFORE_CHAR, WorldBookPosition.AFTER_CHAR, WorldBookPosition.OUTLET),
                    optionLabel = {
                        when (it) {
                            WorldBookPosition.BEFORE_CHAR -> "角色设定之前"
                            WorldBookPosition.AFTER_CHAR -> "角色设定之后"
                            WorldBookPosition.OUTLET -> "出口 (Outlet)"
                        }
                    },
                    onValueChange = { position = it }
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                CbText("正则匹配", color = ChatBarTheme.colors.mutedForeground)
                CbSwitch(useRegex, { useRegex = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                CbText("启用")
                CbSwitch(enabled, { enabled = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                CbText("始终注入", color = ChatBarTheme.colors.mutedForeground)
                CbSwitch(constant, { constant = it })
            }
        }
    }

    if (contentFullscreen) {
        FullscreenTextEditor(
            title = "编辑条目内容",
            text = content,
            onTextChange = { content = it },
            visible = true,
            onDismiss = { contentFullscreen = false }
        )
    }
}

private fun ragStatusText(status: String, done: Int, total: Int, message: String?): String {
    val label = when (status) {
        "INDEXING" -> "RAG 索引中"
        "COMPLETE" -> "RAG 索引完成"
        "FAILED" -> "RAG 索引失败"
        else -> "RAG 索引待重建"
    }
    return "$label $done/$total${message?.let { " · $it" } ?: ""}"
}

private data class AutoFillModelOption(val id: String?, val label: String)

private fun ModelConfig.autoFillLabel(): String =
    displayName.ifBlank { modelName.ifBlank { id } }

@Composable
private fun RewriteDiffPreview(diff: CharacterRewriteDiffUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CbText("改写 Diff", style = ChatBarTheme.typography.heading)
        if (diff.sections.isEmpty()) {
            CbSurface(
                Modifier.fillMaxWidth(),
                color = ChatBarTheme.colors.muted,
                border = BorderStroke(1.dp, ChatBarTheme.colors.border)
            ) {
                CbText(
                    "未检测到字段变化。",
                    Modifier.padding(12.dp),
                    color = ChatBarTheme.colors.mutedForeground
                )
            }
        } else {
            diff.sections.forEach { section ->
                RewriteDiffSectionView(section)
            }
        }
    }
}

@Composable
private fun RewriteDiffSectionView(section: CharacterRewriteDiffSection) {
    val kindColor = rewriteDiffKindColor(section.kind)
    CbSurface(
        Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, kindColor.copy(alpha = 0.55f))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CbText(section.title, Modifier.weight(1f), style = ChatBarTheme.typography.heading)
                CbText(
                    rewriteDiffKindLabel(section.kind),
                    color = kindColor,
                    style = ChatBarTheme.typography.caption
                )
            }
            section.rows.forEach { row ->
                RewriteDiffRowView(row)
            }
        }
    }
}

@Composable
private fun RewriteDiffRowView(row: CharacterRewriteDiffRow) {
    val kindColor = rewriteDiffKindColor(row.kind)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CbText(row.label, Modifier.weight(1f), color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            CbText(rewriteDiffKindLabel(row.kind), color = kindColor, style = ChatBarTheme.typography.caption)
        }
        when (row.kind) {
            CharacterRewriteDiffKind.Modified -> {
                RewriteDiffValue("- 原文", row.beforeFragments, ChatBarTheme.colors.destructive, "（原为空）")
                RewriteDiffValue("+ 改写后", row.afterFragments, ChatBarTheme.colors.success, "（清空）")
            }
            CharacterRewriteDiffKind.Added -> {
                RewriteDiffValue("+ 新增", row.afterFragments, ChatBarTheme.colors.success, "（空）")
            }
            CharacterRewriteDiffKind.Removed -> {
                RewriteDiffValue("- 删除", row.beforeFragments, ChatBarTheme.colors.destructive, "（空）")
            }
        }
    }
}

@Composable
private fun FishAudioVoicePickerDialog(
    state: CharacterVoicePickerUiState,
    onDismiss: () -> Unit,
    onSearch: (FishAudioModelQuery) -> Unit,
    onPreview: (FishAudioModel, String) -> Unit,
    onUse: (FishAudioModel) -> Unit
) {
    var generatedPreviewText by remember { mutableStateOf("") }
    var title by remember(state.query.library) { mutableStateOf(state.query.title) }
    var language by remember(state.query.library) {
        mutableStateOf(state.query.languages.joinToString(","))
    }
    var tags by remember(state.query.library) {
        mutableStateOf(state.query.tags.joinToString(","))
    }
    var sort by remember(state.query.sort) { mutableStateOf(state.query.sort) }
    fun query(page: Int = 1, library: FishAudioLibrary = state.query.library) =
        FishAudioModelQuery(
            library = library,
            pageNumber = page,
            title = title.trim(),
            languages = language.split(",").map(String::trim).filter(String::isNotEmpty),
            tags = tags.split(",").map(String::trim).filter(String::isNotEmpty),
            sort = sort
        )

    CbDialog(
        onDismissRequest = onDismiss,
        title = "选择 Fish Audio 音色",
        modifier = Modifier.heightIn(max = 760.dp),
        dismiss = { CbButton("关闭", onDismiss, variant = ButtonVariant.Ghost) }
    ) {
        Column(
            Modifier.heightIn(max = 610.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CbChoiceChip(
                    text = "社区音色",
                    selected = state.query.library == FishAudioLibrary.COMMUNITY,
                    onClick = { onSearch(query(library = FishAudioLibrary.COMMUNITY)) }
                )
                CbChoiceChip(
                    text = "我的音色",
                    selected = state.query.library == FishAudioLibrary.MINE,
                    onClick = { onSearch(query(library = FishAudioLibrary.MINE)) }
                )
            }
            CbField("标题") {
                CbInput(title, { title = it }, placeholder = "搜索音色标题")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CbField("语言", Modifier.weight(1f)) {
                    CbInput(language, { language = it }, placeholder = "zh,en")
                }
                CbField("标签", Modifier.weight(1f)) {
                    CbInput(tags, { tags = it }, placeholder = "female,anime")
                }
            }
            CbField("排序") {
                CbSelect(
                    sort,
                    FishAudioModelSort.entries,
                    {
                        when (it) {
                            FishAudioModelSort.RECOMMENDED -> "推荐"
                            FishAudioModelSort.POPULAR -> "热度"
                            FishAudioModelSort.LATEST -> "最新"
                        }
                    },
                    { sort = it }
                )
            }
            CbField(
                "指定生成预览文本",
                description = "填写后按全局 TTS 模型临时合成（所选付费档会计费）；留空播放原样本。每个音色本次只生成一次。"
            ) {
                CbInput(
                    generatedPreviewText,
                    { generatedPreviewText = it },
                    placeholder = "例如：很高兴认识你，请多关照。"
                )
            }
            CbButton(
                "搜索",
                { onSearch(query()) },
                enabled = !state.isLoading
            )
            if (state.isLoading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CbSpinner()
                    Spacer(Modifier.width(8.dp))
                    CbText("正在检索音色…", color = ChatBarTheme.colors.mutedForeground)
                }
            }
            state.error?.let {
                CbText(it, color = ChatBarTheme.colors.destructive)
            }
            state.page.items.forEach { model ->
                CbSurface(
                    Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, ChatBarTheme.colors.border)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (model.coverImage.isNotBlank()) {
                                AsyncImage(
                                    model = model.coverImage,
                                    contentDescription = null,
                                    modifier = Modifier.size(42.dp).clip(CircleShape),
                                    contentScale = ContentScale.Crop
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                CbText(model.title, style = ChatBarTheme.typography.heading)
                                CbText(
                                    listOfNotNull(
                                        model.author?.nickname,
                                        model.languages.joinToString("/").takeIf(String::isNotBlank),
                                        model.tags.take(3).joinToString(", ").takeIf(String::isNotBlank)
                                    ).joinToString(" · ").ifBlank { model.id },
                                    color = ChatBarTheme.colors.mutedForeground,
                                    style = ChatBarTheme.typography.caption
                                )
                            }
                        }
                        model.samples.firstOrNull()?.text?.takeIf(String::isNotBlank)?.let {
                            CbText(it, maxLines = 2, color = ChatBarTheme.colors.mutedForeground)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val hasPreview = model.samples.any { it.previewUrl.isNotBlank() }
                            val generatesPreview = generatedPreviewText.isNotBlank()
                            CbButton(
                                if (state.previewingModelId == model.id) {
                                    if (generatesPreview) "生成中…" else "加载中…"
                                } else {
                                    "预览"
                                },
                                { onPreview(model, generatedPreviewText) },
                                variant = ButtonVariant.Outline,
                                enabled = (hasPreview || generatesPreview) &&
                                    state.previewingModelId == null
                            )
                            CbButton("使用此音色", { onUse(model) })
                        }
                    }
                }
            }
            if (!state.isLoading && state.page.items.isEmpty() && state.error == null) {
                CbText("没有匹配音色。", color = ChatBarTheme.colors.mutedForeground)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CbButton(
                    "上一页",
                    { onSearch(query((state.query.pageNumber - 1).coerceAtLeast(1))) },
                    variant = ButtonVariant.Outline,
                    enabled = state.query.pageNumber > 1 && !state.isLoading
                )
                CbText(
                    "第 ${state.query.pageNumber} 页",
                    modifier = Modifier.align(Alignment.CenterVertically),
                    color = ChatBarTheme.colors.mutedForeground
                )
                CbButton(
                    "下一页",
                    { onSearch(query(state.query.pageNumber + 1)) },
                    variant = ButtonVariant.Outline,
                    enabled = state.page.hasMore != false && state.page.items.isNotEmpty() && !state.isLoading
                )
            }
        }
    }
}

@Composable
private fun RewriteDiffValue(
    label: String,
    fragments: List<CharacterRewriteDiffFragment>,
    accentColor: Color,
    emptyText: String
) {
    val copy = rememberCopyHandler()
    val interactionSource = remember { MutableInteractionSource() }
    val copyText = fragments.joinToString("") { it.text }
    Column(
        Modifier
            .fillMaxWidth()
            .background(ChatBarTheme.colors.surfaceSubtle, RoundedCornerShape(8.dp))
            .border(BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)), RoundedCornerShape(8.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
                onLongClick = { copy(copyText) }
            )
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        CbText(label, color = accentColor, style = ChatBarTheme.typography.caption)
        RewriteDiffAnnotatedText(fragments, emptyText)
    }
}

@Composable
private fun RewriteDiffAnnotatedText(
    fragments: List<CharacterRewriteDiffFragment>,
    emptyText: String
) {
    val colors = ChatBarTheme.colors
    val text = buildAnnotatedString {
        if (fragments.isEmpty()) {
            withStyle(SpanStyle(color = colors.mutedForeground)) {
                append(emptyText)
            }
        } else {
            fragments.forEach { fragment ->
                withStyle(
                    when (fragment.kind) {
                        CharacterRewriteTextDiffKind.Unchanged -> SpanStyle(color = colors.foreground)
                        CharacterRewriteTextDiffKind.Added -> SpanStyle(
                            color = colors.success,
                            background = colors.success.copy(alpha = 0.16f)
                        )
                        CharacterRewriteTextDiffKind.Removed -> SpanStyle(
                            color = colors.destructive,
                            background = colors.destructive.copy(alpha = 0.16f)
                        )
                    }
                ) {
                    append(fragment.text)
                }
            }
        }
    }
    BasicText(
        text = text,
        style = ChatBarTheme.typography.body.copy(
            color = colors.foreground,
            fontFamily = FontFamily.Monospace
        )
    )
}

@Composable
private fun rewriteDiffKindColor(kind: CharacterRewriteDiffKind): Color =
    when (kind) {
        CharacterRewriteDiffKind.Added -> ChatBarTheme.colors.success
        CharacterRewriteDiffKind.Removed -> ChatBarTheme.colors.destructive
        CharacterRewriteDiffKind.Modified -> ChatBarTheme.colors.primary
    }

private fun rewriteDiffKindLabel(kind: CharacterRewriteDiffKind): String =
    when (kind) {
        CharacterRewriteDiffKind.Added -> "新增"
        CharacterRewriteDiffKind.Removed -> "删除"
        CharacterRewriteDiffKind.Modified -> "修改"
    }
