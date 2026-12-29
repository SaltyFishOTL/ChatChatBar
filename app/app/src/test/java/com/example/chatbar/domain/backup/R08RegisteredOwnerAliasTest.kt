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

class R08RegisteredOwnerAliasTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun checkLegacyOwner(kind: String, invalid: Boolean = false) {
        val root = temp.newFolder()
        val context = object : ContextWrapper(null) { override fun getFilesDir(): File = root }
        val storage = JsonFileStorage(context)
        val held = File(root, "images/held.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(4, 8, 2)) }
        val orphan = File(root, "images/orphan.bin").apply { writeBytes(byteArrayOf(7)) }
        val person = CharacterInfo(id = "person", name = "Synthetic", appearanceImage = held.absolutePath, enabled = false)
        val card = CharacterCard(id = "card", name = "Synthetic", characters = listOf(person), createdAt = 1, updatedAt = 1)
        val type: String
        val raw: String
        when (kind) {
            "card" -> {
                type = "character_cards"
                raw = json.encodeToString(CharacterCard.serializer(), card).replace("\"enabled\":false", "\"desktopEnabled\":false")
                assertTrue(raw.contains("\"desktopEnabled\":false"))
                assertEquals(card, json.decodeFromString(CharacterCard.serializer(), raw))
            }
            "draft" -> {
                type = "edit_drafts"
                val draft = EditorDraft(id = "draft", entityType = EditorDraftType.CHARACTER_CARD,
                    mode = EditorDraftMode.CREATE, draftSessionId = "session", characterPayload = card,
                    createdAt = 1, updatedAt = 1)
                raw = json.encodeToString(EditorDraft.serializer(), draft).replace("\"enabled\":false", "\"desktopEnabled\":false")
                assertTrue(raw.contains("\"desktopEnabled\":false"))
                assertEquals(draft, json.decodeFromString(EditorDraft.serializer(), raw))
            }
            else -> {
                type = "chat_sessions"
                val session = ChatSession.create(card.id, "Synthetic").copy(chatBackground = held.absolutePath)
                val original = json.encodeToString(ChatSession.serializer(), session)
                raw = original.dropLast(1) + if (kind == "participation") ",\"desktopCharacterParticipation\":[]}" else ",\"desktopAutoPauseAbsentPeople\":true}"
                val expected = if (kind == "participation") session else session.copy(autoPauseAbsentPeople = true)
                assertEquals(expected, json.decodeFromString(ChatSession.serializer(), raw))
            }
        }
        val selected = if (invalid) raw.replace("\"desktopEnabled\":false", "\"desktopEnabled\":\"not-boolean\"")
            .replace("\"desktopCharacterParticipation\":[]", "\"desktopCharacterParticipation\":{}") else raw
        if (invalid) assertNotEquals(raw, selected)
        val row = File(root, "entities/$type/owner.json").apply { parentFile!!.mkdirs(); writeText(selected) }
        val original = row.readBytes()
        if (invalid) {
            val error = runCatching { CharacterMediaCleanup.deleteUnreferenced(storage, setOf(held.absolutePath, orphan.absolutePath)) }.exceptionOrNull()
            assertNotNull("An actually unreadable legacy value must still abort retirement", error)
            assertTrue(error is java.io.IOException)
            assertArrayEquals(byteArrayOf(4, 8, 2), held.readBytes()); assertTrue(orphan.isFile)
            assertArrayEquals(original, row.readBytes())
            assertFalse(root.walkTopDown().any { it.name.startsWith(".media-owner-") })
            return
        }
        CharacterMediaCleanup.deleteUnreferenced(storage, setOf(held.absolutePath, orphan.absolutePath))
        assertTrue("Readable legacy owner must retain its declared original", held.isFile)
        assertArrayEquals(byteArrayOf(4, 8, 2), held.readBytes())
        assertFalse("A readable legacy owner must not block ordinary orphan retirement", orphan.exists())
        assertArrayEquals(original, row.readBytes())
        assertFalse(root.walkTopDown().any { it.name.startsWith(".media-owner-") })
    }

    @Test fun characterPersonLegacyEnabledRemainsReadableDuringRetirement() = runBlocking { checkLegacyOwner("card") }
    @Test fun sessionLegacyParticipationRemainsReadableDuringRetirement() = runBlocking { checkLegacyOwner("participation") }
    @Test fun sessionLegacyAutoPauseRemainsReadableDuringRetirement() = runBlocking { checkLegacyOwner("autoPause") }
    @Test fun nestedDraftPersonLegacyEnabledRemainsReadableDuringRetirement() = runBlocking { checkLegacyOwner("draft") }
    @Test fun invalidLegacyPersonEnabledStillAbortsBeforeAnyRetirement() = runBlocking { checkLegacyOwner("card", invalid = true) }
    @Test fun invalidLegacyParticipationStillAbortsBeforeAnyRetirement() = runBlocking { checkLegacyOwner("participation", invalid = true) }
}
