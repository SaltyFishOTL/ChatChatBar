package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.StoryOutlineState
import com.example.chatbar.data.local.entity.StoryOutlineStatus
import org.junit.Assert.*
import org.junit.Test

class StoryOutlinePolicyTest {
    @Test
    fun firstTurnStaleAndThirdTurnAreDue() {
        assertTrue(StoryOutlineState().advanceCompletedReply().shouldGenerate())
        val fresh = StoryOutlineState(content = "outline", updatedAt = 1, basedOnMessageId = "a")
        val first = fresh.advanceCompletedReply()
        val second = first.advanceCompletedReply()
        val third = second.advanceCompletedReply()
        assertEquals(listOf(1, 2, 3), listOf(first, second, third).map { it.turnsSinceUpdate })
        assertFalse(first.shouldGenerate())
        assertFalse(second.shouldGenerate())
        assertTrue(third.shouldGenerate())
        assertTrue(fresh.afterHistoryMutation(affectsBaseline = true).shouldGenerate())
        assertEquals(fresh, fresh.afterHistoryMutation(affectsBaseline = false))
    }

    @Test
    fun errorsPreserveOldDraftAndAStoppedReplyIsNotComplete() {
        val old = StoryOutlineState("prior draft", 123L, "reply", 3, stale = true, isUserEdited = true)
        val failed = old.failed("fixture failure")
        assertEquals(old, failed.copy(status = StoryOutlineStatus.IDLE, lastError = null))
        assertEquals(StoryOutlineStatus.ERROR, failed.status)
        assertTrue(failed.shouldGenerate())
        assertFalse(ChatReplyCompletion(finishReason = "length").canSeedStoryOutline())
        assertFalse(ChatReplyCompletion(transportFailed = true).canSeedStoryOutline())
        assertFalse(ChatReplyCompletion(refused = true).canSeedStoryOutline())
        assertTrue(ChatReplyCompletion(finishReason = "stop").canSeedStoryOutline())
        assertEquals("draft", cleanStoryOutlineResponse("  ```text\n draft \n```  "))
        assertEquals("", cleanStoryOutlineResponse("```text\n\n```"))
    }
}
