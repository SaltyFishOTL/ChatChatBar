package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.PlayerAvatar
import com.example.chatbar.data.local.entity.PlayerAvatarSource
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.SettingsRepository
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real repository writes and cold reads; no UI, emulator, network or original user data. */
class PlayerAvatarDraftPersistenceTest {
    @get:Rule val temp = TemporaryFolder()
    private fun context(root: File): Context = object : ContextWrapper(null) {
        override fun getFilesDir(): File = root
        override fun getCacheDir(): File = File(root, "cache").also { it.mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private fun avatar(file: File) = PlayerAvatar(PlayerAvatarSource.IMAGE, file.absolutePath)
    private suspend fun imported(owner: PlayerAvatarDraftResources): File {
        var file: File? = null
        assertTrue(owner.importImage({ ByteArrayInputStream("synthetic-avatar".toByteArray()) }, {}) { file = it; true })
        return requireNotNull(file)
    }
    private fun old(images: File) = File(images, "old.png").apply { writeText("existing bytes") }

    @Test fun aPostWriteExceptionCannotDeleteTheAvatarReferencedByTheColdSession(): Unit = runBlocking {
        val root = temp.newFolder(); val images = File(root, "images").apply { mkdirs() }; val old = old(images)
        val context = context(root); val chats = ChatRepository(JsonFileStorage(context))
        val baseline = ChatSession(id = "session", characterCardId = "card", title = "synthetic", createdAt = 1, updatedAt = 1,
            playerAvatar = avatar(old))
        chats.createSession(baseline)
        // The new contract reclaims truly unused committed images. This old image has a surviving owner.
        chats.createSession(baseline.copy(id = "surviving-owner"))
        val owner = PlayerAvatarDraftResources(images); val image = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(image)))
        owner.close()
        val failure = runCatching {
            chats.saveSessionSettingsDraft(baseline, baseline.copy(playerAvatar = avatar(image))) { persisted ->
                lease.committed(persisted.playerAvatar)
                throw IOException("synthetic failure after durable write, before cache refresh")
            }
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        lease.failed(); owner.close()
        val cold = ChatRepository(JsonFileStorage(context)).getSession(baseline.id)!!
        assertEquals(image.absolutePath, cold.playerAvatar!!.imagePath)
        assertEquals("synthetic-avatar", image.readText()); assertEquals("existing bytes", old.readText())
    }

    @Test fun missingSessionSaveFailsWithoutRecreatingItOrDeletingTheOldImage(): Unit = runBlocking {
        val root = temp.newFolder(); val images = File(root, "images").apply { mkdirs() }; val old = old(images)
        val context = context(root); val chats = ChatRepository(JsonFileStorage(context))
        val missing = ChatSession(id = "missing", characterCardId = "card", title = "synthetic", createdAt = 1, updatedAt = 1,
            playerAvatar = avatar(old))
        val owner = PlayerAvatarDraftResources(images); val image = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(image)))
        owner.close()
        assertTrue(runCatching {
            chats.saveSessionSettingsDraft(missing, missing.copy(playerAvatar = avatar(image))) { lease.committed(it.playerAvatar) }
        }.isFailure)
        lease.failed()
        assertNull(ChatRepository(JsonFileStorage(context)).getSession(missing.id))
        assertFalse(image.exists()); assertEquals("existing bytes", old.readText())
    }

    @Test fun globalPlayerSaveAndColdReadKeepTheCommittedAvatarAfterHostDisposal(): Unit = runBlocking {
        val root = temp.newFolder(); val images = File(root, "images").apply { mkdirs() }; val old = old(images)
        val context = context(root); val storage = JsonFileStorage(context); val settings = SettingsRepository(storage)
        settings.savePlayerSetting(PlayerSetting(playerAvatar = avatar(old)))
        ChatRepository(storage).createSession(ChatSession(id="surviving-owner",characterCardId="card",title="synthetic",
            playerAvatar=avatar(old),createdAt=1,updatedAt=1))
        val owner = PlayerAvatarDraftResources(images); val image = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(image)))
        owner.close()
        withContext(NonCancellable) {
            val draft = settings.getPlayerSetting().copy(playerAvatar = avatar(image))
            settings.savePlayerSetting(draft)
            lease.committed(draft.playerAvatar)
        }
        lease.failed(); owner.discard()
        val cold = SettingsRepository(JsonFileStorage(context)).getPlayerSetting()
        assertEquals(image.absolutePath, cold.playerAvatar!!.imagePath)
        assertEquals("synthetic-avatar", image.readText()); assertEquals("existing bytes", old.readText())
    }
}
