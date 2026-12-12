package com.example.chatbar.domain.draft

import java.nio.file.Path
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Private session-content leases; never acquire these while holding draft/owner mutation locks. */
internal object DraftAssetContentAccess {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<Path, Entry>()

    suspend fun <T> withSessions(paths: Collection<Path>, action: suspend () -> T): T {
        val held = synchronized(entries) {
            paths.distinct().sortedBy { it.toString() }.map { path ->
                val entry = entries.getOrPut(path) { Entry() }
                entry.users++
                path to entry
            }
        }
        suspend fun lock(index: Int): T = if (index == held.size) action()
            else held[index].second.mutex.withLock { lock(index + 1) }
        return try { lock(0) } finally {
            synchronized(entries) {
                held.forEach { (path, entry) ->
                    entry.users--
                    if (entry.users == 0) entries.remove(path)
                }
            }
        }
    }
}
