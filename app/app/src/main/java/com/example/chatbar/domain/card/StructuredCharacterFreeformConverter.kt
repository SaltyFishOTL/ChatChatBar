package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.CharacterEditMode
import com.example.chatbar.data.local.entity.CharacterInfo

data class StructuredToFreeformTransition(
    val targetMode: CharacterEditMode,
    val freeformCharacterText: String
)

object StructuredCharacterFreeformConverter {
    fun createTransition(
        characters: List<CharacterInfo>,
        mergeCharacterInfo: Boolean = false
    ): StructuredToFreeformTransition? =
        convert(characters, mergeCharacterInfo).takeIf { it.isNotBlank() }?.let {
            StructuredToFreeformTransition(
                targetMode = CharacterEditMode.FREEFORM,
                freeformCharacterText = it
            )
        }

    fun convert(characters: List<CharacterInfo>, mergeCharacterInfo: Boolean = false): String =
        characters.mapNotNull { convertCharacter(it, mergeCharacterInfo) }.joinToString("\n\n")

    fun hasConvertibleContent(characters: List<CharacterInfo>, mergeCharacterInfo: Boolean = false): Boolean =
        createTransition(characters, mergeCharacterInfo) != null

    private fun convertCharacter(character: CharacterInfo, mergeCharacterInfo: Boolean): String? {
        val sections = buildList {
            addSection("角色名称", character.name)
            if (mergeCharacterInfo) {
                addSection("角色信息", character.unifiedInfo)
            } else {
                CharacterUnifiedInfoPolicy.sections(character).forEach { (title, value) ->
                    addSection(title, value)
                }
            }
        }
        return sections.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    private fun MutableList<String>.addSection(title: String, value: String) {
        value.trim().takeIf { it.isNotEmpty() }?.let {
            add("【$title】\n$it")
        }
    }
}
