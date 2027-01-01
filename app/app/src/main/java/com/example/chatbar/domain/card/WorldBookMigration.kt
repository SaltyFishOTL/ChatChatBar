package com.example.chatbar.domain.card

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.WorldBookRepository
import java.util.UUID
import kotlinx.serialization.Serializable

class WorldBookMigration(
    private val storage: JsonFileStorage,
    private val characterRepository: CharacterRepository,
    private val worldBookRepository: WorldBookRepository
) {
    suspend fun run() {
        characterRepository.initialize()
        worldBookRepository.initialize()
        val resolver = EmbeddedBookResolver(worldBookRepository)
        var migrated = 0
        characterRepository.getAll().forEach { card ->
            val ids = mutableListOf<String>()
            ids += card.worldBookIds
            // Explicit IDs keep pointing to standalone books. A legacy binding to
            // the embedded book is represented by the persisted ID appended below.
            card.boundWorldBookId?.takeIf { it.isNotBlank() && it != card.characterBook?.id }?.let { ids += it }
            card.characterBook?.let { embedded ->
                ids += resolver.persist(card, embedded)
            }
            val normalizedIds = ids.filter { it.isNotBlank() }.distinct()
            if (normalizedIds != card.worldBookIds || card.characterBook != null || card.boundWorldBookId != null) {
                characterRepository.save(
                    card.copy(
                        worldBookIds = normalizedIds,
                        characterBook = null,
                        boundWorldBookId = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                migrated++
            }
        }
        storage.saveSingleton(
            STATE_TYPE,
            WorldBookMigrationState(lastRunAt = System.currentTimeMillis(), migratedCharacters = migrated),
            WorldBookMigrationState.serializer()
        )
    }

    private companion object {
        const val STATE_TYPE = "world_book_migration_state"
    }
}

// The same legacy declaration may be encountered before or during startup.
// Resolve it against the source card, without changing the card or its bindings.
internal class EmbeddedBookResolver(private val worldBookRepository: WorldBookRepository) {
    suspend fun persist(card: CharacterCard, raw: WorldBook, bound: WorldBook? = null): String {
        val inherits = raw.sourcePresetKey.isNullOrBlank() && card.sourcePresetKey != null
        val fallbackName = "${card.name} 世界书"
        val book = raw.copy(
            name = raw.name.ifBlank { fallbackName },
            sourcePresetKey = if (inherits) card.sourcePresetKey else raw.sourcePresetKey,
            sourcePresetVersion = if (inherits) card.sourcePresetVersion else raw.sourcePresetVersion
        )
        val explicit = raw.id in card.worldBookIds
        require(bound == null || (explicit && bound.id == raw.id))
        if (book.id.isNotBlank()) {
            val existing = bound ?: worldBookRepository.getById(book.id, requireReadable = true)
            if (existing == null) {
                worldBookRepository.save(book)
                return book.id
            }
            if (!explicit) {
                if (existing.sameLegacyContent(book, preserveSource = !raw.sourcePresetKey.isNullOrBlank())) return book.id
            } else {
                // Only this explicitly bound ID can be the raw or materialized declaration.
                if (WorldBookReusePolicy.matchesMigration(existing, raw, book, fallbackName)) return book.id
            }
        }

        // A retry after saving the separate book must reuse the same ID and entry IDs.
        var attempt = 0
        while (true) {
            val id = migrationId("book", card.id, book.id, attempt.toString())
            val copy = book.copy(id = id, entries = book.entries.mapIndexed { index, entry ->
                entry.copy(id = migrationId("entry", id, entry.id, index.toString()))
            })
            val existing = worldBookRepository.getById(id, requireReadable = true)
            if (existing == null) {
                worldBookRepository.save(copy)
                return id
            }
            if (existing.sameLegacyContent(copy, preserveSource = true)) return id
            attempt++
        }
    }

    private fun WorldBook.sameLegacyContent(other: WorldBook, preserveSource: Boolean): Boolean =
        (!preserveSource || (sourcePresetKey == other.sourcePresetKey && sourcePresetVersion == other.sourcePresetVersion)) &&
        copy(sourcePresetKey = null, sourcePresetVersion = null, createdAt = 0, updatedAt = 0) ==
            other.copy(sourcePresetKey = null, sourcePresetVersion = null, createdAt = 0, updatedAt = 0)

    private companion object {
        fun migrationId(vararg parts: String): String = UUID.nameUUIDFromBytes(
            parts.joinToString(prefix = "chatbar-world-book-migration:", separator = "") { "${it.length}:$it" }
                .toByteArray(Charsets.UTF_8)
        ).toString()
    }
}

@Serializable
private data class WorldBookMigrationState(
    val lastRunAt: Long,
    val migratedCharacters: Int
)
