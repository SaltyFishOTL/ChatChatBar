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
    fun `stripHistoryThinkingBlocks removes inline thinking tags while keeping fenced indented inline code and code blank lines`() {
        val mixed = "<think>内部推演</think>\n<think_nya~>猫猫思考</think_nya~>\n\n角色推开了门。\n```xml\n<think>示例代码保留</think>\n\n\n\n第二行空行保留\n```"
        val stripped = ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(mixed)
        assertFalse(stripped.contains("内部推演"))
        assertFalse(stripped.contains("猫猫思考"))
        assertTrue(stripped.contains("角色推开了门。"))
        assertTrue(stripped.contains("<think>示例代码保留</think>\n\n\n\n第二行空行保留"))

        // 4-space indented Markdown code and inline backtick code spans must remain untouched.
        val indentedAndInline = "示例\n\n    <think>示例内容</think>\n\n行内写法 `<think>行内示例</think>` 也不应消失。"
        assertEquals(indentedAndInline, ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(indentedAndInline))

        // Removing an outer thinking block must preserve 4-space indentation of a following indented code block.
        val leadingThenIndented = "<think>外层思考</think>\n\n    <think>缩进示例</think>"
        assertEquals("    <think>缩进示例</think>", ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(leadingThenIndented))

        val onlyThinking = "<think>只有思考</think>"
        assertEquals(onlyThinking, ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(onlyThinking))
    }

    @Test
    fun `stripHistoryThinkingBlocks protects format-card declared tags while stripping extra thinking blocks`() {
        val formatCard = "每轮回复请先在 <draft>保留草稿</draft> 中输出要点，再接剧情正文。"
        val protectedTags = ChatHistoryPromptPolicy.protectedThinkingTags(formatCard)
        assertEquals(setOf("draft"), protectedTags)

        val assistantHistory = "<think>模型额外思考</think>\n<draft>保留草稿</draft>\n林青推门而入。"
        val stripped = ChatHistoryPromptPolicy.stripHistoryThinkingBlocks(
            text = assistantHistory,
            protectedTags = protectedTags
        )
        assertFalse(stripped.contains("模型额外思考"))
        assertTrue(stripped.contains("<draft>保留草稿</draft>"))
        assertEquals("<draft>保留草稿</draft>\n林青推门而入。", stripped)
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

    @Test
    fun `recalled CHAT_MEMORY cards keep literal macros and comment tokens intact in final prompts`() {
        val assembler = PromptAssembler()
        val card = com.example.chatbar.data.local.entity.CharacterCard.create("白露")
        val memoryCard = com.example.chatbar.domain.rag.RetrievedKnowledgeCard(
            id = "mem-1",
            type = com.example.chatbar.data.local.entity.ChunkSourceType.CHAT_MEMORY,
            sourceId = "s-1",
            sourceLabel = "第 1 轮",
            content = "玩家原话：今天 {{date}} {{// 示例}} 交给 {{char}}"
        )
        val settingCard = com.example.chatbar.domain.rag.RetrievedKnowledgeCard(
            id = "doc-1",
            type = com.example.chatbar.data.local.entity.ChunkSourceType.DOCUMENT,
            sourceId = "d-1",
            sourceLabel = "城邦档案",
            content = "设定模板 {{// 注释应移除}} 日期={{date}}"
        )

        val layers = assembler.assembleCachePromptLayers(
            characterCard = card,
            playerName = "林岚",
            ragResults = listOf(settingCard, memoryCard),
            stableSeed = 42L,
            stableTimestampMillis = 1_700_000_000_000L
        )
        assertTrue(layers.memoryRagSystemPrompt.contains("今天 {{date}} {{// 示例}} 交给 白露"))
        assertTrue(layers.dynamicSystemPrompt.contains("今天 {{date}} {{// 示例}} 交给 白露"))
        assertFalse(layers.settingReferenceSystemPrompt.contains("注释应移除"))
        assertFalse(layers.settingReferenceSystemPrompt.contains("{{date}}"))

        val singlePrompt = assembler.assembleSystemPrompt(
            characterCard = card,
            playerName = "林岚",
            ragResults = listOf(settingCard, memoryCard)
        )
        assertTrue(singlePrompt.contains("今天 {{date}} {{// 示例}} 交给 白露"))
    }

    @Test
    fun `main request and format repair render identical format card rules for the same session`() {
        val assembler = PromptAssembler()
        val session = com.example.chatbar.data.local.entity.ChatSession.create(
            characterCardId = "card-1",
            title = "测试会话"
        ).copy(id = "session-macro-sync", createdAt = 1_700_000_000_000L)
        val formatRule = "必须使用风格：{{random::甲::乙::丙}}，参考日期 {{date}}，角色 {{char}}"
        val seed = stablePromptSeedForSession(session)

        val mainRendered = assembler.renderFormatCardForUserMessage(
            content = formatRule,
            playerName = "林岚",
            botName = "白露",
            worldBookOutlets = emptyMap(),
            stableSeed = seed,
            stableTimestampMillis = session.createdAt
        )
        val repairRendered = assembler.renderFormatCardForUserMessage(
            content = formatRule,
            playerName = "林岚",
            botName = "白露",
            worldBookOutlets = emptyMap(),
            stableSeed = stablePromptSeedForSession(session),
            stableTimestampMillis = session.createdAt
        )
        val repairRequest = MessageFormatRepairService.PreparedRequest("原回复", repairRendered, null)

        assertEquals(mainRendered, repairRendered)
        assertFalse(mainRendered.contains("{{random"))
        assertFalse(mainRendered.contains("{{date}}"))
        assertTrue(repairRequest.userPrompt.contains(mainRendered))
    }

    @Test
    fun `SaveSlot preserves thinkingOverride across JSON round-trip and omits null by default`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val slotWithOverride = com.example.chatbar.data.local.entity.SaveSlot.create("s1", "存档1")
            .copy(thinkingOverride = "on")
        val encoded = json.encodeToString(com.example.chatbar.data.local.entity.SaveSlot.serializer(), slotWithOverride)
        assertTrue(encoded.contains("\"thinkingOverride\":\"on\""))
        val decoded = json.decodeFromString(com.example.chatbar.data.local.entity.SaveSlot.serializer(), encoded)
        assertEquals("on", decoded.thinkingOverride)

        val defaultSlot = com.example.chatbar.data.local.entity.SaveSlot.create("s1", "存档2")
        val defaultEncoded = json.encodeToString(com.example.chatbar.data.local.entity.SaveSlot.serializer(), defaultSlot)
        assertFalse(defaultEncoded.contains("thinkingOverride"))
        val legacyDecoded = json.decodeFromString(com.example.chatbar.data.local.entity.SaveSlot.serializer(), defaultEncoded)
        assertEquals(null, legacyDecoded.thinkingOverride)

        // Setting-mapping check for schema v7 SaveSlot + legacy JSON without thinkingOverride.
        val activeSession = com.example.chatbar.data.local.entity.ChatSession.create("card-1", "会话")
            .copy(id = "s1", thinkingOverride = "on")
        val slotJsonWithOverride = json.encodeToString(
            com.example.chatbar.data.local.entity.SaveSlot.serializer(),
            com.example.chatbar.data.local.entity.SaveSlot.create("s1", "设置映射存档").copy(thinkingOverride = "off")
        )
        val restoredWithOverride = com.example.chatbar.ui.chat.applySaveSlotSessionSettings(
            session = activeSession,
            slot = json.decodeFromString(com.example.chatbar.data.local.entity.SaveSlot.serializer(), slotJsonWithOverride),
            background = null
        )
        assertEquals("off", restoredWithOverride.thinkingOverride)

        val restoredFromLegacy = com.example.chatbar.ui.chat.applySaveSlotSessionSettings(
            session = activeSession,
            slot = legacyDecoded,
            background = null
        )
        assertEquals(null, restoredFromLegacy.thinkingOverride)
    }

    @Test
    fun `multiline inline code span wrapping choices example is excluded while real menu in same message is parsed`() {
        val inlineExample = "`<choices>\nA：示例甲\nB：示例乙\n</choices>`"
        val realMenu = "<choices>\nA：查地图\nB：问守卫\n</choices>"
        val content = "格式示例：$inlineExample\n\n城门紧闭。\n$realMenu"

        val blocks = RoleplayActionOptionsPolicy.blocks(content, null)
        assertEquals(1, blocks.size)
        assertEquals(listOf("查地图", "问守卫"), blocks.single().options.map { it.text })

        val stripped = RoleplayActionOptionsPolicy.withoutExplicitOptions(content, null)
        assertTrue("Inline code example must stay intact", stripped.contains(inlineExample))
        assertFalse("Real action menu should be stripped", stripped.contains("查地图"))
    }

    @Test
    fun `circled numeral user reply resolves confirmed choice across RAG indexing and long-term memory while enforcing adjacency and versions`() {
        val assistant = com.example.chatbar.data.local.entity.ChatMessage.create(
            sessionId = "s-circled",
            role = com.example.chatbar.data.local.entity.MessageRole.ASSISTANT,
            content = "城门紧闭。\n<options>\n① 查地图\n② 问守卫\n</options>"
        ).copy(id = "a1", sourceTurnId = "t1", sourceTurnOrder = 1, createdAt = 10L, updatedAt = 10L)
        val user = com.example.chatbar.data.local.entity.ChatMessage.create(
            sessionId = "s-circled",
            role = com.example.chatbar.data.local.entity.MessageRole.USER,
            content = "②"
        ).copy(id = "u1", sourceTurnId = "t2", sourceTurnOrder = 2, createdAt = 20L, updatedAt = 20L)

        assertEquals("问守卫", RoleplayActionOptionsPolicy.confirmedChoice(assistant, "②")?.text)
        val messages = listOf(assistant, user)
        val confirmed = RoleplayActionOptionsPolicy.confirmedMemoryChoice(user, messages)
        assertEquals("问守卫", confirmed?.text)

        // RAG indexing removes explicit menu from assistant message and appends confirmed choice text to user reply.
        val turns = com.example.chatbar.domain.rag.ChatMemoryIndexPolicy.buildIndexableTurns(messages, activeMessageIds = emptySet())
        val indexedText = turns.joinToString("\n") { com.example.chatbar.domain.rag.ChatMemoryIndexPolicy.contentForIndex(it) }
        assertFalse(indexedText.contains("① 查地图"))
        assertTrue(indexedText.contains("②\n问守卫"))

        // Long-term memory source projection strips assistant menu and preserves confirmed choice text on user reply.
        val assistantMemoryBody = com.example.chatbar.domain.memory.MemorySourceFingerprint.modelFacingBody(assistant)
        val userMemoryBody = com.example.chatbar.domain.memory.MemorySourceFingerprint.modelFacingBody(user, confirmed)
        assertFalse(assistantMemoryBody.contains("① 查地图"))
        assertEquals("②\n问守卫", userMemoryBody)

        // Non-adjacent turn order or disagreeing alternative version must still be rejected.
        val nonAdjacent = user.copy(sourceTurnOrder = 4)
        assertEquals(null, RoleplayActionOptionsPolicy.confirmedMemoryChoice(nonAdjacent, listOf(assistant, nonAdjacent)))
        val mismatchedVersionAssistant = assistant.copy(
            alternatives = listOf(
                assistant.content,
                "城门紧闭。\n<options>\n① 查地图\n② 翻墙进入\n</options>"
            ),
            currentAlternativeIndex = 0
        )
        assertEquals(
            null,
            RoleplayActionOptionsPolicy.confirmedMemoryChoice(user, listOf(mismatchedVersionAssistant, user))
        )
    }
}
