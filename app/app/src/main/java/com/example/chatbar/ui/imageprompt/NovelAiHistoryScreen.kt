package com.example.chatbar.ui.imageprompt

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiGalleryConflictDecision
import com.example.chatbar.domain.image.NovelAiHistoryApplyMode
import com.example.chatbar.domain.image.NovelAiHistoryFoldType
import com.example.chatbar.domain.image.NovelAiImageUseTarget
import com.example.chatbar.domain.image.hasMissingHistorySource
import com.example.chatbar.domain.image.recordedImageGuidance
import com.example.chatbar.domain.image.originalOmitted
import com.example.chatbar.ui.components.ImagePreviewDialog
import com.example.chatbar.ui.components.ImagePreviewItem
import com.example.chatbar.data.repository.NovelAiHistorySummary
import coil.ImageLoader
import com.example.chatbar.ui.kit.AppIcons
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbChoiceChip
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbIcon
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbProgress
import com.example.chatbar.ui.kit.CbSelect
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbSwitch
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarShape
import com.example.chatbar.ui.kit.ChatBarSpacing
import com.example.chatbar.ui.kit.ChatBarTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

private data class PendingHistoryApply(
    val entry: NovelAiHistorySummary,
    val image: NovelAiGenerationHistoryImage,
    val mode: NovelAiHistoryApplyMode
)

@Composable
fun NovelAiHistoryScreen(
    onBack: () -> Unit,
    viewModel: NovelAiHistoryViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var searchExpanded by remember { mutableStateOf(false) }
    var showDateFilter by remember { mutableStateOf(false) }
    var showFolding by remember { mutableStateOf(false) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var fullPreviewIndex by remember { mutableStateOf<Int?>(null) }
    var pendingDelete by remember { mutableStateOf<NovelAiHistorySummary?>(null) }
    var useAsItem by remember { mutableStateOf<NovelAiHistoryImageItem?>(null) }
    var pendingApply by remember { mutableStateOf<PendingHistoryApply?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val thumbnailLoader = com.example.chatbar.ChatBarApp.instance.studioImageLoader
    val albumCovers = remember(state.albums) { state.albums.map { it.cover } }
    val albumsByKey = remember(state.albums) { state.albums.associateBy { it.key } }
    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.prepareBatchExport()
        else viewModel.reportError("未授予存储权限，无法批量保存图片")
    }
    val overwriteAuthorizationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.resumeBatchExportAfterAuthorization(result.resultCode == Activity.RESULT_OK)
    }

    fun requestBatchExport() {
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.prepareBatchExport()
        }
    }

    LaunchedEffect(state.applied) {
        if (state.applied) {
            viewModel.consumeApplied()
            onBack()
        }
    }
    LaunchedEffect(state.filteredImages, selectedKey) {
        if (selectedKey != null && state.filteredImages.none { it.key == selectedKey }) {
            selectedKey = null
            fullPreviewIndex = null
        }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let { notice ->
            Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
            viewModel.consumeNotice()
        }
    }
    LaunchedEffect(state.exportAuthorization) {
        state.exportAuthorization?.let { intentSender ->
            viewModel.markExportAuthorizationLaunched()
            runCatching {
                overwriteAuthorizationLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }.onFailure {
                viewModel.resumeBatchExportAfterAuthorization(false)
            }
        }
    }
    LaunchedEffect(state.selectionMode) {
        if (!state.selectionMode) confirmBatchDelete = false
    }
    BackHandler(enabled = state.selectionMode || state.parents.isNotEmpty()) {
        when {
            state.busy -> Unit
            state.exportPlan != null -> viewModel.resolveExportConflict(null, false)
            state.selectionMode -> viewModel.clearSelection()
            else -> viewModel.backLevel()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        CbTopBar(
            title = if (state.selectionMode) "已选 ${state.selectedImageKeys.size} 张" else "生图历史",
            navigation = {
                CbIconButton(
                    if (state.selectionMode) AppIcons.Close else AppIcons.ArrowBack,
                    if (state.selectionMode) "退出多选" else "返回",
                    {
                        when {
                            state.selectionMode -> viewModel.clearSelection()
                            state.parents.isNotEmpty() -> viewModel.backLevel()
                            else -> onBack()
                        }
                    },
                    enabled = !state.busy && state.exportPlan == null
                )
            },
            actions = {
                if (!state.selectionMode) {
                CbIconButton(
                    AppIcons.Layers,
                    "图片折叠",
                    { showFolding = true },
                    enabled = !state.busy && state.foldPreferencesLoaded,
                    tint = if (state.level.foldEnabled) ChatBarTheme.colors.primary else ChatBarTheme.colors.foreground
                )
                CbIconButton(
                    AppIcons.Calendar,
                    "按日期筛选",
                    { showDateFilter = true },
                    enabled = state.entries.isNotEmpty(),
                    tint = if (state.dateFilter != null) ChatBarTheme.colors.primary else ChatBarTheme.colors.foreground
                )
                CbIconButton(
                    AppIcons.Search,
                    "搜索 Prompt",
                    {
                        if (searchExpanded) viewModel.updateSearchQuery("")
                        searchExpanded = !searchExpanded
                    },
                    enabled = state.entries.isNotEmpty(),
                    tint = if (state.searchQuery.isNotEmpty()) ChatBarTheme.colors.primary else ChatBarTheme.colors.foreground
                )
                if (state.entries.isNotEmpty()) {
                    CbIconButton(
                        AppIcons.DeleteSweep,
                        "删除当前筛选图片",
                        {
                            viewModel.selectVisibleImages()
                            confirmBatchDelete = true
                        },
                        enabled = !state.busy && state.filteredImages.isNotEmpty(),
                        tint = ChatBarTheme.colors.destructive
                    )
                }
                }
            }
        )

        if (state.parents.isNotEmpty() || state.level.foldEnabled) {
            CbText(
                buildString {
                    if (state.parents.isNotEmpty()) append("第 ${state.parents.size} 层 · ${state.level.label} · ")
                    append("${state.filteredImages.size} 张")
                    if (state.level.foldEnabled) append(" · ${state.level.foldType.label}折叠 · ${state.albums.size} 项")
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.xs),
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
        }
        if ((searchExpanded || state.searchQuery.isNotEmpty()) && !state.selectionMode) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)
            ) {
                CbInput(
                    value = state.searchQuery,
                    onValueChange = viewModel::updateSearchQuery,
                    modifier = Modifier.weight(1f),
                    placeholder = "搜索画风、基础或角色 Prompt"
                )
                CbIconButton(
                    AppIcons.Close,
                    "关闭并清除搜索",
                    {
                        viewModel.updateSearchQuery("")
                        searchExpanded = false
                    }
                )
            }
        }

        state.dateFilter?.takeUnless { state.selectionMode }?.let { filter ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.xs)
                    .background(ChatBarTheme.colors.primaryAlpha, RoundedCornerShape(ChatBarShape.sm))
                    .padding(start = ChatBarSpacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CbText(
                    "日期 · ${filter.displayLabel()} · ${state.filteredImages.size} 张",
                    modifier = Modifier.weight(1f),
                    color = ChatBarTheme.colors.primary,
                    style = ChatBarTheme.typography.caption
                )
                CbIconButton(AppIcons.Close, "清除日期筛选", { viewModel.applyDateFilter(null) })
            }
        }

        if (state.selectionMode) {
            CbText(
                if (state.rangeAnchorKey == null) "再次长按已选图片设置范围起点 · 返回取消选择"
                else "已标记范围起点，点击终点连续选择 · 返回取消选择",
                modifier = Modifier.fillMaxWidth().padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.xs),
                color = ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.caption
            )
        }
        when {
            state.filtering && state.albums.isEmpty() -> HistoryEmptyState("正在读取历史图片…")
            state.entries.isEmpty() -> HistoryEmptyState("暂无历史图片")
            state.filteredImages.isEmpty() -> HistoryEmptyState("没有符合筛选条件的图片")
            else -> key(state.parents.size, state.level.scope) { NovelAiHistoryGallery(
                items = albumCovers,
                imageLoader = thumbnailLoader,
                albums = state.albums,
                onSelect = { item ->
                    val album = albumsByKey.getValue(item.key)
                    when {
                        state.selectionMode -> viewModel.selectAlbum(album, longPress = false)
                        album.images.size > 1 -> {
                            searchExpanded = false
                            viewModel.openAlbum(album)
                        }
                        else -> selectedKey = item.key
                    }
                },
                onLongSelect = { item ->
                    searchExpanded = false
                    viewModel.selectAlbum(albumsByKey.getValue(item.key), longPress = true)
                },
                selectionMode = state.selectionMode,
                selectedKeys = state.selectedImageKeys,
                rangeAnchorKey = state.rangeAnchorKey,
                bottomContentPadding = if (state.selectionMode) 104.dp else ChatBarSpacing.sm
            ) }
        }
    }
        if (state.selectionMode) {
            HistoryBatchActionCard(
                title = state.batchTitle,
                busy = state.busy || state.exportPlan != null,
                onTitleChange = viewModel::updateBatchTitle,
                onDelete = { confirmBatchDelete = true },
                onSave = ::requestBatchExport,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = ChatBarSpacing.md, vertical = ChatBarSpacing.sm)
            )
        }
    }

    if (showFolding) {
        HistoryFoldingDialog(
            state.level,
            onDismiss = { showFolding = false },
            onApply = { enabled, type ->
                viewModel.updateFolding(enabled, type)
                showFolding = false
            }
        )
    }
    if (showDateFilter) {
        HistoryDateFilterDialog(
            entries = state.entries.filter { entry ->
                state.level.scope?.let { scope -> entry.images.any { "${entry.id}\u0000${it.path}" in scope } } ?: true
            },
            current = state.dateFilter,
            onDismiss = { showDateFilter = false },
            onClear = {
                viewModel.applyDateFilter(null)
                showDateFilter = false
            },
            onApply = { filter ->
                viewModel.applyDateFilter(filter)
                showDateFilter = false
            }
        )
    }

    state.currentExportConflict?.let { conflict ->
        var applyToRemaining by remember(conflict.key) { mutableStateOf(false) }
        CbDialog(
            onDismissRequest = { viewModel.resolveExportConflict(null, false) },
            title = "发现重名图片",
            confirm = {
                CbButton(
                    "覆盖",
                    {
                        viewModel.resolveExportConflict(
                            NovelAiGalleryConflictDecision.OVERWRITE,
                            applyToRemaining
                        )
                    },
                    size = com.example.chatbar.ui.kit.ButtonSize.Sm
                )
            },
            dismiss = {
                Row(horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)) {
                    CbButton(
                        "停止",
                        { viewModel.resolveExportConflict(null, false) },
                        variant = ButtonVariant.Ghost,
                        size = com.example.chatbar.ui.kit.ButtonSize.Sm
                    )
                    CbButton(
                        "跳过",
                        {
                            viewModel.resolveExportConflict(
                                NovelAiGalleryConflictDecision.SKIP,
                                applyToRemaining
                            )
                        },
                        variant = ButtonVariant.Outline,
                        size = com.example.chatbar.ui.kit.ButtonSize.Sm
                    )
                }
            }
        ) {
            CbText(conflict.displayName)
            if (conflict.duplicateCount > 1) {
                Spacer(Modifier.height(ChatBarSpacing.xs))
                CbText(
                    "图库中有 ${conflict.duplicateCount} 个同名项；覆盖时仅替换最新项。",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
            Spacer(Modifier.height(ChatBarSpacing.md))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CbText("本次导出后续都这样处理", Modifier.weight(1f))
                CbSwitch(applyToRemaining, { applyToRemaining = it })
            }
        }
    }

    if (confirmBatchDelete && state.selectionMode) {
        CbDialog(
            onDismissRequest = { if (!state.busy) confirmBatchDelete = false },
            title = "删除 ${state.selectedImageKeys.size} 张历史图片？",
            confirm = {
                HoldToConfirmDeleteButton(
                    enabled = !state.busy,
                    onConfirmed = {
                        confirmBatchDelete = false
                        viewModel.deleteSelectedImages()
                    }
                )
            },
            dismiss = {
                CbButton(
                    "取消",
                    { confirmBatchDelete = false },
                    enabled = !state.busy,
                    variant = ButtonVariant.Ghost
                )
            },
            dismissOnBackPress = !state.busy,
            dismissOnClickOutside = !state.busy
        ) {
            CbText("只删除应用内历史与缓存文件；已保存到系统图库的副本不受影响。")
        }
    }

    val selectedIndex = selectedKey?.let { key -> state.filteredImages.indexOfFirst { it.key == key } }
        ?.takeIf { it >= 0 }
    if (
        selectedIndex != null && fullPreviewIndex == null && pendingDelete == null &&
        pendingApply == null && !showDateFilter && !showFolding
    ) {
        HistoryDetailDialog(
            items = state.filteredImages,
            initialIndex = selectedIndex,
            busy = state.busy,
            onDismiss = { selectedKey = null },
            onCurrentChanged = { item -> selectedKey = item.key },
            onOpenImage = { index -> fullPreviewIndex = index },
            loadEntry = viewModel::loadDetail,
            historyRevision = state.historyRevision,
            onApply = { entry, image, mode ->
                if (entry.hasMissingHistorySource && mode != NovelAiHistoryApplyMode.FULL) {
                    pendingApply = PendingHistoryApply(entry, image, mode)
                } else {
                    viewModel.apply(entry, image, mode)
                }
            },
            onUseAs = { item -> useAsItem = item },
            onDeleteBatch = { entry -> pendingDelete = entry }
        )
    }

    useAsItem?.let { item ->
        ImageUseAsDialog(
            model = state.studioModel,
            onDismiss = { useAsItem = null },
            onSelect = { target ->
                useAsItem = null
                selectedKey = null
                viewModel.useImage(item, target)
            }
        )
    }

    fullPreviewIndex?.let { index ->
        val previewSources = state.filteredImages.filterNot { it.image.originalOmitted }
        val openingKey = state.filteredImages.getOrNull(index)?.key
        val previewItems = previewSources.map { item ->
            ImagePreviewItem(messageId = item.entry.id, path = item.image.path)
        }
        if (previewItems.isNotEmpty()) {
            ImagePreviewDialog(
                items = previewItems,
                initialIndex = previewSources.indexOfFirst { it.key == openingKey }.coerceIn(previewItems.indices),
                onDismiss = { fullPreviewIndex = null },
                onPageChanged = { page ->
                    previewSources.getOrNull(page)?.let { item ->
                        fullPreviewIndex = state.filteredImages.indexOfFirst { it.key == item.key }.takeIf { it >= 0 }
                        selectedKey = item.key
                    }
                }
            )
        }
    }

    pendingDelete?.let { entry ->
        CbDialog(
            onDismissRequest = { pendingDelete = null },
            title = "删除历史批次？",
            confirm = {
                CbButton(
                    "删除",
                    {
                        pendingDelete = null
                        selectedKey = null
                        viewModel.delete(entry)
                    },
                    variant = ButtonVariant.Destructive
                )
            },
            dismiss = { CbButton("取消", { pendingDelete = null }, variant = ButtonVariant.Ghost) }
        ) {
            CbText("将删除记录及 ${entry.images.size} 张应用缓存图片。已保存到系统图库的副本不受影响。")
        }
    }

    pendingApply?.let { request ->
        CbDialog(
            onDismissRequest = { pendingApply = null },
            title = "无法准确复现",
            confirm = {
                CbButton("仍然应用", {
                    pendingApply = null
                    viewModel.apply(request.entry, request.image, request.mode)
                })
            },
            dismiss = { CbButton("取消", { pendingApply = null }, variant = ButtonVariant.Ghost) }
        ) {
            CbText(
                "原图生成时使用了图像参考，但历史未保存其来源图片。复用设置或 Seed 只能恢复现有参数，结果无法准确复现。"
            )
        }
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
private fun HistoryEmptyState(text: String) {
    Box(Modifier.fillMaxSize().padding(ChatBarSpacing.xl), contentAlignment = Alignment.Center) {
        CbText(text, color = ChatBarTheme.colors.mutedForeground)
    }
}

@Composable
internal fun NovelAiHistoryGallery(
    items: List<NovelAiHistoryImageItem>,
    onSelect: (NovelAiHistoryImageItem) -> Unit,
    onLongSelect: (NovelAiHistoryImageItem) -> Unit = {},
    selectionMode: Boolean = false,
    selectedKeys: List<String> = emptyList(),
    bottomContentPadding: androidx.compose.ui.unit.Dp = ChatBarSpacing.sm,
    modifier: Modifier = Modifier,
    albums: List<NovelAiHistoryAlbum> = emptyList(),
    rangeAnchorKey: String? = null,
    imageLoader: ImageLoader? = null
) {
    val thumbnailLoader = imageLoader ?: com.example.chatbar.ChatBarApp.instance.studioImageLoader
    val albumsByKey = remember(albums) { albums.associateBy { it.key } }
    val selectionOrder = remember(selectedKeys) {
        selectedKeys.mapIndexed { index, key -> key to index + 1 }.toMap()
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = ChatBarSpacing.sm,
            top = ChatBarSpacing.sm,
            end = ChatBarSpacing.sm,
            bottom = bottomContentPadding
        ),
        horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)
    ) {
        itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
            val album = albumsByKey[item.key]
            val count = album?.images?.size ?: 1
            val selectedCount = album?.images?.count { it.key in selectionOrder }
                ?: if (item.key in selectionOrder) 1 else 0
            val fullySelected = selectedCount == count
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .combinedClickable(
                        onClick = { onSelect(item) },
                        onLongClickLabel = when {
                            fullySelected -> "设为范围起点"
                            count > 1 -> "选择相册内 $count 张图片"
                            else -> "选择历史图片"
                        },
                        onLongClick = { onLongSelect(item) }
                    )
            ) {
                if (count > 1) {
                    Box(Modifier.fillMaxSize().padding(start = 8.dp, top = 8.dp)
                        .background(ChatBarTheme.colors.surfaceSubtle, RoundedCornerShape(ChatBarShape.sm))
                        .border(1.dp, ChatBarTheme.colors.border, RoundedCornerShape(ChatBarShape.sm)))
                    Box(Modifier.fillMaxSize().padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = 4.dp)
                        .background(ChatBarTheme.colors.card, RoundedCornerShape(ChatBarShape.sm))
                        .border(1.dp, ChatBarTheme.colors.border, RoundedCornerShape(ChatBarShape.sm)))
                }
                NovelAiHistoryThumbnail(
                    path = item.image.path,
                    imageLoader = thumbnailLoader,
                    contentDescription = if (count > 1) "${album?.label}相册，$count 张图片，点击展开" else "历史图片 ${index + 1}",
                    modifier = Modifier.fillMaxSize().padding(end = if (count > 1) 8.dp else 0.dp, bottom = if (count > 1) 8.dp else 0.dp)
                        .clip(RoundedCornerShape(ChatBarShape.sm))
                        .border(1.dp, ChatBarTheme.colors.border, RoundedCornerShape(ChatBarShape.sm))
                )
                if (count > 1 && !selectionMode) {
                    CbText(
                        count.toString(),
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 12.dp)
                            .background(ChatBarTheme.colors.card.copy(alpha = 0.82f), RoundedCornerShape(ChatBarShape.sm))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption
                    )
                }
                if (selectionMode) {
                    if (item.key == rangeAnchorKey) {
                        CbText(
                            "范围起点",
                            modifier = Modifier.align(Alignment.BottomStart)
                                .padding(ChatBarSpacing.xs)
                                .background(ChatBarTheme.colors.primary, RoundedCornerShape(ChatBarShape.sm))
                                .padding(horizontal = ChatBarSpacing.xs, vertical = 2.dp),
                            color = ChatBarTheme.colors.primaryForeground,
                            style = ChatBarTheme.typography.caption
                        )
                    }
                    val selectionIndex = selectionOrder[item.key]
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(ChatBarSpacing.xs)
                            .size(26.dp)
                            .background(
                                if (selectedCount == 0) ChatBarTheme.colors.card.copy(alpha = 0.82f)
                                else ChatBarTheme.colors.primary,
                                CircleShape
                            )
                            .border(
                                1.dp,
                                if (selectedCount == 0) ChatBarTheme.colors.border
                                else ChatBarTheme.colors.primary,
                                CircleShape
                            )
                            .semantics {
                                contentDescription = if (count > 1) "已选 $selectedCount / $count 张" else selectionIndex?.let { "选中序号 $it" } ?: "未选中"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selectedCount > 0) {
                            CbText(
                                if (count > 1) selectedCount.toString() else selectionIndex.toString(),
                                color = ChatBarTheme.colors.primaryForeground,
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
private fun HistoryFoldingDialog(
    level: NovelAiHistoryLevel,
    onDismiss: () -> Unit,
    onApply: (Boolean, NovelAiHistoryFoldType) -> Unit
) {
    var enabled by remember { mutableStateOf(level.foldEnabled) }
    var type by remember { mutableStateOf(level.foldType) }
    CbDialog(
        onDismissRequest = onDismiss,
        title = "图片折叠",
        confirm = { CbButton("应用", { onApply(enabled, type) }) },
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) }
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CbText("开启图片折叠", Modifier.weight(1f))
                CbSwitch(enabled, { enabled = it })
            }
            CbText("提示词折叠", style = ChatBarTheme.typography.label)
            Row(horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)) {
                NovelAiHistoryFoldType.entries.take(4).forEach { option ->
                    CbChoiceChip(option.label, type == option, { type = option; enabled = true }, Modifier.weight(1f))
                }
            }
            CbText("日期折叠", style = ChatBarTheme.typography.label)
            Row(horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)) {
                NovelAiHistoryFoldType.entries.drop(4).forEach { option ->
                    CbChoiceChip(option.label, type == option, { type = option; enabled = true }, Modifier.weight(1f))
                }
            }
            CbText(type.description, color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
            CbText("应用后自动保存当前层级的折叠设置，重启后仍会恢复。相册内可继续折叠、搜索和按日期筛选；返回恢复上一层。", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
        }
    }
}

@Composable
private fun HistoryBatchActionCard(
    title: String,
    busy: Boolean,
    onTitleChange: (String) -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    CbSurface(
        modifier = modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, ChatBarTheme.colors.border),
        color = ChatBarTheme.colors.card
    ) {
        Row(
            Modifier.fillMaxWidth().padding(ChatBarSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)
        ) {
            CbInput(
                value = title,
                onValueChange = onTitleChange,
                modifier = Modifier.weight(1f),
                placeholder = "标题",
                enabled = !busy
            )
            CbIconButton(
                AppIcons.Delete,
                "批量删除选中图片",
                onDelete,
                modifier = Modifier.size(48.dp),
                enabled = !busy,
                tint = ChatBarTheme.colors.destructive
            )
            CbIconButton(
                AppIcons.Save,
                "批量保存选中图片",
                onSave,
                modifier = Modifier.size(48.dp),
                enabled = !busy
            )
        }
    }
}

@Composable
private fun HoldToConfirmDeleteButton(
    enabled: Boolean,
    onConfirmed: () -> Unit
) {
    var progress by remember { mutableStateOf(0f) }
    var holding by remember { mutableStateOf(false) }
    val colors = ChatBarTheme.colors
    val durationMillis = 3_000L
    LaunchedEffect(holding) {
        if (!holding) {
            progress = 0f
            return@LaunchedEffect
        }
        val startedAt = SystemClock.uptimeMillis()
        while (holding) {
            progress = ((SystemClock.uptimeMillis() - startedAt).toFloat() /
                durationMillis).coerceIn(0f, 1f)
            if (progress >= 1f) {
                holding = false
                onConfirmed()
                break
            }
            delay(16)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(ChatBarShape.sm))
                .background(if (enabled) colors.destructive else colors.muted)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        holding = true
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (holding && event.changes.any { it.pressed })
                        holding = false
                    }
                }
                .semantics {
                    role = Role.Button
                    contentDescription = "按住三秒确认删除"
                    progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                }
                .padding(horizontal = ChatBarSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)
        ) {
            CbIcon(AppIcons.Delete, null, Modifier.size(18.dp), colors.destructiveForeground)
            CbText(
                if (progress > 0f) "继续按住" else "按住删除",
                color = colors.destructiveForeground,
                style = ChatBarTheme.typography.label
            )
        }
        if (progress > 0f) {
            Spacer(Modifier.height(ChatBarSpacing.xs))
            CbProgress(progress, Modifier.width(132.dp))
        }
    }
}

@Composable
private fun HistoryDateFilterDialog(
    entries: List<NovelAiHistorySummary>,
    current: NovelAiHistoryDateFilter?,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onApply: (NovelAiHistoryDateFilter) -> Unit
) {
    val latestTimestamp = entries.firstOrNull()?.createdAt ?: System.currentTimeMillis()
    val (defaultYear, defaultMonth, defaultDay) = NovelAiHistoryFilterPolicy.dateParts(latestTimestamp)
    var granularity by remember(current, latestTimestamp) {
        mutableStateOf(current?.granularity ?: NovelAiHistoryDateGranularity.DAY)
    }
    var year by remember(current, latestTimestamp) { mutableIntStateOf(current?.year ?: defaultYear) }
    var month by remember(current, latestTimestamp) { mutableIntStateOf(current?.month ?: defaultMonth) }
    var day by remember(current, latestTimestamp) { mutableIntStateOf(current?.day ?: defaultDay) }
    val years = remember(entries, year) {
        (entries.map { NovelAiHistoryFilterPolicy.dateParts(it.createdAt).first } + year)
            .distinct()
            .sortedDescending()
    }
    val maximumDay = remember(year, month) {
        Calendar.getInstance().run {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
            getActualMaximum(Calendar.DAY_OF_MONTH)
        }
    }
    LaunchedEffect(maximumDay) {
        if (day > maximumDay) day = maximumDay
    }

    CbDialog(
        onDismissRequest = onDismiss,
        title = "日期筛选",
        confirm = {
            CbButton(
                "应用",
                {
                    onApply(
                        NovelAiHistoryDateFilter(
                            granularity = granularity,
                            year = year,
                            month = month.takeUnless { granularity == NovelAiHistoryDateGranularity.YEAR },
                            day = day.takeIf { granularity == NovelAiHistoryDateGranularity.DAY }
                        )
                    )
                }
            )
        },
        dismiss = { CbButton("取消", onDismiss, variant = ButtonVariant.Ghost) }
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.xs)) {
            NovelAiHistoryDateGranularity.entries.forEach { option ->
                CbChoiceChip(
                    text = when (option) {
                        NovelAiHistoryDateGranularity.DAY -> "按日"
                        NovelAiHistoryDateGranularity.MONTH -> "按月"
                        NovelAiHistoryDateGranularity.YEAR -> "按年"
                    },
                    selected = granularity == option,
                    onClick = { granularity = option },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(ChatBarSpacing.md))
        CbSelect(year, years, { "${it}年" }, { year = it }, placeholder = "年份")
        if (granularity != NovelAiHistoryDateGranularity.YEAR) {
            Spacer(Modifier.height(ChatBarSpacing.sm))
            CbSelect(month, (1..12).toList(), { "${it}月" }, { month = it }, placeholder = "月份")
        }
        if (granularity == NovelAiHistoryDateGranularity.DAY) {
            Spacer(Modifier.height(ChatBarSpacing.sm))
            CbSelect(day, (1..maximumDay).toList(), { "${it}日" }, { day = it }, placeholder = "日期")
        }
        Spacer(Modifier.height(ChatBarSpacing.sm))
        CbButton("全部日期", onClear, modifier = Modifier.fillMaxWidth(), variant = ButtonVariant.Outline)
    }
}

@Composable
internal fun HistoryDetailDialog(
    items: List<NovelAiHistoryImageItem>,
    initialIndex: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onCurrentChanged: (NovelAiHistoryImageItem) -> Unit,
    onOpenImage: (Int) -> Unit,
    loadEntry: suspend (String) -> NovelAiGenerationHistoryEntry?,
    historyRevision: Long = 0,
    onApply: (NovelAiHistorySummary, NovelAiGenerationHistoryImage, NovelAiHistoryApplyMode) -> Unit,
    onUseAs: (NovelAiHistoryImageItem) -> Unit,
    onDeleteBatch: (NovelAiHistorySummary) -> Unit
) {
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(items.indices)) { items.size }
    val currentIndex = pagerState.currentPage.coerceIn(items.indices)
    val current = items[currentIndex]
    var detail by remember(current.entry, historyRevision) { mutableStateOf<NovelAiGenerationHistoryEntry?>(null) }
    var detailError by remember(current.entry, historyRevision) { mutableStateOf<String?>(null) }
    LaunchedEffect(current.entry, historyRevision) {
        try {
            detail = loadEntry(current.entry.id)
            if (detail == null) detailError = "历史记录已删除"
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            detailError = "读取生成参数失败：${error.message}"
        }
    }

    LaunchedEffect(pagerState.currentPage, items) {
        items.getOrNull(pagerState.currentPage)?.let(onCurrentChanged)
    }

    CbDialog(
        onDismissRequest = onDismiss,
        title = "图片详情",
        dismiss = { CbButton("关闭", onDismiss, variant = ButtonVariant.Ghost) }
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val previewHeight = (maxHeight * 0.44f).coerceIn(168.dp, 300.dp)
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight)) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth().height(previewHeight),
                    key = { page -> items[page].key }
                ) { page ->
                    if (items[page].image.originalOmitted) Box(Modifier.fillMaxSize().background(ChatBarTheme.colors.surfaceSubtle),
                        contentAlignment = Alignment.Center) {
                        CbText("导出时未包含原图 · 参数与 Seed 已保留", color = ChatBarTheme.colors.mutedForeground)
                    } else AsyncImage(
                        model = items[page].image.path,
                        contentDescription = "历史详情图片 ${page + 1}",
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(ChatBarShape.md))
                            .background(ChatBarTheme.colors.surfaceSubtle)
                            .clickable { onOpenImage(page) },
                        contentScale = ContentScale.Fit
                    )
                }
                CbText(
                    "第 ${currentIndex + 1} 张 / 共 ${items.size} 张",
                    modifier = Modifier.fillMaxWidth().padding(vertical = ChatBarSpacing.xs),
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
                val fullReproductionAvailable = !current.entry.hasMissingHistorySource
                val actionsEnabled = !busy && detail != null
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    NovelAiImageAction(
                        AppIcons.Restore,
                        if (fullReproductionAvailable) "完整复现" else "缺少来源",
                        "完整复现",
                        actionsEnabled && fullReproductionAvailable,
                        Modifier.weight(1f)
                    ) {
                        onApply(current.entry, current.image, NovelAiHistoryApplyMode.FULL)
                    }
                    NovelAiImageAction(AppIcons.Tune, "复用", "复用设置并使用新 Seed", actionsEnabled, Modifier.weight(1f)) {
                        onApply(current.entry, current.image, NovelAiHistoryApplyMode.NEW_SEED)
                    }
                    NovelAiImageAction(AppIcons.Seed, "Seed", "仅复用 Seed", actionsEnabled, Modifier.weight(1f)) {
                        onApply(current.entry, current.image, NovelAiHistoryApplyMode.SEED_ONLY)
                    }
                    NovelAiImageAction(AppIcons.AddPhotoAlternate, "用作", "用作图像引导", !busy && !current.image.originalOmitted, Modifier.weight(1f)) {
                        onUseAs(current)
                    }
                }
                CbDivider(Modifier.padding(vertical = ChatBarSpacing.sm))
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 320.dp)) {
                    item {
                        val record = detail
                        if (record == null) CbText(detailError ?: "正在读取生成参数…")
                        else HistoryDetailContent(current, record.recipe, onDeleteBatch)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryDetailContent(
    item: NovelAiHistoryImageItem,
    recipe: com.example.chatbar.domain.image.NovelAiGenerationRecipe,
    onDeleteBatch: (NovelAiHistorySummary) -> Unit
) {
    val settings = recipe.settings
    val size = settings.imageSize()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            CbText(formatFullTime(item.entry.createdAt), style = ChatBarTheme.typography.label)
            CbText("Seed ${item.image.seed}", color = ChatBarTheme.colors.mutedForeground, style = ChatBarTheme.typography.caption)
        }
        CbIconButton(
            AppIcons.Delete,
            "删除当前图片所属批次",
            { onDeleteBatch(item.entry) },
            tint = ChatBarTheme.colors.destructive
        )
    }
    Spacer(Modifier.height(ChatBarSpacing.sm))
    HistoryDetailValue("画风 Prompt", recipe.stylePrompt)
    HistoryDetailValue("基础 Prompt", recipe.basePrompt)
    HistoryDetailValue("额外 Prompt", recipe.extraPrompt)
    recipe.characters.forEachIndexed { index, character ->
        HistoryDetailValue("角色 ${index + 1} Prompt", character.prompt)
    }
    HistoryDetailValue("基础负面 Prompt", recipe.negativePrompt)
    recipe.characters.forEachIndexed { index, character ->
        HistoryDetailValue("角色 ${index + 1} 负面 Prompt", character.negativePrompt)
    }
    val guidance = recipe.recordedImageGuidance
    guidance.summary(settings).takeIf(String::isNotBlank)?.let { summary ->
        HistoryDetailValue(
            "图像引导",
            buildString {
                append(summary)
                when (guidance.action) {
                    com.example.chatbar.domain.image.NovelAiGenerationAction.IMAGE_TO_IMAGE ->
                        append("\nStrength ${"%.2f".format(guidance.imageToImageStrength)} · Noise ${"%.2f".format(guidance.imageToImageNoise)}")
                    com.example.chatbar.domain.image.NovelAiGenerationAction.INPAINT ->
                        append("\nStrength ${"%.2f".format(guidance.inpaintStrength)} · 原始基图/蒙版未随历史保存")
                    else -> Unit
                }
                if (guidance.hasMissingHistorySource()) append("\n缺少生成来源；完整复现不可用")
            }
        )
    }
    HistoryDetailValue(
        "详细设置",
        "${settings.model.displayName} · ${size.width}×${size.height} · ${settings.count} 张\n" +
            "${settings.steps} Steps · CFG Scale ${"%.1f".format(settings.guidance)} · " +
            "CFG Rescale ${"%.2f".format(settings.cfgRescale)} · ${settings.sampler.displayName}"
    )
}

@Composable
private fun HistoryDetailValue(label: String, value: String) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    CbText(label, style = ChatBarTheme.typography.label)
    Spacer(Modifier.height(ChatBarSpacing.xs))
    CbSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "复制$label") {
                clipboard.setText(AnnotatedString(value))
                Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
            },
        color = ChatBarTheme.colors.surfaceSubtle,
        border = BorderStroke(1.dp, ChatBarTheme.colors.border)
    ) {
        CbText(
            value.ifBlank { "（空）" },
            modifier = Modifier.fillMaxWidth().padding(ChatBarSpacing.sm),
            color = if (value.isBlank()) ChatBarTheme.colors.mutedForeground else ChatBarTheme.colors.foreground
        )
    }
    Spacer(Modifier.height(ChatBarSpacing.sm))
}

private fun formatFullTime(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
