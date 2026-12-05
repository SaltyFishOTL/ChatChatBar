package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.image.PlayerImageIdentityPolicy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PlayerConfigurationPolicyTest {
    private val ref = PlayerCharacterReference("card", "person")
    private val person = CharacterInfo("person", "same name", imagePrompt = "green_eyes", appearanceImage = "bound.png")
    private val card = CharacterCard("card", "fixture", characters = listOf(person), createdAt = 1, updatedAt = 1)
    private val global = PlayerSetting(updatedAt = 1,
        playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, "global.png"),
        playerImageProfile = PlayerImageProfile(positivePrompt = "silver_hair"))
    private fun session() = ChatSession(id = "session", characterCardId = card.id, title = "fixture", createdAt = 1, updatedAt = 1)

    @Test fun oldPlayerJsonRetainsOrdinaryNameAndPersonaWithoutEnablingImages() {
        val loaded = Json.decodeFromString<PlayerSetting>("""{"playerName":"traveler","globalPersona":"ordinary persona","updatedAt":1}""")
        assertEquals("traveler", loaded.playerName)
        assertEquals("ordinary persona", loaded.globalPersona)
        assertNull(loaded.playerAvatar)
        assertNull(PlayerConfigurationPolicy.imageProfile(session(), loaded))
    }

    @Test fun explicitSessionDisableDoesNotAccidentallyInheritGlobalPrompt() {
        assertEquals(global.playerImageProfile, PlayerConfigurationPolicy.imageProfile(session(), global))
        assertNull(PlayerConfigurationPolicy.imageProfile(session().copy(playerImageProfile = PlayerImageProfile(enabled = false)), global))
        val own = PlayerImageProfile(positivePrompt = "blue_eyes", negativePrompt = "red_eyes")
        assertEquals(own, PlayerConfigurationPolicy.imageProfile(session().copy(playerImageProfile = own), global))
    }

    @Test fun avatarSourceNeverChangesImageProfileAndExplicitNoneDoesNotInherit() {
        assertEquals("global.png", PlayerConfigurationPolicy.avatar(session(), global, card))
        val linked = session().copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.CHARACTER, character = ref))
        assertEquals("bound.png", PlayerConfigurationPolicy.avatar(linked, global, card))
        assertEquals(global.playerImageProfile, PlayerConfigurationPolicy.imageProfile(linked, global))
        assertNull(PlayerConfigurationPolicy.avatar(session().copy(playerAvatar = PlayerAvatar()), global, card))
    }

    @Test fun renameUsesIdWhileDeleteCardSwapAndDuplicateIdsNeverBindByName() {
        assertEquals("renamed", PlayerConfigurationPolicy.person(ref, card.copy(characters = listOf(person.copy(name = "renamed"))))?.name)
        for (changed in listOf(card.copy(id = "other"), card.copy(characters = emptyList()),
            card.copy(characters = listOf(person.copy(id = "other"))), card.copy(characters = listOf(person, person)))) {
            assertNull(PlayerConfigurationPolicy.person(ref, changed))
        }
    }

    @Test fun directAppearanceOverridesBindingWithoutCombiningConflictingAppearance() {
        val profile = PlayerImageProfile(character = ref, positivePrompt = "blue_eyes", negativePrompt = "red_eyes")
        val direct = PlayerImageIdentityPolicy.resolve(profile, card, "traveler")!!
        assertEquals("blue_eyes", direct.positivePrompt)
        assertEquals("red_eyes", direct.negativePrompt)
        assertEquals("green_eyes", PlayerImageIdentityPolicy.resolve(profile.copy(positivePrompt = ""), card, "traveler")!!.positivePrompt)
        assertEquals("blue_eyes", PlayerImageIdentityPolicy.resolve(profile, card.copy(id = "other"), "traveler")!!.positivePrompt)
        assertEquals("green_eyes", person.imagePrompt)
    }

    @Test fun configurationAndInheritedVersusDisabledStatesRoundTripWithoutChangingText() {
        val selected = global.copy(playerName = "name", globalPersona = "keep exact\nordinary text",
            playerImageProfile = PlayerImageProfile(character = ref, positivePrompt = "  blue_eyes  "))
        assertEquals(selected, Json.decodeFromString<PlayerSetting>(Json.encodeToString(selected)))
        val s = session().copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.CHARACTER, "inactive.png", ref),
            playerImageProfile = selected.playerImageProfile)
        assertEquals(s, Json.decodeFromString<ChatSession>(Json.encodeToString(s)))
        val slot = SaveSlot(id = "slot", sessionId = "session", name = "fixture", playerAvatar = s.playerAvatar,
            playerImageProfile = s.playerImageProfile, playerSetting = "ordinary", createdAt = 1)
        assertEquals(slot, Json.decodeFromString<SaveSlot>(Json.encodeToString(slot)))
    }
}
