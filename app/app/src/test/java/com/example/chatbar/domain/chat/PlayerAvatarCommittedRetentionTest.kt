package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.SettingsRepository
import com.example.chatbar.domain.card.CharacterMediaCleanup
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerAvatarCommittedRetentionTest {
    @get:Rule val temp = TemporaryFolder()
    private fun context(root: File): Context = object : ContextWrapper(null) {
        override fun getFilesDir() = root
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private fun image(root: File, name: String): File = File(root, "images/player_avatar_$name.img").apply {
        parentFile!!.mkdirs(); writeText("synthetic-$name")
    }
    private suspend fun awaitRetired(file: File) {
        withTimeout(10_000) { while (file.exists()) delay(10) }
    }
    private fun avatar(file: File) = PlayerAvatar(PlayerAvatarSource.IMAGE, file.absolutePath)
    private fun session(id: String, file: File) = ChatSession(id = id, characterCardId = "card", title = "synthetic", playerAvatar = avatar(file),createdAt=1,updatedAt=1)

    @Test fun globalReplacementReclaimsOnlyTheSupersededCommittedImage(): Unit = runBlocking {
        val root = temp.newFolder(); val old = image(root,"old"); val next = image(root,"next")
        val settings = SettingsRepository(JsonFileStorage(context(root)))
        settings.savePlayerSetting(PlayerSetting(playerAvatar = avatar(old)))
        settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar = avatar(next)))
        awaitRetired(old); assertFalse("superseded committed avatar should be reclaimed", old.exists())
        assertEquals("synthetic-next", next.readText())
        assertEquals(next.absolutePath, SettingsRepository(JsonFileStorage(context(root))).getPlayerSetting().playerAvatar!!.imagePath)
    }

    @Test fun sharedGlobalAndSessionReferenceSurvivesUntilLastSessionIsDeleted(): Unit = runBlocking {
        val root=temp.newFolder(); val image=image(root,"shared"); val storage=JsonFileStorage(context(root))
        val settings=SettingsRepository(storage); val chats=ChatRepository(storage)
        settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar(image)))
        chats.createSession(session("one",image)); chats.createSession(session("two",image))
        settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null))
        assertTrue(image.exists())
        chats.deleteSessionRecord("one"); assertTrue(image.exists())
        chats.deleteSessionRecord("two")
        awaitRetired(image); assertFalse("last committed reference has been removed",image.exists())
    }

    @Test fun postCommitRefreshFailureDoesNotDeleteTheNewAvatar(): Unit = runBlocking {
        val root=temp.newFolder(); val old=image(root,"old"); val next=image(root,"next")
        val chats=ChatRepository(JsonFileStorage(context(root))); val before=session("one",old)
        chats.createSession(before)
        assertTrue(runCatching { chats.saveSessionSettingsDraft(before,before.copy(playerAvatar=avatar(next))) {
            throw IOException("synthetic post-write failure")
        } }.exceptionOrNull() is IOException)
        awaitRetired(old); assertFalse(old.exists()); assertEquals("synthetic-next",next.readText())
        assertEquals(next.absolutePath,ChatRepository(JsonFileStorage(context(root))).getSession("one")!!.playerAvatar!!.imagePath)
    }

    @Test fun cancelledSaveKeepsThePreviouslyCommittedImageAndConfiguration(): Unit = runBlocking {
        val root=temp.newFolder(); val old=image(root,"old"); val next=image(root,"next")
        val settings=SettingsRepository(JsonFileStorage(context(root)))
        val before=PlayerSetting(playerAvatar=avatar(old)); settings.savePlayerSetting(before)
        val cancelled=Job().also { it.cancel() }
        assertTrue(runCatching { withContext(cancelled) { settings.savePlayerSetting(before.copy(playerAvatar=avatar(next))) } }.exceptionOrNull() is CancellationException)
        assertEquals(old.absolutePath,settings.getPlayerSetting().playerAvatar!!.imagePath)
        assertEquals("synthetic-old",old.readText()); assertTrue(next.exists())
    }

    @Test fun anExternalAvatarIsNeverCollectedWhenItsSessionIsDeleted(): Unit = runBlocking {
        val root=temp.newFolder(); val external=File(temp.newFolder(),"player_avatar_external.img").apply { writeText("external") }
        val chats=ChatRepository(JsonFileStorage(context(root)))
        chats.createSession(session("one",external)); chats.deleteSessionRecord("one")
        assertEquals("external",external.readText())
    }

    @Test fun unreadableReferenceStoreKeepsTheCandidateInsteadOfGuessingItIsUnused(): Unit = runBlocking {
        val root=temp.newFolder(); val image=image(root,"protected"); val storage=JsonFileStorage(context(root))
        val chats=ChatRepository(storage); chats.createSession(session("one",image))
        File(root,"entities/player_setting.json").writeText("{not valid json")
        chats.deleteSessionRecord("one")
        assertEquals("synthetic-protected",image.readText())
        File(root,"entities/player_setting.json").writeText("{}") // Repair only this synthetic corrupt fixture.
        JsonFileStorage(context(root)).playerAvatarMedia.collectSafely()
        awaitRetired(image); assertFalse("durable candidate must survive and retry on a cold store",image.exists())
    }

    @Test fun anotherLiveEditorPinsTheImageUntilItsSelectionIsReleased(): Unit = runBlocking {
        val root=temp.newFolder();val image=image(root,"editing");val storage=JsonFileStorage(context(root))
        val settings=SettingsRepository(storage);settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar(image)))
        val editor=PlayerAvatarDraftResources(File(root,"images"));editor.retainSelection(avatar(image))
        settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null))
        assertTrue(image.exists());editor.close()
        withTimeout(5000) { while(image.exists())delay(10) }
        storage.playerAvatarMedia.collectSafely()
        awaitRetired(image); assertFalse(image.exists())
    }

    @Test fun aUriAliasInAnotherSessionProtectsTheSamePhysicalImage(): Unit = runBlocking {
        val root=temp.newFolder();val image=image(root,"alias");val storage=JsonFileStorage(context(root))
        val settings=SettingsRepository(storage);val chats=ChatRepository(storage)
        settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar(image)))
        chats.createSession(session("alias",image).copy(playerAvatar=avatar(image).copy(imagePath=image.toURI().toString())))
        settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null));assertTrue(image.exists())
        chats.deleteSessionRecord("alias");awaitRetired(image); assertFalse(image.exists())
    }

    @Test fun activeEditorPinIsRespectedByCharacterCleanup(): Unit = runBlocking {
        activeEditorVersusCleanup { storage,path -> CharacterMediaCleanup.deleteUnreferenced(storage,listOf(path)) }
    }

    @Test fun activeEditorPinIsRespectedByReplyCleanup(): Unit = runBlocking {
        activeEditorVersusCleanup { storage,path -> ChatRepository(storage).deleteUnreferencedChatImages(listOf(path)) { File(it).delete() } }
    }

    private suspend fun activeEditorVersusCleanup(cleanup:suspend (JsonFileStorage,String)->Unit) {
        val root=temp.newFolder();val image=image(root,"still-editing");val storage=JsonFileStorage(context(root))
        val settings=SettingsRepository(storage);settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar(image)))
        val editor=PlayerAvatarDraftResources(File(root,"images"));editor.retainSelection(avatar(image))
        try {
            settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null))
            assertTrue("new retirement path respects the live editor",image.exists())
            cleanup(storage,image.absolutePath)
            assertEquals("all registered cleanup callers must respect the same pin","synthetic-still-editing",image.readText())
        } finally {editor.close();storage.playerAvatarMedia.collectSafely()}
    }

    @Test fun staleBackgroundSessionWriteKeepsLatestPlayerAvatarAndAppearance(): Unit = runBlocking {
        val root=temp.newFolder();val old=image(root,"before");val next=image(root,"selected")
        val chats=ChatRepository(JsonFileStorage(context(root)))
        val before=session("one",old).copy(playerImageProfile=PlayerImageProfile(positivePrompt="old_appearance"))
        chats.createSession(before)
        chats.saveSessionSettingsDraft(before,before.copy(playerAvatar=avatar(next),playerImageProfile=PlayerImageProfile(positivePrompt="new_appearance")))
        awaitRetired(old); assertFalse(old.exists())
        chats.updateSession(before.copy(lastMessagePreview="new background preview"))
        val actual=ChatRepository(JsonFileStorage(context(root))).getSession("one")!!
        assertEquals("stale background snapshot must preserve the player's saved image",next.absolutePath,actual.playerAvatar!!.imagePath)
        assertEquals("new_appearance",actual.playerImageProfile!!.positivePrompt)
        assertEquals("new background preview",actual.lastMessagePreview)
        assertEquals("synthetic-selected",next.readText())
    }

    @Test fun aReclaimedManagedFileCannotBeRepublishedAsANewPlayerAvatar(): Unit = runBlocking {
        val root=temp.newFolder();val image=image(root,"retired");val settings=SettingsRepository(JsonFileStorage(context(root)))
        settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar(image)))
        settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null));awaitRetired(image); assertFalse(image.exists())
        assertThrows(IllegalArgumentException::class.java) { runBlocking {
            settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=avatar(image)))
        } }
        assertNull(settings.getPlayerSetting().playerAvatar)
    }

    @Test fun pinnedCharacterImageWithoutAPreexistingAvatarCandidateIsRetiredAfterRelease(): Unit = runBlocking {
        val root=temp.newFolder();val image=File(root,"images/ordinary-character.png").apply {parentFile!!.mkdirs();writeText("character")}
        val storage=JsonFileStorage(context(root))
        val held=PlayerAvatarMediaRetention.hold(File(root,"images"),image.absolutePath)
        CharacterMediaCleanup.deleteUnreferenced(storage,listOf(image.absolutePath))
        assertEquals("character",image.readText())
        held.close()
        withTimeout(5000) {while(image.exists())delay(10)}
        storage.playerAvatarMedia.collectSafely()
        awaitRetired(image); assertFalse(image.exists())
    }

    @Test fun explicitArchiveRestoreCanReplaceTheVisualSettingsPreservedFromBackgroundWriters(): Unit = runBlocking {
        val root=temp.newFolder();val old=image(root,"current");val restored=image(root,"restored")
        val chats=ChatRepository(JsonFileStorage(context(root)));val before=session("one",old)
        chats.createSession(before)
        chats.updateSession(before.copy(playerAvatar=avatar(restored),playerImageProfile=PlayerImageProfile(positivePrompt="archived")),restoreNarrativeMode=true)
        val actual=chats.getSession("one")!!
        assertEquals(restored.absolutePath,actual.playerAvatar!!.imagePath);assertEquals("archived",actual.playerImageProfile!!.positivePrompt)
        awaitRetired(old); assertFalse(old.exists());assertEquals("synthetic-restored",restored.readText())
    }

    @Test fun globalReactivationRejectsTheSameMissingManagedPath(): Unit = runBlocking {
        for (source in listOf(PlayerAvatarSource.NONE,PlayerAvatarSource.CHARACTER)) {
            val root=temp.newFolder();val storage=JsonFileStorage(context(root));val file=File(root,"images/missing.png")
            val before=PlayerSetting(playerAvatar=PlayerAvatar(source,file.absolutePath))
            storage.saveSingleton("player_setting",before,PlayerSetting.serializer())
            val settings=SettingsRepository(storage)
            assertThrows(IllegalArgumentException::class.java) {runBlocking {
                settings.savePlayerSetting(before.copy(playerAvatar=before.playerAvatar!!.copy(source=PlayerAvatarSource.IMAGE)))
            }}
            assertEquals(before.playerAvatar,SettingsRepository(JsonFileStorage(context(root))).getPlayerSetting().playerAvatar)
        }
    }

    @Test fun sessionReactivationRejectsTheSameMissingManagedPath(): Unit = runBlocking {
        for (source in listOf(PlayerAvatarSource.NONE,PlayerAvatarSource.CHARACTER)) {
            val root=temp.newFolder();val storage=JsonFileStorage(context(root));val file=File(root,"images/missing.png")
            val before=session("one",file).copy(playerAvatar=PlayerAvatar(source,file.absolutePath))
            storage.saveEntity("chat_sessions",before.id,before,ChatSession.serializer())
            val chats=ChatRepository(storage)
            assertThrows(IllegalArgumentException::class.java) {runBlocking {
                chats.saveSessionSettingsDraft(before,before.copy(playerAvatar=before.playerAvatar!!.copy(source=PlayerAvatarSource.IMAGE)))
            }}
            assertEquals(before.playerAvatar,ChatRepository(JsonFileStorage(context(root))).getSession("one")!!.playerAvatar)
        }
    }

    @Test fun globalReactivationWithExistingBytesAndUnrelatedBrokenSettingSaveRemainValid(): Unit = runBlocking {
        for (source in listOf(PlayerAvatarSource.NONE,PlayerAvatarSource.CHARACTER,PlayerAvatarSource.IMAGE)) {
            val root=temp.newFolder();val storage=JsonFileStorage(context(root));val file=image(root,"existing")
            val before=PlayerSetting(playerAvatar=PlayerAvatar(source,file.absolutePath))
            storage.saveSingleton("player_setting",before,PlayerSetting.serializer())
            val settings=SettingsRepository(storage)
            settings.savePlayerSetting(before.copy(playerAvatar=before.playerAvatar!!.copy(source=PlayerAvatarSource.IMAGE)))
            assertEquals("synthetic-existing",file.readText())
            file.delete() // Model an already-invalid legacy reference; do not repair or discard it on unrelated saves.
            val saved=settings.getPlayerSetting()
            settings.savePlayerSetting(saved.copy(playerName="updated synthetic name"))
            val actual=SettingsRepository(JsonFileStorage(context(root))).getPlayerSetting()
            assertEquals(saved.playerAvatar,actual.playerAvatar);assertEquals("updated synthetic name",actual.playerName)
        }
    }

    @Test fun sessionReactivationWithExistingBytesAndUnrelatedBrokenSettingSaveRemainValid(): Unit = runBlocking {
        for (source in listOf(PlayerAvatarSource.NONE,PlayerAvatarSource.CHARACTER,PlayerAvatarSource.IMAGE)) {
            val root=temp.newFolder();val storage=JsonFileStorage(context(root));val file=image(root,"existing")
            val before=session("one",file).copy(playerAvatar=PlayerAvatar(source,file.absolutePath))
            storage.saveEntity("chat_sessions",before.id,before,ChatSession.serializer())
            val chats=ChatRepository(storage)
            chats.saveSessionSettingsDraft(before,before.copy(playerAvatar=before.playerAvatar!!.copy(source=PlayerAvatarSource.IMAGE)))
            assertEquals("synthetic-existing",file.readText());file.delete()
            val saved=chats.getSession("one")!!
            chats.saveSessionSettingsDraft(saved,saved.copy(title="updated synthetic title"))
            val actual=ChatRepository(JsonFileStorage(context(root))).getSession("one")!!
            assertEquals(saved.playerAvatar,actual.playerAvatar);assertEquals("updated synthetic title",actual.title)
        }
    }

    @Test fun unchangedInactiveMissingGlobalReferencesDoNotBlockOrdinaryEdits(): Unit = runBlocking {
        for (source in listOf(PlayerAvatarSource.NONE,PlayerAvatarSource.CHARACTER)) {
            val root=temp.newFolder();val storage=JsonFileStorage(context(root));val file=File(root,"images/missing.png")
            val before=PlayerSetting(playerAvatar=PlayerAvatar(source,file.absolutePath))
            storage.saveSingleton("player_setting",before,PlayerSetting.serializer())
            SettingsRepository(storage).savePlayerSetting(before.copy(playerName="ordinary edit"))
            val actual=SettingsRepository(JsonFileStorage(context(root))).getPlayerSetting()
            assertEquals(before.playerAvatar,actual.playerAvatar);assertEquals("ordinary edit",actual.playerName)
        }
    }

    @Test fun unchangedInactiveMissingSessionReferencesDoNotBlockOrdinaryEdits(): Unit = runBlocking {
        for (source in listOf(PlayerAvatarSource.NONE,PlayerAvatarSource.CHARACTER)) {
            val root=temp.newFolder();val storage=JsonFileStorage(context(root));val file=File(root,"images/missing.png")
            val before=session("one",file).copy(playerAvatar=PlayerAvatar(source,file.absolutePath))
            storage.saveEntity("chat_sessions",before.id,before,ChatSession.serializer())
            ChatRepository(storage).saveSessionSettingsDraft(before,before.copy(title="ordinary edit"))
            val actual=ChatRepository(JsonFileStorage(context(root))).getSession("one")!!
            assertEquals(before.playerAvatar,actual.playerAvatar);assertEquals("ordinary edit",actual.title)
        }
    }
}
