package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.*

object PlayerConfigurationPolicy {
    fun person(reference: PlayerCharacterReference?, card: CharacterCard?): CharacterInfo? =
        reference?.takeIf { it.characterCardId == card?.id }
            ?.let { ref -> card?.characters?.singleOrNull { it.id == ref.characterId } }

    fun avatar(session: ChatSession?, global: PlayerSetting, card: CharacterCard?): String? {
        val selected = session?.playerAvatar ?: global.playerAvatar ?: return null
        return when (selected.source) {
            PlayerAvatarSource.IMAGE -> selected.imagePath?.takeIf(String::isNotBlank)
            PlayerAvatarSource.CHARACTER -> person(selected.character, card)?.appearanceImage?.takeIf(String::isNotBlank)
            PlayerAvatarSource.NONE -> null
        }
    }

    fun imageProfile(session: ChatSession?, global: PlayerSetting): PlayerImageProfile? =
        (session?.playerImageProfile ?: global.playerImageProfile)?.takeIf { it.enabled }
}
