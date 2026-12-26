package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook

object WorldBookReusePolicy {
    // Only catalog supplements are unique by source. Explicit books are
    // compared by payload later, alongside any legacy inline declaration.
    internal fun supplementDependencies(explicit: List<WorldBook>, catalog: List<WorldBook>): List<WorldBook> {
        fun identity(book: WorldBook): Pair<Boolean, String> {
            val key = book.declaredKey()
            return (key != null) to (key ?: book.id)
        }
        val seen = explicit.mapTo(mutableSetOf(), ::identity)
        return explicit + catalog.filter { seen.add(identity(it)) }
    }

    // Explicit and legacy inline declarations use the same payload equivalence.
    // A shared source key alone cannot prove that one declaration replaces another.
    internal fun packagedDependencies(books: List<WorldBook>, embedded: WorldBook?): List<WorldBook> =
        (books + listOfNotNull(embedded)).distinctBy { source ->
            val key = source.sourcePresetKey?.takeIf { it.isNotBlank() }
            // Import rebuilds these fields. Preserve book identity, declared
            // source/version and every other authored payload difference.
            source.copy(
                name = NamePolicy.normalize(source.name),
                entries = source.entries.map { it.copy(id = "") },
                sourcePresetKey = key,
                sourcePresetVersion = source.sourcePresetVersion.takeIf { key != null },
                createdAt = 0, updatedAt = 0
            )
        }

    fun findReusable(source: WorldBook, existing: Iterable<WorldBook>): WorldBook? =
        reusablePackagedDependencies(listOf(source), existing.toList()).single()

    // Choose all existing bindings before materializing new books. Stronger
    // declared identity/source matches are protected from weaker name matching.
    internal fun reusablePackagedDependencies(
        sources: List<WorldBook>,
        existing: List<WorldBook>,
        localBindings: Map<String, WorldBook> = emptyMap(),
        presetKey: String? = null,
        presetVersion: Int? = null
    ): List<WorldBook?> {
        val original = existing.toList()
        val selected = arrayOfNulls<WorldBook>(sources.size)
        val taken = mutableSetOf<String>()
        // Only duplicate() can supply the very object read from a bound local file.
        // An embedded or imported descriptor with the same ID is not sufficient.
        sources.forEachIndexed { index, book ->
            if (book.declaredKey() == null && localBindings[book.id] === book && taken.add(book.id)) {
                selected[index] = book
            }
        }
        val proposed = sources.map { declaredIdentity(it, original) }
        proposed.indices.filter { proposed[it] != null }.groupBy { proposed[it]!!.id }
            .forEach { (id, claimants) ->
                // Even a contested identity is unavailable to weaker fallback.
                taken += id
                val specific = claimants.filter { sources[it].sourcePresetVersion != null }
                val owner = (if (specific.isNotEmpty()) specific else claimants).singleOrNull()
                if (owner != null) selected[owner] = proposed[owner]
            }
        // Only proven identity bindings can narrow a payload tie. Contested IDs
        // and earlier fallbacks must not break ties by declaration order.
        val boundIds = selected.mapNotNullTo(mutableSetOf()) { it?.id }
        sources.forEachIndexed { index, source ->
            if (selected[index] == null && source.declaredKey() != null) {
                selected[index] = declaredFallback(source, original, sources, taken, boundIds)
                selected[index]?.let { taken += it.id }
            }
        }
        sources.forEachIndexed { index, source ->
            if (selected[index] == null && source.declaredKey() == null) {
                selected[index] = nameFallback(source, original, sources, taken, presetKey, presetVersion)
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
        taken: Set<String>,
        boundIds: Set<String>
    ): WorldBook? {
        val key = source.declaredKey() ?: return null
        val allMatches = original.filter { it.declaredKey() == key }
        val requests = requested.filter { it.declaredKey() == key }
        val available = allMatches.filterNot { it.id in taken }
        // Local-edit compatibility depends on the original stored set, never
        // on a set reduced by another selection or enlarged by materialization.
        if (allMatches.size == 1 && requests.size == 1) return available.singleOrNull()
        val version = source.sourcePresetVersion
        val sameVersion = requests.filter { it.sourcePresetVersion == version }
        val stored = allMatches.filter { it.sourcePresetVersion == version }
        // With competing declarations, absence of a version is not enough
        // to claim a local row. Require a unique unversioned payload below.
        if (version != null && sameVersion.size == 1) {
            // A single requested book may still have multiple local siblings.
            stored.singleOrNull()?.takeUnless { it.id in taken }?.let { return it }
        }

        // Import regenerates ids and timestamps and may rename a colliding title.
        // Keep request-side uniqueness, even when one request already has a binding.
        val payload = source.importPayload()
        if (sameVersion.count { it.importPayload() == payload } != 1) return null
        return stored.singleOrNull { it.id !in boundIds && it.importPayload() == payload }?.takeUnless { it.id in taken }
    }

    private fun WorldBook.importPayload() = copy(
        id = "", name = "", entries = entries.map { it.copy(id = "") },
        createdAt = 0, updatedAt = 0
    )

    // Match the pair written on import without promoting a name to an identity claim.
    internal fun importSource(book: WorldBook, presetKey: String?, presetVersion: Int?): WorldBook =
        if (book.declaredKey() != null) book else book.copy(
            sourcePresetKey = presetKey?.takeIf { it.isNotBlank() },
            sourcePresetVersion = presetVersion
        )

    private fun nameFallback(
        source: WorldBook,
        original: List<WorldBook>,
        requested: List<WorldBook>,
        taken: Set<String>,
        presetKey: String?,
        presetVersion: Int?
    ): WorldBook? {
        val name = source.name.takeIf { it.isNotBlank() } ?: return null
        val sameName = requested.filter { it.declaredKey() == null && NamePolicy.isSame(it.name, name) }
        val effective = importSource(source, presetKey, presetVersion)
        val exact = original.filter { NamePolicy.isSame(it.name, name) }
        if (exact.size > 1) return null
        val local = exact.singleOrNull()
        // A package sibling may have generated this suffix even if the book
        // occupying its base name has since been renamed.
        val possibleCopy = requested.any { isCopyName(it.name, name) }
        if (local != null && sameName.size == 1 && local.id !in taken && !possibleCopy &&
            (effective.declaredKey() == null || (local.declaredKey() == effective.declaredKey() &&
                local.sourcePresetVersion == effective.sourcePresetVersion))
        ) return local

        // A contested name or suffix alone is not identity. Require one matching
        // declaration and one matching book, independent of import order.
        val payload = effective.namePayload()
        if (sameName.count { importSource(it, presetKey, presetVersion).namePayload() == payload } != 1) return null
        return original.singleOrNull { candidate ->
            val eligible = candidate.id == local?.id || (isCopyName(name, candidate.name) &&
                requested.none { NamePolicy.isSame(it.name, candidate.name) })
            eligible && candidate.namePayload() == payload
        }?.takeUnless { it.id in taken }
    }

    // Match the unkeyed representation written on import. A version is only
    // meaningful with a declared source. Keep keyed candidates distinct.
    private fun WorldBook.namePayload(): WorldBook {
        val payload = importPayload()
        return if (declaredKey() == null) payload.copy(sourcePresetKey = null, sourcePresetVersion = null)
        else payload
    }

    private fun isCopyName(base: String, candidate: String): Boolean {
        val name = NamePolicy.normalize(candidate)
        val prefix = NamePolicy.normalize(base) + " ("
        if (!name.startsWith(prefix, ignoreCase = true) || !name.endsWith(")")) return false
        val suffix = name.substring(prefix.length, name.lastIndex)
        val index = suffix.toIntOrNull() ?: return false
        return index >= 2 && suffix == index.toString()
    }

    private fun WorldBook.declaredKey(): String? = sourcePresetKey?.takeIf { it.isNotBlank() }
}
