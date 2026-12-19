package com.example.chatbar

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute : NavKey
@Serializable data object MomentsRoute : NavKey
@Serializable data object CommunityRoute : NavKey
@Serializable data object ManageRoute : NavKey
@Serializable data object ImagePromptToolRoute : NavKey
@Serializable data object NovelAiHistoryRoute : NavKey
@Serializable data object NovelAiDesignRoute : NavKey
@Serializable data object NovelAiDesignHistoryRoute : NavKey
@Serializable data class ChatRoute(val sessionId: String, val messageId: String? = null) : NavKey
@Serializable data class CharacterEditRoute(val characterId: String? = null, val draftId: String = "") : NavKey
@Serializable data class FormatCardEditRoute(val formatCardId: String? = null, val draftId: String = "") : NavKey
@Serializable data class WorldBookEditRoute(val worldBookId: String? = null, val draftId: String = "") : NavKey
@Serializable data class ModelEditRoute(val modelId: String? = null) : NavKey
@Serializable data class TutorialRoute(
    val firstLaunch: Boolean = false,
    val advanced: Boolean = false
) : NavKey
