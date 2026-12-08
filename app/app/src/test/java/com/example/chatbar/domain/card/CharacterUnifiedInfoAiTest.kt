package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.data.local.entity.FishAudioVoiceBinding
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.search.buildCharacterReferenceDocumentQuery
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class CharacterUnifiedInfoAiTest {
    private val person = CharacterInfo(
        "existing", "甲", profile = "旧分项保留", appearanceImage = "portrait.png",
        fishAudioVoice = FishAudioVoiceBinding("voice", "音色"), unifiedInfo = "现有的合并正文"
    )
    private val card = CharacterCard.create("合并卡", characters = listOf(person)).copy(mergeCharacterInfo = true)

    @Test fun autoFillWritesCombinedInformationOnlyWhereBlankAndPopulatesNewPeople() {
        val blank = person.copy(id = "blank", name = "乙", unifiedInfo = "")
        val current = card.copy(characters = listOf(person, blank))
        val draft = CharacterAutoFillDraft(characters = listOf(
            CharacterAutoFillCharacterDraft(targetIndex = 0, name = "甲", profile = "不得改写"),
            CharacterAutoFillCharacterDraft(targetIndex = 1, name = "乙", appearance = "银发", clothing = "制服"),
            CharacterAutoFillCharacterDraft(name = "丙", habits = "书法")
        ))
        val result = CharacterAutoFillService.mergeInto(current, draft) { "added" }.characters
        assertEquals(person, result[0])
        assertEquals(blank.copy(unifiedInfo = "【外貌】\n银发\n\n【服装】\n制服"), result[1])
        assertEquals("【习惯与爱好】\n书法", result[2].unifiedInfo)
    }

    @Test fun rewriteKeepsCombinedInfoOnUnchangedPatchAndAppliesNewSections() {
        val unchanged = CharacterRewriteDraft(characters = listOf(
            CharacterRewriteCharacterDraft(id = person.id, profile = person.unifiedInfo, imagePrompt = "new_tag")
        ))
        val preserved = CharacterRewriteService.mergeInto(card, CharacterRewriteService.materializeDraft(card, unchanged))
        assertEquals(person.copy(imagePrompt = "new_tag"), preserved.characters.single())
        val changed = CharacterRewriteDraft(characters = listOf(
            CharacterRewriteCharacterDraft(id = person.id, appearance = "金眼"),
            CharacterRewriteCharacterDraft(name = "新增", speakingStyle = "少言")
        ))
        val rewritten = CharacterRewriteService.mergeInto(card, CharacterRewriteService.materializeDraft(card, changed)) { "added" }
        assertEquals(person.copy(unifiedInfo = "现有的合并正文\n\n【外貌】\n金眼"), rewritten.characters.first())
        assertEquals("【语气与口癖】\n少言", rewritten.characters.last().unifiedInfo)
        val replacement = CharacterRewriteDraft(characters = listOf(
            CharacterRewriteCharacterDraft(id = person.id, profile = "改写正文", abilities = "新能力")
        ))
        val rewrittenText = CharacterRewriteService.mergeInto(card, replacement).characters.single().unifiedInfo
        assertEquals("【简介】\n改写正文\n\n【能力】\n新能力", rewrittenText)
    }

    @Test fun aiAndDocumentInputUseActiveContentWithoutAddingFieldsToTheAiProtocols() {
        val combinedPayloads = listOf(
            CharacterAutoFillService.buildPromptPayload("测试", card),
            CharacterRewriteService.buildPromptPayload("测试", card),
            PromptTemplates.characterResearchSummary(card),
            PromptTemplates.novelAiImagePromptCharacterCard(card),
            buildCharacterReferenceDocumentQuery("测试", card)
        )
        combinedPayloads.forEach { payload ->
            assertTrue(payload.contains(person.unifiedInfo))
            assertFalse(payload.contains(person.profile))
        }
        combinedPayloads.take(2).forEach { assertFalse(it.contains("\"unifiedInfo\"")) }
        val split = card.copy(mergeCharacterInfo = false)
        assertTrue(CharacterRewriteService.buildPromptPayload("测试", split).contains(person.profile))
        assertFalse(CharacterRewriteService.buildPromptPayload("测试", split).contains(person.unifiedInfo))
    }

    @Test fun autoFillTargetsTheActiveBlankBodyEvenWhenAllHiddenSectionsAreFilled() {
        val splitPerson = person.copy(
            appearance = "外貌", clothing = "服装", abilities = "能力", habits = "习惯",
            background = "背景", relationships = "关系", speakingStyle = "口癖", imagePrompt = "tag"
        )
        fun targetFields(character: CharacterInfo): List<String> {
            val payload = CharacterAutoFillService.buildPromptPayload("填充", card.copy(characters = listOf(character)))
            val targets = Json.parseToJsonElement(payload).jsonObject.getValue("fillTargets").jsonObject
                .getValue("characters").jsonArray
            return targets.flatMap { target ->
                target.jsonObject.getValue("fields").jsonArray.map { it.jsonPrimitive.content }
            }
        }
        assertTrue(targetFields(splitPerson).isEmpty())
        assertEquals(8, targetFields(splitPerson.copy(unifiedInfo = "")).size)
    }
}
