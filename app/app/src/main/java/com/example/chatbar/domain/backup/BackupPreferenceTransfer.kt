package com.example.chatbar.domain.backup

import android.content.Context
import com.example.chatbar.data.local.entity.LlmApiConnection
import com.example.chatbar.data.security.FishAudioCredentialStore
import com.example.chatbar.data.security.LlmApiAccountStore
import com.example.chatbar.data.security.NovelAiCredentialStore
import com.example.chatbar.domain.community.CommunitySession
import com.example.chatbar.domain.model.canonicalLlmApiEndpoint
import kotlinx.serialization.json.Json

internal object BackupPreferenceTransfer {
    fun flush(context: Context) {
        for (name in BackupDataRegistry.preferences) {
            check(context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit()) { "本地偏好尚未保存，请重试" }
        }
    }
    fun capture(
        context: Context, selection: AppBackupSelection? = null, llmAccountIds: Set<String> = emptySet()
    ): BackupPreferences {
        fun include(id: String) = selection == null || id in selection.globalOptions
        val community = if (include("community")) context.getSharedPreferences("community_session", Context.MODE_PRIVATE)
            .getString("session", null) else null
        community?.let { Json { ignoreUnknownKeys = true }.decodeFromString<CommunitySession>(it) }
        val mask = context.getSharedPreferences("image_mask_preferences", Context.MODE_PRIVATE)
        return BackupPreferences(
            novelAiToken = if (include("novelAiCredentials")) NovelAiCredentialStore(context).readForBackup() else null,
            fishAudioKey = if (include("fishAudioCredentials")) FishAudioCredentialStore(context).readForBackup() else null,
            communitySession = community,
            brushSize = if (include("imagePreferences")) mask.getFloat("brush_size", 36f) else 36f,
            brushType = if (include("imagePreferences")) mask.getString("brush_type", "Mosaic") ?: "Mosaic" else "Mosaic",
            llmApiAccounts = if (llmAccountIds.isEmpty()) emptyList() else
                selectBackupLlmApiAccounts(LlmApiAccountStore(context).read(), llmAccountIds)
        )
    }

    fun restore(context: Context, snapshot: BackupPreferences) {
        require(snapshot.retainedPreferences.all { it in BackupDataRegistry.preferences }) { "恢复偏好范围无效" }
        // Synchronous commits are required before the restore journal can be committed.
        if ("novelai_credentials" !in snapshot.retainedPreferences) NovelAiCredentialStore(context).replaceFromBackup(snapshot.novelAiToken)
        if ("fish_audio_credentials" !in snapshot.retainedPreferences) FishAudioCredentialStore(context).replaceFromBackup(snapshot.fishAudioKey)
        if ("community_session" !in snapshot.retainedPreferences) check(context.getSharedPreferences("community_session", Context.MODE_PRIVATE).edit()
            .clear().putString("session", snapshot.communitySession).commit()) { "社区登录状态恢复失败" }
        if ("image_mask_preferences" !in snapshot.retainedPreferences) check(context.getSharedPreferences("image_mask_preferences", Context.MODE_PRIVATE).edit()
            .clear().putFloat("brush_size", snapshot.brushSize)
            .putString("brush_type", snapshot.brushType).commit()) { "图片偏好恢复失败" }
        if (snapshot.llmApiAccounts.isNotEmpty()) {
            val vault = LlmApiAccountStore(context)
            val existing = vault.read()
            val merged = mergeBackupLlmApiAccounts(existing, snapshot.llmApiAccounts)
            if (merged.size != existing.size) {
                vault.write(merged)
                val saved = vault.read().associateBy { it.account.id }
                check(saved.size == merged.size && merged.all { connection ->
                    saved[connection.account.id]?.let { it.account == connection.account && it.apiKey == connection.apiKey } == true
                }) { "无法验证迁移后的对话 API 密钥库" }
            }
        }
    }
}

internal fun selectBackupLlmApiAccounts(
    local: List<LlmApiConnection>, ids: Set<String>
): List<BackupLlmApiAccount> =
    local.filter { it.account.id in ids }.map { BackupLlmApiAccount(it.account, it.apiKey) }

internal fun validateBackupLlmApiAccounts(accounts: List<BackupLlmApiAccount>, encrypted: Boolean) {
    require(encrypted || accounts.isEmpty()) { "命名对话 API 账户只能随加密存档迁移" }
    require(accounts.map { it.account.id }.distinct().size == accounts.size && accounts.all {
        it.account.id.isNotBlank() && it.account.displayName.isNotBlank() &&
            canonicalLlmApiEndpoint(it.account.baseUrl) == it.account.baseUrl &&
            it.apiKey.isNotBlank() && it.apiKey.all { char -> char in '!'..'~' }
    }) { "存档中的命名对话 API 账户无效" }
}

internal fun mergeBackupLlmApiAccounts(
    local: List<LlmApiConnection>, incoming: List<BackupLlmApiAccount>
): List<LlmApiConnection> {
    val merged = local.associateBy { it.account.id }.toMutableMap()
    for (entry in incoming) {
        val account = entry.account
        val existing = merged[account.id]
        require(existing == null || existing.account.baseUrl == account.baseUrl) { "存档账户与本机账户的接口地址冲突" }
        if (existing == null) merged[account.id] = LlmApiConnection(account, entry.apiKey)
    }
    return merged.values.toList()
}
