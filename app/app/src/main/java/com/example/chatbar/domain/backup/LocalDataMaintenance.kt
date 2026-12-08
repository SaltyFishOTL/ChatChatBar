package com.example.chatbar.domain.backup

import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import com.example.chatbar.domain.chat.SaveSlotRecoveryRequired

/** A process-wide admission barrier. Leases may cross coroutine/thread boundaries. */
object LocalDataMaintenance {
    private val monitor = Any()
    private var accesses = 0
    private var exclusive = false
    private var waitingRequests = 0
    private val exclusiveOwner = ThreadLocal<Boolean>()
    private val _blocked = MutableStateFlow(false)
    val blocked = _blocked.asStateFlow()
    private val _backgroundBlocked = MutableStateFlow(false)
    internal val backgroundBlocked = _backgroundBlocked.asStateFlow()

    internal class BackgroundMaintenanceRequested : CancellationException("Background cleanup yielded to user maintenance")

    internal fun checkBackgroundAccess() {
        if (_backgroundBlocked.value) throw BackgroundMaintenanceRequested()
    }

    fun enter(): Closeable = checkNotNull(tryEnter()) { "正在迁移本地数据，请完成后重试" }

    internal fun tryEnter(): Closeable? {
        synchronized(monitor) {
            if (exclusive && exclusiveOwner.get() != true) return null
            accesses++
        }
        var closed = false
        return Closeable {
            synchronized(monitor) {
                if (!closed) {
                    closed = true
                    accesses--
                }
            }
        }
    }

    inline fun <T> access(block: () -> T): T = enter().use { block() }

    internal suspend fun <T> restoreSessionExclusively(block: suspend () -> T): T {
        val lease = acquire()
        var requiresRestart = false
        try {
            return withContext(exclusiveOwner.asContextElement(true)) { block() }
        } catch (error: SaveSlotRecoveryRequired) {
            requiresRestart = true
            throw error
        } finally {
            if (!requiresRestart) lease.close()
        }
    }

    suspend fun acquire(): Closeable {
        // Ordinary work still drains without cancellation. Only opt-in cleanup yields to waiting maintenance.
        synchronized(monitor) { waitingRequests++; _backgroundBlocked.value = true }
        try {
            var quietSamples = 0
            repeat(100) {
                synchronized(monitor) {
                    if (!exclusive && accesses == 0) {
                        // Allow already-scheduled draft/pref writes to enter before taking a snapshot.
                        if (++quietSamples >= 8) {
                            exclusive = true
                            _blocked.value = true
                            return Closeable {
                                synchronized(monitor) {
                                    exclusive = false
                                    _blocked.value = false
                                    _backgroundBlocked.value = waitingRequests > 0
                                }
                            }
                        }
                    } else quietSamples = 0
                    check(!exclusive) { "已有数据迁移正在进行" }
                }
                delay(20)
            }
            error("生成、索引或数据写入尚未完成，请稍后重试")
        } finally {
            synchronized(monitor) {
                waitingRequests--
                _backgroundBlocked.value = exclusive || waitingRequests > 0
            }
        }
    }
}
