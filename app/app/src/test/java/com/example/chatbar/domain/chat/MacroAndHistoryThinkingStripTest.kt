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

    @Test
    fun `constant WorldBook macros keep stable prompt and cache key across different minutes`() {
        val engine = com.example.chatbar.domain.worldbook.WorldBookEngine()
        val entry = com.example.chatbar.data.local.entity.WorldBookEntry(
            id = "wb-const",
            name = "常驻",
            content = "当前日期 {{date}} {{time}}，天气 {{random::晴::雨}}，骰子 {{roll:1d100}}",
            constant = true
        )
        val activated = listOf(com.example.chatbar.domain.worldbook.WorldBookEngine.ActivatedEntry(entry, "b1", "Book"))
        val card = com.example.chatbar.data.local.entity.CharacterCard.create("白露").copy(basicSetting = "设定 {{random::甲::乙}}")
        val assembler = PromptAssembler()
        val seed = 987654321L
        val sessionCreatedAt = 1_700_000_000_000L

        fun buildCacheKey(): Pair<String, String> {
            val wbPrompt = engine.buildWorldBookPrompt(
                activated = activated,
                characterName = card.effectiveBotName,
                playerName = "林岚",
                stableSeed = seed,
                stableTimestampMillis = sessionCreatedAt
            )
            val layers = assembler.assembleCachePromptLayers(
                characterCard = card,
                playerName = "林岚",
                worldBookPrompt = wbPrompt,
                stableSeed = seed,
                stableTimestampMillis = sessionCreatedAt
            )
            val prefix = com.example.chatbar.ui.chat.buildCcbStablePrefixMessages(
                coreSystemPrompt = layers.coreSystemPrompt,
                stableContextSystemPrompt = layers.stableContextSystemPrompt,
                positionedRequirementsSystemPrompt = layers.replyConstraintsSystemPrompt,
                formatPromptPosition = com.example.chatbar.data.local.entity.FormatPromptPosition.START,
                settingReferenceSystemPrompt = layers.settingReferenceSystemPrompt,
                playerSystemPrompt = layers.playerSystemPrompt
            )
            return layers.settingReferenceSystemPrompt to PromptCacheKeyFactory.cacheKey(prefix)
        }

        val first = buildCacheKey()
        val second = buildCacheKey()
        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
        assertFalse(first.first.contains("{{time}}"))
        assertFalse(first.first.contains("{{roll"))
    }

    @Test
    fun `chat message rendering keeps dynamic macros literal so history and RAG stay consistent`() {
        val raw = "我今天 {{date}} 掷了 {{roll:1d100}} 给 {{char}}"
        val firstSend = PlaceholderRenderer.render(raw, "林岚", "白露")
        val msg = com.example.chatbar.data.local.entity.ChatMessage.create(
            sessionId = "s",
            role = com.example.chatbar.data.local.entity.MessageRole.USER,
            content = raw
        )
        val ragRendered = PlaceholderRenderer.renderMessage(msg, "林岚", "白露").displayContent
        assertEquals("我今天 {{date}} 掷了 {{roll:1d100}} 给 白露", firstSend)
        assertEquals(firstSend, ragRendered)
    }
}
