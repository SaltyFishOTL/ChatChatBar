package com.example.chatbar.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.domain.chat.ChatBodySearch
import com.example.chatbar.domain.chat.ChatSearchHit
import com.example.chatbar.domain.chat.ChatSearchPage
import com.example.chatbar.domain.chat.performChatSearch
import com.example.chatbar.ui.kit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

@Composable
fun ChatSearchDialog(
    sessionId: String?, onDismiss: () -> Unit, onSelect: (ChatSearchHit) -> Unit,
    search: ChatBodySearch = remember { ChatBodySearch(ChatBarApp.instance.jsonFileStorage) }
) {
    var query by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf(ChatSearchPage(emptyList(), 0, 200)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query, refresh, sessionId) {
        page = ChatSearchPage(emptyList(), 0, 200); error = null
        if (query.isBlank()) { busy = false; return@LaunchedEffect }
        busy = true
        try {
            delay(250)
            performChatSearch(
                load = { search.search(query, sessionId) },
                onResult = { page = it },
                onFailure = { error = "未能完整读取会话，请重试：${it.message.orEmpty()}" }
            )
        } finally { if (currentCoroutineContext().isActive) busy = false }
    }
    CbDialog(onDismissRequest = onDismiss, title = if (sessionId == null) "搜索会话与消息" else "搜索此会话",
        confirm = { CbButton(text = "重新查找", onClick = { refresh++ }, enabled = query.isNotBlank() && !busy) },
        dismiss = { CbButton(text = "关闭", onClick = onDismiss) }) {
        CbInput(query, { query = it }, placeholder = "输入要查找的文字", modifier = Modifier.fillMaxWidth())
        val failure = error
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
            item {
                CbText(
                    if (sessionId == null) "搜索会话名称、角色卡名称与人物名、玩家设定、部分会话设置和当前正文。资料结果打开会话，正文结果定位消息。"
                    else "搜索已保存的当前正文，不含其他备选、思考和独立存档。",
                    color = ChatBarTheme.colors.mutedForeground
                )
            }
            when {
                query.isBlank() -> item { CbText("输入关键词开始查找") }
                busy -> item { CbText("正在查找…") }
                failure != null -> item { CbText(failure) }
                else -> {
                    if (page.incompleteMetadata) {
                        item { CbText("部分资料读取失败，搜索结果可能不完整。请重新查找。") }
                    }
                    item {
                        CbText(if (page.total > page.hits.size) "共 ${page.total} 条，显示前 ${page.hits.size} 条；可缩小关键词" else "找到 ${page.total} 条")
                    }
                    items(page.hits, key = { "${it.sessionId.length}:${it.sessionId}:${it.messageId?.let { id -> "m$id" } ?: "s"}" }) { hit ->
                        Column(Modifier.fillMaxWidth().clickable { onSelect(hit) }.padding(vertical = 12.dp)) {
                            CbText(hit.title)
                            CbText(when (hit.role) { MessageRole.USER -> "用户"; MessageRole.ASSISTANT -> "助手"; MessageRole.SYSTEM -> "系统"; null -> "会话" }, color = ChatBarTheme.colors.mutedForeground)
                            CbText(hit.snippet)
                        }
                    }
                }
            }
        }
    }
}
