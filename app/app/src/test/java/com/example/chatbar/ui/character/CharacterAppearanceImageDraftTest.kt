package com.example.chatbar.ui.character

import com.example.chatbar.domain.card.CharacterAppearanceImageDraft
import com.example.chatbar.domain.card.CharacterAppearanceImageModelRoute
import org.junit.Assert.*
import org.junit.Test

class CharacterAppearanceImageDraftTest {
    private val route = CharacterAppearanceImageModelRoute("chat", "vision", true)

    @Test fun retryUsesSameSourceAndKeepsEditsThroughFailureAndCancellation() {
        val original = CharacterAppearanceImageUiState().start("person", "/inline/test-image.png")
        val edited = original.finish(CharacterAppearanceImageDraft("AI 外貌", "AI 服装"), route)
            .copy(appearanceText = "我的外貌", clothingText = "")
        val retry = edited.start("person", requireNotNull(edited.sourcePath))
        assertEquals(edited.sourcePath, retry.sourcePath)
        assertEquals(edited.result, retry.result)
        assertFalse(retry.canApply)
        for (finished in listOf(retry.fail("失败"), retry.fail("取消", cancelled = true))) {
            assertEquals(edited.sourcePath, finished.sourcePath)
            assertEquals(edited.result, finished.result)
            assertTrue(finished.canApply)
        }
        val success = retry.finish(CharacterAppearanceImageDraft("", "第二次识别"), route)
        assertEquals("", success.appearanceText)
        assertEquals("第二次识别", success.clothingText)
        assertTrue(success.canApply)
        val replacement = edited.start("person", "/inline/replacement.png")
        assertFalse(replacement.hasResult)
        assertEquals(CharacterAppearanceImageDraft(), replacement.result)
    }
}
