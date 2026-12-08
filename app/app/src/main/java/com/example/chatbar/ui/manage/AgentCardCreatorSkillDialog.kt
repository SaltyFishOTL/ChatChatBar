package com.example.chatbar.ui.manage

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.chatbar.domain.card.AgentSkillBundle
import com.example.chatbar.ui.kit.ButtonVariant
import com.example.chatbar.ui.kit.CbButton
import com.example.chatbar.ui.kit.CbDialog
import com.example.chatbar.ui.kit.CbSpinner
import com.example.chatbar.ui.kit.CbSurface
import com.example.chatbar.ui.kit.CbText
import com.example.chatbar.ui.kit.ChatBarShape
import com.example.chatbar.ui.kit.ChatBarSpacing
import com.example.chatbar.ui.kit.ChatBarTheme
import kotlinx.coroutines.launch

@Composable
internal fun AgentCardCreatorSkillDialog(
    onDismiss: () -> Unit,
    onExport: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var content by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { AgentSkillBundle.loadCardCreatorSkill(context) }
            .onSuccess {
                content = it
                loadError = null
            }
            .onFailure {
                loadError = it.message ?: "无法读取内置 Skill 文件"
            }
    }

    CbDialog(
        onDismissRequest = onDismiss,
        title = "外部 Agent 制卡 Skill",
        dismiss = { CbButton("关闭", onDismiss, variant = ButtonVariant.Ghost) },
        confirm = {
            CbButton(
                text = "导出 SKILL.md",
                onClick = onExport,
                enabled = content != null
            )
        }
    ) {
        CbText(
            text = "可导入 Claude Code、Codex、Cursor、Antigravity 等外部 Agent，借助外部 Agent 的联网检索与多轮协作能力生成可直接导入 ChatBar 的角色卡、世界书与格式卡 JSON。",
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption
        )
        Spacer(Modifier.height(ChatBarSpacing.sm))
        CbText(
            text = "用法：放入 Agent 的 skills/chatbar-card-creator/SKILL.md，或复制全文粘贴给任意 AI。",
            color = ChatBarTheme.colors.mutedForeground,
            style = ChatBarTheme.typography.caption
        )
        Spacer(Modifier.height(ChatBarSpacing.md))
        CbSurface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 120.dp, max = 260.dp),
            color = ChatBarTheme.colors.muted,
            border = BorderStroke(1.dp, ChatBarTheme.colors.border),
            shape = RoundedCornerShape(ChatBarShape.md)
        ) {
            when {
                loadError != null -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(ChatBarSpacing.lg),
                    contentAlignment = Alignment.Center
                ) {
                    CbText(
                        text = "加载失败：$loadError",
                        color = ChatBarTheme.colors.destructive,
                        style = ChatBarTheme.typography.caption
                    )
                }
                content == null -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CbSpinner()
                }
                else -> SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(ChatBarSpacing.md)
                    ) {
                        CbText(
                            text = content.orEmpty(),
                            style = ChatBarTheme.typography.caption.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(ChatBarSpacing.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ChatBarSpacing.sm)
        ) {
            CbButton(
                text = "复制全文",
                onClick = {
                    val text = content ?: return@CbButton
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(context, "已复制 SKILL.md 全文", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f),
                enabled = content != null,
                variant = ButtonVariant.Secondary,
                autoSizeText = true
            )
            CbButton(
                text = "分享文件",
                onClick = {
                    if (sharing) return@CbButton
                    sharing = true
                    scope.launch {
                        runCatching { AgentSkillBundle.shareCardCreatorSkill(context) }
                            .onFailure {
                                Toast.makeText(
                                    context,
                                    "分享失败：${it.message ?: "未知错误"}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        sharing = false
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = content != null && !sharing,
                variant = ButtonVariant.Outline,
                autoSizeText = true
            )
        }
    }
}
