package com.example.chatbar.domain.backup

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.card.CharacterMediaCleanup
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R08LegacyParticipationPayloadTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun nonemptyLegacyParticipationRetiresOrphanAndPreservesChoices() = runBlocking {
        val root = temp.newFolder()
        val context = object : ContextWrapper(null) { override fun getFilesDir(): File = root }
        val storage = JsonFileStorage(context)
        val held = File(root, "images/held.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(3, 1, 4)) }
        val orphan = File(root, "images/orphan.bin").apply { writeBytes(byteArrayOf(8)) }
        val card = CharacterCard(id = "card", name = "Synthetic", characters = listOf(
            CharacterInfo(id = "person.one", name = "Synthetic one"), CharacterInfo(id = "person.two", name = "Synthetic two")), createdAt = 1, updatedAt = 1)
        storage.saveEntity("character_cards", card.id, card, CharacterCard.serializer())
        val choices = SessionCharacterParticipation(cardId = card.id, disabledPersonIds = setOf("person.one"), automaticallyPausedPersonIds = setOf("person.two"))
        val session = ChatSession.create(card.id, "Synthetic").copy(id = "session", chatBackground = held.absolutePath,
            characterParticipation = listOf(choices), autoPauseAbsentPeople = true)
        val raw = json.encodeToString(ChatSession.serializer(), session)
            .replace("\"characterParticipation\":", "\"desktopCharacterParticipation\":")
        assertTrue(raw.contains("\"desktopCharacterParticipation\":[{"))
        assertEquals(session, json.decodeFromString(ChatSession.serializer(), raw))
        val row = File(root, "entities/chat_sessions/session.json").apply { parentFile!!.mkdirs(); writeText(raw) }
        val original = row.readBytes()
        CharacterMediaCleanup.deleteUnreferenced(storage, setOf(held.absolutePath, orphan.absolutePath))
        assertArrayEquals(byteArrayOf(3, 1, 4), held.readBytes()); assertFalse(orphan.exists())
        assertArrayEquals(original, row.readBytes())
        val cold = JsonFileStorage(context).loadEntity("chat_sessions", session.id, ChatSession.serializer(), requireReadable = true)
        assertEquals(session, cold)
        assertEquals(listOf(choices), cold!!.characterParticipation)
        assertTrue(cold.autoPauseAbsentPeople)
        assertFalse(root.walkTopDown().any { it.name.startsWith(".media-owner-") })
    }
}
