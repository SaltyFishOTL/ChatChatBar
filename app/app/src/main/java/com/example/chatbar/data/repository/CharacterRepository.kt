package com.example.chatbar.data.repository

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.domain.card.CharacterSpeakerNamePolicy
import com.example.chatbar.domain.card.CharacterSpeakerRawRepresentation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 角色卡片仓库
 */
class CharacterRepository(private val storage: JsonFileStorage) {

    companion object {
        private const val ENTITY_TYPE = "character_cards"
    }

    private val projection = PublishedEntityCache<CharacterCard>(compareByDescending { it.updatedAt }) { it.id }
    val characters: Flow<List<CharacterCard>> = projection.values
    val refreshWarning: Flow<String?> = projection.refreshWarning
    internal val cachedCharacters: List<CharacterCard> get() = projection.current

    private val initializationMutex = Mutex()
    @Volatile private var initialized = false

    /** 初始化 - 从磁盘加载全部角色卡 */
    suspend fun initialize() {
        if (initialized) return
        initializationMutex.withLock {
            if (initialized) return
            refreshCache()
            initialized = true
        }
    }

    private suspend fun refreshCache() {
        projection.reload { requireComplete -> storage.loadAll(ENTITY_TYPE, CharacterCard.serializer(), requireComplete = requireComplete) }
    }

    private suspend fun refreshAfterCommit() {
        projection.reloadAfterCommit("角色卡变更已保存，但列表刷新失败") { requireComplete ->
            storage.loadAll(ENTITY_TYPE, CharacterCard.serializer(), requireComplete = requireComplete)
        }
    }

    suspend fun getAll(): List<CharacterCard> {
        initialize()
        return projection.current
    }

    suspend fun getById(id: String, requireReadable: Boolean = false): CharacterCard? {
        return storage.loadEntity(ENTITY_TYPE, id, CharacterCard.serializer(), requireReadable)
    }

    suspend fun save(card: CharacterCard) {
        storage.saveEntityWithPublication(ENTITY_TYPE, card.id, card, CharacterCard.serializer(), projection::published)
        refreshAfterCommit()
    }

    /** Startup owns names only; never serialize an entire old card to normalize them. */
    internal suspend fun normalizeSpeakerNamesForMigration(expected: CharacterCard): Boolean {
        val normalized = CharacterSpeakerNamePolicy.normalizeUnique(expected.characters)
        if (normalized == expected.characters) return false
        val planned = expected.copy(characters = normalized)
        val caller = currentCoroutineContext()
        val changed = withContext(NonCancellable) {
            storage.rewriteEntityIfUnchanged(ENTITY_TYPE, expected.id, expected, planned,
                CharacterCard.serializer(), checkAdmission = { caller.ensureActive() },
                onPublished = projection::published,
                // Publish only the row observed under the storage lock. A skipped
                // rewrite must not trigger a strict reread of unrelated cards.
                onStale = { current ->
                    if (current == null) projection.removed(expected.id)
                    else {
                        check(current.id == expected.id) { "角色卡记录归属不匹配" }
                        projection.published(current)
                    }
                }) { input, output ->
                CharacterSpeakerRawRepresentation.copy(input, output, expected, planned)
            }
        }
        caller.ensureActive()
        if (changed) refreshAfterCommit()
        return changed
    }

    suspend fun update(card: CharacterCard) {
        val updated = card.copy(updatedAt = System.currentTimeMillis())
        save(updated)
    }

    suspend fun delete(id: String) {
        storage.deleteEntityWithPublication<CharacterCard>(ENTITY_TYPE, id, requireSuccess = true, onRemoved = { projection.removed(id) })
    }

    internal suspend fun deleteWhen(id: String, matches: (CharacterCard) -> Boolean): Boolean {
        if (!storage.deleteEntityWhenWithPublication(ENTITY_TYPE, id, CharacterCard.serializer(), matches) { projection.removed(id) }) return false
        return true
    }

    suspend fun exists(id: String): Boolean {
        return storage.exists(ENTITY_TYPE, id)
    }

    /** 搜索角色卡（名称模糊匹配） */
    suspend fun search(query: String): List<CharacterCard> {
        return getAll().filter { card ->
            card.name.contains(query, ignoreCase = true) ||
                card.characters.any { it.name.contains(query, ignoreCase = true) }
        }
    }
}
