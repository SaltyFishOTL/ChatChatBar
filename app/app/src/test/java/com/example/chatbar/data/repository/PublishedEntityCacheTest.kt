package com.example.chatbar.data.repository

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PublishedEntityCacheTest {
    private data class Item(val id: String, val name: String)
    private fun cache() = PublishedEntityCache<Item>(compareBy { it.name }) { it.id }

    @Test fun aReloadStartedBeforePublicationCannotUndoThatCommittedValue(): Unit = runBlocking {
        val cache = cache(); val old = Item("a", "Before"); val new = Item("a", "After")
        cache.published(old)
        val captured = CompletableDeferred<Unit>(); val resume = CompletableDeferred<Unit>()
        var reads = 0
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.reload {
                reads++
                if (reads == 1) { captured.complete(Unit); resume.await(); listOf(old) } else listOf(new)
            }
        }
        captured.await(); cache.published(new); resume.complete(Unit); refresh.join()
        assertEquals(2, reads); assertEquals(listOf(new), cache.current)
    }

    @Test fun publicationThenDeletionCannotBeUndoneByAnOlderReloadEvenIfTheListReturnsToEmpty(): Unit = runBlocking {
        val cache = cache(); val stale = Item("x", "Stale")
        val captured = CompletableDeferred<Unit>(); val resume = CompletableDeferred<Unit>(); var reads = 0
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.reload {
                reads++
                if (reads == 1) { captured.complete(Unit); resume.await(); listOf(stale) } else emptyList()
            }
        }
        captured.await(); cache.published(stale); cache.removed("x"); resume.complete(Unit); refresh.join()
        assertEquals(2, reads); assertTrue(cache.current.isEmpty())
    }

    @Test fun cancelledReloadDoesNotReplaceLastGoodContentsOrSwallowCancellation(): Unit = runBlocking {
        val cache = cache(); val retained = Item("a", "Retained"); cache.published(retained)
        val entered = CompletableDeferred<Unit>()
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.reload { entered.complete(Unit); awaitCancellation() }
        }
        entered.await(); refresh.cancelAndJoin()
        assertTrue(refresh.isCancelled); assertEquals(listOf(retained), cache.current)
    }

    @Test fun replacingOneIdentityPreservesOtherRecordsAndEstablishedSortOrder(): Unit = runBlocking {
        val cache = cache(); val other = Item("b", "Middle")
        cache.published(other); cache.published(Item("a", "Z")); cache.published(Item("a", "A"))
        assertEquals(listOf(Item("a", "A"), other), cache.current)
        cache.removed("a"); assertEquals(listOf(other), cache.current)
    }

    @Test fun deletionAloneIsNotAReadAndEvenAnEmptyDiskLoadEstablishesStrictness(): Unit = runBlocking {
        val cache = cache()
        cache.removed("gone")
        cache.reload { strict -> assertFalse(strict); emptyList() }
        cache.removed("other")
        cache.reload { strict -> assertTrue(strict); emptyList() }
    }

    @Test fun cancelledFirstLoadAfterDeletionCanRetryAndRetainsPublishedRows(): Unit = runBlocking {
        val cache = cache()
        cache.removed("gone")
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.reload { strict -> assertFalse(strict); awaitCancellation() }
        }
        cancelled.cancelAndJoin()
        assertTrue(cancelled.isCancelled)
        val item = Item("kept", "Retained")
        cache.published(item)
        cache.reloadAfterCommit("saved") { strict ->
            assertTrue(strict)
            throw java.io.IOException("unreadable")
        }
        assertEquals(listOf(item), cache.current)
        cache.removed(item.id)
        cache.reload { strict -> assertFalse(strict); emptyList() }
    }
}
