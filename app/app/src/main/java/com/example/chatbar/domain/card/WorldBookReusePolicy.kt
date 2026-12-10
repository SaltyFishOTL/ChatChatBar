package com.example.chatbar.domain.card

import com.example.chatbar.data.local.entity.WorldBook

object WorldBookReusePolicy {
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
