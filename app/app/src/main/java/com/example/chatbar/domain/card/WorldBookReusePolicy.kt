package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook

object WorldBookReusePolicy {
    // A package-local ID and a declared preset key are separate namespaces.
    // This selects dependencies for import, not historical stored versions.
    internal fun distinctDependencies(sources: Iterable<WorldBook>): List<WorldBook> =
        sources.distinctBy { source ->
            val key = source.sourcePresetKey?.takeIf { it.isNotBlank() }
            (key != null) to (key ?: source.id)
        }

    fun findReusable(source: WorldBook, existing: Iterable<WorldBook>): WorldBook? {
        val sourcePresetKey = source.sourcePresetKey?.takeIf { it.isNotBlank() }
        if (sourcePresetKey != null) {
            // A declared source identifies the dependency even when it is absent locally.
            // Name fallback is only for incoming books without a source identity.
            return existing.firstOrNull { it.sourcePresetKey == sourcePresetKey }
        }

        val sourceName = source.name.takeIf { it.isNotBlank() } ?: return null
        return existing.firstOrNull { NamePolicy.isSame(it.name, sourceName) }
    }
}
