package com.example.chatbar.data.local.entity

import kotlinx.serialization.Serializable

@Serializable
enum class StoryOutlineStatus { IDLE, UPDATING, ERROR }

@Serializable
data class StoryOutlineState(
    val content: String = "",
    val updatedAt: Long = 0L,
    val basedOnMessageId: String? = null,
    val turnsSinceUpdate: Int = 0,
    val status: StoryOutlineStatus = StoryOutlineStatus.IDLE,
    val lastError: String? = null,
    val stale: Boolean = false,
    val isUserEdited: Boolean = false
) {
    fun withoutRunningTask(): StoryOutlineState =
        if (status == StoryOutlineStatus.UPDATING) copy(status = StoryOutlineStatus.IDLE) else this
}
