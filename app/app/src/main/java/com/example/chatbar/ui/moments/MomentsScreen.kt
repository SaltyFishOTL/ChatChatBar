package com.example.chatbar.ui.moments

import com.example.chatbar.domain.moment.MomentImageVersions

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.chatbar.data.local.entity.MomentImageVersion
import com.example.chatbar.data.local.entity.MomentPost
import com.example.chatbar.domain.image.NovelAiImageRegenerationDraft
import com.example.chatbar.domain.moment.MomentAlbumPolicy
import com.example.chatbar.domain.moment.MomentPostEditing
import com.example.chatbar.ui.components.CbAvatar
import com.example.chatbar.ui.components.EmptyState
import com.example.chatbar.ui.components.ImagePreviewDialog
import com.example.chatbar.ui.components.NovelAiImageRegenerationDialog
import com.example.chatbar.ui.kit.AppIcons
import com.example.chatbar.ui.kit.ButtonSize
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbIcon
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbProgress
import com.example.chatbar.ui.kit.CbScaffold
import com.example.chatbar.ui.kit.CbSpinner
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun MomentsScreen(
    modifier: Modifier = Modifier,
    viewModel: MomentsViewModel = viewModel()
) {
    val posts by viewModel.posts.collectAsState()
    var imageVersionError by remember { mutableStateOf<String?>(null) }
    imageVersionError?.let { error ->
        CbDialog(onDismissRequest = { imageVersionError = null }, title = "图片操作提示",
            confirm = { CbButton("知道了", { imageVersionError = null }) }) { CbText(error) }
    }
    val retryStates by viewModel.retryStates.collectAsState()
    val onDemandImage by viewModel.onDemandImage.collectAsState()
    val album by viewModel.album.collectAsState()
    val characterCards by viewModel.characterCards.collectAsState()
    val timelineState = rememberLazyListState()
    var showAlbum by rememberSaveable { mutableStateOf(false) }
    var pendingLocateId by rememberSaveable { mutableStateOf<String?>(null) }
    var highlightedPostId by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val expandedImage = remember { mutableStateOf<Pair<MomentPost, String>?>(null) }
    var pendingDeletePostId by remember { mutableStateOf<String?>(null) }
    var textActionTarget by remember { mutableStateOf<MomentPost?>(null) }
    var textEditTarget by remember { mutableStateOf<MomentPost?>(null) }
    var imageRegenerationTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var imageRegenerationDraft by remember { mutableStateOf<NovelAiImageRegenerationDraft?>(null) }
    var imageRegenerationLoading by remember { mutableStateOf(false) }
    var imageRegenerationSubmitting by remember { mutableStateOf(false) }
    var imageRegenerationError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(pendingLocateId, posts, showAlbum) {
        val id = pendingLocateId ?: return@LaunchedEffect
        if (showAlbum) return@LaunchedEffect
        val index = MomentAlbumPolicy.timelineIndex(posts, id)
        if (index >= 0) {
            timelineState.scrollToItem(index)
            highlightedPostId = id
        } else {
            Toast.makeText(context, "这条朋友圈已不存在", Toast.LENGTH_SHORT).show()
        }
        pendingLocateId = null
    }
    LaunchedEffect(highlightedPostId) {
        if (highlightedPostId != null) {
            delay(3500)
            highlightedPostId = null
        }
    }
    LaunchedEffect(imageRegenerationTarget) {
        val target = imageRegenerationTarget
        imageRegenerationDraft = null
        imageRegenerationError = null
        imageRegenerationSubmitting = false
        if (target == null) {
            imageRegenerationLoading = false
        } else {
            imageRegenerationLoading = true
            try {
                imageRegenerationDraft = viewModel.loadNovelAiImageRegenerationDraft(
                    postId = target.first,
                    imagePath = target.second
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                imageRegenerationError = error.message ?: "读取图片元数据失败"
            } finally {
                imageRegenerationLoading = false
            }
        }
    }
    if (showAlbum) {
        MomentAlbumScreen(
            state = album,
            onFilterChange = viewModel::updateAlbumFilter,
            onBack = { showAlbum = false },
            onLocatePost = { id -> pendingLocateId = id; showAlbum = false },
            modifier = modifier
        )
    } else CbScaffold(
        modifier = modifier,
        topBar = {
            CbTopBar("朋友圈", actions = {
                CbIconButton(AppIcons.Image, "朋友圈相册历史", { showAlbum = true })
            })
        }
    ) { bottomInset ->
        Box(Modifier.fillMaxSize().background(ChatBarTheme.colors.background)) {
            if (posts.isEmpty()) {
                EmptyState(
                    icon = AppIcons.Heart,
                    title = "暂无朋友圈",
                    description = "开启全局功能和角色朋友圈后，推进交流会自动出现动态。"
                )
            } else {
                LazyColumn(
                    state = timelineState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = bottomInset + 88.dp)
                ) {
                    items(posts, key = { it.id }) { post ->
                        MomentPostRow(
                            post = post,
                            highlighted = highlightedPostId == post.id,
                            retryState = retryStates[post.id],
                            onDemandImage = onDemandImage,
                            onSelectImageVersion = { target, versionId ->
                                viewModel.selectImageVersion(target.id, versionId) { imageVersionError = it }
                            },
                            onDeleteImageVersion = { version ->
                                viewModel.deleteImageVersion(post.id, version) { imageVersionError = it }
                            },
                            onToggleLike = { viewModel.toggleLike(post.id) },
                            onLongPressText = { textActionTarget = post },
                            onEdit = { textEditTarget = post },
                            onDelete = { pendingDeletePostId = post.id },
                            onRetry = { viewModel.retryPlaceholder(post.id) },
                            onOpenImage = { imagePost, path -> expandedImage.value = imagePost to path },
                            onRegenerateImage = { imagePost, path ->
                                imageRegenerationTarget = imagePost.id to path
                            },
                            onGenerateImage = { viewModel.generateImageForPost(post.id) }
                        )
                        CbDivider(color = ChatBarTheme.colors.border)
                    }
                }
            }
        }
    }
    expandedImage.value?.let { (post, path) ->
        ImagePreviewDialog(
            path = path,
            onDismiss = { expandedImage.value = null },
            onSetCardAvatar = {
                viewModel.replaceCharacterCardAvatarFromImage(post.characterCardId, path) { _, message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            },
            onSetCardBackground = {
                viewModel.replaceCharacterCardBackgroundFromImage(post.characterCardId, path) { _, message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
    imageRegenerationTarget?.let { (postId, path) ->
        NovelAiImageRegenerationDialog(
            draft = imageRegenerationDraft,
            loading = imageRegenerationLoading,
            submitting = imageRegenerationSubmitting,
            errorMessage = imageRegenerationError,
            onDraftChange = { imageRegenerationDraft = it },
            onDismiss = { imageRegenerationTarget = null },
            onRegenerate = { draft ->
                imageRegenerationSubmitting = true
                imageRegenerationError = null
                viewModel.regenerateMomentImage(postId, path, draft) { errorMessage ->
                    if (errorMessage == null) {
                        Toast.makeText(context, "图片已重新生成", Toast.LENGTH_SHORT).show()
                        imageRegenerationTarget = null
                    } else {
                        imageRegenerationSubmitting = false
                        imageRegenerationError = errorMessage
                    }
                }
            }
        )
    }
    textActionTarget?.let { post ->
        CbDialog(
            onDismissRequest = { textActionTarget = null },
            title = "朋友圈操作"
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CbButton(
                    text = "编辑朋友圈",
                    onClick = {
                        textActionTarget = null
                        textEditTarget = post
                    },
                    modifier = Modifier.fillMaxWidth(),
                    variant = ButtonVariant.Secondary
                )
                CbButton(
                    text = "复制文字",
                    onClick = {
                        clipboard.setText(AnnotatedString(post.text))
                        Toast.makeText(context, "已复制朋友圈文字", Toast.LENGTH_SHORT).show()
                        textActionTarget = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    variant = ButtonVariant.Outline
                )
            }
        }
    }
    textEditTarget?.let { post ->
        MomentPostEditor(
            post = post,
            senderOptions = MomentPostEditing.senderOptions(characterCards.firstOrNull { it.id == post.characterCardId }),
            onDismiss = { textEditTarget = null },
            onSave = { editedText, senderKey, onResult ->
                viewModel.updatePostContent(post.id, editedText, senderKey) { errorMessage ->
                    if (errorMessage == null) Toast.makeText(context, "朋友圈已更新", Toast.LENGTH_SHORT).show()
                    onResult(errorMessage)
                }
            }
        )
    }
    pendingDeletePostId?.let { postId ->
        CbDialog(
            onDismissRequest = { pendingDeletePostId = null },
            title = "删除朋友圈",
            confirm = {
                CbButton(
                    text = "删除",
                    onClick = {
                        viewModel.deletePost(postId)
                        pendingDeletePostId = null
                    },
                    variant = ButtonVariant.Destructive
                )
            },
            dismiss = {
                CbButton(
                    text = "取消",
                    onClick = { pendingDeletePostId = null },
                    variant = ButtonVariant.Outline
                )
            }
        ) {
            CbText(
                "删除后无法恢复，确定删除这条朋友圈吗？",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
}

@Composable
internal fun MomentPostRow(
    post: MomentPost,
    highlighted: Boolean,
    retryState: MomentRetryUiState?,
    onDemandImage: MomentOnDemandImageUiState,
    onToggleLike: () -> Unit,
    onLongPressText: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onOpenImage: (MomentPost, String) -> Unit,
    onRegenerateImage: (MomentPost, String) -> Unit,
    onGenerateImage: () -> Unit,
    onDeleteImageVersion: (MomentImageVersion) -> Unit,
    onSelectImageVersion: (MomentPost, String) -> Unit = { _, _ -> }
) {
    val colors = ChatBarTheme.colors
    val textColor = colors.foreground
    val muted = colors.mutedForeground
    Row(
        modifier = Modifier.fillMaxWidth().background(colors.surface)
            .then(if (highlighted) Modifier.border(2.dp, colors.primary, RoundedCornerShape(8.dp)) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        CbAvatar(
            imagePath = post.senderAvatar,
            contentDescription = post.senderName,
            size = 44.dp,
            rounded = true,
            fallbackIcon = AppIcons.Face
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CbText(
                post.senderName,
                modifier = Modifier.weight(1f),
                color = colors.primary,
                style = ChatBarTheme.typography.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!post.isPlaceholder) CbIconButton(AppIcons.Edit, "编辑朋友圈", onEdit)
            }
            if (post.isPlaceholder) {
                MomentPlaceholderBlock(post, retryState)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CbText(
                        formatMomentTime(post.generatedAt),
                        color = muted,
                        style = ChatBarTheme.typography.caption
                    )
                    Spacer(Modifier.weight(1f))
                    MomentDeleteButton(onDelete)
                    Spacer(Modifier.width(4.dp))
                    CbButton(
                        text = if (retryState?.isRunning == true) "生成中" else "重新生成",
                        onClick = onRetry,
                        enabled = retryState?.isRunning != true,
                        variant = ButtonVariant.Secondary,
                        size = ButtonSize.Sm
                    )
                }
            } else {
                if (post.text.isNotBlank()) {
                    CbText(
                        post.text,
                        color = textColor,
                        style = ChatBarTheme.typography.body,
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {},
                                onLongClickLabel = "编辑朋友圈或复制文字",
                                onLongClick = onLongPressText
                            )
                    )
                }
                MomentImageVersions.currentImagePath(post)?.let { path ->
                    AsyncImage(
                        model = File(path),
                        contentDescription = post.imageBrief.ifBlank { post.text },
                        modifier = Modifier
                            .fillMaxWidth(0.74f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceSubtle)
                            .clickable { onOpenImage(post, path) },
                        contentScale = ContentScale.Crop
                    )
                } ?: MomentOnDemandImageBlock(post, onDemandImage, onGenerateImage)
                MomentImageVersionControls(post, onDeleteImageVersion) { versionId ->
                    onSelectImageVersion(post, versionId)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CbText(
                        formatMomentTime(post.generatedAt),
                        color = muted,
                        style = ChatBarTheme.typography.caption
                    )
                    if (post.isPrivate) {
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(colors.muted).padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            CbIcon(AppIcons.Lock, null, Modifier.size(12.dp), muted)
                            Spacer(Modifier.width(3.dp))
                            CbText("仅你可见", color = muted, style = ChatBarTheme.typography.caption)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MomentImageVersions.currentImagePath(post)?.let { path ->
                        CbIconButton(
                            imageVector = AppIcons.Refresh,
                            contentDescription = "重新生成图片",
                            onClick = { onRegenerateImage(post, path) },
                            modifier = Modifier.size(34.dp),
                            tint = colors.primary
                        )
                    }
                    MomentDeleteButton(onDelete)
                    Spacer(Modifier.width(2.dp))
                    CbIconButton(
                        imageVector = AppIcons.Heart,
                        contentDescription = if (post.userLiked) "取消点赞" else "点赞",
                        onClick = onToggleLike,
                        modifier = Modifier.size(34.dp),
                        tint = if (post.userLiked) colors.destructive else colors.primary
                    )
                    CbText(
                        post.displayLikeCount.toString(),
                        color = muted,
                        style = ChatBarTheme.typography.caption,
                        modifier = Modifier.clickable(onClick = onToggleLike)
                    )
                }
            }
        }
    }
}

@Composable
private fun MomentOnDemandImageBlock(
    post: MomentPost,
    state: MomentOnDemandImageUiState,
    onGenerate: () -> Unit
) {
    val colors = ChatBarTheme.colors
    val busy = state.phase == MomentOnDemandImagePhase.DESIGNING ||
        state.phase == MomentOnDemandImagePhase.GENERATING ||
        state.phase == MomentOnDemandImagePhase.SAVING
    Column(
        modifier = Modifier.fillMaxWidth(0.74f),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceSubtle.copy(alpha = 0.9f))
                .clickable(enabled = !busy, onClick = onGenerate),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                CbIcon(AppIcons.Lock, null, Modifier.size(26.dp), colors.mutedForeground)
                CbText(
                    if (busy) when (state.phase) {
                        MomentOnDemandImagePhase.DESIGNING -> "正在设计图片"
                        MomentOnDemandImagePhase.GENERATING -> "正在生成图片"
                        else -> "正在保存图片"
                    } else "未生成图片",
                    color = colors.mutedForeground,
                    style = ChatBarTheme.typography.label
                )
                CbText(
                    "点击查看私密图片",
                    color = colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
        if (busy || state.phase == MomentOnDemandImagePhase.FAILED) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp, max = 112.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.surface)
                    .padding(8.dp)
            ) {
                if (state.errorMessage != null) {
                    CbText(
                        state.errorMessage,
                        color = colors.destructive,
                        style = ChatBarTheme.typography.caption
                    )
                } else if (state.phase == MomentOnDemandImagePhase.GENERATING) {
                    CbColumnProgress(state.progress)
                } else {
                    CbText(
                        compactRetryStream(state.designStream),
                        color = colors.foreground,
                        style = ChatBarTheme.typography.caption
                    )
                }
            }
        } else if (state.phase == MomentOnDemandImagePhase.DONE) {
            CbText(
                "图片已生成",
                color = colors.primary,
                style = ChatBarTheme.typography.caption
            )
        }
    }
}

@Composable
private fun CbColumnProgress(progress: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        CbText(
            "图片生成 ${(progress.coerceIn(0f, 1f) * 100).toInt()}%",
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption
        )
        CbProgress(progress)
    }
}

@Composable
private fun MomentPlaceholderBlock(
    post: MomentPost,
    retryState: MomentRetryUiState?
) {
    val running = retryState?.isRunning == true
    Column(
        modifier = Modifier
            .fillMaxWidth(0.88f)
            .clip(RoundedCornerShape(6.dp))
            .background(ChatBarTheme.colors.muted)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (running) {
                CbSpinner(Modifier.size(16.dp))
            } else {
                CbIcon(AppIcons.Error, null, Modifier.size(16.dp), ChatBarTheme.colors.warning)
            }
            CbText(
                if (running) retryState.phaseLabel.ifBlank { "正在重新生成" } else "这条朋友圈生成失败",
                color = if (running) ChatBarTheme.colors.primary else ChatBarTheme.colors.mutedForeground,
                style = ChatBarTheme.typography.label
            )
        }
        if (!running) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 112.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                CbText(
                    retryState?.errorMessage ?: post.failureReason ?: "未知错误",
                    color = ChatBarTheme.colors.mutedForeground,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
        if (running && retryState.progress > 0f) {
            CbProgress(retryState.progress)
        }
        val streamed = retryState?.streamedText?.takeIf(String::isNotBlank)
        if (running && streamed != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp, max = 112.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(ChatBarTheme.colors.surface)
                    .padding(8.dp)
            ) {
                CbText(
                    compactRetryStream(streamed),
                    color = ChatBarTheme.colors.foreground,
                    style = ChatBarTheme.typography.caption
                )
            }
        }
    }
}

@Composable
private fun MomentDeleteButton(onDelete: () -> Unit) {
    val muted = ChatBarTheme.colors.mutedForeground
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onDelete),
        contentAlignment = Alignment.Center
    ) {
        CbIcon(
            imageVector = AppIcons.Delete,
            contentDescription = "删除朋友圈",
            modifier = Modifier.size(15.dp),
            tint = muted.copy(alpha = 0.42f)
        )
    }
}

private fun formatMomentTime(timeMs: Long): String {
    val now = System.currentTimeMillis()
    val diff = (now - timeMs).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "刚刚"
        diff < 60L * 60L * 1000L -> "${diff / 60_000L}分钟前"
        diff < 24L * 60L * 60L * 1000L -> "${diff / (60L * 60L * 1000L)}小时前"
        else -> SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(timeMs))
    }
}

private fun compactRetryStream(text: String): String =
    text.replace(Regex("\\s+"), " ").trim().takeLast(260)

@Composable
internal fun MomentImageVersionControls(
    post: MomentPost,
    onDelete: (MomentImageVersion) -> Unit,
    onSelect: (String) -> Unit
) {
    val versions = MomentImageVersions.retained(post)
    if (versions.size <= 1) return
    val selected = versions.indexOfFirst { it.imagePath == post.imagePath }.coerceAtLeast(0)
    val current = versions[selected].takeIf { it.imagePath == MomentImageVersions.currentImagePath(post) }
    var confirmDelete by remember(post.id, current) { mutableStateOf(false) }
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CbButton("‹", { onSelect(versions[selected - 1].id) }, modifier = Modifier.size(48.dp),
                enabled = selected > 0, variant = ButtonVariant.Ghost, size = ButtonSize.Icon)
            CbText("${selected + 1}/${versions.size}", style = ChatBarTheme.typography.caption)
            CbButton("›", { onSelect(versions[selected + 1].id) }, modifier = Modifier.size(48.dp),
                enabled = selected < versions.lastIndex, variant = ButtonVariant.Ghost, size = ButtonSize.Icon)
        }
        if (current != null) {
            CbButton(
                text = "删除当前图",
                onClick = { confirmDelete = true },
                modifier = Modifier.height(48.dp),
                variant = ButtonVariant.Ghost,
                size = ButtonSize.Xs,
                contentColor = ChatBarTheme.colors.destructive
            )
        }
    }
    if (confirmDelete && current != null) {
        CbDialog(
            onDismissRequest = { confirmDelete = false },
            title = "删除当前图片？",
            confirm = {
                CbButton("删除图片", {
                    confirmDelete = false
                    onDelete(current)
                }, variant = ButtonVariant.Destructive)
            },
            dismiss = { CbButton("取消", { confirmDelete = false }, variant = ButtonVariant.Outline) }
        ) {
            CbText("将删除第 ${selected + 1} 张图片，删除后无法恢复。朋友圈正文、点赞和其他图片都会保留。")
        }
    }
}
