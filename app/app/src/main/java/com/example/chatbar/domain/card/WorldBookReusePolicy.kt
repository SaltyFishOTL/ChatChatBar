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
            Triple(key, source.sourcePresetVersion.takeIf { key != null }, source.id)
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

    fun findReusable(
        source: WorldBook,
        existing: Iterable<WorldBook>,
        requestedDependencies: List<WorldBook> = listOf(source)
    ): WorldBook? {
        val sourcePresetKey = source.sourcePresetKey?.takeIf { it.isNotBlank() }
        if (sourcePresetKey != null) {
            val matches = existing.filter { it.sourcePresetKey == sourcePresetKey }
            val requested = requestedDependencies.filter { it.sourcePresetKey == sourcePresetKey }
            // Keep the existing single-source local-edit behavior. A package
            // explicitly requesting several bindings must not collapse them.
            if (matches.size == 1 && requested.size == 1) return matches.single()
            matches.firstOrNull { it.id == source.id &&
                (source.sourcePresetVersion == null || it.sourcePresetVersion == source.sourcePresetVersion)
            }?.let { return it }
            // A version fallback may not consume another request's declared
            // local identity, even when that request appears later in the package.
            val unclaimed = matches.filterNot { local ->
                requested.any { request -> request.id == local.id &&
                    (request.sourcePresetVersion == null || request.sourcePresetVersion == local.sourcePresetVersion)
                }
            }
            val version = source.sourcePresetVersion ?: return null
            if (requested.count { it.sourcePresetVersion == version } > 1) return null
            return unclaimed.singleOrNull { it.sourcePresetVersion == version }
        }

        val sourceName = source.name.takeIf { it.isNotBlank() } ?: return null
        return existing.firstOrNull { NamePolicy.isSame(it.name, sourceName) }
    }
}
