package com.example.chatbar.data.local.entity

import kotlinx.serialization.Serializable

/** Stable card-scoped identity; names and list positions never establish a binding. */
@Serializable
data class PlayerCharacterReference(val characterCardId: String, val characterId: String)

@Serializable
enum class PlayerAvatarSource { IMAGE, CHARACTER, NONE }

/** Null at session scope inherits the global selection; inactive values are retained. */
@Serializable
data class PlayerAvatar(
    val source: PlayerAvatarSource = PlayerAvatarSource.NONE,
    val imagePath: String? = null,
    val character: PlayerCharacterReference? = null,
)

/** Separate from the ordinary player persona and the display avatar. */
@Serializable
data class PlayerImageProfile(
    val enabled: Boolean = true,
    val character: PlayerCharacterReference? = null,
    val positivePrompt: String = "",
    val negativePrompt: String = "",
)

/** Null wrapper means an older caller leaves visual settings unchanged; its fields may explicitly inherit. */
data class PlayerVisualOverrides(val avatar: PlayerAvatar?, val imageProfile: PlayerImageProfile?)
