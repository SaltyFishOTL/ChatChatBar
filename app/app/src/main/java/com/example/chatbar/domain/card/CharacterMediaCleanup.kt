package com.example.chatbar.domain.card

import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import java.nio.file.Files
import java.nio.file.Paths

internal fun CharacterCard.assetPaths(): List<String> = buildList {
    avatar?.let(::add)
    chatBackground?.let(::add)
    addAll(chatBackgroundImages)
    characters.mapNotNullTo(this) { it.appearanceImage }
    customDocuments.mapTo(this) { it.filePath }
}.filter(String::isNotBlank).distinct()

internal object CharacterMediaCleanup {
    private val owners = setOf(
        "character_cards", "chat_sessions", "chat_messages", "edit_drafts", "save_slots", "player_setting",
        "moment_posts", "moment_tasks", "novelai_generation_history", "novelai_studio_draft",
        "novelai_studio_history_undo", "novelai_studio_guidance_checkpoint"
    )

    suspend fun deleteUnreferenced(storage: JsonFileStorage, paths: Iterable<String>) {
        val candidates = paths.mapNotNull(storage::canonicalCharacterMediaPath).toSet()
        storage.deleteUnreferencedRegisteredMedia(candidates, owners) { path -> Files.deleteIfExists(Paths.get(path)) }
    }
}
