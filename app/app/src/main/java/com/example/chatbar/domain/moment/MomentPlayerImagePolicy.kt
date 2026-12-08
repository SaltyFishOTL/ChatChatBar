package com.example.chatbar.domain.moment

import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.domain.chat.PlayerConfigurationPolicy
import com.example.chatbar.domain.image.PlayerImageIdentity
import com.example.chatbar.domain.image.PlayerImageIdentityPolicy

/** A post/task's own session may override global settings, never the foreground chat. */
object MomentPlayerImagePolicy {
    fun sourceSession(card: CharacterCard, session: ChatSession?): ChatSession? =
        session?.takeIf { it.characterCardId == card.id }

    fun resolve(card: CharacterCard, session: ChatSession?, global: PlayerSetting): PlayerImageIdentity? {
        val source = sourceSession(card, session)
        val name = source?.playerName?.takeIf(String::isNotBlank)
            ?: global.playerName.takeIf(String::isNotBlank)
        return PlayerImageIdentityPolicy.resolve(PlayerConfigurationPolicy.imageProfile(source, global), card, name)
    }
}
