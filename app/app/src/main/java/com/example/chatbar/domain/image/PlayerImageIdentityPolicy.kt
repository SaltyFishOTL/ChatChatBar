package com.example.chatbar.domain.image

import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.PlayerImageProfile
import com.example.chatbar.domain.chat.PlayerConfigurationPolicy

data class PlayerImageIdentity(
    val positivePrompt: String,
    val negativePrompt: String,
    val boundCharacterId: String?,
    val playerName: String?,
    val playerCharacterName: String?,
    val characters: List<Pair<String, String>>,
)

object PlayerImageIdentityPolicy {
    const val PLAYER = "player"
    const val NEW_PERSON = "new"
    fun characterSource(id: String): String = "character:$id"

    fun resolve(profile: PlayerImageProfile?, card: CharacterCard, playerName: String?): PlayerImageIdentity? {
        if (profile == null || !profile.enabled) return null
        val person = PlayerConfigurationPolicy.person(profile.character, card)
        val positive = profile.positivePrompt.takeIf(String::isNotBlank) ?: person?.imagePrompt.orEmpty()
        return PlayerImageIdentity(positive.trim(), profile.negativePrompt.trim(), person?.id, playerName, person?.name,
            card.characters.filter { it.id != person?.id }.map { characterSource(it.id) to it.name })
    }

    /** Model-owned protocol only; unavailable configured appearance is not a model-format error. */
    fun validateDesign(designed: DesignedImagePrompt, identity: PlayerImageIdentity, maxCharacters: Int) {
        val playerVisible = requireNotNull(designed.playerInScene) {
            "生图设计未明确玩家是否出场，未发送图片请求；请重试设计。"
        }
        require(designed.characters.size <= maxCharacters) { "场景人物超过生图上限，请缩小场景后重试。" }
        val allowed = identity.characters.map { it.first }.toSet() + setOf(PLAYER, NEW_PERSON)
        require(designed.characters.all { it.sourceId in allowed }) {
            "生图设计的人物身份缺失或不属于当前人物目录，未发送图片请求。"
        }
        val known = designed.characters.mapNotNull { it.sourceId }.filter { it != NEW_PERSON }
        require(known.distinct().size == known.size) { "生图设计重复分配了同一人物身份，未发送图片请求。" }
        val playerCount = designed.characters.count { it.sourceId == PLAYER }
        require(playerCount == if (playerVisible) 1 else 0) {
            "生图设计的玩家出场标记和人物槽不一致，未发送图片请求。"
        }
    }

    /** After design/postprocessing, before style assembly and HTTP. No name-based guessing. */
    fun apply(designed: DesignedImagePrompt, identity: PlayerImageIdentity, maxCharacters: Int): DesignedImagePrompt {
        validateDesign(designed, identity, maxCharacters)
        require(designed.playerInScene != true || identity.positivePrompt.isNotBlank()) {
            "玩家已出场但没有可用外貌：请填写专用 Prompt，或重新选择当前卡内有外貌 Prompt 的人物。"
        }
        return designed.copy(characters = designed.characters.map { character ->
            if (character.sourceId != PLAYER) character else character.copy(
                caption = if (character.effectiveCaption.isBlank()) identity.positivePrompt else
                    "${identity.positivePrompt}, ${character.effectiveCaption.trim()}",
                adjustment = "",
                negativePrompt = identity.negativePrompt,
            )
        })
    }
}
