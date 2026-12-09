package com.example.chatbar.domain.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/** A cancelled reader may throw IOException instead of CancellationException. Never publish it. */
internal suspend fun performChatSearch(
    load: suspend () -> ChatSearchPage,
    onResult: (ChatSearchPage) -> Unit,
    onFailure: (Exception) -> Unit
) {
    try {
        val page = load()
        currentCoroutineContext().ensureActive()
        onResult(page)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        onFailure(failure)
    }
}

internal enum class ChatSearchLocation { FOUND, MISSING, NOT_READY }

/** Confirm the target's identity after scrolling, since a paged layout can change while suspended. */
internal suspend fun locateChatSearchResult(
    target: String,
    currentIds: () -> List<String>,
    awaitRenderedIds: suspend () -> List<String>,
    scroll: suspend (Int) -> Unit,
    isTargetVisible: () -> Boolean,
    timeoutMillis: Long = 5_000L
): ChatSearchLocation = withTimeoutOrNull(timeoutMillis) {
    while (true) {
        currentCoroutineContext().ensureActive()
        if (target !in currentIds()) return@withTimeoutOrNull ChatSearchLocation.MISSING
        val rendered = awaitRenderedIds()
        if (target !in currentIds()) return@withTimeoutOrNull ChatSearchLocation.MISSING
        val index = rendered.indexOf(target)
        if (index < 0) { kotlinx.coroutines.yield(); continue }
        scroll(index)
        if (target !in currentIds()) return@withTimeoutOrNull ChatSearchLocation.MISSING
        if (isTargetVisible()) return@withTimeoutOrNull ChatSearchLocation.FOUND
        yield()
    }
    @Suppress("UNREACHABLE_CODE")
    ChatSearchLocation.NOT_READY
} ?: ChatSearchLocation.NOT_READY
