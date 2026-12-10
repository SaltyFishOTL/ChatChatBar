package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook

object WorldBookReusePolicy {
    // A catalog requests one resolved dependency per declared source key.
    internal fun distinctDependencies(sources: Iterable<WorldBook>): List<WorldBook> =
        sources.distinctBy { source ->
            val key = source.sourcePresetKey?.takeIf { it.isNotBlank() }
            (key != null) to (key ?: source.id)
        }

    // Explicit package books are stored bindings, so versions/IDs must survive.
    // The old inline field only supplements dependencies absent from that list.
    internal fun packagedDependencies(books: List<WorldBook>, embedded: WorldBook?): List<WorldBook> {
        val explicit = books.distinctBy { source ->
            val key = source.sourcePresetKey?.takeIf { it.isNotBlank() }
            // These fields are normalized/recreated by import. Every other
            // payload difference remains an independent explicit dependency.
            // Entry IDs are also rebuilt when an imported book is created.
            source.copy(
                name = NamePolicy.normalize(source.name),
                entries = source.entries.map { it.copy(id = "") },
                sourcePresetKey = key,
                sourcePresetVersion = source.sourcePresetVersion.takeIf { key != null },
                createdAt = 0, updatedAt = 0
            )
        }
        val fallback = embedded?.takeUnless { source ->
            val key = source.sourcePresetKey?.takeIf { it.isNotBlank() }
            explicit.any { existing ->
                if (key != null) existing.sourcePresetKey == key
                else existing.sourcePresetKey.isNullOrBlank() && existing.id == source.id
            }
        }
        return explicit + listOfNotNull(fallback)
    }

    fun findReusable(source: WorldBook, existing: Iterable<WorldBook>): WorldBook? =
        reusablePackagedDependencies(listOf(source), existing.toList()).single()

    // Choose all existing bindings before materializing new books. Stronger
    // declared identity/source matches are protected from weaker name matching.
    internal fun reusablePackagedDependencies(
        sources: List<WorldBook>,
        existing: List<WorldBook>
    ): List<WorldBook?> {
        val original = existing.toList()
        val selected = arrayOfNulls<WorldBook>(sources.size)
        val proposed = sources.map { declaredIdentity(it, original) }
        val taken = mutableSetOf<String>()
        proposed.indices.filter { proposed[it] != null }.groupBy { proposed[it]!!.id }
            .forEach { (id, claimants) ->
                // Even a contested identity is unavailable to weaker fallback.
                taken += id
                val specific = claimants.filter { sources[it].sourcePresetVersion != null }
                val owner = (if (specific.isNotEmpty()) specific else claimants).singleOrNull()
                if (owner != null) selected[owner] = proposed[owner]
            }
        sources.forEachIndexed { index, source ->
            if (selected[index] == null && source.declaredKey() != null) {
                selected[index] = declaredFallback(source, original, sources, taken)
                selected[index]?.let { taken += it.id }
            }
        }
        sources.forEachIndexed { index, source ->
            if (selected[index] == null && source.declaredKey() == null) {
                selected[index] = nameFallback(source, original, sources, taken)
                selected[index]?.let { taken += it.id }
            }
        }
        return selected.toList()
    }

    private fun declaredIdentity(source: WorldBook, original: List<WorldBook>): WorldBook? {
        val key = source.declaredKey() ?: return null
        return original.singleOrNull { it.id == source.id && it.declaredKey() == key &&
            (source.sourcePresetVersion == null || it.sourcePresetVersion == source.sourcePresetVersion)
        }
    }

    private fun declaredFallback(
        source: WorldBook,
        original: List<WorldBook>,
        requested: List<WorldBook>,
        taken: Set<String>
    ): WorldBook? {
        val key = source.declaredKey() ?: return null
        val allMatches = original.filter { it.declaredKey() == key }
        val requests = requested.filter { it.declaredKey() == key }
        val available = allMatches.filterNot { it.id in taken }
        // Local-edit compatibility depends on the original stored set, never
        // on a set reduced by another selection or enlarged by materialization.
        if (allMatches.size == 1 && requests.size == 1) return available.singleOrNull()
        val version = source.sourcePresetVersion ?: return null
        if (requests.count { it.sourcePresetVersion == version } != 1) return null
        return available.singleOrNull { it.sourcePresetVersion == version }
    }

    private fun nameFallback(
        source: WorldBook,
        original: List<WorldBook>,
        requested: List<WorldBook>,
        taken: Set<String>
    ): WorldBook? {
        val name = source.name.takeIf { it.isNotBlank() } ?: return null
        if (requested.count { it.declaredKey() == null && NamePolicy.isSame(it.name, name) } != 1) return null
        return original.singleOrNull { it.id !in taken && NamePolicy.isSame(it.name, name) }
    }

    private fun WorldBook.declaredKey(): String? = sourcePresetKey?.takeIf { it.isNotBlank() }
}
