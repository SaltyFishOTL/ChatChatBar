package com.example.chatbar.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Known DTO projection of committed files. A reload must not overwrite a newer
 * publication with the snapshot it read before that publication. Revision and
 * contents form one CAS value, including when contents later return to A. */
internal class PublishedEntityCache<T>(
    private val order: Comparator<T>, private val identity: (T) -> String
) {
    private data class Snapshot<T>(val revision: Long, val values: List<T>, val refreshWarning: String? = null)
    private val state = MutableStateFlow(Snapshot<T>(0, emptyList()))
    val values: Flow<List<T>> = state.map { it.values }.distinctUntilChanged()
    val refreshWarning: Flow<String?> = state.map { it.refreshWarning }.distinctUntilChanged()
    val current: List<T> get() = state.value.values

    fun published(value: T) {
        state.update { before ->
            Snapshot(before.revision + 1,
                (before.values.filterNot { identity(it) == identity(value) } + value).sortedWith(order), before.refreshWarning)
        }
    }

    fun removed(id: String) {
        state.update { Snapshot(it.revision + 1, it.values.filterNot { value -> identity(value) == id }, it.refreshWarning) }
    }

    suspend fun reload(load: suspend (requireComplete: Boolean) -> List<T>) = reload(null, load)

    // A later read failure cannot turn an already published write into a failed
    // write. Keep the last-good rows and report the refresh problem separately.
    suspend fun reloadAfterCommit(warning: String, load: suspend (Boolean) -> List<T>) = reload(warning, load)

    private suspend fun reload(warning: String?, load: suspend (Boolean) -> List<T>) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val before = state.value
            // The completeness requirement belongs to this exact CAS snapshot,
            // not a separate initialize() flag. A first successful publication
            // is already last-good data, even before initialize() has returned.
            val loaded = try {
                load(before.revision != 0L).sortedWith(order)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (warning == null) throw failure
                currentCoroutineContext().ensureActive()
                val message = "$warning：${failure.message ?: "请稍后重试"}"
                if (state.compareAndSet(before, Snapshot(before.revision + 1, before.values, message))) return
                continue
            }
            if (state.compareAndSet(before, Snapshot(before.revision + 1, loaded))) return
        }
    }
}
