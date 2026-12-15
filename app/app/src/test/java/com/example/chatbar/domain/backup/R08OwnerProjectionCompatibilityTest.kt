package com.example.chatbar.domain.backup

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.FishAudioVoiceBinding
import com.example.chatbar.data.local.entity.GeneratedVoiceMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.VoiceMessageRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R08OwnerProjectionCompatibilityTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Test
    fun validUnknownCollectionFieldsDoNotBlockOrphanCleanup() = runTest {
        val root = temp.newFolder()
        val image = media(root, "images/orphan.bin")
        val raw = json.parseToJsonElement(json.encodeToString(ChatMessage.serializer(), message())).jsonObject.toMutableMap().apply {
            // All are unknown to ChatMessage: their names must not assign another DTO.
            this["messages"] = JsonArray(listOf(buildJsonObject { put("ordinary", 1) }))
            this["vectorChunks"] = JsonArray(listOf(JsonNull))
            this["voiceMessages"] = JsonArray(listOf(JsonPrimitive(7)))
            this["turns"] = JsonArray(listOf(JsonPrimitive(false)))
            this["imageResources"] = buildJsonObject { put("ordinary", buildJsonObject { put("text", "not media"); put("data", "plain non-base64 text!") }) }
            this["audioResources"] = buildJsonObject { put("ordinary", JsonNull) }
        }.let(::JsonObject).toString()
        assertEquals(message(), json.decodeFromString(ChatMessage.serializer(), raw))
        val owner = owner(root, "chat_messages", raw)
        val before = owner.readBytes()
        val deleted = mutableListOf<String>()
        ChatRepository(storage(root)).deleteUnreferencedChatImages(listOf(image.path)) {
            deleted += it; check(File(it).delete())
        }
        assertEquals(listOf(image.canonicalPath), deleted)
        assertFalse(image.exists())
        assertArrayEquals(before, owner.readBytes())
        assertNoScratch(root)
    }

    @Test
    fun invalidInlineArchiveRecordPreventsChatImageRetirement() = runTest {
        val root = temp.newFolder()
        val image = media(root, "images/inline-owned.bin")
        val slot = SaveSlot(id = "slot", sessionId = "s", name = "synthetic", createdAt = 1)
        val raw = json.parseToJsonElement(json.encodeToString(SaveSlot.serializer(), slot)).jsonObject.toMutableMap().apply {
            this["vectorChunks"] = JsonArray(listOf(buildJsonObject { put("futureResource", image.path) }))
        }.let(::JsonObject).toString()
        assertTrue(runCatching { json.decodeFromString(SaveSlot.serializer(), raw) }.isFailure)
        val owner = owner(root, "save_slots", raw)
        val before = owner.readBytes(); val mediaBytes = image.readBytes()
        val deleted = mutableListOf<String>()
        runCatching {
            ChatRepository(storage(root)).deleteUnreferencedChatImages(listOf(image.path)) {
                deleted += it; check(File(it).delete())
            }
        }
        assertTrue("Unreadable inline archive must not authorize deletion", deleted.isEmpty())
        assertArrayEquals(mediaBytes, image.readBytes()); assertArrayEquals(before, owner.readBytes())
        assertNoScratch(root)
    }

    @Test
    fun invalidVoiceOwnerPreventsAudioRetirement() = runTest {
        val root = temp.newFolder()
        val audio = media(root, "audio/owned.bin")
        val voice = GeneratedVoiceMessage(
            id = "voice", sessionId = "s", messageId = "m", sourceOrder = 1,
            sourceSegmentKind = "synthetic", sourceSpeakerName = "speaker", sourceText = "synthetic",
            taggedText = "synthetic", characterId = "c", characterName = "speaker",
            voice = FishAudioVoiceBinding("synthetic-ref", "synthetic"), fishModelId = "synthetic",
            audioPath = audio.path, durationMs = 1, byteLength = 4, createdAt = 1, updatedAt = 1
        )
        val raw = json.parseToJsonElement(json.encodeToString(GeneratedVoiceMessage.serializer(), voice)).jsonObject.toMutableMap().apply {
            this["audioPath"] = buildJsonObject { put("futureResource", audio.path) }
        }.let(::JsonObject).toString()
        assertTrue(runCatching { json.decodeFromString(GeneratedVoiceMessage.serializer(), raw) }.isFailure)
        val owner = owner(root, "generated_voice_messages", raw)
        val bytes = owner.readBytes(); val original = audio.readBytes(); val deleted = mutableListOf<String>()
        runCatching {
            VoiceMessageRepository(storage(root)).pruneUnreferencedAudio(listOf(audio.path)) {
                deleted += it; check(File(it).delete())
            }
        }
        assertTrue("Unreadable voice owner must not authorize deletion", deleted.isEmpty())
        assertArrayEquals(original, audio.readBytes()); assertArrayEquals(bytes, owner.readBytes())
        assertNoScratch(root)
    }

    @Test
    fun longNormalOwnerKeepsReferencedImageButStillReleasesRealOrphan() = runTest {
        val root = temp.newFolder()
        val held = media(root, "images/held.bin"); val orphan = media(root, "images/orphan.bin")
        val value = message().copy(content = "正文".repeat(100_000), reasoningContent = "reason".repeat(20_000),
            alternatives = listOf("other".repeat(20_000)), images = listOf(held.toURI().toASCIIString()))
        val owner = owner(root, "chat_messages", json.encodeToString(ChatMessage.serializer(), value))
        val raw = owner.readBytes(); val heldBytes = held.readBytes(); val deleted = mutableListOf<String>()
        ChatRepository(storage(root)).deleteUnreferencedChatImages(listOf(held.path, orphan.path)) {
            deleted += it; check(File(it).delete())
        }
        assertEquals(listOf(orphan.canonicalPath), deleted)
        assertArrayEquals(raw, owner.readBytes()); assertArrayEquals(heldBytes, held.readBytes())
        assertFalse(orphan.exists()); assertNoScratch(root)
    }

    @Test
    fun cancellationDuringOwnerScanPreservesOriginalsAndRemovesOwnScratch() {
        val root = temp.newFolder(); val image = media(root, "images/held.bin")
        val owner = owner(root, "chat_messages", json.encodeToString(ChatMessage.serializer(), message().copy(content = "x".repeat(100_000))))
        val raw = owner.readBytes(); val original = image.readBytes(); var checks = 0
        val thrown = runCatching {
            BackupDataRegistry.retainReferencedMedia(root, linkedSetOf(image.canonicalPath), setOf("chat_messages")) {
                if (++checks == 4) throw CancellationException("synthetic scan cancellation")
            }
        }.exceptionOrNull()
        assertTrue("Cancellation must remain cancellation", thrown is CancellationException)
        assertArrayEquals(raw, owner.readBytes()); assertArrayEquals(original, image.readBytes())
        assertNoScratch(root)
    }

    private fun message() = ChatMessage("m", "s", MessageRole.ASSISTANT, "normal", createdAt = 1, updatedAt = 1)
    private fun media(root: File, path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 3, 5, 7)) }
    private fun owner(root: File, type: String, value: String) = File(root, "entities/$type/synthetic.json").apply { parentFile!!.mkdirs(); writeText(value) }
    private fun storage(root: File) = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir(): File = root })
    private fun assertNoScratch(root: File) = assertTrue(root.walkTopDown().none { it.name.startsWith(".media-owner-") })
}
