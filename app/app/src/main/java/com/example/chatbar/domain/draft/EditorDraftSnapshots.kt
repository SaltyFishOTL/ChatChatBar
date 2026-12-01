package com.example.chatbar.domain.draft

import com.example.chatbar.data.local.entity.EditorDraft
import com.example.chatbar.data.repository.EditorDraftRepository

/** Keeps the exact source snapshot as a deleted entity's draft moves to the new-item slot. */
internal class EditorDraftSnapshots {
    var current: EditorDraft? = null
    private var previous: EditorDraft? = null

    suspend fun save(repository: EditorDraftRepository, draft: EditorDraft, expected: EditorDraft?): EditorDraft? {
        val saved = repository.saveIfUnchanged(draft, expected) ?: return null
        previous = expected?.takeIf { it.id != saved.id } ?: previous
        current = saved
        return saved
    }

    suspend fun remove(repository: EditorDraftRepository, pending: EditorDraft?) {
        listOfNotNull(current ?: pending, previous).distinctBy { it.id }.forEach { repository.deleteIfUnchanged(it) }
        current = null
        previous = null
    }
}
