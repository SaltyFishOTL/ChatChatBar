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
    private data class Snapshot<T>(
        val revision: Long,
        val values: List<T>,
        val refreshWarning: String? = null,
        val loadedFromDisk: Boolean = false
    )
    private val state = MutableStateFlow(Snapshot<T>(0, emptyList()))
    val values: Flow<List<T>> = state.map { it.values }.distinctUntilChanged()
    val refreshWarning: Flow<String?> = state.map { it.refreshWarning }.distinctUntilChanged()
    val current: List<T> get() = state.value.values

    fun published(value: T) {
        state.update { before ->
            before.copy(revision = before.revision + 1,
                values = (before.values.filterNot { identity(it) == identity(value) } + value).sortedWith(order))
        }
    }

    fun removed(id: String) {
        state.update { it.copy(revision = it.revision + 1, values = it.values.filterNot { value -> identity(value) == id }) }
    }

    suspend fun reload(load: suspend (requireComplete: Boolean) -> List<T>) = reload(null, load)

    // A later read failure cannot turn an already published write into a failed
    // write. Keep the last-good rows and report the refresh problem separately.
    suspend fun reloadAfterCommit(warning: String, load: suspend (Boolean) -> List<T>) = reload(warning, load)

    private suspend fun reload(warning: String?, load: suspend (Boolean) -> List<T>) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val before = state.value
            // A resumed deletion advances the CAS revision without loading a list.
            // Protect already published rows, and stay strict after any successful
            // list read, even when the last row has since been removed.
            val loaded = try {
                load(before.loadedFromDisk || before.values.isNotEmpty()).sortedWith(order)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (warning == null) throw failure
                currentCoroutineContext().ensureActive()
                val message = "$warning：${failure.message ?: "请稍后重试"}"
                if (state.compareAndSet(before, before.copy(revision = before.revision + 1, refreshWarning = message))) return
                continue
            }
            if (state.compareAndSet(before, Snapshot(before.revision + 1, loaded, loadedFromDisk = true))) return
        }
    }
}
