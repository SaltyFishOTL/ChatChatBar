package com.example.chatbar.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroAndHistoryThinkingStripTest {
    @Test
    fun `renderStable produces deterministic macro output across calls and strips comment or trim macros`() {
        val template = "{{// hidden comment}}\n今天天气{{random::晴朗::多云::微雨}}，骰子{{roll:2d6+1}}，时间{{time}} {{date}} {{trim}}"
        val first = PlaceholderRenderer.renderStable(
            text = template,
            playerName = "林岚",
            botName = "白露",
            stableSeed = 123456L,
            stableTimestampMillis = 1_700_000_000_000L
        )
        val second = PlaceholderRenderer.renderStable(
            text = template,
            playerName = "林岚",
            botName = "白露",
            stableSeed = 123456L,
            stableTimestampMillis = 1_700_000_000_000L
        )
        assertEquals(first, second)
        assertFalse(first.contains("hidden comment"))
        assertFalse(first.contains("{{trim}}"))
        assertFalse(first.contains("{{random"))
        assertFalse(first.contains("{{roll"))
        assertFalse(first.contains("{{time}}"))
        assertFalse(first.contains("{{date}}"))
    }

    @Test
    fun `stripHistoryThinkingBlocks removes inline thinking tags while keeping fenced code and fallback`() {
        val mixed = "<think>内部推演</think>\n<think_nya~>猫猫思考</think_nya~>\n\n角色推开了门。\n```xml\n<think>示例代码保留</think>\n```"
        val stripped = ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(mixed)
        assertFalse(stripped.contains("内部推演"))
        assertFalse(stripped.contains("猫猫思考"))
        assertTrue(stripped.contains("角色推开了门。"))
        assertTrue(stripped.contains("<think>示例代码保留</think>"))

        val onlyThinking = "<think>只有思考</think>"
        assertEquals(onlyThinking, ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(onlyThinking))
    }
}
