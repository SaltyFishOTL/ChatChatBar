package com.example.chatbar.domain.image

internal const val LARGE_PROMPT_TEXT_THRESHOLD = 4_000

internal fun NovelAiStudioDraft.promptTextLength(): Long =
    stylePrompt.length.toLong() + basePrompt.length + extraPrompt.length + negativePrompt.length +
        characters.sumOf { it.prompt.length.toLong() + it.negativePrompt.length }

internal fun NovelAiStudioDraft.sameTokenInputs(other: NovelAiStudioDraft?): Boolean {
    if (other == null || selectedModel != other.selectedModel ||
        stylePrompt != other.stylePrompt || basePrompt != other.basePrompt ||
        extraPrompt != other.extraPrompt || negativePrompt != other.negativePrompt
    ) return false
    val settings = activeSettings
    val previous = other.activeSettings
    if (settings.effort != previous.effort || settings.transparentBackground != previous.transparentBackground) return false
    val roles = activeCharacters
    val oldRoles = other.activeCharacters
    return roles.size == oldRoles.size && roles.indices.all { index ->
        roles[index].prompt == oldRoles[index].prompt && roles[index].negativePrompt == oldRoles[index].negativePrompt
    }
}

internal fun trimStudioDraftHistory(history: MutableList<NovelAiStudioDraft>) {
    fun bytes(draft: NovelAiStudioDraft): Long = with(draft) {
        2L * (promptTextLength() + imageDescription.length + extraRequirement.length +
            importedCharacterPromptSources.sumOf { it.name.length.toLong() + it.prompt.length } +
            (conversionSnapshot?.let { it.basePrompt.length.toLong() + it.characterPrompts.sumOf(String::length) } ?: 0L) +
            imageGuidance.vibes.sumOf { it.encodedVibe?.length?.toLong() ?: 0L })
    }
    var retainedBytes = history.sumOf(::bytes)
    // Each direction shares half of the total 2 MiB budget. Keep the nearest three usable steps.
    while (history.size > 80 || history.size > 3 && retainedBytes > 1024L * 1024) {
        retainedBytes -= bytes(history.removeAt(0))
    }
}
