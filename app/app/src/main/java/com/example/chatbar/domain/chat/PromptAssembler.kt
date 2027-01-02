package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterEditMode
import com.example.chatbar.data.local.entity.ChatNarrativeMode
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.ChunkSourceType
import com.example.chatbar.data.local.entity.DEFAULT_REPLY_LENGTH_CHARS
import com.example.chatbar.data.local.entity.FormatCard
import com.example.chatbar.domain.prompt.PromptTemplates
import com.example.chatbar.domain.rag.RetrievedKnowledgeCard

data class PromptCachePromptLayers(
    val coreSystemPrompt: String,
    val stableContextSystemPrompt: String,
    val dynamicSystemPrompt: String,
    val tailSystemPrompt: String,
    val stablePrefixCacheable: Boolean,
    val settingReferenceSystemPrompt: String = "",
    val playerSystemPrompt: String = "",
    val memoryRagSystemPrompt: String = "",
    val supplementarySystemPrompt: String = "",
    val replyConstraintsSystemPrompt: String = "",
    val narrativeModeSystemPrompt: String = "",
    internal val worldBookHeadingSource: String = "",
) {
    internal fun recordDispatchedWorldBookHeadings(cleanup: NarrativeHistoryEcho.RequestCleanup) {
        if (worldBookHeadingSource.isNotBlank() && (settingReferenceSystemPrompt == worldBookHeadingSource ||
                settingReferenceSystemPrompt.startsWith("$worldBookHeadingSource\n\n"))
        ) cleanup.recordDispatchedWorldBookHeadings(worldBookHeadingSource)
    }
}

internal fun resolveFormatCardForRequest(
    sessionFormatCardId: String?,
    defaultFormatCardId: String?,
    availableCards: List<FormatCard>
): FormatCard? {
    val cardsById = availableCards.associateBy(FormatCard::id)
    return sessionFormatCardId
        ?.takeIf(String::isNotBlank)
        ?.let(cardsById::get)
        ?: defaultFormatCardId
            ?.takeIf(String::isNotBlank)
            ?.let(cardsById::get)
}

internal fun stablePromptSeedForSession(session: ChatSession): Long =
    session.id.hashCode().toLong() * 31L + session.createdAt

private enum class PromptLayer {
    CORE,
    STABLE,
    DYNAMIC,
    TAIL
}

private data class PromptSection(
    val layer: PromptLayer,
    val title: String?,
    val content: String,
    val preRendered: Boolean = false
)

/** 将角色设定、动态资料与回复约束组装为分层 system prompt。 */
class PromptAssembler {

    fun assembleSystemPrompt(
        characterCard: CharacterCard,
        playerSetting: String? = null,
        playerName: String? = null,
        supplementarySetting: String? = null,
        ragResults: List<RetrievedKnowledgeCard> = emptyList(),
        ragInjectionMode: String = "STANDARD",
        replyLength: Int = DEFAULT_REPLY_LENGTH_CHARS,
        replyLanguage: String? = null,
        longTermMemory: String? = null,
        memoryArchive: String? = null,
        memoryHeadAndTimeline: String? = null,
        worldBookPrompt: String? = null,
        worldBookOutlets: Map<String, String> = emptyMap(),
        includePostHistory: Boolean = true,
        narrativeMode: ChatNarrativeMode? = ChatNarrativeMode.FOCUS
    ): String {
        val sections = collectSections(
            characterCard = SessionCharacterParticipationPolicy.effectiveCard(null, characterCard),
            playerSetting = playerSetting,
            playerName = playerName,
            supplementarySetting = supplementarySetting,
            ragResults = ragResults,
            ragInjectionMode = ragInjectionMode,
            replyLength = replyLength,
            replyLanguage = replyLanguage,
            longTermMemory = longTermMemory,
            memoryArchive = memoryArchive,
            memoryHeadAndTimeline = memoryHeadAndTimeline,
            worldBookPrompt = worldBookPrompt,
            worldBookOutlets = worldBookOutlets,
            narrativeMode = narrativeMode
        ).filter { includePostHistory || it.title != PromptTemplates.SECTION_POST_HISTORY }
        return sections.joinToString("\n\n") { section ->
            val rawSection = if (section.title == null) section.content else "【${section.title}】\n${section.content}"
            if (section.preRendered) rawSection else renderLayer(
                raw = rawSection,
                playerName = playerName,
                botName = characterCard.effectiveBotName,
                worldBookOutlets = worldBookOutlets
            )
        }
    }

    /**
     * 核心任务与稳定角色资料分开，供调用方在两者之间插入 CCB 握手。
     * 动态资料和后置指令保持独立；稳定区含动态 World Book outlet 时禁用稳定前缀缓存。
     */
    fun assembleCachePromptLayers(
        characterCard: CharacterCard,
        playerSetting: String? = null,
        playerName: String? = null,
        supplementarySetting: String? = null,
        ragResults: List<RetrievedKnowledgeCard> = emptyList(),
        ragInjectionMode: String = "STANDARD",
        replyLength: Int = DEFAULT_REPLY_LENGTH_CHARS,
        replyLanguage: String? = null,
        longTermMemory: String? = null,
        memoryArchive: String? = null,
        memoryHeadAndTimeline: String? = null,
        worldBookPrompt: String? = null,
        worldBookOutlets: Map<String, String> = emptyMap(),
        narrativeMode: ChatNarrativeMode? = ChatNarrativeMode.FOCUS,
        stableSeed: Long? = null,
        stableTimestampMillis: Long? = null
    ): PromptCachePromptLayers {
        val sections = collectSections(
            characterCard = SessionCharacterParticipationPolicy.effectiveCard(null, characterCard),
            playerSetting = playerSetting,
            playerName = playerName,
            supplementarySetting = supplementarySetting,
            ragResults = ragResults,
            ragInjectionMode = ragInjectionMode,
            replyLength = replyLength,
            replyLanguage = replyLanguage,
            longTermMemory = longTermMemory,
            memoryArchive = memoryArchive,
            memoryHeadAndTimeline = memoryHeadAndTimeline,
            worldBookPrompt = worldBookPrompt,
            worldBookOutlets = worldBookOutlets,
            narrativeMode = narrativeMode
        )
        val coreRaw = renderSections(sections.filter { it.layer == PromptLayer.CORE })
        val stableRaw = renderSections(sections.filter {
            it.layer == PromptLayer.STABLE && it.title == PromptTemplates.SECTION_CHARACTER
        })
        val playerRaw = renderSections(sections.filter { it.title == PromptTemplates.SECTION_PLAYER })
        val supplementaryRaw = renderSections(sections.filter { it.title == PromptTemplates.SECTION_SUPPLEMENTARY })
        val replyRaw = renderSections(sections.filter { it.title == PromptTemplates.SECTION_REPLY })
        val modeRaw = renderSections(sections.filter { it.title == PromptTemplates.SECTION_NARRATIVE_MODE })
        val settingCards = ragResults.filter { it.type != ChunkSourceType.CHAT_MEMORY }
        val memoryCards = ragResults.filter { it.type == ChunkSourceType.CHAT_MEMORY }
        fun rendered(raw: String) = renderLayer(
            raw = raw,
            playerName = playerName,
            botName = characterCard.effectiveBotName,
            worldBookOutlets = worldBookOutlets,
            stableSeed = stableSeed,
            stableTimestampMillis = stableTimestampMillis
        )
        fun renderMemoryLiteral(raw: String) = PlaceholderRenderer.render(
            text = raw,
            playerName = playerName,
            botName = characterCard.effectiveBotName
        )
        fun renderRag(cards: List<RetrievedKnowledgeCard>, offset: Int = 0): String =
            renderRagCardsSection(
                ragResults = cards,
                ragInjectionMode = ragInjectionMode,
                cardNumberOffset = offset,
                renderTemplate = ::rendered,
                renderMemoryContent = ::renderMemoryLiteral
            ).takeIf(String::isNotBlank)?.let { "${rendered("【${PromptTemplates.SECTION_REFERENCE}】")}\n$it" }.orEmpty()
        val worldBookRaw = renderSections(sections.filter { it.title == PromptTemplates.SECTION_WORLD_BOOK })
        val worldBookRendered = rendered(worldBookRaw)
        val settingReferenceRendered = listOf(worldBookRendered, renderRag(settingCards))
            .filter(String::isNotBlank).joinToString("\n\n")
        val memoryRagRendered = renderRag(memoryCards, settingCards.size)
        val dynamicRendered = sections.filter { it.layer == PromptLayer.DYNAMIC }.joinToString("\n\n") { section ->
            val rawSection = if (section.title == null) section.content else "【${section.title}】\n${section.content}"
            if (section.preRendered) rawSection else renderLayer(
                raw = rawSection,
                playerName = playerName,
                botName = characterCard.effectiveBotName,
                worldBookOutlets = worldBookOutlets
            )
        }
        val tailRaw = renderSections(sections.filter { it.layer == PromptLayer.TAIL })

        if (OUTLET_TOKEN_REGEX.containsMatchIn(coreRaw) || OUTLET_TOKEN_REGEX.containsMatchIn(stableRaw)) {
            return PromptCachePromptLayers(
                coreSystemPrompt = renderLayer(
                    coreRaw,
                    playerName,
                    characterCard.effectiveBotName,
                    worldBookOutlets,
                    stableSeed,
                    stableTimestampMillis
                ),
                stableContextSystemPrompt = renderLayer(
                    stableRaw,
                    playerName,
                    characterCard.effectiveBotName,
                    worldBookOutlets,
                    stableSeed,
                    stableTimestampMillis
                ),
                dynamicSystemPrompt = dynamicRendered,
                tailSystemPrompt = renderLayer(
                    tailRaw,
                    playerName,
                    characterCard.effectiveBotName,
                    worldBookOutlets
                ),
                stablePrefixCacheable = false,
                settingReferenceSystemPrompt = settingReferenceRendered,
                playerSystemPrompt = rendered(playerRaw),
                memoryRagSystemPrompt = memoryRagRendered,
                supplementarySystemPrompt = rendered(supplementaryRaw),
                replyConstraintsSystemPrompt = rendered(replyRaw),
                narrativeModeSystemPrompt = rendered(modeRaw),
                worldBookHeadingSource = worldBookRendered,
            )
        }

        return PromptCachePromptLayers(
            coreSystemPrompt = renderLayer(
                coreRaw,
                playerName,
                characterCard.effectiveBotName,
                worldBookOutlets,
                stableSeed,
                stableTimestampMillis
            ),
            stableContextSystemPrompt = renderLayer(
                stableRaw,
                playerName,
                characterCard.effectiveBotName,
                worldBookOutlets,
                stableSeed,
                stableTimestampMillis
            ),
            dynamicSystemPrompt = dynamicRendered,
            tailSystemPrompt = renderLayer(
                tailRaw,
                playerName,
                characterCard.effectiveBotName,
                worldBookOutlets
            ),
            stablePrefixCacheable = !OUTLET_TOKEN_REGEX.containsMatchIn(playerRaw + supplementaryRaw),
            settingReferenceSystemPrompt = settingReferenceRendered,
            playerSystemPrompt = rendered(playerRaw),
            memoryRagSystemPrompt = memoryRagRendered,
            supplementarySystemPrompt = rendered(supplementaryRaw),
            replyConstraintsSystemPrompt = rendered(replyRaw),
            narrativeModeSystemPrompt = rendered(modeRaw),
            worldBookHeadingSource = worldBookRendered,
        )
    }

    fun renderFormatCardForUserMessage(
        content: String,
        playerName: String?,
        botName: String,
        worldBookOutlets: Map<String, String>,
        stableSeed: Long? = null,
        stableTimestampMillis: Long? = null
    ): String = renderLayer(
        raw = content.trim(),
        playerName = playerName,
        botName = botName,
        worldBookOutlets = worldBookOutlets,
        stableSeed = stableSeed,
        stableTimestampMillis = stableTimestampMillis
    )

    private fun collectSections(
        characterCard: CharacterCard,
        playerSetting: String?,
        playerName: String?,
        supplementarySetting: String?,
        ragResults: List<RetrievedKnowledgeCard>,
        ragInjectionMode: String,
        replyLength: Int,
        replyLanguage: String?,
        longTermMemory: String?,
        memoryArchive: String?,
        memoryHeadAndTimeline: String?,
        worldBookPrompt: String?,
        worldBookOutlets: Map<String, String> = emptyMap(),
        narrativeMode: ChatNarrativeMode?
    ): List<PromptSection> = buildList {
        addSection(
            PromptLayer.STABLE,
            PromptTemplates.SECTION_CHARACTER,
            buildCharacterSection(characterCard)
        )
        addSection(
            PromptLayer.DYNAMIC,
            PromptTemplates.SECTION_WORLD_BOOK,
            worldBookPrompt.orEmpty()
        )
        val renderedRagSection = renderRagCardsSection(
            ragResults = ragResults,
            ragInjectionMode = ragInjectionMode,
            renderTemplate = { raw ->
                renderLayer(
                    raw = raw,
                    playerName = playerName,
                    botName = characterCard.effectiveBotName,
                    worldBookOutlets = worldBookOutlets
                )
            },
            renderMemoryContent = { raw ->
                PlaceholderRenderer.render(
                    text = raw,
                    playerName = playerName,
                    botName = characterCard.effectiveBotName
                )
            }
        )
        if (renderedRagSection.isNotBlank()) {
            add(
                PromptSection(
                    layer = PromptLayer.DYNAMIC,
                    title = PromptTemplates.SECTION_REFERENCE,
                    content = renderedRagSection,
                    preRendered = true
                )
            )
        }
        addRawSection(PromptLayer.DYNAMIC, memoryArchive.orEmpty())
        addRawSection(PromptLayer.DYNAMIC, memoryHeadAndTimeline.orEmpty())
        addSection(
            PromptLayer.STABLE,
            PromptTemplates.SECTION_REPLY,
            buildReplyConstraints(replyLength, replyLanguage)
        )
        if (memoryArchive.isNullOrBlank() && memoryHeadAndTimeline.isNullOrBlank() && !longTermMemory.isNullOrBlank()) {
            addSection(
                PromptLayer.DYNAMIC,
                PromptTemplates.SECTION_LONG_TERM_MEMORY,
                "以下是本次扮演截至目前的长期记忆" +
                    "参考长期记忆来完成扮演设计.\n$longTermMemory"
            )
        }
        addSection(
            PromptLayer.STABLE,
            PromptTemplates.SECTION_SUPPLEMENTARY,
            supplementarySetting.orEmpty()
        )
        val personal = buildString {
            if (!playerName.isNullOrBlank()) appendLine("玩家名称: $playerName")
            if (!playerSetting.isNullOrBlank()) appendLine(playerSetting)
        }.trim()
        addSection(PromptLayer.STABLE, PromptTemplates.SECTION_PLAYER, personal)
        narrativeMode?.let { mode ->
            addSection(
                PromptLayer.STABLE,
                PromptTemplates.SECTION_NARRATIVE_MODE,
                PromptTemplates.narrativeModeSystemPrompt(mode)
            )
        }
        addSection(
            PromptLayer.CORE,
            PromptTemplates.SECTION_CORE,
            resolveSystemPrompt(characterCard)
        )
        addSection(
            PromptLayer.TAIL,
            PromptTemplates.SECTION_POST_HISTORY,
            resolvePostHistory(characterCard)
        )
    }

    private fun MutableList<PromptSection>.addSection(
        layer: PromptLayer,
        title: String,
        content: String
    ) {
        content.trim().takeIf(String::isNotEmpty)?.let { normalized ->
            add(PromptSection(layer, title, normalized))
        }
    }

    private fun MutableList<PromptSection>.addRawSection(layer: PromptLayer, content: String) {
        content.trim().takeIf(String::isNotEmpty)?.let { normalized ->
            add(PromptSection(layer = layer, title = null, content = normalized))
        }
    }

    private fun renderSections(sections: List<PromptSection>): String = sections.joinToString("\n\n") {
        if (it.title == null) it.content else "【${it.title}】\n${it.content}"
    }

    private fun buildReplyConstraints(replyLength: Int, replyLanguage: String?): String {
        val constraints = buildString {
            appendLine(PromptTemplates.replyLengthConstraint(replyLength))
            if (!replyLanguage.isNullOrBlank()) {
                appendLine(PromptTemplates.replyLanguageConstraint(replyLanguage))
            }
        }.trim()
        return "【字数长度要求仅影响输出正文部分，确保正文字数符合字数要求，状态栏等格式文本不计入字数】\n$constraints"
    }

    private fun resolveSystemPrompt(characterCard: CharacterCard): String =
        PromptTemplates.systemPromptTemplate(characterCard.systemPrompt)

    private fun resolvePostHistory(characterCard: CharacterCard): String =
        characterCard.postHistoryInstructions.takeIf { it.isNotBlank() }
            ?.replace("{{original}}", PromptTemplates.postHistoryInstructionsTemplate().trimIndent().trim())
            ?: PromptTemplates.postHistoryInstructionsTemplate().trimIndent().trim()

    private fun renderLayer(
        raw: String,
        playerName: String?,
        botName: String,
        worldBookOutlets: Map<String, String>,
        stableSeed: Long? = null,
        stableTimestampMillis: Long? = null
    ): String {
        val withOutlets = if (worldBookOutlets.isEmpty()) raw else {
            OUTLET_TOKEN_REGEX.replace(raw) { match ->
                worldBookOutlets[match.groupValues[1]] ?: match.value
            }
        }
        return if (stableSeed != null) {
            PlaceholderRenderer.renderStable(
                text = withOutlets,
                playerName = playerName,
                botName = botName,
                stableSeed = stableSeed,
                stableTimestampMillis = stableTimestampMillis ?: 0L
            )
        } else {
            PlaceholderRenderer.render(withOutlets, playerName, botName)
        }
    }

    private fun buildCharacterSection(card: CharacterCard): String {
        val sections = mutableListOf<String>()
        card.basicSetting.trim().takeIf { it.isNotEmpty() }?.let {
            sections += "【基本设定】\n$it"
        }
        val mesExample = card.mesExample.trim().takeIf { it.isNotEmpty() }
            ?.let { "\n\n【对话示例】\n$it" }
            ?: ""
        val characterText = (when (card.editMode) {
            CharacterEditMode.FREEFORM -> card.freeformCharacterText.trim()
            CharacterEditMode.STRUCTURED -> card.characters.mapNotNull { character ->
                if (card.usesUnifiedCharacterInfo) {
                    return@mapNotNull character.unifiedInfo.trim().takeIf(String::isNotBlank)?.let {
                        "角色名称: ${character.name.trim()}\n$it"
                    }
                }
                buildList {
                    character.name.trim().takeIf { it.isNotEmpty() }?.let { add("角色名称: $it") }
                    character.profile.trim().takeIf { it.isNotEmpty() }?.let { add("简介: $it") }
                    character.appearance.trim().takeIf { it.isNotEmpty() }?.let { add("外貌: $it") }
                    character.clothing.trim().takeIf { it.isNotEmpty() }?.let { add("服装: $it") }
                    character.abilities.trim().takeIf { it.isNotEmpty() }?.let { add("能力: $it") }
                    character.habits.trim().takeIf { it.isNotEmpty() }?.let { add("习惯与爱好: $it") }
                    character.background.trim().takeIf { it.isNotEmpty() }?.let { add("背景经历: $it") }
                    character.relationships.trim().takeIf { it.isNotEmpty() }?.let { add("人际关系: $it") }
                    character.speakingStyle.trim().takeIf { it.isNotEmpty() }?.let { add("语气与口癖: $it") }
                }.takeIf { it.isNotEmpty() }?.joinToString("\n")
            }.joinToString("\n\n")
        }) + mesExample
        if (characterText.isNotBlank()) sections += "【人物设定】\n$characterText"
        return sections.joinToString("\n\n")
    }

    private fun renderRagCardsSection(
        ragResults: List<RetrievedKnowledgeCard>,
        ragInjectionMode: String,
        cardNumberOffset: Int = 0,
        renderTemplate: (String) -> String,
        renderMemoryContent: (String) -> String
    ): String {
        if (ragResults.isEmpty() || ragInjectionMode.equals("OFF", ignoreCase = true)) return ""
        val (memoryCards, otherCards) = ragResults.partition {
            it.type == ChunkSourceType.CHAT_MEMORY
        }
        val orderedCards = otherCards + memoryCards
        return buildString {
            appendLine(renderTemplate(ragInjectionInstruction(ragInjectionMode)))
            orderedCards.forEachIndexed { index, chunk ->
                if (memoryCards.isNotEmpty() && index == otherCards.size) {
                    appendLine()
                    appendLine(renderTemplate(PromptTemplates.RAG_CHAT_MEMORY_USAGE_NOTE.trim()))
                }
                appendLine()
                appendLine("[卡片 ${cardNumberOffset + index + 1}]")
                appendLine("类型: ${renderTemplate(chunk.typeLabel)}")
                appendLine("来源: ${renderTemplate(chunk.sourceLabel)}")
                appendLine("内容:")
                val renderedContent = if (chunk.type == ChunkSourceType.CHAT_MEMORY) {
                    renderMemoryContent(chunk.content)
                } else {
                    renderTemplate(chunk.content)
                }
                appendLine(renderedContent)
            }
        }.trimEnd()
    }

    private fun ragInjectionInstruction(mode: String): String = when (mode.uppercase()) {
        "LIGHT" -> "以下内容是系统主动联想到的背景信息。仅在强相关时自然使用；禁止生硬逐条复述，更禁止主动说明来源。"
        "STRONG" -> "以下内容是系统主动联想到的背景信息。优先保持角色扮演自然流畅；当前话题相关时应该主动参考这些设定/记忆，但避免生硬复述。"
        else -> "以下内容是系统主动联想到的背景信息。只在与当前对话自然相关时使用；不要逐条复述，不要强行提及来源，不要把不确定信息当成当前事实。"
    }
}

private val OUTLET_TOKEN_REGEX = Regex("\\{\\{outlet::(\\w+)\\}\\}")
