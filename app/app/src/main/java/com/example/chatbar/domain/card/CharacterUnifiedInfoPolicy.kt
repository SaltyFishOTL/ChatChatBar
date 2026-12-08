package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.CharacterInfo

object CharacterUnifiedInfoPolicy {
    fun sections(character: CharacterInfo): List<Pair<String, String>> = with(character) {
        listOf(
            "简介" to profile,
            "外貌" to appearance,
            "服装" to clothing,
            "能力" to abilities,
            "习惯与爱好" to habits,
            "背景经历" to background,
            "人际关系" to relationships,
            "语气与口癖" to speakingStyle
        )
    }

    fun composeFromSections(character: CharacterInfo): String =
        sections(character).mapNotNull { (label, value) ->
            value.trim().takeIf(String::isNotBlank)?.let { "【$label】\n$it" }
        }.joinToString("\n\n")

    fun seed(character: CharacterInfo): CharacterInfo = if (character.unifiedInfo.isBlank()) {
        character.copy(unifiedInfo = composeFromSections(character))
    } else {
        character
    }

    fun append(existing: String, addition: String): String =
        when {
            addition.isBlank() -> existing
            existing.isBlank() -> addition
            else -> existing + "\n\n" + addition
        }

    // Existing AI input schemas carry the active prose through their profile field.
    internal fun forSectionBasedAi(character: CharacterInfo): CharacterInfo = character.copy(
        profile = character.unifiedInfo,
        appearance = "",
        clothing = "",
        abilities = "",
        habits = "",
        background = "",
        relationships = "",
        speakingStyle = ""
    )
}
