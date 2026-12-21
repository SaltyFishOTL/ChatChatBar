package com.example.chatbar.domain.chat

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ChatSearchOperationTest {
    @Test fun activeResultAndReadErrorArePublishedNormally() = runTest {
        val page = ChatSearchPage(emptyList(), 0, 200)
        val seen = mutableListOf<Any>()
        performChatSearch({ page }, { seen.add(it) }, { seen.add(it) })
        val error = IOException("synthetic read error")
        performChatSearch({ throw error }, { seen.add(it) }, { seen.add(it) })
        assertEquals(listOf(page, error), seen)
    }

    @Test fun cancelledLateIOExceptionCannotOverwriteNewQueryState() = runTest {
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val newer = ChatSearchPage(emptyList(), 7, 200)
        var state: Any = newer
        val old = launch {
            performChatSearch({ withContext(NonCancellable) {
                entered.complete(Unit); release.await(); throw IOException("late read failure")
            } }, { state = it }, { state = it })
        }
        entered.await(); old.cancel(); release.complete(Unit); old.join()
        assertSame(newer, state)
    }

    @Test fun cancelledLateSuccessCannotPublishOverNewerResult() = runTest {
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val newer = ChatSearchPage(emptyList(), 7, 200)
        var state = newer
        val old = launch {
            performChatSearch({ withContext(NonCancellable) {
                entered.complete(Unit); release.await(); ChatSearchPage(emptyList(), 1, 200)
            } }, { state = it }, { fail("cancelled load must not publish") })
        }
        entered.await(); old.cancel(); release.complete(Unit); old.join()
        assertSame(newer, state)
    }

    @Test fun rejectedScrollLeavesNavigationActive() = runTest {
        val ids = listOf("hit")
        val result = locateChatSearchResult("hit", { ids }, { ids },
            { throw CancellationException("drag already active") }, { fail(); false })
        assertEquals(ChatSearchLocation.INTERRUPTED, result)
        currentCoroutineContext().ensureActive()
    }

    @Test fun dragCancellingScrollJobLeavesNavigationActive() = runTest {
        val ids = listOf("bookmark")
        val result = locateChatSearchResult("bookmark", { ids }, { ids },
            { currentCoroutineContext().cancel(); awaitCancellation() }, { fail(); false })
        assertEquals(ChatSearchLocation.INTERRUPTED, result)
        currentCoroutineContext().ensureActive()
    }

    @Test fun cancellingNavigationDuringScrollDoesNotReportInterruption() = runTest {
        val started = CompletableDeferred<Unit>()
        val job = launch {
            locateChatSearchResult("hit", { listOf("hit") }, { listOf("hit") },
                { started.complete(Unit); awaitCancellation() }, { false })
            fail("cancelled navigation returned a result")
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }

    @Test fun normalScrollConfirmsTargetIdentity() = runTest {
        val ids = listOf("before", "target", "after"); var scrolled = -1
        assertEquals(ChatSearchLocation.FOUND, locateChatSearchResult("target", { ids }, { ids },
            { scrolled = it }, { ids.getOrNull(scrolled) == "target" }))
        assertEquals(1, scrolled)
    }

    @Test fun deletionWhileAwaitingLayoutReturnsMissingWithoutScrollingOtherRow() = runTest {
        var ids = listOf("target", "other"); var scrolled = false
        val result = locateChatSearchResult("target", { ids }, {
            ids = listOf("other"); ids
        }, { scrolled = true }, { true })
        assertEquals(ChatSearchLocation.MISSING, result)
        assertFalse(scrolled)
    }

    @Test fun changedPageIndexRequiresActualTargetVisibleBeforeSuccess() = runTest {
        var ids = listOf("target", "other"); val positions = mutableListOf<Int>(); var at = -1
        val result = locateChatSearchResult("target", { ids }, { ids }, {
            positions.add(it)
            if (positions.size == 1) ids = listOf("inserted", "target", "other")
            at = it
        }, { ids.getOrNull(at) == "target" })
        assertEquals(ChatSearchLocation.FOUND, result)
        assertEquals(listOf(0, 1), positions)
        assertEquals("target", ids[at])
    }

    @Test fun targetDeletedDuringScrollIsNotReportedAsFound() = runTest {
        var ids = listOf("target", "other")
        assertEquals(ChatSearchLocation.MISSING, locateChatSearchResult("target", { ids }, { ids },
            { ids = listOf("other") }, { true }))
    }

    @Test fun layoutThatNeverArrivesHasBoundedFailure() = runTest {
        assertEquals(ChatSearchLocation.NOT_READY, locateChatSearchResult("target", { listOf("target") },
            { awaitCancellation() }, { fail("not rendered") }, { false }, timeoutMillis = 20))
    }

    @Test fun missingTargetAndOuterCancellationRetainTheirMeaning() = runTest {
        assertEquals(ChatSearchLocation.MISSING, locateChatSearchResult("gone", { emptyList() },
            { fail("missing must not await layout"); emptyList() }, { fail() }, { false }))
        val entered = CompletableDeferred<Unit>()
        val job = launch {
            locateChatSearchResult("target", { listOf("target") }, {
                entered.complete(Unit); awaitCancellation()
            }, { fail() }, { false })
            fail("outer cancellation must propagate")
        }
        entered.await(); job.cancelAndJoin(); assertTrue(job.isCancelled)
    }
    @Test fun olderCancelledJumpCannotReleaseNewerViewportGuard() = runTest {
        val guard = ChatSearchViewportGuard()
        val olderReady = CompletableDeferred<Unit>(); val releaseOlder = CompletableDeferred<Unit>()
        val older = launch {
            val token = guard.acquire()
            try { withContext(NonCancellable) { olderReady.complete(Unit); releaseOlder.await() } }
            finally { guard.release(token) }
        }
        olderReady.await()
        older.cancel()
        val newer = guard.acquire()
        releaseOlder.complete(Unit); older.join()
        assertTrue(guard.active.value)
        guard.release(newer); assertFalse(guard.active.value)
    }

    @Test fun ordinaryAndRepeatedReleaseOnlyAffectOwnViewportGuard() {
        val guard = ChatSearchViewportGuard()
        val token = guard.acquire(); assertTrue(guard.active.value)
        guard.release(token); assertFalse(guard.active.value)
        val newer = guard.acquire()
        guard.release(token); assertTrue(guard.active.value)
        guard.release(newer); assertFalse(guard.active.value)
    }

}
