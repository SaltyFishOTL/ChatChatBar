package com.example.chatbar.domain.chat

import android.util.Log
import com.example.chatbar.data.local.entity.StoryOutlineState
import com.example.chatbar.data.local.entity.StoryOutlineStatus
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.domain.memory.SessionScopedJobRegistry
import com.example.chatbar.domain.prompt.withAiTaskRun
import com.example.chatbar.domain.service.AiBackgroundWorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class StoryOutlineCoordinator(
    scope: CoroutineScope,
    private val repository: ChatRepository,
    private val streaming: StreamingChatService
) {
    private val jobs = SessionScopedJobRegistry(scope)

    internal suspend fun onReply(
        sessionId: String,
        fork: StoryOutlineFork,
        renderSessionText: (String) -> String
    ) {
        try {
            val outline = repository.mutateStoryOutline(sessionId, fork.historyRevision) {
                (it ?: StoryOutlineState()).advanceCompletedReply()
            }
            if (outline?.shouldGenerate() == true) {
                launch(sessionId, fork.historyRevision) {
                    fork.model to { coreTone -> fork.withCoreTone(coreTone, renderSessionText) }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Failed to record completed turn", error)
        }
    }

    internal fun rerun(
        sessionId: String,
        prepare: suspend (Long) -> Pair<ModelConfig, suspend (String) -> StoryOutlineFork>
    ) {
        launch(sessionId, expectedHistoryRevision = null, prepare)
    }

    fun cancel(sessionId: String) = jobs.cancelRunning(sessionId)

    suspend fun cancelAndJoin(sessionId: String) = jobs.cancelAndJoinRunning(sessionId)

    suspend fun cancelAndJoinForDeletion(sessionId: String) = jobs.cancelAndJoin(sessionId)

    private fun launch(
        sessionId: String,
        expectedHistoryRevision: Long?,
        prepare: suspend (Long) -> Pair<ModelConfig, suspend (String) -> StoryOutlineFork>
    ) {
        jobs.launch(sessionId, replaceRunning = true) {
            var updating: StoryOutlineState? = null
            var requestCoreTone: String? = null
            try {
                val revision = expectedHistoryRevision ?: repository.storyOutlineHistoryRevision(sessionId)
                withContext(NonCancellable) {
                    updating = repository.mutateStoryOutline(sessionId, revision) {
                        (it ?: StoryOutlineState()).copy(status = StoryOutlineStatus.UPDATING, lastError = null)
                    }
                }
                if (updating == null) return@launch
                val (model, buildFork) = prepare(revision)
                val requireValidatedInternet = !model.baseUrl.trim().startsWith("http://", ignoreCase = true)
                val (fork, content) = AiBackgroundWorkManager.run(sessionId, requireValidatedInternet) {
                    val session = repository.getSession(sessionId) ?: error("会话已不存在")
                    val coreTone = session.storyOutlineCoreTone
                    requestCoreTone = coreTone
                    val fork = buildFork(coreTone)
                    check(fork.historyRevision == repository.storyOutlineHistoryRevision(sessionId)) {
                        "推演期间聊天记录已变化"
                    }
                    val content = withAiTaskRun {
                        val raw = streaming.completeStoryOutline(
                            sessionId, fork.messages(), fork.model, fork.promptCacheKey,
                            fork.ragDebugLogs + "剧情大纲分叉保留 ${fork.directorForkPrefix.size} 条逻辑前缀消息"
                        )
                        cleanStoryOutlineResponse(raw).also { check(it.isNotBlank()) { "模型返回空大纲" } }
                    }
                    fork to content
                }
                currentCoroutineContext().ensureActive()
                repository.mutateStoryOutline(sessionId, fork.historyRevision, expectedCoreTone = requestCoreTone) { current ->
                    if (!current.belongsTo(updating)) current else StoryOutlineState(
                        content = content,
                        updatedAt = System.currentTimeMillis(),
                        basedOnMessageId = fork.basedOnMessageId
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Story outline request failed", error)
                try {
                    repository.mutateStoryOutline(sessionId, expectedCoreTone = requestCoreTone) { current ->
                        if (current.belongsTo(updating)) current?.failed(error.message ?: "推演失败") else current
                    }
                } catch (storageError: Exception) {
                    Log.w(TAG, "Failed to persist story outline error", storageError)
                }
            } finally {
                if (updating != null) withContext(NonCancellable) {
                    try {
                        repository.mutateStoryOutline(sessionId) { current ->
                            if (current.belongsTo(updating)) current?.withoutRunningTask() else current
                        }
                    } catch (error: Exception) {
                        Log.w(TAG, "Failed to clear running story outline status", error)
                    }
                }
            }
        }
    }

    private fun StoryOutlineState?.belongsTo(updating: StoryOutlineState?): Boolean =
        this != null && updating != null &&
            copy(turnsSinceUpdate = updating.turnsSinceUpdate, stale = updating.stale) == updating

    private companion object {
        const val TAG = "StoryOutline"
    }
}
