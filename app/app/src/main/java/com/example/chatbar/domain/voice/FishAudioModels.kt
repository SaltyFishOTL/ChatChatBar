package com.example.chatbar.domain.voice

import com.example.chatbar.data.local.entity.FishAudioVoiceBinding
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class FishAudioLibrary {
    COMMUNITY,
    MINE
}

enum class FishAudioModelSort(val apiValue: String) {
    RECOMMENDED("score"),
    POPULAR("task_count"),
    LATEST("created_at")
}

data class FishAudioModelQuery(
    val library: FishAudioLibrary = FishAudioLibrary.COMMUNITY,
    val pageSize: Int = 20,
    val pageNumber: Int = 1,
    val title: String = "",
    val tags: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val sort: FishAudioModelSort = FishAudioModelSort.RECOMMENDED
)

@Serializable
data class FishAudioModelPage(
    val total: Int = 0,
    val items: List<FishAudioModel> = emptyList(),
    @SerialName("has_more")
    val hasMore: Boolean? = null
)

@Serializable
data class FishAudioModel(
    @SerialName("_id")
    val id: String,
    val title: String,
    val tags: List<String> = emptyList(),
    val author: FishAudioAuthor? = null,
    @SerialName("cover_image")
    val coverImage: String = "",
    val samples: List<FishAudioSample> = emptyList(),
    val languages: List<String> = emptyList(),
    val visibility: String? = null,
    val state: String? = null,
    val type: String? = null,
    @SerialName("task_count")
    val taskCount: Int = 0,
    @SerialName("created_at")
    val createdAt: String? = null
) {
    fun toBinding(): FishAudioVoiceBinding {
        val sample = samples.firstOrNull { it.previewUrl.isNotBlank() }
        return FishAudioVoiceBinding(
            referenceId = id,
            title = title,
            authorId = author?.id,
            authorName = author?.nickname,
            coverImage = coverImage.takeIf(String::isNotBlank),
            sampleAudio = sample?.previewUrl,
            sampleText = sample?.text?.takeIf(String::isNotBlank),
            visibility = visibility,
            languages = languages,
            tags = tags
        )
    }
}

@Serializable
data class FishAudioAuthor(
    @SerialName("_id")
    val id: String? = null,
    val nickname: String? = null,
    val avatar: String? = null
)

@Serializable
data class FishAudioSample(
    val title: String = "",
    val text: String = "",
    val audio: String = "",
    @SerialName("audio_url")
    val audioUrl: String = ""
) {
    val previewUrl: String
        get() = audio.takeIf(String::isNotBlank) ?: audioUrl
}

data class FishAudioStoredAudio(
    val path: String,
    val durationMs: Long,
    val byteLength: Long
)

sealed interface FishAudioDownloadProgress {
    data class Downloading(val bytesReceived: Long, val contentLength: Long?) : FishAudioDownloadProgress
    data class Complete(val audio: FishAudioStoredAudio) : FishAudioDownloadProgress
}

class FishAudioApiException(
    val statusCode: Int?,
    message: String,
    cause: Throwable? = null,
    val retryAfterMillis: Long? = null
) : IllegalStateException(message, cause)

object FishAudioTtsModels {
    const val S1 = "s1"
    const val S2_PRO = "s2-pro"
    const val S2_1_PRO = "s2.1-pro"
    const val S2_1_PRO_FREE = "s2.1-pro-free"
    const val S3_PRO = "s3-pro"
    const val S3_PRO_FREE = "s3-pro-free"
    const val DRAMA_3 = "drama-3"

    val supported = listOf(S3_PRO_FREE, S3_PRO, DRAMA_3, S2_1_PRO, S2_PRO, S1, S2_1_PRO_FREE)
    private val s1Cutoff = java.time.LocalDate.of(2027, 1, 1)

    val selectable: List<String>
        get() = if (java.time.LocalDate.now(java.time.ZoneOffset.UTC).isBefore(s1Cutoff)) supported
            else supported.filter { it != S1 }

    /** Never let an absent/unknown header reach Fish's paid server default. No persistence rewrite. */
    fun requestModel(id: String, today: java.time.LocalDate = java.time.LocalDate.now(java.time.ZoneOffset.UTC)): String {
        require(id in supported) { "Fish Audio TTS 模型未选择或已失效，请在语音设置中重新选择；未发送语音请求。" }
        // The legacy API ID remains accepted, but its current price is not listed. Preserve free intent.
        val model = if (id == S2_1_PRO_FREE) S3_PRO_FREE else id
        require(model != S1 || today.isBefore(s1Cutoff)) {
            "Fish Audio S1 已退役，请明确选择 S3 免费档或付费档；未自动转用付费模型。"
        }
        return model
    }

    fun label(id: String): String = when (id) {
        S3_PRO_FREE -> "$id · 免费（公平使用限制）"
        S2_1_PRO_FREE -> "$id · 旧选择 → S3 免费档"
        S1 -> "$id · 付费 · 2026-12-31 退役"
        S3_PRO, DRAMA_3, S2_1_PRO, S2_PRO -> "$id · 付费"
        else -> id.ifBlank { "未选择" } + " · 未知，请重新选择"
    }

    fun selectionNotice(id: String): String = when (id) {
        S3_PRO_FREE -> "免费档受 Fish 官方公平使用限制；限制或失败时不会改用付费档。"
        S2_1_PRO_FREE -> "旧档仍被 API 接受，但当前价格表未列价。为保留免费意图，新合成使用 s3-pro-free；保存值、音色与历史音频不改。"
        S1 -> "S1 将于 2026-12-31 退役。2027-01-01 UTC 起本应用阻止旧 S1 请求，请重新选择；不自动转到 S3。已有音频不受影响。"
        S3_PRO, DRAMA_3, S2_1_PRO, S2_PRO -> "当前选择是付费档，按 Fish 官方当期价格计费；不会因其他档失败而自动选择此档。"
        else -> "未知或空模型不会发送请求，以免触发 Fish 的付费默认档。请明确重新选择。"
    }
}
