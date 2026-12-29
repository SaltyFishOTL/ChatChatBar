package com.example.chatbar.ui.home

import com.example.chatbar.ui.kit.AppIcons

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.chatbar.ChatBarApp
import com.example.chatbar.R
import com.example.chatbar.ChatRoute
import com.example.chatbar.ImagePromptToolRoute
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.domain.chat.PlaceholderRenderer
import com.example.chatbar.domain.chat.SessionDisplayTitlePolicy
import com.example.chatbar.ui.components.EmptyState
import com.example.chatbar.ui.components.RagConfigurationNoticeDialog
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbDivider
import com.example.chatbar.ui.kit.CbFab
import com.example.chatbar.ui.kit.CbField
import com.example.chatbar.ui.kit.CbIcon
import com.example.chatbar.ui.kit.CbIconButton
import com.example.chatbar.ui.kit.CbInput
import com.example.chatbar.ui.kit.CbScaffold
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.CbTopBar
import com.example.chatbar.ui.kit.ChatBarSpacing
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    onNavigate: (Any) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel()
) {
    val sessions by viewModel.sessions.collectAsState()
    val copyState by viewModel.sessionCopyState.collectAsState()
    val characters by viewModel.characters.collectAsState()
    val playerSetting by ChatBarApp.instance.settingsRepository.playerSetting.collectAsState(initial = PlayerSetting())
    val modelErrors by viewModel.modelConfigurationErrors.collectAsState()
    val modelWarnings by viewModel.modelConfigurationWarnings.collectAsState()
    val modelUsable by viewModel.isModelConfigurationUsable.collectAsState()
    val greetingContext = androidx.compose.ui.platform.LocalContext.current
    var greetingCardId by remember { mutableStateOf<String?>(null) }
    var greetingBusy by remember { mutableStateOf(false) }
    fun showCreationError(error: Exception) {
        greetingBusy = false
        android.widget.Toast.makeText(greetingContext, error.message ?: "创建会话失败", android.widget.Toast.LENGTH_LONG).show()
    }
    var searchOpen by remember { mutableStateOf(false) }
    var showStartDialog by remember { mutableStateOf(false) }
    var showRagNotice by remember { mutableStateOf(false) }
    var actionSession by remember { mutableStateOf<ChatSession?>(null) }
    var renameTarget by remember { mutableStateOf<ChatSession?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ChatSession?>(null) }
    val characterBotNamesById = remember(characters) { characters.associate { it.id to it.effectiveBotName } }
    val characterCardsById = remember(characters) { characters.associateBy { it.id } }

    fun renderSessionText(session: ChatSession, text: String): String =
        PlaceholderRenderer.render(
            text = text,
            playerName = session.playerName?.takeIf { it.isNotBlank() }
                ?: playerSetting.playerName.takeIf { it.isNotBlank() },
            botName = characterBotNamesById[session.characterCardId] ?: session.title
        )

    CbScaffold(
        modifier = modifier,
        topBar = {
            CbTopBar(
                title = "ChatChatBar",
                navigation = {
                    androidx.compose.foundation.Image(
                        painter = painterResource(R.mipmap.ic_launcher),
                        contentDescription = "ChatBar",
                        modifier = Modifier
                            .padding(start = ChatBarSpacing.sm)
                            .size(26.dp)
                    )
                },
                actions = {
                    CbIconButton(AppIcons.Search, "搜索会话与消息", { searchOpen = true })
                    CbIconButton(
                        AppIcons.Image,
                        "生图工具",
                        { onNavigate(ImagePromptToolRoute) },
                        tint = ChatBarTheme.colors.mutedForeground
                    )
                }
            )
        },
        floatingActionButton = {
            CbFab(AppIcons.NewChat, "新建对话", {
                if (modelUsable && modelWarnings.isNotEmpty()) {
                    showRagNotice = true
                } else {
                    showStartDialog = true
                }
            })
        }
    ) {
        Box(Modifier.fillMaxSize().background(ChatBarTheme.colors.background)) {
            if (sessions.isEmpty()) {
                EmptyState(title = "暂无最近会话", description = "点击右下角按钮，选择角色开始聊天。")
            } else {
                SessionList(
                    sessions = sessions,
                    characterCardsById = characterCardsById,
                    onOpen = { onNavigate(ChatRoute(it.id)) },
                    onAction = { actionSession = it },
                    renderSessionText = ::renderSessionText
                )
            }
        }
    }

    if (showRagNotice) {
        RagConfigurationNoticeDialog(
            onDismissRequest = { showRagNotice = false },
            onContinue = {
                showRagNotice = false
                showStartDialog = true
            }
        )
    }

    if (showStartDialog) {
        CbDialog(
            onDismissRequest = { showStartDialog = false },
            title = "选择角色",
            dismiss = { CbButton("取消", { showStartDialog = false }, variant = ButtonVariant.Ghost) }
        ) {
            if (characters.isEmpty()) {
                CbText("当前没有角色卡，请先到管理页创建。", color = ChatBarTheme.colors.mutedForeground)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!modelUsable) {
                        CbText(
                            modelErrors.firstOrNull() ?: "模型配置不可用，无法开始聊天。",
                            color = ChatBarTheme.colors.destructive
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                    items(characters) { character ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
.clickable(enabled = modelUsable) {
                                    if (com.example.chatbar.domain.card.CharacterGreetingPolicy.choices(character).size > 1) {
                                        showStartDialog = false
                                        greetingCardId = character.id
                                    } else viewModel.createSession(character, onFailure = ::showCreationError) { sessionId ->
                                        showStartDialog = false
                                        onNavigate(ChatRoute(sessionId))
                                    }
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CharacterAvatar(character.avatar, Modifier.size(40.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                CbText(character.name, style = ChatBarTheme.typography.heading)
                                CbText(
                                    ragStatusText(character.ragIndexStatus, character.ragIndexDone, character.ragIndexTotal),
                                    color = if (character.ragIndexStatus == "FAILED") ChatBarTheme.colors.destructive else ChatBarTheme.colors.mutedForeground,
                                    style = ChatBarTheme.typography.caption
                                )
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    if (searchOpen) com.example.chatbar.ui.components.ChatSearchDialog(
        sessionId = null, onDismiss = { searchOpen = false }, onSelect = { hit ->
            searchOpen = false
            onNavigate(ChatRoute(hit.sessionId, hit.messageId))
        }
    )

    greetingCardId?.let { id ->
        val card = characters.firstOrNull { it.id == id }
        if (card == null) androidx.compose.runtime.LaunchedEffect(id) { greetingCardId = null }
        else com.example.chatbar.ui.components.CharacterGreetingPickerDialog(
            card = card, busy = greetingBusy,
            onDismiss = { greetingCardId = null; showStartDialog = true },
            onConfirm = { choice ->
                greetingBusy = true
                viewModel.createSession(card, choice, ::showCreationError) { sessionId ->
                    greetingCardId = null
                    greetingBusy = false
                    onNavigate(ChatRoute(sessionId))
                }
            }
        )
    }

    if (copyState.status.isNotEmpty()) {
        CbDialog(
            onDismissRequest = { if (!copyState.busy) viewModel.dismissSessionCopy() },
            title = "复制会话",
            dismiss = {
                CbButton(
                    if (copyState.busy) "取消复制" else "关闭",
                    { if (copyState.busy) viewModel.cancelSessionCopy() else viewModel.dismissSessionCopy() },
                    variant = ButtonVariant.Ghost
                )
            },
            confirm = {
                copyState.sessionId?.let { id ->
                    CbButton("打开副本", {
                        viewModel.dismissSessionCopy()
                        onNavigate(ChatRoute(id))
                    })
                }
            }
        ) {
            CbText(copyState.status)
        }
    }

    actionSession?.let { session ->
        CbDialog(
            onDismissRequest = { actionSession = null },
            title = renderSessionText(session, SessionDisplayTitlePolicy.resolve(session)),
            dismiss = { CbButton("取消", { actionSession = null }, variant = ButtonVariant.Ghost) }
        ) {
            ActionRow(
                icon = AppIcons.Edit,
                title = "修改显示名称",
                onClick = {
                    renameDraft = session.displayTitleOverride.orEmpty()
                    renameTarget = session
                    actionSession = null
                }
            )
            ActionRow(
                icon = AppIcons.PushPin,
                title = if (session.isPinned) "取消置顶" else "置顶",
                onClick = {
                    viewModel.togglePinSession(session)
                    actionSession = null
                }
            )
            ActionRow(
                icon = AppIcons.ContentCopy,
                title = "复制会话",
                onClick = {
                    actionSession = null
                    viewModel.copySession(session)
                }
            )
            ActionRow(
                icon = AppIcons.Delete,
                title = "删除聊天",
                destructive = true,
                onClick = {
                    deleteTarget = session
                    actionSession = null
                }
            )
        }
    }

    renameTarget?.let { session ->
        val defaultTitle = renderSessionText(session, session.title)
        CbDialog(
            onDismissRequest = { renameTarget = null },
            title = "修改显示名称",
            dismiss = { CbButton("取消", { renameTarget = null }, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton("保存", {
                    viewModel.updateSessionDisplayTitle(session.id, renameDraft)
                    renameTarget = null
                })
            }
        ) {
            CbField(
                label = "显示名称",
                description = "留空时跟随默认名称：$defaultTitle"
            ) {
                CbInput(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(SessionDisplayTitlePolicy.MAX_LENGTH) },
                    placeholder = defaultTitle
                )
            }
        }
    }

    deleteTarget?.let { session ->
        CbDialog(
            onDismissRequest = { deleteTarget = null },
            title = "删除聊天",
            dismiss = { CbButton("取消", { deleteTarget = null }, variant = ButtonVariant.Ghost) },
            confirm = {
                CbButton(
                    "删除",
                    {
                        viewModel.deleteSession(session) { message ->
                            android.widget.Toast.makeText(greetingContext, message, android.widget.Toast.LENGTH_LONG).show()
                        }
                        deleteTarget = null
                    },
                    variant = ButtonVariant.Destructive
                )
            }
        ) {
            CbText(
                "确定删除“${renderSessionText(session, SessionDisplayTitlePolicy.resolve(session))}”？聊天记录和对应记忆索引会一并删除。",
                color = ChatBarTheme.colors.mutedForeground
            )
        }
    }
}

@Composable
private fun SessionList(
    sessions: List<ChatSession>,
    characterCardsById: Map<String, CharacterCard>,
    onOpen: (ChatSession) -> Unit,
    onAction: (ChatSession) -> Unit,
    renderSessionText: (ChatSession, String) -> String
) {
    val pinned = sessions.filter { it.isPinned }
    val recent = sessions.filterNot { it.isPinned }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        if (pinned.isNotEmpty()) {
            item {
                SessionGroup("置顶", pinned, true, characterCardsById, onOpen, onAction, renderSessionText)
            }
        }
        if (recent.isNotEmpty()) {
            item {
                SessionGroup("最近对话", recent, false, characterCardsById, onOpen, onAction, renderSessionText)
            }
        }
    }
}

@Composable
private fun SessionGroup(
    title: String,
    sessions: List<ChatSession>,
    pinned: Boolean,
    characterCardsById: Map<String, CharacterCard>,
    onOpen: (ChatSession) -> Unit,
    onAction: (ChatSession) -> Unit,
    renderSessionText: (ChatSession, String) -> String
) {
    CbText(title, style = ChatBarTheme.typography.heading)
    Spacer(Modifier.height(8.dp))
    CbSurface(
        modifier = Modifier.fillMaxWidth(),
        color = if (pinned) ChatBarTheme.colors.accent else ChatBarTheme.colors.card
    ) {
        Column {
            sessions.forEachIndexed { index, session ->
                SessionItem(
                    session = session,
                    showPinned = pinned,
                    characterCard = characterCardsById[session.characterCardId],
                    onClick = { onOpen(session) },
                    onLongClick = { onAction(session) },
                    renderSessionText = renderSessionText
                )
                if (index != sessions.lastIndex) CbDivider(Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SessionItem(
    session: ChatSession,
    showPinned: Boolean = false,
    characterCard: CharacterCard? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    renderSessionText: (ChatSession, String) -> String = { _, text -> text }
) {
    var loadedCard by remember(session.characterCardId) { mutableStateOf<CharacterCard?>(null) }
    var archived by remember(session.characterCardId) { mutableStateOf(false) }
    LaunchedEffect(session.characterCardId, characterCard?.updatedAt, characterCard?.avatar) {
        if (characterCard != null) {
            loadedCard = characterCard
            archived = false
        } else {
            val card = ChatBarApp.instance.characterRepository.getById(session.characterCardId)
            loadedCard = card
            archived = card == null
        }
    }
    val displayCard = characterCard ?: loadedCard
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CharacterAvatar(displayCard?.avatar, Modifier.size(42.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CbText(
                    renderSessionText(session, SessionDisplayTitlePolicy.resolve(session)),
                    modifier = Modifier.weight(1f),
                    style = ChatBarTheme.typography.heading,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (archived) {
                    Spacer(Modifier.width(8.dp))
                    CbText("已封存", color = ChatBarTheme.colors.destructive, style = ChatBarTheme.typography.caption, maxLines = 1)
                }
                session.lastMessageTime?.let {
                    Spacer(Modifier.width(8.dp))
                    CbText(
                        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it)),
                        color = ChatBarTheme.colors.mutedForeground,
                        style = ChatBarTheme.typography.caption,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            CbText(
                renderSessionText(session, session.lastMessagePreview ?: "开始全新对话…"),
                color = ChatBarTheme.colors.mutedForeground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showPinned) {
            Spacer(Modifier.width(8.dp))
            CbIcon(AppIcons.PushPin, "置顶", Modifier.size(16.dp), ChatBarTheme.colors.mutedForeground)
        }
    }
}

@Composable
private fun ActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val color = if (destructive) ChatBarTheme.colors.destructive else ChatBarTheme.colors.foreground
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CbIcon(icon, null, Modifier.size(18.dp), color)
        Spacer(Modifier.width(12.dp))
        CbText(title, color = color)
    }
}

@Composable
fun CharacterAvatar(avatarPath: String?, modifier: Modifier = Modifier) {
    if (avatarPath != null && File(avatarPath).exists()) {
        AsyncImage(
            model = File(avatarPath),
            contentDescription = "头像",
            modifier = modifier.clip(CircleShape).background(ChatBarTheme.colors.border),
            contentScale = ContentScale.Crop
        )
    } else {
        Box(
            modifier = modifier.clip(CircleShape).background(ChatBarTheme.colors.accent),
            contentAlignment = Alignment.Center
        ) {
            CbIcon(AppIcons.Face, "头像", Modifier.fillMaxSize(0.55f), ChatBarTheme.colors.primary)
        }
    }
}

private fun ragStatusText(status: String, done: Int, total: Int): String = when (status) {
    "INDEXING" -> "RAG：索引中 $done/$total"
    "COMPLETE" -> "RAG：已完成 $done/$total"
    "FAILED" -> "RAG：失败 $done/$total"
    else -> "RAG：待重建 $done/$total"
}
