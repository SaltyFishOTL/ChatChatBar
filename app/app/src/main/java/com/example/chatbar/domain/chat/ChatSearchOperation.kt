package com.example.chatbar.domain.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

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

internal enum class ChatSearchLocation { FOUND, MISSING, NOT_READY, INTERRUPTED }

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
        try {
            // MutatorMutex may reject the scroll or cancel its job when a drag wins.
            // Keep that job separate from the navigation request and its timeout.
            coroutineScope { scroll(index) }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            return@withTimeoutOrNull ChatSearchLocation.INTERRUPTED
        }
        if (target !in currentIds()) return@withTimeoutOrNull ChatSearchLocation.MISSING
        if (isTargetVisible()) return@withTimeoutOrNull ChatSearchLocation.FOUND
        yield()
    }
    @Suppress("UNREACHABLE_CODE")
    ChatSearchLocation.NOT_READY
} ?: ChatSearchLocation.NOT_READY

/** Owned on the UI thread. A cancelled older jump cannot release a newer jump's guard. */
internal class ChatSearchViewportGuard {
    private var owner: Any? = null
    private val _active = MutableStateFlow(false)
    val active = _active.asStateFlow()

    fun acquire(): Any = Any().also { owner = it; _active.value = true }
    fun release(token: Any) {
        if (owner === token) { owner = null; _active.value = false }
    }
}
