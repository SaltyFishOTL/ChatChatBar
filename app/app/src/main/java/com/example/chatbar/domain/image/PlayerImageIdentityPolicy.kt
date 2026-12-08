package com.example.chatbar.domain.image

import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.PlayerImageProfile
import com.example.chatbar.domain.chat.PlayerConfigurationPolicy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull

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

    /** A format-only repair cannot silently redesign established scene/person choices. */
    fun validateRepair(original: JsonObject, repaired: DesignedImagePrompt, identity: PlayerImageIdentity) {
        val slots = original["characters"] as? JsonArray
        val sources = slots.orEmpty().map { (it as? JsonObject)?.string("sourceId") }
        val known = identity.characters.map { it.first }.toSet() + setOf(PLAYER, NEW_PERSON)
        val concreteSources = sources.filter { it != NEW_PERSON }
        val originalPlayerCount = sources.count { it == PLAYER }
        val presence = (original["playerInScene"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
        val clearPresence = presence?.takeUnless { visible ->
            // Missing/invalid identities are not evidence that an explicit player disappeared.
            // Only unambiguous legal identities can contradict the Boolean itself.
            if (visible) sources.isNotEmpty() && sources.all { it in known && it != PLAYER } &&
                concreteSources.distinct().size == concreteSources.size
            else originalPlayerCount == 1
        }
        require(clearPresence == null || repaired.playerInScene == clearPresence) {
            "身份修正改动了已明确的玩家出场决定，未发送图片请求；请重新设计。"
        }
        val scene = original.string("baseCaption")?.takeIf(String::isNotBlank)
            ?: original.string("scenePrompt")?.takeIf(String::isNotBlank)
        val size = original.string("sizePreset")
        require((scene == null || scene == repaired.effectiveBaseCaption) &&
            (size == null || NovelAiImageSizePreset.from(size) == NovelAiImageSizePreset.from(repaired.sizePreset)) &&
            (slots == null || slots.size == repaired.characters.size)) {
            "身份修正改动了原场景或人物数量，未发送图片请求；请重新设计。"
        }
        slots.orEmpty().forEachIndexed { index, element ->
            val before = element as? JsonObject ?: return@forEachIndexed
            val after = repaired.characters[index]
            val caption = before.string("caption")?.takeIf(String::isNotBlank)
                ?: before.string("adjustment")?.takeIf(String::isNotBlank)
            val center = before["center"] as? JsonObject
            val x = (center?.get("x") as? JsonPrimitive)?.floatOrNull
            val y = (center?.get("y") as? JsonPrimitive)?.floatOrNull
            require((caption == null || caption == after.effectiveCaption) &&
                (before["center"] != JsonNull || after.center == null) &&
                (x == null || !x.isFinite() || after.center?.x == x) &&
                (y == null || !y.isFinite() || after.center?.y == y)) {
                "身份修正改动了原人物槽，未发送图片请求；请重新设计。"
            }
            val source = before.string("sourceId")
            if (source in known && (source == NEW_PERSON || sources.count { it == source } == 1)) {
                require(after.sourceId == source) {
                    "身份修正改动了已明确的人物身份，未发送图片请求；请重新设计。"
                }
            }
        }
    }

    /** Capacity cannot be repaired while retaining the original ordered slots. */
    fun validateInitialCapacity(original: JsonObject, maxCharacters: Int) {
        val slots = original["characters"] as? JsonArray ?: return
        require(slots.size <= maxCharacters) { "场景人物超过生图上限，请缩小场景后重试。" }
    }

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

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
