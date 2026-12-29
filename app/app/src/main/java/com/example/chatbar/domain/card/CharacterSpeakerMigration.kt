package com.example.chatbar.domain.card

import android.util.Log
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.repository.CharacterRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

class CharacterSpeakerMigration(
    private val storage: JsonFileStorage,
    private val characters: CharacterRepository
) {
    private val mutex = Mutex()

    suspend fun run() = mutex.withLock {
        characters.initialize()
        var migratedCards = 0
        var skippedCards = 0
        characters.getAll().forEach { card ->
            currentCoroutineContext().ensureActive()
            try {
                if (characters.normalizeSpeakerNamesForMigration(card)) migratedCards++
            } catch (_: SpeakerNameRewriteRefusedException) {
                // Retain ambiguous legacy bytes and continue; never mask I/O or cancellation.
                skippedCards++
                Log.w("CharacterSpeakerMigration", "Skipped unsafe speaker-name rewrite; original card retained")
            }
        }
        currentCoroutineContext().ensureActive()
        storage.saveSingleton(
            STATE_TYPE,
            CharacterSpeakerMigrationState(
                lastRunAt = System.currentTimeMillis(),
                migratedCards = migratedCards,
                skippedCards = skippedCards
            ),
            CharacterSpeakerMigrationState.serializer()
        )
    }

    private companion object {
        const val STATE_TYPE = "character_speaker_migration_state"
    }
}

@Serializable
private data class CharacterSpeakerMigrationState(
    val lastRunAt: Long,
    val migratedCards: Int,
    val skippedCards: Int = 0
)
