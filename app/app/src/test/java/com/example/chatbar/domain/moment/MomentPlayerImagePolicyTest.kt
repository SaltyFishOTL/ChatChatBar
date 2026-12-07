package com.example.chatbar.domain.moment

import com.example.chatbar.data.local.entity.*
import org.junit.Assert.*
import org.junit.Test

class MomentPlayerImagePolicyTest {
    private val card = CharacterCard("card", "Synthetic", characters = listOf(
        CharacterInfo("bound", "Player", imagePrompt = "green_eyes")), createdAt = 1, updatedAt = 1)
    private val global = PlayerSetting(playerName = "Global player", playerImageProfile =
        PlayerImageProfile(positivePrompt = "silver_hair", negativePrompt = "red_eyes"))
    private fun session(cardId: String = card.id, profile: PlayerImageProfile? = null) =
        ChatSession("source", cardId, "Synthetic", createdAt = 1, updatedAt = 1,
            playerName = "Session player", playerImageProfile = profile)

    @Test fun globalInheritanceAndDirectSessionOverrideAreSeparateSnapshots() {
        val inherited = MomentPlayerImagePolicy.resolve(card, session(), global)!!
        assertEquals("silver_hair", inherited.positivePrompt)
        assertEquals("Session player", inherited.playerName)
        val own = MomentPlayerImagePolicy.resolve(card, session(profile =
            PlayerImageProfile(positivePrompt = "blue_hair")), global)!!
        assertEquals("blue_hair", own.positivePrompt)
        assertEquals("silver_hair", global.playerImageProfile!!.positivePrompt)
    }

    @Test fun explicitDisabledSuspendsInheritanceAndNoProfileKeepsLegacyFlow() {
        assertNull(MomentPlayerImagePolicy.resolve(card, session(profile = PlayerImageProfile(enabled = false)), global))
        assertNull(MomentPlayerImagePolicy.resolve(card, session(), PlayerSetting()))
    }

    @Test fun absentOrWrongCardSourceUsesGlobalAndNeverForeignOverrides() {
        for (source in listOf(null, session("other-card", PlayerImageProfile(positivePrompt = "FOREIGN_WORDS")))) {
            val identity = MomentPlayerImagePolicy.resolve(card, source, global)!!
            assertEquals("silver_hair", identity.positivePrompt)
            assertEquals("Global player", identity.playerName)
            assertNull(MomentPlayerImagePolicy.sourceSession(card, source))
        }
    }

    @Test fun bindingIsCardScopedAndDoesNotSilentlyFollowNamesOrOtherCards() {
        val bound = PlayerImageProfile(character = PlayerCharacterReference(card.id, "bound"))
        assertEquals("green_eyes", MomentPlayerImagePolicy.resolve(card, session(profile = bound), global)!!.positivePrompt)
        val stale = bound.copy(character = PlayerCharacterReference("foreign", "bound"))
        val unresolved = MomentPlayerImagePolicy.resolve(card, session(profile = stale), global)!!
        assertEquals("", unresolved.positivePrompt)
        assertNull(unresolved.boundCharacterId)
        assertEquals("manual", MomentPlayerImagePolicy.resolve(card,
            session(profile = stale.copy(positivePrompt = "manual")), global)!!.positivePrompt)
        assertEquals("foreign", stale.character!!.characterCardId)
    }
}
