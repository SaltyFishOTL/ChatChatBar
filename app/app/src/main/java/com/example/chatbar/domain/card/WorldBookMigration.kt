package com.example.chatbar.domain.card

import com.example.chatbar.data.local.JsonFileStorage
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
        var migrated = 0
        characterRepository.getAll().forEach { card ->
            val ids = mutableListOf<String>()
            ids += card.worldBookIds
            // Explicit IDs keep pointing to standalone books. A legacy binding to
            // the embedded book is represented by the persisted ID appended below.
            card.boundWorldBookId?.takeIf { it.isNotBlank() && it != card.characterBook?.id }?.let { ids += it }
            card.characterBook?.let { embedded ->
                val inheritsParentSource = embedded.sourcePresetKey.isNullOrBlank() && card.sourcePresetKey != null
                val source = embedded.copy(
                    name = embedded.name.ifBlank { "${card.name} 世界书" },
                    sourcePresetKey = if (inheritsParentSource) card.sourcePresetKey else embedded.sourcePresetKey,
                    sourcePresetVersion = if (inheritsParentSource) card.sourcePresetVersion else embedded.sourcePresetVersion
                )
                ids += persistEmbedded(
                    source, card.id,
                    preserveSource = !embedded.sourcePresetKey.isNullOrBlank(),
                    explicitDeclaration = embedded.takeIf { it.id in card.worldBookIds }
                )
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

    private suspend fun persistEmbedded(
        book: WorldBook, cardId: String, preserveSource: Boolean, explicitDeclaration: WorldBook?
    ): String {
        if (book.id.isNotBlank()) {
            val existing = worldBookRepository.getById(book.id, requireReadable = true)
            if (existing == null) {
                worldBookRepository.save(book)
                return book.id
            }
            if (existing.sameLegacyContent(book, preserveSource)) return book.id
            // The explicitly bound original owns its entry IDs. Only compare this
            // exact book, never a retry copy or another book with similar content.
            // Compare the declaration before inheriting the parent card's source.
            if (explicitDeclaration != null && existing.sourcePresetVersion == explicitDeclaration.sourcePresetVersion &&
                WorldBookReusePolicy.packagedDependencies(listOf(existing), explicitDeclaration).size == 1
            ) return book.id
        }

        // A retry after saving the separate book must reuse the same ID and entry IDs.
        var attempt = 0
        while (true) {
            val id = migrationId("book", cardId, book.id, attempt.toString())
            val copy = book.copy(id = id, entries = book.entries.mapIndexed { index, entry ->
                entry.copy(id = migrationId("entry", id, entry.id, index.toString()))
            })
            val existing = worldBookRepository.getById(id, requireReadable = true)
            if (existing == null) {
                worldBookRepository.save(copy)
                return id
            }
            if (existing.sameLegacyContent(copy, preserveSource)) return id
            attempt++
        }
    }

    private fun WorldBook.sameLegacyContent(other: WorldBook, preserveSource: Boolean): Boolean =
        (!preserveSource || (sourcePresetKey == other.sourcePresetKey && sourcePresetVersion == other.sourcePresetVersion)) &&
        copy(sourcePresetKey = null, sourcePresetVersion = null, createdAt = 0, updatedAt = 0) ==
            other.copy(sourcePresetKey = null, sourcePresetVersion = null, createdAt = 0, updatedAt = 0)

    private companion object {
        const val STATE_TYPE = "world_book_migration_state"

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
