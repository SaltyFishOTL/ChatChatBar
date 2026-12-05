package com.example.chatbar.domain.image

import com.example.chatbar.data.local.entity.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PlayerImageRequestTest {
    private val person = CharacterInfo("bound", "same name", imagePrompt = "green_eyes")
    private val other = CharacterInfo("other", "same name", imagePrompt = "brown_hair")
    private val card = CharacterCard("card", "fixture", characters = listOf(person, other), defaultImagePrompt = "fixture_style", createdAt = 1, updatedAt = 1)
    private val profile = PlayerImageProfile(character = PlayerCharacterReference("card", "bound"),
        positivePrompt = "silver_hair, blue_eyes", negativePrompt = "red_eyes")
    private fun identity(p: PlayerImageProfile = profile) = PlayerImageIdentityPolicy.resolve(p, card, "traveler")!!
    private fun designed(player: Boolean = true) = DesignedImagePrompt(baseCaption = "outdoors", playerInScene = player,
        characters = if (player) listOf(
            DesignedCharacterPrompt("brown_hair, standing", sourceId = "character:other"),
            DesignedCharacterPrompt("walking", sourceId = "player"),
        ) else listOf(DesignedCharacterPrompt("brown_hair, standing", sourceId = "character:other")))
    private fun request(designed: DesignedImagePrompt, model: NovelAiImageModel = NovelAiImageModel.V4_5_FULL,
                        p: PlayerImageProfile = profile): JsonObject {
        val adjusted = PlayerImageIdentityPolicy.apply(designed, identity(p), NOVEL_AI_MAX_CHARACTER_PROMPTS)
        val plan = NovelAiPromptDesigner.convert(card, adjusted)
        return Json.parseToJsonElement(NovelAiImageService().buildRequestBody(plan,
            NovelAiImageSizePreset.PORTRAIT.imageSize, NovelAiGenerationSettings.legacy(seed = 1, model = model))).jsonObject
    }
    private fun captions(request: JsonObject, key: String): List<String> = request.getValue("parameters").jsonObject
        .getValue(key).jsonObject.getValue("caption").jsonObject.getValue("char_captions").jsonArray
        .map { it.jsonObject.getValue("char_caption").jsonPrimitive.content }

    @Test fun realWireContainsFixedPlayerWordsOnlyInCorrectSlotForBothModels() {
        for (model in NovelAiImageModel.entries) {
            val wire = request(designed(), model)
            val positive = captions(wire, "v4_prompt")
            assertEquals("brown_hair, standing", positive[0])
            assertEquals("silver_hair, blue_eyes, walking", positive[1])
            assertFalse(wire.getValue("input").jsonPrimitive.content.contains("silver_hair"))
            assertEquals(listOf("", "red_eyes"), captions(wire, "v4_negative_prompt"))
            assertFalse(wire.toString().contains("sourceId"))
        }
    }

    @Test fun absentPlayerAddsNeitherWordsNorExtraPersonEvenWithMissingBoundSource() {
        for (p in listOf(profile, profile.copy(character = PlayerCharacterReference("deleted", "bound"), positivePrompt = ""))) {
            val wire = request(designed(false), p = p)
            assertEquals(listOf("brown_hair, standing"), captions(wire, "v4_prompt"))
            assertFalse(wire.toString().contains("silver_hair"))
            assertFalse(wire.toString().contains("red_eyes"))
        }
    }

    @Test fun bindingAndHandwrittenPromptAreIndependentlyUsableAndDoNotChangeCard() {
        val bound = request(designed(), p = profile.copy(positivePrompt = ""))
        assertEquals("green_eyes, walking", captions(bound, "v4_prompt")[1])
        val direct = request(designed(), p = profile.copy(character = null))
        assertEquals("silver_hair, blue_eyes, walking", captions(direct, "v4_prompt")[1])
        assertEquals("green_eyes", card.characters[0].imagePrompt)
    }

    @Test fun invalidDesignProtocolsFailBeforeAnyImageRequestCanBeConstructed() {
        val good = designed()
        val invalid = listOf(good.copy(playerInScene = null), good.copy(playerInScene = false),
            good.copy(characters = good.characters.take(1)),
            good.copy(characters = good.characters + good.characters.last()),
            good.copy(characters = listOf(DesignedCharacterPrompt("walking"))),
            good.copy(characters = listOf(DesignedCharacterPrompt("walking", sourceId = "character:unknown"))),
            good.copy(characters = List(7) { DesignedCharacterPrompt("standing", sourceId = "new") }))
        for (bad in invalid) assertThrows(IllegalArgumentException::class.java) { request(bad) }
        assertThrows(IllegalArgumentException::class.java) {
            request(good, p = profile.copy(positivePrompt = "", character = PlayerCharacterReference("deleted", "bound")))
        }
    }

    @Test fun reorderedSlotsKeepPlayerIdentityAndNegativeIndexTogether() {
        val reordered = designed().copy(characters = designed().characters.reversed())
        val wire = request(reordered)
        assertEquals("silver_hair, blue_eyes, walking", captions(wire, "v4_prompt")[0])
        assertEquals(listOf("red_eyes", ""), captions(wire, "v4_negative_prompt"))
    }

    @Test fun mediumKeepsPlayerPositiveWhileHonoringModelRequiredNegativeProtocol() {
        val plan = NovelAiPromptDesigner.convert(card, PlayerImageIdentityPolicy.apply(designed(), identity(), 6))
        val settings = NovelAiGenerationSettings.legacy(seed = 1, model = NovelAiImageModel.V5_FULL)
            .copy(effort = NovelAiEffort.MEDIUM)
        val wire = Json.parseToJsonElement(NovelAiImageService().buildRequestBody(plan,
            NovelAiImageSizePreset.PORTRAIT.imageSize, settings)).jsonObject
        assertTrue(captions(wire, "v4_prompt")[1].contains("silver_hair"))
        assertEquals(listOf("", ""), captions(wire, "v4_negative_prompt"))
        assertEquals("red_eyes", plan.characterCaptions[1].negativePrompt)
    }

    @Test fun historyReplayKeepsSavedPromptRatherThanCurrentProfile() {
        val plan = NovelAiPromptDesigner.convert(card, PlayerImageIdentityPolicy.apply(designed(), identity(), 6))
        val draft = plan.toRegenerationDraft()
        val replay = draft.toPromptPlan()
        assertEquals(plan.characterCaptions, replay.characterCaptions)
        assertEquals("silver_hair, blue_eyes, walking", replay.characterCaptions[1].prompt)
        val edited = draft.copy(characterPrompts = draft.characterPrompts.map { it.copy(prompt = "user edited") }).toPromptPlan()
        assertEquals(listOf("user edited", "user edited"), edited.characterCaptions.map { it.prompt })
    }

    @Test fun decodedDesignAndRealPostprocessingKeepIdentityWhileRejectingModelNegativeOverrides() {
        val raw = """{"baseCaption":"outdoors","playerInScene":true,"characters":[
            {"caption":"standing","sourceId":"character:other","negativePrompt":"model_negative"},
            {"caption":"walking","sourceId":"player","negativePrompt":"model_negative"}]}"""
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<DesignedImagePrompt>(raw)
        val processed = NovelAiPromptPostProcessor(emptyList()).process(decoded).prompt
        val wire = request(processed)
        assertEquals("silver_hair, blue_eyes, walking", captions(wire, "v4_prompt")[1])
        assertEquals(listOf("", "red_eyes"), captions(wire, "v4_negative_prompt"))
        assertFalse(wire.toString().contains("model_negative"))
    }
}
