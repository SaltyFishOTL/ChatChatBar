package com.example.chatbar.domain.card

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Built-in external Agent skill export and sharing helper.
 */
object AgentSkillBundle {
    const val CARD_CREATOR_ASSET_PATH = "skills/chatbar-card-creator/SKILL.md"
    const val CARD_CREATOR_EXPORT_FILE_NAME = "SKILL.md"
    private const val SHARE_DIR_PATH = "skills/share"

    suspend fun loadCardCreatorSkill(context: Context): String = withContext(Dispatchers.IO) {
        context.assets.open(CARD_CREATOR_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    suspend fun writeCardCreatorSkill(context: Context, uri: Uri): Unit = withContext(Dispatchers.IO) {
        val content = loadCardCreatorSkill(context)
        val output = context.contentResolver.openOutputStream(uri) ?: error("无法打开目标文件进行写入")
        output.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
        }
    }

    suspend fun shareCardCreatorSkill(context: Context) {
        val target = withContext(Dispatchers.IO) {
            val content = loadCardCreatorSkill(context)
            val dir = File(context.filesDir, SHARE_DIR_PATH).apply { mkdirs() }
            File(dir, CARD_CREATOR_EXPORT_FILE_NAME).apply {
                writeText(content, Charsets.UTF_8)
            }
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            target
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "ChatBar 角色卡生成 Skill (SKILL.md)")
            clipData = ClipData.newUri(context.contentResolver, CARD_CREATOR_EXPORT_FILE_NAME, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "分享 SKILL.md")
        if (context !is Activity) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
