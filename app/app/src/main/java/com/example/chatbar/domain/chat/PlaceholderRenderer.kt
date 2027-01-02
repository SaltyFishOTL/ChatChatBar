package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ChatMessage

object PlaceholderRenderer {
    fun normalize(text: String): String =
        text.replace("{{char}}", "\$botname")
            .replace("{{user}}", "\$username")
            .replace("{char}", "\$botname")
            .replace("{user}", "\$username")
            .replace("<BOT>", "\$botname")
            .replace("<USER>", "\$username")

    fun render(
        text: String,
        playerName: String?,
        botName: String,
        expandMacros: Boolean = false,
        stableSeed: Long? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val normalized = normalize(text).replace("\$botname", botName)
        val replaced = if (!playerName.isNullOrBlank()) {
            normalized.replace("\$username", playerName)
        } else {
            normalized
        }
        return if (expandMacros) {
            MacroExpansionPolicy.expand(
                text = replaced,
                nowMillis = nowMillis,
                stableSeed = stableSeed
            )
        } else {
            replaced
        }
    }

    /**
     * Cache-safe template rendering for stable prompt prefixes (System Prompt, character card,
     * format card, World Book). Uses a deterministic session-scoped seed and timestamp so
     * `{{random::...}}` / `{{roll:...}}` / `{{time}}` stay identical across turns without
     * mutating persisted chat messages or RAG projections.
     */
    fun renderStable(
        text: String,
        playerName: String?,
        botName: String,
        stableSeed: Long,
        stableTimestampMillis: Long
    ): String = render(
        text = text,
        playerName = playerName,
        botName = botName,
        expandMacros = true,
        stableSeed = stableSeed,
        nowMillis = stableTimestampMillis
    )

    fun renderMessage(
        message: ChatMessage,
        playerName: String?,
        botName: String
    ): ChatMessage {
        val renderedContent = render(message.content, playerName, botName)
        val renderedAlternatives = message.alternatives.map { render(it, playerName, botName) }
        val renderedReasoning = message.reasoningContent?.let { render(it, playerName, botName) }
        return if (
            renderedContent == message.content &&
            renderedAlternatives == message.alternatives &&
            renderedReasoning == message.reasoningContent
        ) {
            message
        } else {
            message.copy(
                content = renderedContent,
                alternatives = renderedAlternatives,
                reasoningContent = renderedReasoning
            )
        }
    }
}
