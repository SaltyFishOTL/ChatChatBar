package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.StoryOutlineState
import com.example.chatbar.data.local.entity.StoryOutlineStatus
import com.example.chatbar.domain.prompt.PromptTemplates

internal const val STORY_OUTLINE_ROLL_INTERVAL = 3

internal data class StoryOutlineSnapshot(val enabled: Boolean, val content: String?) {
    fun injection(render: (String) -> String): ChatApiMessage? =
        content?.takeIf { enabled && it.isNotBlank() }?.let {
            ChatApiMessage.text("system", render(PromptTemplates.storyOutlineInjectionSystemPrompt(it)))
        }

    companion object {
        fun capture(globalEnabled: Boolean, sessionEnabled: Boolean, outline: StoryOutlineState?) =
            StoryOutlineSnapshot(globalEnabled && sessionEnabled, outline?.content)
    }
}

internal data class StoryOutlineFork(
    val model: ModelConfig,
    val directorForkPrefix: List<ChatApiMessage>,
    val promptCacheKey: String?,
    val hasExistingOutline: Boolean,
    val ragDebugLogs: List<String>,
    val basedOnMessageId: String?,
    val historyRevision: Long,
    val finalAssistantReply: String? = null,
    val coreTone: String = ""
) {
    fun withCoreTone(coreTone: String, renderSessionText: (String) -> String): StoryOutlineFork =
        copy(coreTone = renderSessionText(coreTone))

    fun messages(): List<ChatApiMessage> = buildList {
        addAll(directorForkPrefix)
        finalAssistantReply?.let { add(ChatApiMessage.text("assistant", it)) }
        add(ChatApiMessage.text("user", PromptTemplates.storyOutlineDirectorUserPrompt(hasExistingOutline, coreTone)))
    }
}

internal fun StoryOutlineState.advanceCompletedReply(): StoryOutlineState =
    copy(turnsSinceUpdate = turnsSinceUpdate.coerceIn(0, Int.MAX_VALUE - 1) + 1)

internal fun StoryOutlineState.shouldGenerate(): Boolean =
    content.isBlank() || stale || turnsSinceUpdate >= STORY_OUTLINE_ROLL_INTERVAL

internal fun StoryOutlineState.afterHistoryMutation(affectsBaseline: Boolean): StoryOutlineState =
    withoutRunningTask().let {
        if (affectsBaseline && content.isNotBlank()) it.copy(stale = true) else it
    }

internal fun StoryOutlineState.failed(error: String): StoryOutlineState =
    copy(status = StoryOutlineStatus.ERROR, lastError = error)

internal fun ChatReplyCompletion.canSeedStoryOutline(): Boolean =
    !refused && !transportFailed && when (finishReason) {
        "length", "content_filter" -> false
        "tool_calls", "function_call" -> toolReplyCompleted
        else -> true
    }

internal fun cleanStoryOutlineResponse(raw: String): String {
    val text = raw.trim()
    val lines = text.lines()
    return if (lines.first().startsWith("```") && lines.last() == "```") {
        lines.drop(1).dropLast(1).joinToString("\n").trim()
    } else text
}
