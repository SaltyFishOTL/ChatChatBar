package com.example.chatbar.domain.draft

import java.nio.file.Path
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Private session-content leases; never acquire these while holding draft/owner mutation locks. */
internal object DraftAssetContentAccess {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<Path, Entry>()
    private data class RequestKey(val root: Path, val id: String)
    private val requests = mutableMapOf<RequestKey, Entry>()

    // Complete/cancel/resume for the same durable request remain serial, while
    // unrelated sessions do not share a whole-file content-read critical section.
    suspend fun <T> withRequest(root: Path, id: String, action: suspend () -> T): T {
        val key = RequestKey(root, id)
        val entry = synchronized(requests) {
            requests.getOrPut(key) { Entry() }.also { it.users++ }
        }
        return try { entry.mutex.withLock { action() } } finally {
            synchronized(requests) {
                entry.users--
                if (entry.users == 0) requests.remove(key)
            }
        }
    }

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
