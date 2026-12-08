package com.example.chatbar.domain.image

import com.example.chatbar.domain.chat.ChatApiMessage
import com.example.chatbar.domain.prompt.AiTaskStage
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.prompt.rethrowIfAiTaskTerminalFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One design owns one repair budget. Appearance is never exposed to the scene writer. */
internal class MomentPlayerImageDesign(
    private val json: Json,
    private val parse: (String) -> DesignedImagePrompt?,
    private val processDesign: (DesignedImagePrompt) -> NovelAiPromptPostProcessResult,
    private val request: suspend (AiTaskStage, List<ChatApiMessage>, String) -> String,
) {
    private var repaired = false

    suspend fun complete(raw: String, context: String, identity: PlayerImageIdentity): NovelAiPromptPostProcessResult {
        val original = objectOrNull(raw)
        val slots = original?.get("characters") as? JsonArray
        require(slots == null || slots.size <= NOVEL_AI_MAX_CHARACTER_PROMPTS) {
            "场景人物超过生图上限，请缩小场景后重试。"
        }
        val initial = parse(raw)
        val failure = if (initial == null) "生图设计 JSON 无法解析" else runCatching {
            PlayerImageIdentityPolicy.validateDesign(initial, identity, NOVEL_AI_MAX_CHARACTER_PROMPTS)
        }.exceptionOrNull()?.message
        val designed = if (failure == null) checkNotNull(initial) else {
            val response = repair(listOf(
                ChatApiMessage.text("system", PromptTemplates.momentPlayerIdentityRepairSystem(identity.playerName,
                    identity.playerCharacterName, identity.characters)),
                ChatApiMessage.text("user", PromptTemplates.momentPlayerIdentityRepairInput(context, raw, failure)),
            ))
            val result = parse(response) ?: error("朋友圈生图设计修复后仍无法解析；请重试设计。")
            PlayerImageIdentityPolicy.validateDesign(result, identity, NOVEL_AI_MAX_CHARACTER_PROMPTS)
            original?.let { original ->
                // Missing source IDs do not make an explicit presence decision unknown.
                val presence = (original["playerInScene"] as? JsonPrimitive)
                    ?.takeUnless { it.isString }?.booleanOrNull
                require(presence == null || result.playerInScene == presence) {
                    "身份修正改动了已明确的玩家出场决定，未发送图片请求；请重新设计。"
                }
                PlayerImageIdentityPolicy.validateRepair(original, result, identity)
            }
            result
        }
        if (designed.playerInScene != true) return processDesign(designed)
        require(identity.positivePrompt.isNotBlank()) {
            "玩家已出场但没有可用外貌：请填写专用 Prompt，或重新选择当前卡内有外貌 Prompt 的人物。"
        }
        val player = designed.characters.single { it.sourceId == PlayerImageIdentityPolicy.PLAYER }
        val input = PromptTemplates.momentPlayerCaptionInput(context, designed.effectiveBaseCaption,
            player.effectiveCaption, identity.positivePrompt, identity.negativePrompt)
        val system = PromptTemplates.MOMENT_PLAYER_CAPTION_SYSTEM
        val first = request(AiTaskStage.GENERATE, listOf(ChatApiMessage.text("system", system),
            ChatApiMessage.text("user", input)), "朋友圈玩家人物 Prompt")
        return captionDesignOrNull(first, designed, identity.negativePrompt) ?: captionDesignOrNull(repair(listOf(
            ChatApiMessage.text("system", system),
            ChatApiMessage.text("user", PromptTemplates.momentPlayerCaptionRepairInput(input, first)),
        )), designed, identity.negativePrompt) ?: error("朋友圈玩家人物 Prompt 修复后仍无法解析或包含固定负面词；请重试设计。")
    }

    private suspend fun repair(messages: List<ChatApiMessage>): String {
        check(!repaired) { "朋友圈生图设计已用过一次修复，仍不明确；请重试设计。" }
        repaired = true
        return request(AiTaskStage.REPAIR, messages, "朋友圈生图 Prompt 修复")
    }

    private fun objectOrNull(raw: String): JsonObject? = try {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) null else json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonObject
    } catch (error: Exception) {
        error.rethrowIfAiTaskTerminalFailure()
        null
    }

    private fun captionDesignOrNull(
        raw: String, designed: DesignedImagePrompt, negativePrompt: String
    ): NovelAiPromptPostProcessResult? {
        val caption = (objectOrNull(raw)?.get("playerCaption") as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.trim()?.takeIf(String::isNotBlank) ?: return null
        // Only this model-owned player field may change. Run the actual postprocessor once;
        // validation, caller output and debug rewrites all use this same result object.
        val processed = processDesign(designed.copy(characters = designed.characters.map { character ->
            if (character.sourceId == PlayerImageIdentityPolicy.PLAYER) character.copy(caption = caption,
                adjustment = "") else character
        }))
        if (negativePrompt.isBlank()) return processed
        // Fixed negative text is injected unchanged; positive rewrite rules must not alter
        // its comparison terms (or create restrictions absent from the actual request).
        // This checks only the returned player field, never filters NPCs or mutates saved words.
        val positive = comparisonText(processed.prompt.characters.single {
            it.sourceId == PlayerImageIdentityPolicy.PLAYER
        }.effectiveCaption)
        val forbidden = negativePrompt.replace('，', ',').split(',', '\n', '\r')
            .map(::comparisonText).filter(String::isNotBlank)
        if (forbidden.any { word ->
            Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])").containsMatchIn(positive)
        }) return null
        return processed
    }

    private fun comparisonText(value: String): String = value
        .replace(Regex("""\(([^()]+):[+-]?(?:\d+(?:\.\d*)?|\.\d+)\)""")) { it.groupValues[1] }
        .replace(Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)::"""), "")
        .replace("::", "")
        .replace(Regex("""[{}\[\]]"""), "")
        .normalizeTagLookupKey()
}
