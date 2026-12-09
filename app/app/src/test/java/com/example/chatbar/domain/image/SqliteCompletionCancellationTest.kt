package com.example.chatbar.domain.image

import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import android.os.OperationCanceledException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SqliteCompletionCancellationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun firstSnapshotCancellationCannotBecomeNativeSqlFailure() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val signalReady = CompletableDeferred<CancellationSignal>()
        var gated = true
        val factory = SQLiteDatabase.CursorFactory { _, driver, table, query ->
            object : SQLiteCursor(driver, table, query) {
                override fun getCount(): Int {
                    if (gated) {
                        gated = false
                        entered.countDown()
                        check(release.await(10, TimeUnit.SECONDS)) { "cursor gate not released" }
                    }
                    return super.getCount()
                }
            }
        }
        val file = temp.newFile("history.sqlite")
        SQLiteDatabase.openOrCreateDatabase(file, factory).use { db ->
            db.execSQL("CREATE TABLE history (id TEXT PRIMARY KEY, prompt TEXT NOT NULL)")
            db.execSQL("INSERT INTO history VALUES ('one', 'keep exact synthetic prompt')")
            val outcome = runCatching {
                coroutineScope {
                    val releaseAfterCancel = launch(Dispatchers.Default) {
                        val signal = signalReady.await()
                        withTimeout(10_000) { while (!signal.isCanceled) yield() }
                        release.countDown()
                    }
                    try {
                        channelFlow {
                            launch(Dispatchers.IO) {
                                withCompletionCancellation { signal ->
                                    signalReady.complete(signal)
                                    db.rawQuery("SELECT prompt FROM history", null, signal).use {
                                        while (it.moveToNext()) it.getString(0)
                                    }
                                }
                            }
                            send("cached snapshot")
                        }.first {
                            withContext(Dispatchers.IO) {
                                check(entered.await(10, TimeUnit.SECONDS)) { "query never reached cursor read" }
                            }
                            true
                        }
                    } finally {
                        release.countDown()
                        releaseAfterCancel.cancelAndJoin()
                    }
                }
            }
            assertNull("Normal first() cancellation must not fail its collector: $outcome", outcome.exceptionOrNull())
            assertEquals("cached snapshot", outcome.getOrThrow())
            // The same open database and authoritative row remain usable after cancellation.
            withCompletionCancellation { signal ->
                db.rawQuery("SELECT id, prompt FROM history", null, signal).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("one", it.getString(0))
                    assertEquals("keep exact synthetic prompt", it.getString(1))
                    assertFalse(it.moveToNext())
                }
            }
        }
    }

    @Test fun cancelledChildDoesNotTurnIntoParentFailure() = runBlocking {
        val entered = CompletableDeferred<CancellationSignal>()
        val release = CountDownLatch(1)
        val outcome = runCatching {
            coroutineScope {
                val child = launch(Dispatchers.IO) {
                    withCompletionCancellation { signal ->
                        entered.complete(signal)
                        check(release.await(10, TimeUnit.SECONDS))
                        signal.throwIfCanceled()
                    }
                }
                try {
                    val signal = entered.await()
                    child.cancel()
                    withTimeout(10_000) { while (!signal.isCanceled) yield() }
                    release.countDown()
                    child.join()
                } finally {
                    release.countDown()
                    child.cancelAndJoin()
                }
            }
        }
        assertNull("Cancelled child must remain cancellation: $outcome", outcome.exceptionOrNull())
    }

    @Test fun activeNativeCancellationIsStillAnError() = runBlocking {
        val expected = OperationCanceledException("synthetic native cancellation while job active")
        val actual = runCatching { withCompletionCancellation<Unit> { throw expected } }.exceptionOrNull()
        assertOriginalFailure(expected, actual)
    }

    @Test fun independentlyCancelledNativeQueryStillFailsWhileCallerIsActive() = runBlocking {
        SQLiteDatabase.create(null).use { db ->
            val actual = runCatching {
                withCompletionCancellation { signal ->
                    signal.cancel()
                    db.rawQuery("SELECT 1", null, signal).use { it.moveToFirst() }
                }
            }.exceptionOrNull()
            assertTrue(actual is OperationCanceledException)
            assertEquals(7, withCompletionCancellation { signal ->
                db.rawQuery("SELECT 7", null, signal).use { assertTrue(it.moveToFirst()); it.getInt(0) }
            })
        }
    }

    @Test fun successAndUnrelatedFailureKeepTheirOriginalResults() = runBlocking {
        assertEquals("unchanged", withCompletionCancellation { "unchanged" })
        val expected = IllegalStateException("synthetic non-cancellation failure")
        assertOriginalFailure(expected, runCatching { withCompletionCancellation<Unit> { throw expected } }.exceptionOrNull())
    }

    private fun assertOriginalFailure(expected: Throwable, actual: Throwable?) {
        assertEquals(expected.javaClass, actual?.javaClass)
        assertEquals(expected.message, actual?.message)
        // Coroutine debug stack recovery may copy the exception and retain the original
        // as its cause. Verify the original diagnostic survives in either runtime mode.
        assertTrue(generateSequence(actual) { it.cause }.any { it === expected })
    }
}
