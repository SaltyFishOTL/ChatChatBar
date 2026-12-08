package com.example.chatbar.ui.imageprompt

import com.example.chatbar.ui.components.NovelAiGuidanceSlider
import com.example.chatbar.ui.components.NovelAiCfgRescaleSlider
import com.example.chatbar.ui.components.promptEditorTextStyle
import com.example.chatbar.ui.components.promptTagWrappingOutputTransformation
import com.example.chatbar.ui.components.PromptTranslationOverlay

import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.ImageLoader
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import java.io.File
import kotlin.math.roundToInt
import com.example.chatbar.data.local.entity.NovelAiPromptTranslationConsent
import com.example.chatbar.domain.card.SharedImageDestination
import com.example.chatbar.domain.card.SharedImageImportRequest
import com.example.chatbar.domain.image.NovelAiAspectRatio
import com.example.chatbar.domain.image.NovelAiCharacterPromptDraft
import com.example.chatbar.domain.image.NovelAiGenerationSettings
import com.example.chatbar.domain.image.NovelAiGenerationAction
import com.example.chatbar.domain.image.NovelAiStudioDraft
import com.example.chatbar.domain.image.LARGE_PROMPT_TEXT_THRESHOLD
import com.example.chatbar.domain.image.NovelAiGenerationChargeKind
import com.example.chatbar.domain.image.NovelAiHistoryApplyMode
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiImageUseTarget
import com.example.chatbar.domain.image.NovelAiPreciseReferenceWirePolicy
import com.example.chatbar.domain.image.NovelAiReferenceMode
import com.example.chatbar.domain.image.NovelAiStudioAssetRef
import com.example.chatbar.domain.image.NovelAiSampler
import com.example.chatbar.domain.image.NovelAiSeedMode
import com.example.chatbar.domain.image.NovelAiSizeTier
import com.example.chatbar.domain.image.NovelAiStudioMetadataSelection
import com.example.chatbar.domain.image.NovelAiCharacterImportMode
import com.example.chatbar.domain.image.NovelAiStudioPngMetadata
import com.example.chatbar.domain.image.NovelAiTagCompletion
import com.example.chatbar.domain.image.NovelAiPromptAnnotation
import com.example.chatbar.domain.image.NovelAiPromptWrapPolicy
import com.example.chatbar.ui.kit.AppIcons
import com.example.chatbar.ui.components.ImageMosaicEditor
import com.example.chatbar.ui.components.ImagePreviewDialog
import com.example.chatbar.ui.components.ImagePreviewItem
import com.example.chatbar.ui.kit.ButtonSize
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbChoiceChip
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbField
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbNumberValueInput
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbSelect
import com.example.chatbar.ui.kit.CbSlider
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbSwitch
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.FullscreenTextEditor
import com.example.chatbar.ui.kit.rememberCbTextFieldState
import com.example.chatbar.ui.kit.rememberFullscreenTextEditorState
import com.example.chatbar.ui.kit.ChatBarShape
import com.example.chatbar.ui.kit.ChatBarSpacing
import com.example.chatbar.ui.kit.ChatBarElevation
import com.example.chatbar.ui.kit.ChatBarTheme

private data class StudioFullscreenEditRequest(
    val title: String,
    val value: TextFieldValue,
    val field: NovelAiPromptFieldKey?,
    val naturalLanguage: Boolean,
    val editorRevision: Long,
    val onApply: (TextFieldValue) -> Unit
)

private data class StudioTagEditTarget(
    val field: NovelAiPromptFieldKey,
    val insert: (String) -> Unit
)

private data class StudioNovelAiModelOption(
    val value: NovelAiImageModel?,
    val label: String
)

internal fun isStudioFullscreenPromptSessionCurrent(
    openedEditorRevision: Long,
    currentEditorRevision: Long
): Boolean = openedEditorRevision == currentEditorRevision

@Composable
fun ImagePromptToolScreen(
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAiDesign: () -> Unit,
    sharedImageRequest: SharedImageImportRequest? = null,
    onSharedImageImported: (Long) -> Boolean = { false },
    onSharedImageFailed: (Long, String) -> Boolean = { _, _ -> false },
    viewModel: ImagePromptToolViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val configured by viewModel.novelAiConfigured.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var fullscreenEdit by remember { mutableStateOf<StudioFullscreenEditRequest?>(null) }
    var previewPath by remember { mutableStateOf<String?>(null) }
    var importedEditorPath by remember { mutableStateOf<String?>(null) }
    var importedPreviewPath by remember { mutableStateOf<String?>(null) }
    var showMetadataSelection by remember { mutableStateOf(false) }
    var showImageTools by remember { mutableStateOf(false) }
    var showPostProcess by remember { mutableStateOf(false) }
    var showGenerationOptions by remember { mutableStateOf(false) }
    var sizeEditorSettings by remember { mutableStateOf<NovelAiGenerationSettings?>(null) }
    var positionEditorDraft by remember { mutableStateOf<NovelAiStudioDraft?>(null) }
    var showGuidanceEditor by remember { mutableStateOf(false) }
    var guidanceInitialTarget by remember { mutableStateOf<NovelAiImageUseTarget?>(null) }
    var guidancePickTarget by remember { mutableStateOf<NovelAiImageUseTarget?>(null) }
    var stagedGuidanceAsset by remember {
        mutableStateOf<Pair<NovelAiImageUseTarget, Pair<NovelAiStudioAssetRef, NovelAiStudioAssetRef?>>?>(null)
    }
    var useAsPath by remember { mutableStateOf<String?>(null) }
    var pendingRecentApply by remember { mutableStateOf<NovelAiHistoryApplyMode?>(null) }
    var activeTagEditTarget by remember { mutableStateOf<StudioTagEditTarget?>(null) }
    var claimedSharedImage by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            showImageTools = true
            viewModel.importImage(uri)
        }
    }
    val guidancePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = guidancePickTarget
        guidancePickTarget = null
        if (uri != null && target != null) {
            viewModel.stageGuidanceImage(uri, target) { asset, mask ->
                stagedGuidanceAsset = target to (asset to mask)
            }
        }
    }
    val previewPaths = (state.recentHistoryItems.map { it.image.path } + state.imagePaths).distinct()
    val anlasLabel = state.account.displayAnlas?.toString()
        ?: if (state.account.loading) "…" else if (state.account.error != null) "获取失败" else "—"
    val v5Label = state.account.approximateV5Images?.let { "约${it}张" }
        ?: if (state.account.loading) "…" else if (state.account.error != null) "获取失败" else "—"
    val generationCost = state.generationCost
    val guidanceSummary = state.draft.imageGuidance.summary(state.draft.activeSettings)
    val precisePauseReason = if (state.draft.imageGuidance.referenceMode == NovelAiReferenceMode.PRECISE) {
        NovelAiPreciseReferenceWirePolicy.unavailableReason(state.draft.activeSettings, state.draft.imageGuidance.action)
    } else null
    val openGuidanceEditor: () -> Unit = {
        guidanceInitialTarget = null
        viewModel.beginGuidanceEditor()
        showGuidanceEditor = true
    }
    val closeFullscreenEdit: () -> Unit = {
        fullscreenEdit = null
        activeTagEditTarget = null
        viewModel.clearTagSuggestions()
        viewModel.restoreDraftPromptAnnotations()
    }
    LaunchedEffect(Unit) { viewModel.refreshAccountUsage() }
    LaunchedEffect(state.draftLoaded, state.draft.extraPrompt) {
        if (state.draftLoaded && state.draft.extraPrompt.isBlank()) {
            viewModel.updateDraft { it.copy(extraExpanded = false) }
        }
    }
    LaunchedEffect(state.completionNotice) {
        state.completionNotice?.let { notice ->
            Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
            viewModel.consumeCompletionNotice()
        }
    }
    LaunchedEffect(state.promptTranslationNotice) {
        state.promptTranslationNotice?.let { notice ->
            Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
            viewModel.consumePromptTranslationNotice()
        }
    }
    LaunchedEffect(state.guidanceEditorRequest) {
        state.guidanceEditorRequest?.let { target ->
            openGuidanceEditor()
            guidanceInitialTarget = target
            viewModel.consumeGuidanceEditorRequest()
        }
    }
    LaunchedEffect(
        sharedImageRequest?.queueId,
        sharedImageRequest?.attempt,
        state.draftLoaded,
        state.isBusy,
        state.applyingHistory
    ) {
        val request = sharedImageRequest
        if (request == null) {
            claimedSharedImage = null
            return@LaunchedEffect
        }
        if (!state.draftLoaded || state.isBusy || state.applyingHistory) return@LaunchedEffect
        val key = request.queueId to request.attempt
        if (claimedSharedImage == key) return@LaunchedEffect
        claimedSharedImage = key
        closeFullscreenEdit()
        previewPath = null
        importedPreviewPath = null
        importedEditorPath = null
        showMetadataSelection = false
        showImageTools = false
        showGenerationOptions = false
        showGuidanceEditor = false
        useAsPath = null
        pendingRecentApply = null
        val finish: (Result<Unit>) -> Unit = { result ->
            result.fold(
                onSuccess = { onSharedImageImported(request.queueId) },
                onFailure = { error ->
                    onSharedImageFailed(
                        request.queueId,
                        error.message ?: "共享图片导入失败"
                    )
                }
            )
        }
        when (request.destination) {
            SharedImageDestination.GUIDANCE -> viewModel.useSharedImage(
                request.path,
                finish
            )
            SharedImageDestination.TOOLS -> {
                showImageTools = true
                viewModel.importSharedImage(request.path, request.displayName, finish)
            }
        }
    }
    LaunchedEffect(state.promptEditorRevision, fullscreenEdit?.editorRevision) {
        val request = fullscreenEdit
        if (request?.field != null && !isStudioFullscreenPromptSessionCurrent(
                request.editorRevision,
                state.promptEditorRevision
            )
        ) {
            closeFullscreenEdit()
            Toast.makeText(context, "Prompt 已由外部更新，旧全屏草稿已丢弃", Toast.LENGTH_SHORT).show()
        }
    }
    BackHandler(enabled = fullscreenEdit == null && previewPath == null && !showGuidanceEditor) {
        viewModel.persistDraftNow()
        onBack()
    }
    BackHandler(
        enabled = sharedImageRequest != null && fullscreenEdit == null && previewPath == null && !showGuidanceEditor
    ) {
        Toast.makeText(context, "共享图片仍在等待安全导入", Toast.LENGTH_SHORT).show()
    }
    BackHandler(enabled = fullscreenEdit != null) {
        closeFullscreenEdit()
    }

    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    LaunchedEffect(imeVisible, fullscreenEdit) {
        if (!imeVisible && fullscreenEdit == null) viewModel.clearTagSuggestions()
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(if (fullscreenEdit == null) Modifier.imePadding() else Modifier)
    ) {
        val expandedOutputMaxHeight =
            (maxHeight * 0.5f - ChatBarSpacing.md * 2).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize()) {
        CbTopBar(
            title = "",
            navigation = {
                CbIconButton(AppIcons.ArrowBack, "返回", { viewModel.persistDraftNow(); onBack() })
                Column(Modifier.clickable(onClickLabel = "刷新 NovelAI 账户", onClick = viewModel::refreshAccountUsage)
                    .padding(start = ChatBarSpacing.xs)) {
                    val pending = when {
                        state.account.usage == null -> ""
                        state.account.loading -> " · 刷新中"
                        state.account.error != null -> " · 待刷新"
                        else -> ""
                    }
                    CbText("Anlas · $anlasLabel$pending", style = ChatBarTheme.typography.label)
                    CbText(
                        "V5 · $v5Label",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
            },
            actions = {
                CbIconButton(
                    AppIcons.Bot,
                    "AI 设计",
                    { viewModel.openAiDesign(onOpenAiDesign) },
                    enabled = !state.isBusy && !state.applyingHistory
                )
                CbIconButton(
                    AppIcons.Image,
                    if (guidanceSummary.isBlank()) "图像引导" else "图像引导：已启用 $guidanceSummary",
                    openGuidanceEditor,
                    enabled = !state.isBusy && !state.applyingHistory,
                    tint = if (guidanceSummary.isNotBlank()) ChatBarTheme.colors.primary else ChatBarTheme.colors.foreground,
                    dirty = guidanceSummary.isNotBlank()
                )
                CbIconButton(
                    AppIcons.Tools,
                    "图片工具",
                    { imagePicker.launch(arrayOf("image/*")) },
                    enabled = !state.isBusy && !state.applyingHistory
                )
                CbButton("历史", { viewModel.persistDraftNow(); onOpenHistory() }, variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
            }
        )
        OutputPanel(
            state = state,
            onToggle = viewModel::toggleOutputExpanded,
            onSelect = viewModel::selectOutput,
            onSelectRecent = viewModel::selectRecentImage,
            onApplyRecent = { mode ->
                val selected = state.selectedRecentHistoryItem
                if (selected != null && mode != NovelAiHistoryApplyMode.FULL && selected.entry.hasMissingHistorySource) {
                    pendingRecentApply = mode
                } else {
                    viewModel.applySelectedRecentHistory(mode)
                }
            },
            expanded = state.draft.outputExpanded && !imeVisible,
            expandedMaxHeight = expandedOutputMaxHeight,
            onOpenImage = { path -> previewPath = path },
            onUseAs = { path -> useAsPath = path },
            compactTagSuggestions = activeTagEditTarget?.takeIf { imeVisible }?.let { target ->
                state.tagSuggestions.takeIf { it.field == target.field }
                    ?: NovelAiTagSuggestionState(field = target.field)
            },
            onInsertTag = { candidate ->
                activeTagEditTarget?.insert?.invoke(candidate)
                viewModel.clearTagSuggestions()
            }
        )
        if (state.hasHistoryUndo) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CbText("已应用历史配方", Modifier.weight(1f), color = ChatBarTheme.colors.mutedForeground)
                CbButton("撤销", viewModel::undoHistoryApply, variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
                CbButton("关闭", viewModel::clearHistoryUndo, variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
            }
        }
        val editorRevision by androidx.compose.runtime.rememberUpdatedState(state.promptEditorRevision)
        val openPromptEditor = remember(viewModel) {
            { title: String, value: TextFieldValue, field: NovelAiPromptFieldKey?, naturalLanguage: Boolean,
                onApply: (TextFieldValue) -> Unit ->
                activeTagEditTarget = null
                viewModel.clearTagSuggestions()
                fullscreenEdit = StudioFullscreenEditRequest(title, value, field, naturalLanguage, editorRevision, onApply)
            }
        }
        val onTagTarget = remember { { target: StudioTagEditTarget -> activeTagEditTarget = target } }
        val onTagEnd = remember(viewModel) {
            { field: NovelAiPromptFieldKey ->
                if (activeTagEditTarget?.field == field) {
                    activeTagEditTarget = null
                    viewModel.clearTagSuggestions()
                }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.md)
        ) {
            promptItems(
                state = state,
                viewModel = viewModel,
                onEditPositions = { positionEditorDraft = state.draft },
                onFullscreenEdit = openPromptEditor,
                onTagEditTarget = onTagTarget,
                onTagEditEnd = onTagEnd
            )
            item {
                GenerationSettingsSection(
                    state.draft.activeSettings,
                    state.draft.selectedModel.takeUnless { state.draft.followDefaultNovelAiImageModel },
                    state.draft.advancedExpanded,
                    guidanceSummary,
                    { sizeEditorSettings = state.draft.activeSettings },
                    viewModel
                )
            }
            item { Spacer(Modifier.height(ChatBarSpacing.sm)) }
        }
        if (fullscreenEdit == null) CbSurface(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
            shape = RoundedCornerShape(topStart = ChatBarShape.lg, topEnd = ChatBarShape.lg),
            border = BorderStroke(1.dp, ChatBarTheme.colors.border),
            elevation = 4.dp
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (guidanceSummary.isNotBlank() || precisePauseReason != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(onClick = openGuidanceEditor)
                            .padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CbText(
                            precisePauseReason?.let { "$it · 已暂停" }
                                ?: "图像引导已启用 · $guidanceSummary",
                            Modifier.weight(1f),
                            color = ChatBarTheme.colors.primary,
                            style = ChatBarTheme.typography.caption
                        )
                        CbText("点击管理", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(end = ChatBarSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PromptTokenBudget(state.promptTokens, Modifier.weight(1f))
                    CbIconButton(
                        AppIcons.Undo,
                        "撤销工作室修改",
                        viewModel::undoDraftChange,
                        enabled = state.canUndoDraft &&
                            (!state.isBusy || state.isGeneratingImage) && !state.applyingHistory
                    )
                    CbIconButton(
                        AppIcons.Redo,
                        "重做工作室修改",
                        viewModel::redoDraftChange,
                        enabled = state.canRedoDraft &&
                            (!state.isBusy || state.isGeneratingImage) && !state.applyingHistory
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(
                        start = ChatBarSpacing.md,
                        top = ChatBarSpacing.sm,
                        end = ChatBarSpacing.md,
                        bottom = ChatBarSpacing.md
                    ),
                    horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)
                ) {
                    CbButton(
                        "复制正向",
                        onClick = { clipboard.setText(buildAnnotatedString { append(viewModel.positivePromptForClipboard()) }) },
                        modifier = Modifier.weight(0.42f),
                        variant = ButtonVariant.Outline,
                        autoSizeText = true
                    )
                    CbButton(
                        text = when {
                            state.applyingHistory -> "正在应用历史"
                            state.phase == ImagePromptToolPhase.CANCELLING -> "正在停止"
                            state.isGeneratingImage && state.autoRunTarget > 0 ->
                                "停止 · ${state.autoCompletedCount}/${state.autoRunTarget} 张"
                            state.isBusy -> "停止当前任务"
                            !configured -> "未配置 Token"
                            generationCost.anlas > 0 -> buildString {
                                append("预计 ${generationCost.anlas} Anlas")
                                if (generationCost.encodingAnlas > 0) append("（含编码 ${generationCost.encodingAnlas}）")
                                if (generationCost.extraVibeAnlas > 0) append("（含额外 Vibe ${generationCost.extraVibeAnlas}）")
                            }
                            generationCost.kind == NovelAiGenerationChargeKind.V5_ALLOWANCE -> "生成 · 0 Anlas"
                            generationCost.kind == NovelAiGenerationChargeKind.FREE -> "生成免费"
                            else -> "生成"
                        },
                        onClick = when {
                            state.applyingHistory -> ({})
                            state.phase == ImagePromptToolPhase.CANCELLING -> ({})
                            state.isBusy -> viewModel::cancelActiveTask
                            else -> viewModel::generateImage
                        },
                        modifier = Modifier.weight(0.58f),
                        enabled = !state.applyingHistory && configured &&
                            state.phase != ImagePromptToolPhase.CANCELLING && (state.canGenerate || state.isBusy),
                        variant = if (state.isBusy) ButtonVariant.Destructive else ButtonVariant.Default,
                        autoSizeText = true,
                        supportingText = state.rateLimitStatus
                            ?: state.draft.imageGuidance.validationError(state.draft.activeSettings)
                            ?: if (state.autoRunTarget > 0 && !state.isBusy) "已保存 ${state.autoCompletedCount}/${state.autoRunTarget} 张"
                            else if (state.autoModeEnabled && !state.isBusy) "连续 ${state.autoTargetCount} 张 · 每批费用"
                            else if (!state.applyingHistory && !state.isBusy && configured &&
                                generationCost.kind == NovelAiGenerationChargeKind.V5_ALLOWANCE && generationCost.anlas == 0
                            ) "消耗 V5 额度" else null
                    )
                    CbIconButton(
                        AppIcons.More,
                        "更多生图选项",
                        { showGenerationOptions = true },
                        tint = ChatBarTheme.colors.mutedForeground
                    )
                }
            }
        }
        }
        fullscreenEdit?.let { request ->
            key(request.field, request.editorRevision) {
                if (request.field == null) {
                    FullscreenTextEditor(
                        title = request.title,
                        value = request.value,
                        onValueChange = request.onApply,
                        visible = true,
                        onDismiss = closeFullscreenEdit
                    )
                } else {
                    StudioFullscreenPromptEditor(
                        request = request,
                        currentEditorRevision = state.promptEditorRevision,
                        translationEnabled = state.promptTranslationConsent ==
                            NovelAiPromptTranslationConsent.ENABLED,
                        annotations = state.promptAnnotations[request.field].orEmpty(),
                        suggestions = state.tagSuggestions.takeIf { it.field == request.field }
                            ?: NovelAiTagSuggestionState(field = request.field),
                        viewModel = viewModel,
                        onDismiss = closeFullscreenEdit,
                        onStaleSession = {
                            closeFullscreenEdit()
                            Toast.makeText(
                                context,
                                "Prompt 已由外部更新，旧全屏草稿已丢弃",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }
        }
    }

    if (showGuidanceEditor) {
        NovelAiImageGuidanceEditor(
            initial = state.guidanceCheckpoint ?: state.draft.imageGuidance,
            settings = state.draft.activeSettings,
            initialTarget = guidanceInitialTarget,
            onDismiss = {
                showGuidanceEditor = false
                stagedGuidanceAsset = null
                viewModel.clearGuidanceCheckpoint()
            },
            onPickImage = { target ->
                guidancePickTarget = target
                guidancePicker.launch(arrayOf("image/png", "image/jpeg", "image/webp"))
            },
            stagedAsset = stagedGuidanceAsset,
            onConsumeStagedAsset = { stagedGuidanceAsset = null },
            onSaveBitmap = viewModel::saveEditedGuidanceBitmap,
            onCheckpoint = viewModel::saveGuidanceCheckpoint,
            onSave = { guidance ->
                viewModel.commitImageGuidance(guidance)
                showGuidanceEditor = false
                stagedGuidanceAsset = null
            }
        )
    }

    useAsPath?.let { path ->
        ImageUseAsDialog(
            model = state.draft.selectedModel,
            onDismiss = { useAsPath = null },
            onSelect = { target ->
                useAsPath = null
                viewModel.useImage(path, target)
            }
        )
    }

    if (showGenerationOptions) {
        CbDialog(
            onDismissRequest = { showGenerationOptions = false },
            title = "生图选项",
            confirm = { CbButton("完成", { showGenerationOptions = false }) }
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.md)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CbText("复制时忽略画风", Modifier.weight(1f))
                    CbSwitch(
                        state.draft.copyPositivePromptIgnoreStyle,
                        { enabled -> viewModel.updateDraft { it.copy(copyPositivePromptIgnoreStyle = enabled) } },
                        enabled = state.draftLoaded && !state.isBusy
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CbText("连续模式", Modifier.weight(1f))
                    CbSwitch(state.autoModeEnabled, viewModel::setAutoMode, enabled = state.draftLoaded && !state.isBusy)
                }
                if (state.autoModeEnabled) {
                    CbField("目标张数", description = "仅统计成功保存的图片；最后一批按剩余张数生成。") {
                        CbNumberValueInput(
                            value = state.autoTargetCount.toString(),
                            onValueChange = { viewModel.setAutoTargetCount(it.toInt()) },
                            enabled = state.draftLoaded && !state.isBusy,
                            isValid = { it.toIntOrNull()?.let { count -> count > 0 } == true }
                        )
                    }
                    CbText(
                        "点击生图按钮开始。沿用启动时的 Prompt 与设置，遇到 HTTP 429 会等待后持续重试，不计入成功张数。其他错误会停止；达到目标后发送完成通知，也可随时手动停止。",
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
        }
    }

    positionEditorDraft?.let { openedDraft ->
        val sourceUnchanged = state.draft.characters == openedDraft.characters &&
            state.draft.selectedModel == openedDraft.selectedModel &&
            state.draft.activeSettings.useCharacterPositions == openedDraft.activeSettings.useCharacterPositions
        LaunchedEffect(sourceUnchanged) {
            if (!sourceUnchanged) positionEditorDraft = null
        }
        if (sourceUnchanged) NovelAiCharacterPositionDialog(
            draft = openedDraft,
            onDismiss = { positionEditorDraft = null },
            onConfirm = { enabled, centers ->
                viewModel.updateCharacterPositions(openedDraft, enabled, centers)
                positionEditorDraft = null
            }
        )
    }

    sizeEditorSettings?.let { openedSettings ->
        NovelAiStudioSizeDialog(
            settings = openedSettings,
            inpaintOutputSize = state.draft.imageGuidance
                .takeIf { it.action == NovelAiGenerationAction.INPAINT }?.inpaintCanvasSize(),
            onDismiss = { sizeEditorSettings = null },
            onConfirm = { width, height ->
                viewModel.updateGenerationSettings {
                    it.copy(customWidth = width, customHeight = height)
                }
                sizeEditorSettings = null
            }
        )
    }

    pendingRecentApply?.let { mode ->
        CbDialog(
            onDismissRequest = { pendingRecentApply = null },
            title = "无法准确复现",
            confirm = {
                CbButton("仍然应用", {
                    pendingRecentApply = null
                    viewModel.applySelectedRecentHistory(mode)
                })
            },
            dismiss = { CbButton("取消", { pendingRecentApply = null }, variant = ButtonVariant.Ghost) }
        ) {
            CbText("原图使用了图像参考，但历史未保存来源图片。当前操作只能恢复参数或 Seed，无法准确复现原图。")
        }
    }

    previewPath?.let { selectedPath ->
        val items = previewPaths.map { path -> ImagePreviewItem(messageId = "", path = path) }
        ImagePreviewDialog(
            items = items,
            initialIndex = previewPaths.indexOf(selectedPath).coerceAtLeast(0),
            onDismiss = { previewPath = null }
        )
    }

    importedPreviewPath?.let { selectedPath ->
        ImagePreviewDialog(
            items = listOf(ImagePreviewItem(messageId = "", path = selectedPath)),
            initialIndex = 0,
            onDismiss = { importedPreviewPath = null }
        )
    }

    importedEditorPath?.let { sourcePath ->
        ImageMosaicEditor(
            sourcePath = sourcePath,
            onDismiss = { importedEditorPath = null },
            onComplete = { outputPath ->
                importedEditorPath = null
                importedPreviewPath = outputPath
            }
        )
    }

    val importedMetadata = state.imageImport.metadata
    val importedSource = state.imageImport.source
    if (showImageTools && !showPostProcess && !showMetadataSelection && importedEditorPath == null && importedPreviewPath == null) {
        StudioImageToolsDialog(
            source = importedSource,
            metadata = importedMetadata,
            loading = state.imageImport.loading,
            busy = state.isBusy,
            designStatus = state.designStatus,
            resultStream = state.resultStream,
            reasoningStream = state.reasoningStream,
            reversePromptReply = state.reversePromptReply,
            sceneDescription = state.reverseSceneDescription,
            naturalLanguage = state.draft.aiDesignNaturalLanguageMode,
            onSceneDescriptionChange = viewModel::updateReverseSceneDescription,
            onConfirmScene = viewModel::confirmReverseSceneDescription,
            hasReversePromptCandidate = state.reversePromptCandidate != null,
            reversePromptStopping = state.reversePromptStopping,
            isDesigning = state.isDesigning,
            onDismiss = {
                if (state.isDesigning) viewModel.cancelReversePrompt()
                showImageTools = false
            },
            onPickImage = { imagePicker.launch(arrayOf("image/*")) },
            onRemoveImage = viewModel::clearImportedImage,
            onParseMetadata = { showMetadataSelection = true },
            onMosaic = { importedSource?.let { importedEditorPath = it.path } },
            onPostProcess = { showPostProcess = true; viewModel.refreshAccountUsage() },
            onReversePrompt = viewModel::reverseImportedPrompt,
            onCancelReversePrompt = viewModel::cancelReversePrompt,
            onRetryReversePrompt = viewModel::reverseImportedPrompt,
            onApplyReversePrompt = {
                viewModel.applyReversePromptCandidate { showImageTools = false }
            }
        )
    }

    if (showPostProcess && importedSource != null) {
        NovelAiPostProcessScreen(
            source = importedSource,
            state = state.postProcess,
            account = state.account.usage,
            onTab = viewModel::selectPostProcessTab,
            onOptions = viewModel::updateEnhanceOptions,
            onStart = viewModel::startPostProcess,
            onCancel = viewModel::cancelPostProcess,
            onUse = viewModel::usePostProcessResult,
            onDismiss = { showPostProcess = false }
        )
    }

    if (importedMetadata != null && importedSource != null && showMetadataSelection) {
        ImportedMetadataSelectionDialog(
            metadata = importedMetadata,
            busy = state.isBusy,
            onDismiss = { showMetadataSelection = false },
            onConfirm = { selection ->
                viewModel.applyImportedMetadata(selection) {
                    showMetadataSelection = false
                    showImageTools = false
                }
            }
        )
    }

    state.error?.let { error ->
        CbDialog(
            onDismissRequest = viewModel::dismissError,
            title = "操作失败",
            confirm = { CbButton("知道了", viewModel::dismissError) }
        ) { CbText(error) }
    }
}

@Composable
internal fun StudioImageToolsDialog(
    source: com.example.chatbar.domain.image.ImportedProcessImage?,
    metadata: NovelAiStudioPngMetadata?,
    loading: Boolean,
    busy: Boolean,
    designStatus: String,
    resultStream: String,
    reasoningStream: String,
    reversePromptReply: String,
    sceneDescription: String?,
    naturalLanguage: Boolean,
    onSceneDescriptionChange: (String) -> Unit,
    onConfirmScene: () -> Unit,
    hasReversePromptCandidate: Boolean,
    reversePromptStopping: Boolean,
    isDesigning: Boolean,
    onDismiss: () -> Unit,
    onPickImage: () -> Unit,
    onRemoveImage: () -> Unit,
    onParseMetadata: () -> Unit,
    onMosaic: () -> Unit,
    onPostProcess: () -> Unit,
    onReversePrompt: () -> Unit,
    onCancelReversePrompt: () -> Unit,
    onRetryReversePrompt: () -> Unit,
    onApplyReversePrompt: () -> Unit
) {
    val canRetry = source != null && !busy && designStatus.isNotBlank()
    var sceneFullscreen by remember(source?.path) { mutableStateOf(false) }
    if (sceneFullscreen && sceneDescription != null) {
        FullscreenTextEditor(
            title = "确认场景描述",
            value = TextFieldValue(sceneDescription),
            onValueChange = { onSceneDescriptionChange(it.text) },
            visible = true,
            onDismiss = { sceneFullscreen = false }
        )
        return
    }
    CbDialog(
        onDismissRequest = onDismiss,
        title = "图片工具",
        confirm = when {
            isDesigning -> {
                {
                    CbButton(
                        if (reversePromptStopping) "正在停止" else "停止反推",
                        onCancelReversePrompt,
                        enabled = !reversePromptStopping,
                        variant = ButtonVariant.Destructive,
                        size = ButtonSize.Sm
                    )
                }
            }
            hasReversePromptCandidate && !busy -> {
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
                        CbButton(
                            "重试",
                            onRetryReversePrompt,
                            variant = ButtonVariant.Outline,
                            size = ButtonSize.Sm
                        )
                        CbButton("应用", onApplyReversePrompt, size = ButtonSize.Sm)
                    }
                }
            }
            sceneDescription != null && !busy -> {
                { CbButton("确认并继续", onConfirmScene, enabled = sceneDescription.isNotBlank(), size = ButtonSize.Sm) }
            }
            canRetry -> {
                { CbButton("重试", onRetryReversePrompt, size = ButtonSize.Sm) }
            }
            else -> null
        },
        dismiss = { CbButton("返回", onDismiss, variant = ButtonVariant.Ghost, size = ButtonSize.Sm) }
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
        ) {
        CbButton(
            "更换图片文件",
            onPickImage,
            Modifier.fillMaxWidth(),
            enabled = !busy,
            variant = ButtonVariant.Outline
        )
        if (loading) {
            Spacer(Modifier.height(ChatBarSpacing.sm))
            CbText("正在读取图片并检查 NovelAI 元数据…", color = ChatBarTheme.colors.mutedForeground)
        }
        source?.let { imported ->
            Spacer(Modifier.height(ChatBarSpacing.sm))
            AsyncImage(
                model = imported.path,
                contentDescription = "导入图片预览",
                modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(ChatBarShape.md)),
                contentScale = ContentScale.Fit
            )
            CbText(
                "${imported.width}×${imported.height} · ${imported.displayName}",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            Spacer(Modifier.height(ChatBarSpacing.sm))
            CbText("工具栏", style = ChatBarTheme.typography.label)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                NovelAiImageAction(
                    AppIcons.Article,
                    "元数据",
                    if (metadata == null) "未检测到 NovelAI 元数据" else "提取 NovelAI 元数据",
                    !busy && metadata != null,
                    Modifier.weight(1f),
                    onParseMetadata
                )
                NovelAiImageAction(AppIcons.Edit, "打码", "打开打码工具", !busy, Modifier.weight(1f), onMosaic)
                NovelAiImageAction(AppIcons.Search, "反推 Prompt", "使用多模态 AI 反推提示词", !busy, Modifier.weight(1f), onReversePrompt)
            }
            CbButton("增强 / 放大", onPostProcess, Modifier.fillMaxWidth(), enabled = !busy, variant = ButtonVariant.Outline)
            CbText(if (naturalLanguage) "反推模式：自然语言 · V5" else "反推模式：结构化 Tag", style = ChatBarTheme.typography.caption)
            if (sceneDescription != null && !isDesigning) {
                CbField(
                    "确认场景描述",
                    description = "修正人物、动作与环境后，点击确认并继续。后续检索以此描述为准。",
                    onFullscreenEdit = { sceneFullscreen = true }
                ) {
                    CbInput(sceneDescription, onSceneDescriptionChange, singleLine = false, minLines = 4)
                }
            }
            if (isDesigning || designStatus.isNotBlank() || resultStream.isNotBlank() || reasoningStream.isNotBlank()) {
                Spacer(Modifier.height(ChatBarSpacing.sm))
                ReversePromptStreamPanel(
                    status = designStatus,
                    resultStream = resultStream,
                    reasoningStream = reasoningStream,
                    finalReply = reversePromptReply,
                    isDesigning = isDesigning
                )
            }
            if (!isDesigning && hasReversePromptCandidate) {
                Spacer(Modifier.height(ChatBarSpacing.sm))
                CbText(
                    "结果尚未写入工作室。检查完整 AI 回复后选择重试或应用。",
                    color = ChatBarTheme.colors.primary,
                    style = ChatBarTheme.typography.caption
                )
            }
            CbButton("移除当前图片", onRemoveImage, Modifier.fillMaxWidth(), variant = ButtonVariant.Ghost, enabled = !busy)
        }
        }
    }
}

@Composable
private fun ReversePromptStreamPanel(
    status: String,
    resultStream: String,
    reasoningStream: String,
    finalReply: String,
    isDesigning: Boolean
) {
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(ChatBarSpacing.md),
            verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)
        ) {
            CbText(
                status.ifBlank { if (isDesigning) "正在反推提示词…" else "反推流程" },
                color = ChatBarTheme.colors.primary,
                style = ChatBarTheme.typography.label
            )
            if (!isDesigning && finalReply.isNotBlank()) {
                CbText("完整 AI 回复", style = ChatBarTheme.typography.label)
                CbText(finalReply, style = ChatBarTheme.typography.caption)
                if (resultStream.isNotBlank()) CbDivider()
            }
            if (resultStream.isNotBlank()) {
                if (!isDesigning && finalReply.isNotBlank()) {
                    CbText("全流程记录", style = ChatBarTheme.typography.label)
                }
                CbText(resultStream, style = ChatBarTheme.typography.caption)
            } else if (isDesigning) {
                CbText("等待流程输出…", color = ChatBarTheme.colors.mutedForeground)
            }
            if (reasoningStream.isNotBlank()) {
                CbDivider()
                CbText("模型思考", style = ChatBarTheme.typography.label)
                CbText(
                    reasoningStream,
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
    }
}

@Composable
internal fun ImageUseAsDialog(
    model: NovelAiImageModel,
    onDismiss: () -> Unit,
    onSelect: (NovelAiImageUseTarget) -> Unit
) {
    val targets = NovelAiImageUseTarget.entries.filter { it.isAvailableFor(model) }
    CbDialog(
        onDismissRequest = onDismiss,
        title = "用作图像引导",
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) }
    ) {
        targets.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
                row.forEach { target ->
                    CbButton(
                        target.displayName,
                        { onSelect(target) },
                        Modifier.weight(1f),
                        variant = ButtonVariant.Outline
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(ChatBarSpacing.xs))
        }
    }
}

@Composable
internal fun ImportedMetadataSelectionDialog(
    metadata: NovelAiStudioPngMetadata,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (NovelAiStudioMetadataSelection) -> Unit
) {
    var selection by remember(metadata.imagePath) { mutableStateOf(NovelAiStudioMetadataSelection()) }
    val negativeAvailable = metadata.negativePrompt != null
    val settingsAvailable = metadata.settings.hasAny
    val seedAvailable = metadata.seed != null
    val guidanceAvailable = metadata.imageGuidance.hasAny
    CbDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = "解析 NovelAI 元数据",
        dismiss = { CbButton("返回", onDismiss, enabled = !busy, variant = ButtonVariant.Ghost) },
        confirm = { CbButton(if (busy) "正在填入…" else "确认解析", { onConfirm(selection) }, enabled = !busy) }
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            CbText(
                "开启的项目覆盖对应内容；角色选择“新增”时追加到末尾。画风 Prompt 与自然语言模式不变。",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            Spacer(Modifier.height(ChatBarSpacing.sm))
            MetadataToggleRow("正向 Prompt", selection.positivePrompt, true) {
                selection = selection.copy(positivePrompt = it)
            }
            if (metadata.hasAmbiguousTransparentSuffix && selection.positivePrompt) {
                CbField("透明标签归属", description = "图片含透明标签，无法判断是否手写。保留正文时，关闭开关仍保留该词；交给开关管理后，关闭会撤回这一处标签。") {
                    CbSelect(
                        value = selection.transparentSuffix,
                        options = com.example.chatbar.domain.image.NovelAiTransparentSuffixImport.entries,
                        optionLabel = { it.displayName },
                        onValueChange = { selection = selection.copy(transparentSuffix = it) },
                        enabled = !busy
                    )
                }
            }
            MetadataToggleRow("逆向 Prompt（基础负面）", selection.negativePrompt, negativeAvailable) {
                selection = selection.copy(negativePrompt = it)
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)) {
                CbText("角色 Prompt（正向与负面）· ${metadata.characters.size} 个")
                CbSelect(
                    value = if (metadata.hasCharacterPrompts) selection.characterPrompts else NovelAiCharacterImportMode.OFF,
                    options = NovelAiCharacterImportMode.entries,
                    optionLabel = { it.displayName },
                    onValueChange = { selection = selection.copy(characterPrompts = it) },
                    enabled = metadata.hasCharacterPrompts && !busy
                )
            }
            MetadataToggleRow("生成设置", selection.generationSettings, settingsAvailable) {
                selection = selection.copy(generationSettings = it)
            }
            MetadataToggleRow("图像引导", selection.imageGuidance, guidanceAvailable) {
                selection = selection.copy(imageGuidance = it)
            }
            MetadataToggleRow(
                metadata.seed?.let { "种子 · $it" } ?: "种子",
                selection.seed,
                seedAvailable
            ) {
                selection = selection.copy(seed = it)
            }
        }
    }
}

@Composable
private fun MetadataToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        CbText(
            label,
            Modifier.weight(1f),
            color = if (enabled) ChatBarTheme.colors.foreground else ChatBarTheme.colors.mutedForeground
        )
        CbSwitch(checked = checked && enabled, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun PromptTokenBudget(state: NovelAiPromptTokenState, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(
            start = ChatBarSpacing.md,
            top = ChatBarSpacing.xs,
            end = ChatBarSpacing.md
        ),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (state.error != null) {
            CbText(
                state.error,
                color = ChatBarTheme.colors.destructive,
                style = ChatBarTheme.typography.caption
            )
        } else {
            PromptTokenBudgetRow("+", state.positive, state.limit, state.loading)
            PromptTokenBudgetRow("-", state.negative, state.limit, state.loading)
        }
    }
}

@Composable
private fun PromptTokenBudgetRow(symbol: String, count: Int?, limit: Int, loading: Boolean) {
    val progress = ((count ?: 0).toFloat() / limit.coerceAtLeast(1)).coerceIn(0f, 1f)
    val indicatorColor = when {
        count != null && count > limit -> ChatBarTheme.colors.destructive
        count != null && count >= limit * 0.85f -> ChatBarTheme.colors.warning
        else -> ChatBarTheme.colors.primary
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CbText(symbol, Modifier.width(14.dp), style = ChatBarTheme.typography.caption)
        Box(
            Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(ChatBarShape.full))
                .background(ChatBarTheme.colors.muted)
        ) {
            Box(
                Modifier.fillMaxWidth(progress).height(4.dp)
                    .background(indicatorColor)
            )
        }
        Spacer(Modifier.width(ChatBarSpacing.sm))
        CbText(
            when {
                count == null -> "…/$limit"
                loading -> "$count/$limit…"
                else -> "$count/$limit"
            },
            color = if (count != null && count > limit) {
                ChatBarTheme.colors.destructive
            } else {
                ChatBarTheme.colors.mutedForeground
            },
            style = ChatBarTheme.typography.caption
        )
    }
}

@Composable
private fun StudioFullscreenPromptEditor(
    request: StudioFullscreenEditRequest,
    currentEditorRevision: Long,
    translationEnabled: Boolean,
    annotations: List<NovelAiPromptAnnotation>,
    suggestions: NovelAiTagSuggestionState,
    viewModel: ImagePromptToolViewModel,
    onDismiss: () -> Unit,
    onStaleSession: () -> Unit
) {
    val field = request.field ?: return
    val editorState = rememberFullscreenTextEditorState(request.value)
    var lastTranslationText by remember { mutableStateOf<String?>(null) }
    var suppressSuggestionFor by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val largePrompt = editorState.textFieldState.text.length > LARGE_PROMPT_TEXT_THRESHOLD
    val wrappingTransformation = promptTagWrappingOutputTransformation(request.naturalLanguage, largePrompt)
    val editorTextStyle = promptEditorTextStyle(translationEnabled, largePrompt)

    FullscreenTextEditor(
        state = editorState,
        title = request.title,
        visible = true,
        onDismiss = onDismiss,
        onConfirm = { value ->
            if (!isStudioFullscreenPromptSessionCurrent(
                    request.editorRevision,
                    currentEditorRevision
                )
            ) {
                onStaleSession()
            } else {
                request.onApply(value.copy(composition = null))
                onDismiss()
            }
        },
        confirmEnabled = isStudioFullscreenPromptSessionCurrent(
            request.editorRevision,
            currentEditorRevision
        ),
        outputTransformation = wrappingTransformation,
        textStyle = editorTextStyle,
        textOverlay = { layout, scrollOffset, rawText ->
            PromptTranslationOverlay(
                layout = layout,
                annotations = annotations,
                scrollOffsetPx = scrollOffset,
                rawText = rawText
            )
        },
        onDraftValueChange = { value ->
            if (lastTranslationText != value.text) {
                lastTranslationText = value.text
                if (translationEnabled) {
                    viewModel.requestFullscreenPromptAnnotations(
                        field = field,
                        text = value.text,
                        naturalLanguage = request.naturalLanguage
                    )
                }
            }
            val suggestionKey = value.text to value.selection.end
            if (suppressSuggestionFor == suggestionKey) {
                suppressSuggestionFor = null
            } else {
                viewModel.requestTagSuggestions(field, value.text, value.selection.end)
            }
        },
        topContent = {
            if (largePrompt) CbText(
                "长 Prompt · 已启用简化排版",
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
            FullscreenTagSuggestionBar(
                suggestions = suggestions,
                onInsertTag = { candidate ->
                    val current = editorState.value
                    val inserted = NovelAiTagCompletion.insert(
                        current.text,
                        current.selection.end,
                        candidate
                    )
                    val next = TextFieldValue(
                        text = inserted.text,
                        selection = TextRange(inserted.cursor)
                    )
                    suppressSuggestionFor = next.text to next.selection.end
                    editorState.replace(next)
                    viewModel.clearTagSuggestions()
                }
            )
        }
    )
}

@Composable
private fun FullscreenTagSuggestionBar(
    suggestions: NovelAiTagSuggestionState,
    onInsertTag: (String) -> Unit
) {
    CbSurface(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        color = ChatBarTheme.colors.card,
        shape = RoundedCornerShape(ChatBarShape.lg),
        border = BorderStroke(1.dp, ChatBarTheme.colors.border),
        elevation = ChatBarElevation.xhigh
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = ChatBarSpacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TagSuggestionContent(
                suggestions = suggestions,
                modifier = Modifier.weight(1f),
                onInsertTag = onInsertTag
            )
        }
    }
}

@Composable
private fun TagSuggestionContent(
    suggestions: NovelAiTagSuggestionState,
    modifier: Modifier = Modifier,
    onInsertTag: (String) -> Unit
) = com.example.chatbar.ui.components.NovelAiTagSuggestionContent(
    queryKey = suggestions.requestRevision,
    candidates = suggestions.candidates,
    loading = suggestions.loading,
    error = suggestions.error,
    modifier = modifier,
    onInsertTag = onInsertTag
)

@Composable
private fun OutputPanel(
    state: ImagePromptToolUiState,
    onToggle: () -> Unit,
    onSelect: (Int) -> Unit,
    onSelectRecent: (String) -> Unit,
    onApplyRecent: (NovelAiHistoryApplyMode) -> Unit,
    expanded: Boolean,
    expandedMaxHeight: Dp,
    onOpenImage: (String) -> Unit,
    onUseAs: (String) -> Unit,
    compactTagSuggestions: NovelAiTagSuggestionState?,
    onInsertTag: (String) -> Unit
) {
    val selectedPath = state.selectedOutputPath
    val canOpenSelected = selectedPath != null &&
        !selectedPath.startsWith(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX)
    val selectedModel: Any? = selectedPath ?: state.imagePreview
    val selectedRecent = state.selectedRecentHistoryItem
    val outputLoader = com.example.chatbar.ChatBarApp.instance.studioImageLoader
    CbSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = ChatBarSpacing.md,
                vertical = if (compactTagSuggestions != null) ChatBarSpacing.xs else ChatBarSpacing.md
            )
            .then(if (expanded) Modifier.height(expandedMaxHeight) else Modifier),
        color = ChatBarTheme.colors.card,
        shape = RoundedCornerShape(ChatBarShape.xl),
        border = BorderStroke(1.dp, ChatBarTheme.colors.border),
        elevation = ChatBarElevation.xhigh
    ) {
        Column(
            modifier = (if (expanded) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .padding(if (compactTagSuggestions != null) ChatBarSpacing.sm else ChatBarSpacing.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)
            ) {
                if (!expanded) {
                    val edge = if (compactTagSuggestions != null) 40.dp else 48.dp
                    if (selectedModel == null) {
                        Spacer(Modifier.size(edge))
                    } else StudioOutputImage(
                        model = selectedModel,
                        loader = outputLoader,
                        contentDescription = "当前输出缩略图",
                        width = edge,
                        height = edge,
                        modifier = Modifier
                            .size(edge)
                            .clip(RoundedCornerShape(ChatBarShape.sm))
                            .clickable(onClick = onToggle),
                        contentScale = ContentScale.Crop
                    )
                }
                if (compactTagSuggestions != null) {
                    TagSuggestionContent(
                        suggestions = compactTagSuggestions,
                        modifier = Modifier.weight(1f),
                        onInsertTag = onInsertTag
                    )
                } else {
                    if (expanded || selectedRecent == null) {
                        Row(
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onToggle),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CbText(
                                text = when (state.phase) {
                                    ImagePromptToolPhase.GENERATING -> "正在连接 NovelAI"
                                    ImagePromptToolPhase.STREAMING -> "生成中 ${(state.imageProgress * 100).toInt()}%"
                                    ImagePromptToolPhase.SAVING -> "正在保存批次"
                                    ImagePromptToolPhase.CANCELLING -> "正在停止"
                                    ImagePromptToolPhase.FINISHED -> "已完成 ${state.imagePaths.size} 张"
                                    ImagePromptToolPhase.FAILED -> "生成失败"
                                    else -> "输出"
                                },
                                modifier = Modifier.weight(1f),
                                style = ChatBarTheme.typography.label
                            )
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    selectedRecent?.let {
                        Row(Modifier.width(112.dp)) {
                            NovelAiImageAction(
                                AppIcons.Tune,
                                "复用",
                                "复用设置并使用新 Seed",
                                !state.applyingHistory && !state.isBusy,
                                Modifier.weight(1f)
                            ) { onApplyRecent(NovelAiHistoryApplyMode.NEW_SEED) }
                            NovelAiImageAction(
                                AppIcons.Seed,
                                "Seed",
                                "仅复用 Seed",
                                !state.applyingHistory && !state.isBusy,
                                Modifier.weight(1f)
                            ) { onApplyRecent(NovelAiHistoryApplyMode.SEED_ONLY) }
                        }
                    }
                    selectedPath?.let { path ->
                        NovelAiImageAction(
                            AppIcons.AddPhotoAlternate,
                            "用作",
                            "用作图像引导",
                            canOpenSelected && !state.applyingHistory && !state.isBusy
                        ) { onUseAs(path) }
                    }
                    CbIconButton(
                        if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        if (expanded) "折叠输出" else "展开输出",
                        onToggle
                    )
                }
            }
            if (expanded) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)
                ) {
                    item {
                        if (selectedModel == null) {
                            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                                CbText("生成结果会显示在这里", color = ChatBarTheme.colors.mutedForeground)
                            }
                        } else {
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                StudioOutputImage(
                                    model = selectedModel,
                                    loader = outputLoader,
                                    contentDescription = "当前生成结果",
                                    width = maxWidth,
                                    height = 200.dp,
                                    modifier = Modifier.fillMaxWidth().height(200.dp)
                                        .clip(RoundedCornerShape(ChatBarShape.md))
                                        .clickable(enabled = canOpenSelected) { selectedPath?.let(onOpenImage) },
                                    contentScale = ContentScale.Fit
                                )
                            }
                        }
                    }
                    val showStreamingPreviews = state.isBusy && state.completedPreviews.isNotEmpty()
                    if (showStreamingPreviews || state.recentHistoryItems.isNotEmpty()) {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
                                if (showStreamingPreviews) {
                                    itemsIndexed(state.completedPreviews) { index, preview ->
                                        OutputThumbnail(
                                            model = preview,
                                            loader = outputLoader,
                                            contentDescription = "本批第 ${index + 1} 张",
                                            selected = selectedPath == state.imagePaths.getOrNull(index),
                                            onClick = { onSelect(index) }
                                        )
                                    }
                                } else {
                                    itemsIndexed(
                                        state.recentHistoryItems,
                                        key = { _, item -> item.image.path }
                                    ) { index, item ->
                                        OutputThumbnail(
                                            model = item.image.path,
                                            loader = outputLoader,
                                            contentDescription = "近期图片 ${index + 1}",
                                            selected = selectedPath == item.image.path,
                                            onClick = { onSelectRecent(item.image.path) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (selectedPath != null) {
                        item {
                            CbText(
                                "点击大图查看；全屏长按可打码、保存或分享",
                                color = ChatBarTheme.colors.mutedForeground,
                                style = ChatBarTheme.typography.caption
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutputThumbnail(
    model: Any,
    loader: ImageLoader,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    CbSurface(
        modifier = Modifier.size(68.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(ChatBarShape.sm),
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) ChatBarTheme.colors.primary else ChatBarTheme.colors.border
        )
    ) {
        StudioOutputImage(
            model = model,
            loader = loader,
            width = 68.dp,
            height = 68.dp,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
    }
}

@Composable
private fun StudioOutputImage(
    model: Any,
    loader: ImageLoader,
    width: Dp,
    height: Dp,
    contentDescription: String,
    modifier: Modifier,
    contentScale: ContentScale
) {
    if (model is String && model.startsWith(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX)) {
        Box(modifier.background(ChatBarTheme.colors.surfaceSubtle), contentAlignment = Alignment.Center) {
            CbText("仅元数据", style = ChatBarTheme.typography.caption)
        }
        return
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx().coerceAtLeast(1) }
    val heightPx = with(density) { height.roundToPx().coerceAtLeast(1) }
    val request = remember(model, context, widthPx, heightPx, contentScale) {
        if (model is String) {
            studioThumbnailRequest(context, File(model), widthPx, heightPx, contentScale == ContentScale.Crop)
        } else ImageRequest.Builder(context)
            .data(model)
            .size(widthPx, heightPx)
            .precision(Precision.EXACT)
            .scale(if (contentScale == ContentScale.Crop) Scale.FILL else Scale.FIT)
            .crossfade(false)
            .build()
    }
    AsyncImage(model = request, contentDescription = contentDescription, modifier = modifier,
        imageLoader = loader, contentScale = contentScale)
}

@Composable
internal fun ImagePreviewPanel(
    state: ImagePromptToolUiState,
    onOpenImage: (Int) -> Unit
) {
    val index = state.selectedOutputIndex.coerceIn(0, state.imagePaths.lastIndex.coerceAtLeast(0))
    val path = state.imagePaths.getOrNull(index) ?: return
    AsyncImage(
        model = path,
        contentDescription = "NovelAI 生图结果",
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp, max = 420.dp)
            .clickable { onOpenImage(index) },
        contentScale = ContentScale.Fit
    )
}

private fun androidx.compose.foundation.lazy.LazyListScope.promptItems(
    state: ImagePromptToolUiState,
    viewModel: ImagePromptToolViewModel,
    onEditPositions: () -> Unit,
    onFullscreenEdit: (String, TextFieldValue, NovelAiPromptFieldKey?, Boolean, (TextFieldValue) -> Unit) -> Unit,
    onTagEditTarget: (StudioTagEditTarget) -> Unit,
    onTagEditEnd: (NovelAiPromptFieldKey) -> Unit
) {
    val draft = state.draft
    val translationEnabled = state.promptTranslationConsent == NovelAiPromptTranslationConsent.ENABLED
    val revision = state.promptEditorRevision
    val annotations = state.promptAnnotations
    item(key = "card-import") {
        PromptListSection { SectionCard("角色卡") { CharacterCardImport(state, viewModel) } }
    }
    item(key = "prompt-actions") {
        val promptClipboard = LocalClipboardManager.current
        PromptListSection {
            SectionCard(
                title = "Prompt",
                titleAction = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CbIconButton(
                            imageVector = AppIcons.ContentPaste,
                            contentDescription = "粘贴覆盖正向提示词",
                            onClick = { viewModel.pastePositivePrompt(promptClipboard.getText()?.text.orEmpty()) },
                            modifier = Modifier.size(48.dp),
                            enabled = state.draftLoaded && !state.applyingHistory && !state.isBusy,
                            tint = ChatBarTheme.colors.mutedForeground
                        )
                        CbIconButton(
                            imageVector = AppIcons.Erase,
                            contentDescription = "清空提示词（基础负面词恢复角色卡或 APP 默认）",
                            onClick = viewModel::clearPrompts,
                            modifier = Modifier.size(48.dp),
                            enabled = state.draftLoaded && !state.applyingHistory && !state.isBusy,
                            tint = ChatBarTheme.colors.mutedForeground
                        )
                        CbIconButton(
                            imageVector = AppIcons.Translate,
                            contentDescription = if (translationEnabled) {
                                "关闭 Prompt 中文翻译"
                            } else {
                                "开启 Prompt 中文翻译"
                            },
                            onClick = { viewModel.setPromptTranslationEnabled(!translationEnabled) },
                            modifier = Modifier.size(48.dp),
                            tint = if (translationEnabled) {
                                ChatBarTheme.colors.primary
                            } else {
                                ChatBarTheme.colors.mutedForeground
                            }
                        )
                    }
                }
            ) {}
        }
    }
    item(key = "style") {
        PromptListSection {
            val styleField = NovelAiPromptFieldKey("style")
            CollapsibleHeader(
                title = "画风 Prompt",
                summary = if (draft.styleExpanded) "收起" else if (draft.stylePrompt.isBlank()) "空" else "已设置",
                expanded = draft.styleExpanded,
                onClick = { viewModel.updateDraft { it.copy(styleExpanded = !it.styleExpanded) } }
            )
            if (draft.styleExpanded) {
                key(revision) {
                    TagPromptInput(
                        label = "画风 Prompt",
                        value = draft.stylePrompt,
                        field = styleField,
                        editorRevision = revision,
                        annotations = annotations[styleField].orEmpty(),
                        translationEnabled = translationEnabled,
                        minLines = 3,
                        editorHeight = 104.dp,
                        onValueChange = { value ->
                            viewModel.updatePromptDraft(revision, "prompt:style") { draft ->
                                draft.copy(stylePrompt = value)
                            }
                        },
                        onSuggest = viewModel::requestTagSuggestions,
                        onTagEditTarget = onTagEditTarget,
                        onTagEditEnd = onTagEditEnd,
                        onFullscreenEdit = onFullscreenEdit
                    )
                }
            }
        }
    }
    item(key = "base") {
        PromptListSection {
            val baseField = NovelAiPromptFieldKey("base")
            key(revision) {
                TagPromptInput(
                    label = "基础 Prompt",
                    value = draft.basePrompt,
                    field = baseField,
                    editorRevision = revision,
                    annotations = annotations[baseField].orEmpty(),
                    translationEnabled = translationEnabled,
                    naturalLanguage = false,
                    minLines = 3,
                    editorHeight = 150.dp,
                    onValueChange = { value ->
                        viewModel.updatePromptDraft(revision, "prompt:base") { draft ->
                            draft.copy(basePrompt = value)
                        }
                    },
                    onSuggest = viewModel::requestTagSuggestions,
                    onTagEditTarget = onTagEditTarget,
                    onTagEditEnd = onTagEditEnd,
                    onFullscreenEdit = onFullscreenEdit
                )
            }
        }
    }
    item(key = "extra") {
        PromptListSection {
            CollapsibleHeader(
                title = "补充Prompt",
                summary = if (draft.extraExpanded) "收起" else if (draft.extraPrompt.isBlank()) "空" else "已启用 · 参与生图",
                expanded = draft.extraExpanded,
                onClick = { viewModel.updateDraft { it.copy(extraExpanded = !it.extraExpanded) } }
            )
            if (draft.extraExpanded) {
                val extraField = NovelAiPromptFieldKey("extra")
                key(revision) {
                    TagPromptInput(
                        label = "补充Prompt",
                        value = draft.extraPrompt,
                        field = extraField,
                        editorRevision = revision,
                        annotations = annotations[extraField].orEmpty(),
                        translationEnabled = translationEnabled,
                        minLines = 3,
                        editorHeight = 104.dp,
                        onValueChange = { value ->
                            viewModel.updatePromptDraft(revision, "prompt:extra") { draft ->
                                draft.copy(extraPrompt = value)
                            }
                        },
                        onSuggest = viewModel::requestTagSuggestions,
                        onTagEditTarget = onTagEditTarget,
                        onTagEditEnd = onTagEditEnd,
                        onFullscreenEdit = onFullscreenEdit
                    )
                }
                CbText(
                    "用于微调，不影响历史按基础 Prompt 折叠；AI 填充时清空",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            } else if (draft.extraPrompt.isNotBlank()) {
                CbText(
                    draft.extraPrompt.take(500),
                    color = ChatBarTheme.colors.primary,
                    style = ChatBarTheme.typography.caption,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
    item(key = "positions") {
        PromptListSection {
            if (draft.selectedModel == NovelAiImageModel.V5_FULL) {
                CbText(
                    "V5：正向 Prompt 中直接写引号内容会自动生成 Text: 块；手写 Text: 后自动功能停用",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CbText(
                    "角色位置 · ${if (draft.activeSettings.useCharacterPositions) "自定义" else "AI 自动"}",
                    Modifier.weight(1f), style = ChatBarTheme.typography.label
                )
                CbIconButton(AppIcons.Edit, "编辑角色位置", onEditPositions,
                    enabled = draft.activeCharacters.isNotEmpty() && state.draftLoaded && !state.isBusy)
            }
        }
    }
    itemsIndexed(draft.characters, key = { _, character -> character.id }) { index, character ->
        PromptListSection {
            key(revision) {
                CharacterPromptEditor(
                    index = index, canMoveDown = index < draft.characters.lastIndex,
                    character = character, editorRevision = revision, translationEnabled = translationEnabled,
                    positiveAnnotations = annotations[NovelAiPromptFieldKey("character", character.id)].orEmpty(),
                    negativeAnnotations = annotations[NovelAiPromptFieldKey("character_negative", character.id)].orEmpty(),
                    viewModel = viewModel, onFullscreenEdit = onFullscreenEdit,
                    onTagEditTarget = onTagEditTarget, onTagEditEnd = onTagEditEnd
                )
            }
        }
    }
    item(key = "add-character") {
        PromptListSection { CbButton("添加角色 Prompt", viewModel::addCharacter, variant = ButtonVariant.Outline) }
    }
    item(key = "negative") {
        PromptListSection {
            CollapsibleHeader(
                title = "基础负面 Prompt",
                summary = if (draft.negativeExpanded) "收起" else "已设置",
                expanded = draft.negativeExpanded,
                onClick = { viewModel.updateDraft { it.copy(negativeExpanded = !it.negativeExpanded) } }
            )
            if (draft.negativeExpanded) {
                val negativeField = NovelAiPromptFieldKey("negative")
                key(revision) {
                    TagPromptInput(
                        label = "基础负面 Prompt",
                        value = draft.negativePrompt,
                        field = negativeField,
                        editorRevision = revision,
                        annotations = annotations[negativeField].orEmpty(),
                        translationEnabled = translationEnabled,
                        minLines = 3,
                        onValueChange = { value ->
                            viewModel.updatePromptDraft(revision, "prompt:negative") { draft ->
                                draft.copy(negativePrompt = value)
                            }
                        },
                        onSuggest = viewModel::requestTagSuggestions,
                        onTagEditTarget = onTagEditTarget,
                        onTagEditEnd = onTagEditEnd,
                        onFullscreenEdit = onFullscreenEdit
                    )
                }
            }
        }
    }
}

@Composable
private fun PromptListSection(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = ChatBarSpacing.md),
        verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm),
        content = content
    )
}

@Composable
private fun CharacterCardImport(state: ImagePromptToolUiState, viewModel: ImagePromptToolViewModel) {
    if (state.characterCards.isEmpty()) {
        CbText("暂无可选角色卡", color = ChatBarTheme.colors.mutedForeground)
        return
    }
    CbField("导入角色卡 Prompt", description = "填充画风与基础负面词；角色 Prompt 仅供 AI 设计参考，不参与实际生图") {
        CbSelect(
            value = state.characterCards.firstOrNull { it.id == state.selectedCharacterCardId },
            options = state.characterCards,
            optionLabel = { it.name },
            onValueChange = { viewModel.importCharacterCardPrompts(it.id) },
            placeholder = "选择角色卡",
            enabled = state.canImportCharacterCard
        )
    }
}

@Composable
private fun CharacterPromptEditor(
    index: Int,
    canMoveDown: Boolean,
    character: NovelAiCharacterPromptDraft,
    editorRevision: Long,
    translationEnabled: Boolean,
    positiveAnnotations: List<NovelAiPromptAnnotation>,
    negativeAnnotations: List<NovelAiPromptAnnotation>,
    viewModel: ImagePromptToolViewModel,
    onFullscreenEdit: (String, TextFieldValue, NovelAiPromptFieldKey?, Boolean, (TextFieldValue) -> Unit) -> Unit,
    onTagEditTarget: (StudioTagEditTarget) -> Unit,
    onTagEditEnd: (NovelAiPromptFieldKey) -> Unit
) {
    CbSurface(
        Modifier.fillMaxWidth(),
        color = ChatBarTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.fillMaxWidth().padding(ChatBarSpacing.md), verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CbText("角色 ${index + 1}" + if (character.enabled) "" else " · 已停用", Modifier.weight(1f), style = ChatBarTheme.typography.label)
                CbButton("上移", { viewModel.moveCharacter(character.id, -1) }, enabled = index > 0, variant = ButtonVariant.Ghost, size = ButtonSize.Xs)
                CbButton("下移", { viewModel.moveCharacter(character.id, 1) }, enabled = canMoveDown, variant = ButtonVariant.Ghost, size = ButtonSize.Xs)
                CbIconButton(
                    if (character.enabled) AppIcons.ExpandLess else AppIcons.ExpandMore,
                    if (character.enabled) "折叠角色（不参与生图）" else "展开角色（参与生图）",
                    {
                        onTagEditEnd(NovelAiPromptFieldKey("character", character.id))
                        onTagEditEnd(NovelAiPromptFieldKey("character_negative", character.id))
                        viewModel.toggleCharacterEnabled(character.id)
                    }
                )
                CbIconButton(AppIcons.Delete, "删除角色", { viewModel.removeCharacter(character.id) }, tint = ChatBarTheme.colors.destructive)
            }
            if (character.enabled) {
                val characterField = NovelAiPromptFieldKey("character", character.id)
                TagPromptInput(
                    label = "角色正向",
                    value = character.prompt,
                    field = characterField,
                    editorRevision = editorRevision,
                    annotations = positiveAnnotations,
                    translationEnabled = translationEnabled,
                    minLines = 2,
                    editorHeight = 104.dp,
                    onValueChange = { value ->
                        viewModel.updateCharacterPrompt(
                            character.id,
                            editorRevision,
                            "prompt:character:${character.id}"
                        ) { it.copy(prompt = value) }
                    },
                    onSuggest = viewModel::requestTagSuggestions,
                    onTagEditTarget = onTagEditTarget,
                    onTagEditEnd = onTagEditEnd,
                    onFullscreenEdit = onFullscreenEdit
                )
                CollapsibleHeader(
                    title = "角色负面",
                    summary = if (character.negativeExpanded) "收起" else if (character.negativePrompt.isBlank()) "空" else "已设置",
                    expanded = character.negativeExpanded,
                    onClick = { viewModel.updateCharacter(character.id) { it.copy(negativeExpanded = !it.negativeExpanded) } }
                )
                if (character.negativeExpanded) {
                    val negativeField = NovelAiPromptFieldKey("character_negative", character.id)
                    TagPromptInput(
                        label = "角色负面",
                        value = character.negativePrompt,
                        field = negativeField,
                        editorRevision = editorRevision,
                        annotations = negativeAnnotations,
                        translationEnabled = translationEnabled,
                        minLines = 2,
                        editorHeight = 104.dp,
                        onValueChange = { value ->
                            viewModel.updateCharacterPrompt(
                                character.id,
                                editorRevision,
                                "prompt:character_negative:${character.id}"
                            ) { it.copy(negativePrompt = value) }
                        },
                        onSuggest = viewModel::requestTagSuggestions,
                        onTagEditTarget = onTagEditTarget,
                        onTagEditEnd = onTagEditEnd,
                        onFullscreenEdit = onFullscreenEdit
                    )
                }
            }
        }
    }
}

@Composable
private fun GenerationSettingsSection(
    settings: NovelAiGenerationSettings,
    modelOverride: NovelAiImageModel?,
    advancedExpanded: Boolean,
    guidanceSummary: String,
    onEditSize: () -> Unit,
    viewModel: ImagePromptToolViewModel
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = ChatBarSpacing.md)) {
        SectionCard("生成设置") {
            CbField("模型") {
                val options = listOf(
                    StudioNovelAiModelOption(
                        value = null,
                        label = "跟随角色卡/全局（${settings.model.displayName}）"
                    )
                ) + NovelAiImageModel.entries.map { model ->
                    StudioNovelAiModelOption(model, model.displayName)
                }
                CbSelect(
                    value = options.first { it.value == modelOverride },
                    options = options,
                    optionLabel = StudioNovelAiModelOption::label,
                    onValueChange = { viewModel.selectImageModel(it.value) }
                )
            }
            if (settings.model == NovelAiImageModel.V5_FULL) {
                CbField("Effort", description = "Medium 固定 14 Steps、Euler Ancestral、Heavy 负面词与 Rescale 0。自定义值保留，切回 High 后生效。") {
                    CbSelect(settings.effort, com.example.chatbar.domain.image.NovelAiEffort.entries.toList(), { it.displayName }, { effort ->
                        viewModel.updateGenerationSettings { it.copy(effort = effort) }
                    })
                }
            }
            if (guidanceSummary.isNotBlank()) {
                CbText(
                    "图像引导已启用 · $guidanceSummary",
                    color = ChatBarTheme.colors.primary,
                    style = ChatBarTheme.typography.caption
                )
            }
            CbField("尺寸档") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
                    NovelAiSizeTier.entries.forEach { tier ->
                        CbChoiceChip(tier.displayName, !settings.usesCustomSize && settings.sizeTier == tier, onClick = {
                            viewModel.updateGenerationSettings { it.copy(sizeTier = tier, customWidth = null, customHeight = null) }
                        })
                    }
                }
            }
            CbField("比例 · ${settings.imageSize().width}×${settings.imageSize().height}") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
                        NovelAiAspectRatio.entries.filterNot { settings.sizeTier == NovelAiSizeTier.WALLPAPER && it == NovelAiAspectRatio.SQUARE }.forEach { ratio ->
                            CbChoiceChip(ratio.displayName, !settings.usesCustomSize && settings.aspectRatio == ratio, onClick = {
                                viewModel.updateGenerationSettings { it.copy(aspectRatio = ratio, customWidth = null, customHeight = null) }
                            })
                        }
                    }
                    CbIconButton(AppIcons.Edit, "编辑尺寸", onEditSize)
                }
            }
            CbField("数量") {
                Row(horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
                    (1..4).forEach { count ->
                        CbChoiceChip(count.toString(), settings.count == count, { viewModel.updateGenerationSettings { it.copy(count = count) } }, Modifier.weight(1f))
                    }
                }
            }
            CollapsibleHeader(
                title = "",
                summary = "${settings.effectiveSteps} Steps · CFG ${"%.1f".format(settings.guidance)} / ${"%.2f".format(settings.effectiveCfgRescale)} · ${settings.effectiveSampler.displayName} · ${if (settings.seedMode == NovelAiSeedMode.RANDOM) "随机 Seed" else settings.seed}",
                expanded = advancedExpanded,
                onClick = { viewModel.updateDraft { it.copy(advancedExpanded = !it.advancedExpanded) } }
            )
            if (advancedExpanded) AdvancedSettings(settings, viewModel)
        }
    }
}

@Composable
private fun AdvancedSettings(settings: NovelAiGenerationSettings, viewModel: ImagePromptToolViewModel) {
    if (settings.model == NovelAiImageModel.V5_FULL) {
        CbField("透明背景", description = "让图片使用透明背景，仅 V5 支持。") {
            CbSwitch(settings.transparentBackground, { enabled ->
                viewModel.updateGenerationSettings { it.copy(transparentBackground = enabled) }
            })
        }
    }
    CbButton("使用 NovelAI 默认采样参数", {
        viewModel.updateGenerationSettings { it.withDefaultSampling() }
    }, variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
    CbField("Steps · ${settings.effectiveSteps}") {
        CbSlider(settings.effectiveSteps.toFloat(), { value -> viewModel.updateGenerationSettings("settings:steps") { it.copy(steps = value.toInt()) } }, 1f..50f, steps = 48, enabled = !settings.isMediumEffort)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.md)) {
        CbField("CFG Scale · ${"%.1f".format(settings.guidance)}", Modifier.weight(1f)) {
            NovelAiGuidanceSlider(
                settings.guidance,
                { value -> viewModel.updateGenerationSettings("settings:guidance") { it.copy(guidance = value) } }
            )
        }
        CbField("CFG Rescale · ${"%.2f".format(settings.effectiveCfgRescale)}", Modifier.weight(1f)) {
            NovelAiCfgRescaleSlider(
                settings.effectiveCfgRescale,
                { value -> viewModel.updateGenerationSettings("settings:cfg_rescale") { it.copy(cfgRescale = value) } },
                enabled = !settings.isMediumEffort
            )
        }
    }
    CbField("Sampler") {
        com.example.chatbar.ui.components.NovelAiSamplerSelect(settings) { sampler ->
            viewModel.updateGenerationSettings { it.copy(sampler = sampler) }
        }
    }
    if (settings.model.supportsVarietyPlus) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CbText("V+ · Variety+", modifier = Modifier.weight(1f))
            CbSwitch(settings.varietyPlus, { value -> viewModel.updateGenerationSettings { it.copy(varietyPlus = value, varietyPlusSigma = null) } })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        CbText("随机 Seed", Modifier.weight(1f))
        CbSwitch(settings.seedMode == NovelAiSeedMode.RANDOM, { random ->
            viewModel.updateGenerationSettings { it.copy(seedMode = if (random) NovelAiSeedMode.RANDOM else NovelAiSeedMode.FIXED) }
        })
    }
    if (settings.seedMode == NovelAiSeedMode.FIXED) {
        CbField("Seed", description = "0–${settings.maxAllowedBaseSeed}") {
            CbNumberValueInput(
                value = settings.seed.toString(),
                onValueChange = { text ->
                    viewModel.updateGenerationSettings("settings:seed") { it.copy(seed = text.toLong()) }
                },
                isValid = { it.toLongOrNull()?.let { seed -> seed in 0..settings.maxAllowedBaseSeed } == true }
            )
        }
    }
}

@Composable
private fun TagPromptInput(
    label: String,
    value: String,
    field: NovelAiPromptFieldKey,
    editorRevision: Long,
    annotations: List<NovelAiPromptAnnotation>,
    translationEnabled: Boolean,
    naturalLanguage: Boolean = false,
    minLines: Int = 1,
    editorHeight: Dp = 150.dp,
    onValueChange: (String) -> Unit,
    onSuggest: (NovelAiPromptFieldKey, String, Int) -> Unit,
    onTagEditTarget: (StudioTagEditTarget) -> Unit,
    onTagEditEnd: (NovelAiPromptFieldKey) -> Unit,
    onFullscreenEdit: (String, TextFieldValue, NovelAiPromptFieldKey?, Boolean, (TextFieldValue) -> Unit) -> Unit
) {
    var selectionStart by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(-1) }
    var selectionEnd by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(-1) }
    var focused by remember { mutableStateOf(false) }
    val selectedRange = TextRange(
        if (selectionStart < 0) value.length else selectionStart.coerceAtMost(value.length),
        if (selectionEnd < 0) value.length else selectionEnd.coerceAtMost(value.length)
    )
    val largePrompt = value.length > LARGE_PROMPT_TEXT_THRESHOLD
    if (largePrompt && !focused) {
        val open = {
            onFullscreenEdit(label, TextFieldValue(value, selectedRange), field, naturalLanguage) { next ->
                selectionStart = next.selection.start
                selectionEnd = next.selection.end
                onValueChange(next.text)
            }
        }
        CbField(label, modifier = Modifier.fillMaxWidth(), onFullscreenEdit = open) {
            CbText(
                value.take(500),
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.body,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            CbText("${value.length} 字符 · 编辑时使用简化排版", style = ChatBarTheme.typography.caption)
            CbButton("全屏编辑", open, variant = ButtonVariant.Outline, size = ButtonSize.Sm)
        }
        return
    }
    val fieldState = rememberCbTextFieldState(
        value = value,
        initialSelection = selectedRange,
        onValueChange = { next ->
            selectionStart = next.selection.start
            selectionEnd = next.selection.end
            if (next.text != value) onValueChange(next.text)
            if (focused) onSuggest(field, next.text, next.selection.end)
        }
    )
    fun insertTag(tag: String) {
        val currentText = fieldState.text.toString()
        val inserted = NovelAiTagCompletion.insert(currentText, fieldState.selection.end, tag)
        fieldState.edit {
            replace(0, length, inserted.text)
            selection = TextRange(inserted.cursor)
        }
        onValueChange(inserted.text)
        onTagEditTarget(StudioTagEditTarget(field, ::insertTag))
    }
    fun publishEditTarget() {
        onTagEditTarget(StudioTagEditTarget(field, ::insertTag))
    }
    DisposableEffect(field, editorRevision) {
        onDispose { onTagEditEnd(field) }
    }
    val applyFullscreenValue: (TextFieldValue) -> Unit = { next ->
        fieldState.edit {
            replace(0, length, next.text)
            selection = next.selection
        }
        onValueChange(next.text)
    }
    CbField(
        label,
        modifier = Modifier.fillMaxWidth(),
        onFullscreenEdit = {
            val currentText = fieldState.text.toString()
            val authoritativeValue = if (currentText == value) {
                TextFieldValue(currentText, fieldState.selection, fieldState.composition)
            } else {
                TextFieldValue(value, TextRange(value.length))
            }
            onFullscreenEdit(label, authoritativeValue, field, naturalLanguage, applyFullscreenValue)
        }
    ) {
        Column(Modifier.fillMaxWidth()) {
            val simpleLayout = fieldState.text.length > LARGE_PROMPT_TEXT_THRESHOLD
            val wrappingTransformation = promptTagWrappingOutputTransformation(naturalLanguage, simpleLayout)
            if (simpleLayout) CbText("长 Prompt · 已启用简化排版", style = ChatBarTheme.typography.caption)
            CbInput(
                state = fieldState,
                modifier = Modifier.height(editorHeight),
                singleLine = false,
                minLines = minLines,
                expand = true,
                textStyle = promptEditorTextStyle(translationEnabled, simpleLayout),
                outputTransformation = wrappingTransformation,
                textOverlay = { layout, scrollOffset ->
                    PromptTranslationOverlay(
                        layout = layout,
                        annotations = annotations,
                        scrollOffsetPx = scrollOffset,
                        rawText = fieldState.text
                    )
                },
                onFocusChanged = { isFocused ->
                    focused = isFocused
                    if (isFocused) {
                        publishEditTarget()
                        onSuggest(field, fieldState.text.toString(), fieldState.selection.end)
                    } else onTagEditEnd(field)
                }
            )
        }
    }
}

@Composable
private fun StudioMultilineInput(
    label: String,
    value: String,
    minLines: Int,
    onValueChange: (String) -> Unit,
    onFullscreenEdit: (String, TextFieldValue, NovelAiPromptFieldKey?, Boolean, (TextFieldValue) -> Unit) -> Unit
) {
    CbField(label, onFullscreenEdit = {
        onFullscreenEdit(
            label,
            TextFieldValue(value, TextRange(value.length)),
            null,
            false
        ) { onValueChange(it.text) }
    }) {
        CbInput(value, onValueChange, singleLine = false, minLines = minLines)
    }
}

@Composable
private fun SectionCard(
    title: String,
    titleAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    CbSurface(
        Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        Column(Modifier.fillMaxWidth().padding(ChatBarSpacing.md), verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.md)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CbText(title, style = ChatBarTheme.typography.title)
                if (titleAction != null) {
                    Spacer(Modifier.width(ChatBarSpacing.xs))
                    titleAction()
                }
                Spacer(Modifier.weight(1f))
            }
            CbDivider()
            content()
        }
    }
}

@Composable
private fun CollapsibleHeader(title: String, summary: String, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (title.isNotBlank()) {
            CbText(title, Modifier.weight(1f), style = ChatBarTheme.typography.label, maxLines = 1)
        }
        CbText(
            summary,
            modifier = if (title.isBlank()) Modifier.weight(1f) else Modifier,
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(ChatBarSpacing.xs))
        CbIconButton(if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore, null, onClick)
    }
}
