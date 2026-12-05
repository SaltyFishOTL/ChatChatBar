package com.example.chatbar.ui.components

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.backup.LocalDataMaintenance
import com.example.chatbar.domain.chat.PlayerConfigurationPolicy
import com.example.chatbar.ui.kit.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Uses the host page's draft and Save/Discard behavior; never edits a character card. */
@Composable
fun PlayerConfigurationFields(
    avatar: PlayerAvatar?, onAvatar: (PlayerAvatar?) -> Unit,
    imageProfile: PlayerImageProfile?, onImageProfile: (PlayerImageProfile?) -> Unit,
    cards: List<CharacterCard>, allowInherit: Boolean,
    ownerKey: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val avatarCallback by rememberUpdatedState(onAvatar)
    val currentAvatar by rememberUpdatedState(avatar)
    val currentOwner by rememberUpdatedState(ownerKey)
    var importError by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var pickerOwner by remember { mutableStateOf<String?>(null) }
    var pickerBaseline by remember { mutableStateOf<PlayerAvatar?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val expectedOwner = pickerOwner.also { pickerOwner = null }
        val expectedAvatar = pickerBaseline
        if (uri != null) scope.launch {
            importing = true
            importError = null
            try {
                val path = withContext(Dispatchers.IO) {
                    LocalDataMaintenance.access {
                        val parent = File(context.filesDir, "images").also { check(it.isDirectory || it.mkdirs()) }
                        val file = File(parent, "player_avatar_${UUID.randomUUID()}.img")
                        try {
                            val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "无法读取所选图片" }
                            input.use { stream -> file.outputStream().use { output ->
                                val buffer = ByteArray(8192)
                                var total = 0L
                                while (true) {
                                    val count = stream.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    require(total <= 32L * 1024 * 1024) { "头像图片不能超过 32 MiB" }
                                    output.write(buffer, 0, count)
                                }
                            } }
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(file.absolutePath, bounds)
                            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "所选文件不是可读取的图片" }
                            file.absolutePath
                        } catch (error: Throwable) {
                            file.delete() // Only this unreferenced, newly created import.
                            throw error
                        }
                    }
                }
                if (currentOwner == expectedOwner && currentAvatar == expectedAvatar) {
                    avatarCallback((currentAvatar ?: PlayerAvatar()).copy(source = PlayerAvatarSource.IMAGE, imagePath = path))
                } else {
                    withContext(Dispatchers.IO) { LocalDataMaintenance.access { File(path).delete() } }
                    importError = "设置页面已切换，请在当前页面重新选择头像。"
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                importError = error.message ?: "导入头像失败"
            } finally { importing = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CbField("玩家头像", description = "只改变显示，不改变姓名、文字设定或生图身份。使用本页保存按钮生效。", error = importError) {
            CbSelect(avatar?.source, listOf(null) + PlayerAvatarSource.entries,
                { source -> when (source) {
                    null -> if (allowInherit) "跟随全局" else "默认头像"
                    PlayerAvatarSource.IMAGE -> "自定义图片"
                    PlayerAvatarSource.CHARACTER -> "使用卡内人物头像"
                    PlayerAvatarSource.NONE -> "默认头像（不继承）"
                } }, { source -> onAvatar(source?.let { (avatar ?: PlayerAvatar()).copy(source = it) }) })
            when (avatar?.source) {
                PlayerAvatarSource.IMAGE -> {
                    CbAvatar(avatar.imagePath, "玩家自定义头像", shape = androidx.compose.foundation.shape.CircleShape)
                    CbButton(if (importing) "正在导入…" else "选择图片", {
                        pickerOwner = currentOwner; pickerBaseline = currentAvatar
                        picker.launch("image/*")
                    }, enabled = !importing)
                }
                PlayerAvatarSource.CHARACTER -> PlayerCharacterPicker("头像人物", avatar.character, cards) {
                    onAvatar(avatar.copy(character = it))
                }
                else -> Unit
            }
        }
        CbField("玩家生图外貌", description = "与普通玩家文字设定分开。只有画面实际包含玩家时才加入对应人物；不保证图片模型外貌完全一致。") {
            CbSelect(if (imageProfile == null) "inherit" else if (imageProfile.enabled) "custom" else "off",
                listOf("inherit", "custom", "off"), { when (it) {
                    "inherit" -> if (allowInherit) "跟随全局" else "未设置"
                    "custom" -> "使用本项设置"
                    else -> "停用（不继承）"
                } }, { mode -> onImageProfile(when (mode) {
                    "inherit" -> null
                    "custom" -> (imageProfile ?: PlayerImageProfile()).copy(enabled = true)
                    else -> (imageProfile ?: PlayerImageProfile()).copy(enabled = false)
                }) })
            if (imageProfile != null) {
                PlayerCharacterPicker("从卡内人物复用外貌（可选）", imageProfile.character, cards) {
                    onImageProfile(imageProfile.copy(character = it))
                }
                CbInput(imageProfile.positivePrompt, { onImageProfile(imageProfile.copy(positivePrompt = it)) },
                    placeholder = "玩家专用正面 Prompt；也可以只绑定人物", singleLine = false, minLines = 3)
                CbInput(imageProfile.negativePrompt, { onImageProfile(imageProfile.copy(negativePrompt = it)) },
                    placeholder = "玩家专用负面 Prompt（可选；V5 Medium 不支持人物负面词）", singleLine = false, minLines = 2)
                val card = cards.singleOrNull { it.id == imageProfile.character?.characterCardId }
                val bound = PlayerConfigurationPolicy.person(imageProfile.character, card)
                CbText(when {
                    imageProfile.positivePrompt.isNotBlank() -> "当前来源：手填 Prompt 优先；清空后使用绑定人物的外貌。"
                    bound != null && bound.imagePrompt.isNotBlank() -> "当前来源：${card?.name} / ${bound.name} 的生图 Prompt。"
                    else -> "尚无可用外貌，请手填 Prompt 或选择有生图 Prompt 的人物。"
                }, style = ChatBarTheme.typography.caption)
                if (imageProfile.character != null && bound == null) CbText(
                    "原绑定不属于当前卡或已不可用，不会按同名自动换绑。手填 Prompt 仍可独立使用。",
                    style = ChatBarTheme.typography.caption)
            }
        }
    }
}

@Composable
private fun PlayerCharacterPicker(
    label: String, value: PlayerCharacterReference?, cards: List<CharacterCard>,
    onChange: (PlayerCharacterReference?) -> Unit,
) {
    val uniqueCards = cards.filter { card -> cards.count { it.id == card.id } == 1 }
    val current = uniqueCards.singleOrNull { it.id == value?.characterCardId }
    var chosenCardId by remember(value?.characterCardId, cards.map { it.id }) {
        mutableStateOf(value?.characterCardId ?: uniqueCards.singleOrNull()?.id)
    }
    CbText(label, style = ChatBarTheme.typography.label)
    if (uniqueCards.size != 1) CbSelect(chosenCardId, listOf<String?>(null) + uniqueCards.map { it.id },
        { id -> uniqueCards.singleOrNull { it.id == id }?.name ?: "选择角色卡" }, { chosenCardId = it })
    val card = uniqueCards.singleOrNull { it.id == chosenCardId }
    val people = card?.characters.orEmpty().filter { person -> card?.characters?.count { it.id == person.id } == 1 }
    CbSelect(value?.takeIf { it.characterCardId == card?.id }?.characterId,
        listOf<String?>(null) + people.map { it.id },
        { id -> people.singleOrNull { it.id == id }?.name ?: if (id == null) "不绑定人物" else "原人物已不可用" },
        { id -> onChange(id?.let { PlayerCharacterReference(requireNotNull(card).id, it) }) })
    if (value != null && (current == null || PlayerConfigurationPolicy.person(value, current) == null)) {
        CbText("原绑定已不可用；请选择人物或取消绑定。", style = ChatBarTheme.typography.caption)
    }
}
