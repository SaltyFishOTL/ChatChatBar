package com.example.chatbar.data.repository

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class WorldBookRepository(private val storage: JsonFileStorage) {

    companion object {
        private const val ENTITY_TYPE = "world_books"
    }

    private val projection = PublishedEntityCache<WorldBook>(compareBy { it.name }) { it.id }
    val worldBooks: Flow<List<WorldBook>> = projection.values
    val refreshWarning: Flow<String?> = projection.refreshWarning

    private val initializationMutex = Mutex()
    @Volatile private var initialized = false

    suspend fun initialize() {
        if (initialized) return
        initializationMutex.withLock {
            if (initialized) return
            refreshCache()
            initialized = true
        }
    }

    private suspend fun refreshCache() {
        projection.reload { requireComplete -> storage.loadAll(ENTITY_TYPE, WorldBook.serializer(), requireComplete = requireComplete) }
    }

    private suspend fun refreshAfterCommit() {
        projection.reloadAfterCommit("世界书变更已保存，但列表刷新失败") { requireComplete ->
            storage.loadAll(ENTITY_TYPE, WorldBook.serializer(), requireComplete = requireComplete)
        }
    }

    suspend fun getAll(): List<WorldBook> {
        initialize()
        return projection.current
    }

    suspend fun getById(id: String, requireReadable: Boolean = false): WorldBook? {
        return storage.loadEntity(ENTITY_TYPE, id, WorldBook.serializer(), requireReadable)
    }

    suspend fun save(book: WorldBook) {
        storage.saveEntityWithPublication(ENTITY_TYPE, book.id, book.copy(updatedAt = System.currentTimeMillis()), WorldBook.serializer(), projection::published)
        refreshAfterCommit()
    }

    suspend fun delete(id: String) {
        storage.deleteEntityWithPublication<WorldBook>(ENTITY_TYPE, id, requireSuccess = true, onRemoved = { projection.removed(id) })
        refreshAfterCommit()
    }
}
