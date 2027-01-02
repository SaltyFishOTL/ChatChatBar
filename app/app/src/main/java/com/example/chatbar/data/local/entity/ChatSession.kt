package com.example.chatbar.data.local.entity

import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiImageModelResolution
import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Serializable
enum class MemoryUpdateStatus {
    IDLE,
    UPDATING,
    WAITING_FOR_NETWORK,
    ERROR,
    LIMIT_DECISION_REQUIRED,
    PAUSED
}

@Serializable
data class SourceTurnTombstone(
    val sourceTurnId: String,
    val sourceOrder: Long
)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class SessionCharacterParticipation(
    val cardId: String,
    val disabledPersonIds: Set<String> = emptySet(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val automaticallyPausedPersonIds: Set<String> = emptySet()
) {
    init { require(cardId.isNotBlank() && disabledPersonIds.all(String::isNotBlank) && automaticallyPausedPersonIds.all(String::isNotBlank)) }
}

/**
 * 聊天会话
 */
@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class ChatSession(
    val id: String,
    val characterCardId: String,
    val title: String,
    val displayTitleOverride: String? = null,
    val modelId: String? = null,
    /** 会话级思考模式临时覆盖：null=跟随模型，"on"=开启思考，"off"=关闭思考。 */
    val thinkingOverride: String? = null,
    val imageModelId: String? = null,
    /** null 表示跟随角色卡与全局 NovelAI 生图模型。 */
    val novelAiImageModel: NovelAiImageModel? = null,
    val novelAiNaturalLanguageMode: Boolean = false,
    val formatCardId: String? = null,
    @Serializable(with = ReplyLengthSerializer::class)
    val replyLength: Int = DEFAULT_REPLY_LENGTH_CHARS, // 正文目标字数
    val replyLanguage: String? = null,       // 回复语言
    val roleplayStyle: String? = null,       // 会话扮演风格覆盖
    val narrativeMode: ChatNarrativeMode = ChatNarrativeMode.FOCUS,
    val storyOutlineEnabled: Boolean = true,
    val storyOutline: StoryOutlineState? = null,
    val storyOutlineCoreTone: String = "",
    val supplementarySetting: String? = null, // 补充设定
    val playerName: String? = null,           // 玩家名称覆盖
    val playerSetting: String? = null,        // 个人设定覆盖
    val playerAvatar: PlayerAvatar? = null,
    val playerImageProfile: PlayerImageProfile? = null,
    val chatBackground: String? = null,
    val imagePromptPreference: String = "",
    val automaticImageGenerationEnabled: Boolean = false,
    /** null 表示跟随全局听书模式设置。 */
    val audiobookModeEnabled: Boolean? = null,
    /** null 表示语音直接使用气泡原文。 */
    val voiceLanguage: String? = null,
    val longTermMemoryEnabled: Boolean = true,
    val longTermMemory: String = "",
    val longTermMemoryUpdatedThroughMessageId: String? = null,
    val nextSourceTurnOrder: Long = 1,
    val sourceTurnTombstones: List<SourceTurnTombstone> = emptyList(),
    /** v2草稿兼容字段。 */
    val nextTimelineTurn: Long = 1,
    val timelineTombstones: Set<Long> = emptySet(),
    val memoryLimitChars: Int = DEFAULT_MEMORY_LIMIT_CHARS,
    val memoryStateRevision: Long = 0,
    /** v2草稿兼容指针；v4迁移成功后清空。 */
    val memoryHeadCommitId: String? = null,
    val memoryUpdateStatus: MemoryUpdateStatus = MemoryUpdateStatus.IDLE,
    val memoryUpdateError: String? = null,
    val memoryArchiveStatus: MemoryUpdateStatus = MemoryUpdateStatus.IDLE,
    val memoryArchiveError: String? = null,
    val memoryHeadStatus: MemoryUpdateStatus = MemoryUpdateStatus.IDLE,
    val memoryHeadError: String? = null,
    val longTermMemorySchemaVersion: Int = 1,
    val contextWindowSize: Int = 20,
    val extraWorldBookIds: List<String> = emptyList(),
    val isPinned: Boolean = false,
    val lastMessagePreview: String? = null,
    val lastMessageTime: Long? = null,
    val lastMessageRole: MessageRole? = null,
    val timedWorldInfo: Map<String, TimedEffectState> = emptyMap(),
    val createdAt: Long,
    val updatedAt: Long,
    @kotlinx.serialization.json.JsonNames("desktopCharacterParticipation")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val characterParticipation: List<SessionCharacterParticipation> = emptyList(),
    @kotlinx.serialization.json.JsonNames("desktopAutoPauseAbsentPeople")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val autoPauseAbsentPeople: Boolean = false
) {
    fun resolvedNovelAiImageModel(
        characterDefault: NovelAiImageModel?,
        globalDefault: NovelAiImageModel
    ): NovelAiImageModel = NovelAiImageModelResolution.resolve(
        explicitOverride = novelAiImageModel,
        characterDefault = characterDefault,
        globalDefault = globalDefault
    )

    companion object {
        @OptIn(ExperimentalUuidApi::class)
        fun create(
            characterCardId: String,
            title: String,
            modelId: String? = null,
            formatCardId: String? = null
        ): ChatSession {
            val now = System.currentTimeMillis()
            return ChatSession(
                id = Uuid.random().toString(),
                characterCardId = characterCardId,
                title = title,
                modelId = modelId,
                formatCardId = formatCardId,
                createdAt = now,
                updatedAt = now
            )
        }
    }
}
