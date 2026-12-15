package com.example.chatbar.domain.backup

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.repository.ChatRepository
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Synthetic persisted owner shapes; invokes the real chat image cleanup entry. */
class R08MediaOwnerShapeTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Test
    fun objectInsteadOfImageListCannotAuthorizeDeletingUnresolvedOwnerMedia() = runTest {
        assertUnresolvedOwnerRetained { image ->
            messageJson().toMutableMap().apply {
                this["images"] = buildJsonObject { put("futureResource", image.path) }
            }.let(::JsonObject).toString()
        }
    }

    @Test
    fun outerArrayInsteadOfMessageCannotAuthorizeDeletingUnresolvedOwnerMedia() = runTest {
        assertUnresolvedOwnerRetained { image ->
            "[" + buildJsonObject { put("futureResource", image.path) } + "]"
        }
    }

    @Test
    fun unknownMessageRoleCannotAuthorizeDeletingUnresolvedOwnerMedia() = runTest {
        assertUnresolvedOwnerRetained { image ->
            messageJson().toMutableMap().apply {
                this["role"] = JsonPrimitive("FUTURE_ROLE")
                this["futureResource"] = JsonPrimitive(image.path)
            }.let(::JsonObject).toString()
        }
    }

    @Test
    fun normalPersistedImageAliasesKeepBytesAndOwnerUnchanged() = runTest {
        for (alias in listOf("absolute", "uri", "relative")) {
            val root = temp.newFolder()
            val image = image(root)
            val path = when (alias) {
                "uri" -> image.toURI().toASCIIString()
                "relative" -> image.relativeTo(root).invariantSeparatorsPath
                else -> image.path
            }
            val owner = owner(root, json.encodeToString(ChatMessage.serializer(), message().copy(images = listOf(path))))
            val ownerBytes = owner.readBytes()
            val bytes = image.readBytes()
            val deleted = mutableListOf<String>()
            repository(root).deleteUnreferencedChatImages(listOf(image.path)) {
                deleted += it
                check(File(it).delete())
            }
            assertTrue("Referenced $alias image must not reach deletion", deleted.isEmpty())
            assertArrayEquals(bytes, image.readBytes())
            assertArrayEquals(ownerBytes, owner.readBytes())
        }
    }

    @Test
    fun normalMessageWithoutMediaAllowsOnlyRequestedOrphanToBeDeleted() = runTest {
        val root = temp.newFolder()
        val image = image(root)
        val unrelated = File(image.parentFile, "unrelated.bin").apply { writeBytes(byteArrayOf(9, 8, 7)) }
        val owner = owner(root, json.encodeToString(ChatMessage.serializer(), message()))
        val ownerBytes = owner.readBytes()
        val deleted = mutableListOf<String>()
        repository(root).deleteUnreferencedChatImages(listOf(image.path)) {
            deleted += it
            check(File(it).delete())
        }
        assertEquals(listOf(image.canonicalPath), deleted)
        assertFalse(image.exists())
        assertArrayEquals(byteArrayOf(9, 8, 7), unrelated.readBytes())
        assertArrayEquals(ownerBytes, owner.readBytes())
    }

    @Test
    fun ordinaryTextContainingAPathDoesNotBecomeAnOwnershipReference() = runTest {
        val root = temp.newFolder()
        val image = image(root)
        val owner = owner(root, json.encodeToString(ChatMessage.serializer(), message().copy(content = image.path)))
        val bytes = owner.readBytes()
        repository(root).deleteUnreferencedChatImages(listOf(image.path)) { check(File(it).delete()) }
        assertFalse("Ordinary text must not pin orphan files", image.exists())
        assertArrayEquals(bytes, owner.readBytes())
    }

    private suspend fun assertUnresolvedOwnerRetained(raw: (File) -> String) {
        val root = temp.newFolder()
        val image = image(root)
        val owner = owner(root, raw(image))
        val originalOwner = owner.readBytes()
        val originalMedia = image.readBytes()
        // Establish the premise with the very same production DTO, not just JSON validity.
        assertTrue(runCatching { json.decodeFromString(ChatMessage.serializer(), owner.readText()) }.isFailure)
        val deleted = mutableListOf<String>()
        // Both a surfaced safe failure and a conservative no-op are valid cleanup outcomes.
        runCatching {
            repository(root).deleteUnreferencedChatImages(listOf(image.path)) {
                deleted += it
                check(File(it).delete())
            }
        }
        assertTrue("An unresolved registered owner must prevent destructive cleanup", deleted.isEmpty())
        assertArrayEquals(originalMedia, image.readBytes())
        assertArrayEquals(originalOwner, owner.readBytes())
    }

    private fun message() = ChatMessage(
        id = "message", sessionId = "synthetic-session", role = MessageRole.ASSISTANT,
        content = "synthetic normal message", createdAt = 1L, updatedAt = 1L
    )
    private fun messageJson() = json.parseToJsonElement(json.encodeToString(ChatMessage.serializer(), message())) as JsonObject
    private fun image(root: File) = File(root, "images/synthetic owner.bin").apply {
        parentFile!!.mkdirs()
        writeBytes(byteArrayOf(1, 4, 9, 16))
    }
    private fun owner(root: File, text: String) = File(root, "entities/chat_messages/synthetic-session_message.json").apply {
        parentFile!!.mkdirs()
        writeText(text)
    }
    private fun repository(root: File) = ChatRepository(JsonFileStorage(object : ContextWrapper(null) {
        override fun getFilesDir(): File = root
    }))
}
