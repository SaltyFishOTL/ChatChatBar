package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterEditMode
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.domain.chat.PromptAssembler
import com.example.chatbar.domain.worldbook.WorldBookScanContext
import org.junit.Assert.*
import org.junit.Test

class CharacterUnifiedInfoPolicyTest {
    private val person = CharacterInfo(
        id = "p", name = "甲", profile = " 分项甲 ", appearance = "甲的外貌",
        clothing = "甲的服装", abilities = "甲的能力", habits = "甲的习惯", background = "甲的背景",
        relationships = "甲的关系", speakingStyle = "甲的口癖"
    )

    @Test fun sectionsAreSeededInOrderWithoutClearingOriginals() {
        val seeded = CharacterUnifiedInfoPolicy.seed(person.copy(clothing = "  "))
        assertEquals(
            listOf("【简介】", "【外貌】", "【能力】", "【习惯与爱好】", "【背景经历】", "【人际关系】", "【语气与口癖】"),
            seeded.unifiedInfo.split("\n\n").map { it.substringBefore('\n') }
        )
        assertEquals(person.copy(clothing = "  "), seeded.copy(unifiedInfo = ""))
        assertEquals(" 分项甲 ", seeded.profile)
        assertEquals(seeded.unifiedInfo, CharacterUnifiedInfoPolicy.seed(seeded.copy(profile = "后来编辑")).unifiedInfo)
        assertEquals("", CharacterUnifiedInfoPolicy.composeFromSections(CharacterInfo("blank", "")))
    }

    @Test fun editedRecognitionAppendsOnlyNonblankSectionsAndCopyFormatsThem() {
        val empty = CharacterAppearanceImageDraft()
        val appearance = CharacterAppearanceImageDraft(appearance = "改后的外貌", clothing = " ")
        val clothing = CharacterAppearanceImageDraft(clothing = "改后的服装")
        val both = appearance.copy(clothing = clothing.clothing)
        val prefix = "保留原文  "
        assertEquals("", empty.copyText())
        assertEquals("改后的外貌", appearance.copyText())
        assertEquals("改后的服装", clothing.copyText())
        assertEquals("外貌：改后的外貌\n\n服装：改后的服装", both.copyText())
        for ((candidate, appended) in listOf(
            appearance to "外貌：改后的外貌",
            clothing to "服装：改后的服装",
            both to both.copyText()
        )) {
            assertEquals(appended, candidate.applyTo(person, true).unifiedInfo)
            assertEquals("$prefix\n\n$appended", candidate.applyTo(person.copy(unifiedInfo = prefix), true).unifiedInfo)
        }
        assertEquals(person, empty.applyTo(person, false))
        assertEquals(person.copy(appearance = appearance.appearance), appearance.applyTo(person, false))
        assertEquals(person.copy(clothing = clothing.clothing), clothing.applyTo(person, false))
        assertEquals(person.copy(appearance = both.appearance, clothing = both.clothing), both.applyTo(person, false))
    }

    @Test fun promptAndWorldBookRenderOnlyActiveInformationAndResolvePlaceholders() {
        val combined = person.copy(unifiedInfo = "{{char}} 和 {{user}} 对暗号")
        val blank = CharacterInfo("blank", "仅分项隐藏角色", profile = "不发送的文本")
        val disabled = CharacterInfo("off", "未启用角色", unifiedInfo = "隐藏正文", enabled = false)
        val card = CharacterCard.create("店长", characters = listOf(combined, blank, disabled))
            .copy(mergeCharacterInfo = true, freeformCharacterText = "自由正文")
        val assembler = PromptAssembler()
        val prompt = assembler.assembleSystemPrompt(card, playerName = "玩家")
        assertTrue(prompt.contains("角色名称: 甲\n店长 和 玩家 对暗号"))
        assertFalse(prompt.contains("分项甲"))
        assertFalse(prompt.contains(blank.name))
        assertFalse(prompt.contains(disabled.unifiedInfo))
        assertFalse(prompt.contains("{{user}}"))
        val scan = WorldBookScanContext.fromCard(card, null, "玩家")
        assertTrue(scan.characterDescription.contains("店长 和 玩家 对暗号"))
        assertTrue(scan.characterPersonality.contains("店长 和 玩家 对暗号"))
        assertFalse(scan.characterDescription.contains("分项甲"))

        val splitCard = card.copy(mergeCharacterInfo = false)
        val splitPrompt = assembler.assembleSystemPrompt(splitCard, playerName = "玩家")
        assertTrue(splitPrompt.contains("简介: 分项甲"))
        assertFalse(splitPrompt.contains("对暗号"))
        val splitScan = WorldBookScanContext.fromCard(splitCard, null, "玩家")
        assertTrue(splitScan.characterDescription.contains("分项甲"))
        assertTrue(splitScan.characterPersonality.contains(person.speakingStyle))
        assertFalse(splitScan.characterPersonality.contains("对暗号"))
        val freeform = assembler.assembleSystemPrompt(card.copy(editMode = CharacterEditMode.FREEFORM))
        assertTrue(freeform.contains("自由正文"))
        assertFalse(freeform.contains("对暗号"))
    }

    @Test fun convertibleAndPlaceholderContentRespectBothRepresentations() {
        val unifiedOnly = CharacterInfo("only", "", unifiedInfo = "合并正文")
        assertTrue(StructuredCharacterFreeformConverter.hasConvertibleContent(listOf(unifiedOnly), true))
        assertFalse(StructuredCharacterFreeformConverter.hasConvertibleContent(listOf(unifiedOnly), false))
        assertFalse(CharacterPlaceholderPolicy.isEmpty(unifiedOnly))
        assertFalse(CharacterPlaceholderPolicy.isEmpty(PackagedCharacter(name = "", unifiedInfo = "合并正文")))
        assertTrue(CharacterPlaceholderPolicy.isEmpty(unifiedOnly.copy(unifiedInfo = "")))
        val both = person.copy(unifiedInfo = unifiedOnly.unifiedInfo)
        assertEquals(
            "【角色名称】\n甲\n\n【角色信息】\n合并正文",
            StructuredCharacterFreeformConverter.convert(listOf(both), true)
        )
        val split = StructuredCharacterFreeformConverter.convert(listOf(both), false)
        assertTrue(split.contains("分项甲"))
        assertFalse(split.contains(unifiedOnly.unifiedInfo))
    }

    @Test fun cardImportRoutesSelectedSectionsAndPreservesUnselectedData() {
        val source = person.copy(id = "source", unifiedInfo = "来源合并正文")
        val target = person.copy(unifiedInfo = "目标已有正文")
        val splitSelection = CharacterSectionSelection(source.id, setOf(CharacterTextSection.APPEARANCE))
        val unifiedSelection = CharacterSectionSelection(source.id, setOf(CharacterTextSection.UNIFIED_INFO))
        val appended = CharacterSectionImportPolicy.importIntoCharacterCard(
            listOf(target), listOf(source), listOf(splitSelection), mergeCharacterInfo = true
        ).characters.single()
        assertEquals("目标已有正文\n\n【外貌】\n甲的外貌", appended.unifiedInfo)
        val unified = CharacterSectionImportPolicy.importIntoCharacterCard(
            listOf(target), listOf(source), listOf(unifiedSelection), mergeCharacterInfo = true
        ).characters.single()
        assertEquals(target.copy(unifiedInfo = source.unifiedInfo), unified)
        val split = CharacterSectionImportPolicy.importIntoCharacterCard(
            listOf(target), listOf(source), listOf(unifiedSelection)
        ).characters.single()
        assertEquals(source.unifiedInfo, split.profile)
        assertEquals(target.appearance, split.appearance)
    }
}
