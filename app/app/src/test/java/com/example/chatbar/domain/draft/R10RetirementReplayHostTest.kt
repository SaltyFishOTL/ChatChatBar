package com.example.chatbar.domain.draft

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.os.Looper
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.domain.backup.BackupDataRegistry
import com.example.chatbar.ui.character.CharacterEditViewModel
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Actual deletion coordinator and management discard/cold pending recovery; synthetic host only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R10RetirementReplayHostTest {
    private lateinit var app:ChatBarApp
    private lateinit var fixtureAssets:AssetManager
    private lateinit var archive:File
    private val models=mutableListOf<androidx.lifecycle.ViewModel>()
    private val errors=java.util.concurrent.CopyOnWriteArrayList<Throwable>()
    private var handler:Thread.UncaughtExceptionHandler?=null
    @Before fun setup() {
        handler=Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _,t->errors.add(t);t.printStackTrace() }
        val base=RuntimeEnvironment.getApplication()
        app=ChatBarApp();app.applicationScope.cancel()
        archive=File.createTempFile("r10-handoff-assets-",".zip",base.cacheDir)
        ZipOutputStream(archive.outputStream()).use { z->
            z.putNextEntry(ZipEntry("assets/presets/manifest.json"))
            z.write(Json.encodeToString(PresetManifest.serializer(),PresetManifest()).toByteArray());z.closeEntry()
        }
        fixtureAssets=AssetManager::class.java.getDeclaredConstructor().newInstance()
        val cookie=AssetManager::class.java.getDeclaredMethod("addAssetPath",String::class.java).apply{isAccessible=true}.invoke(fixtureAssets,archive.absolutePath) as Int
        check(cookie>0)
        val context=object:ContextWrapper(base){override fun getAssets()=fixtureAssets}
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext",Context::class.java).apply{isAccessible=true}.invoke(app,context)
        ChatBarApp::class.java.getDeclaredField("instance").apply{isAccessible=true}.set(null,app)
        ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
    }
    @After fun stop() {
        try {
            models.forEach{it.viewModelScope.cancel()}
            if(::app.isInitialized){app.applicationScope.cancel();runCatching{app.voicePlaybackController.stop()}}
            if(errors.isNotEmpty()) throw AssertionError("Unexpected host failure",errors.first())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(handler)
            if(::fixtureAssets.isInitialized)fixtureAssets.close()
            if(::archive.isInitialized)check(archive.delete()||!archive.exists())
        }
    }
    private fun drive(condition:()->Boolean) {
        val deadline=System.nanoTime()+20_000_000_000L
        while(!condition()&&errors.isEmpty()&&System.nanoTime()<deadline){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.yield()}
        if(errors.isNotEmpty())throw AssertionError("Unexpected actual editor failure",errors.first())
        assertTrue("Actual editor did not reach its expected state",condition())
    }
    private data class Discard(val draft:EditorDraft,val source:File,val bad:File)
    private fun failedDiscard(session:String):Discard {
        val source=app.editorDraftAssetService.newDraftFile(session,"original.bin").apply{writeBytes(byteArrayOf(2,7))}
        val card=CharacterCard(id="card-$session",name="Synthetic",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        val draft=runBlocking {
            app.characterRepository.save(card)
            app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(card.id,session,
                card.copy(name="Edited",avatar=source.absolutePath),card,listOf(source.absolutePath),emptyList(),emptyList()))
        }
        val bad=File(app.filesDir,"entities/chat_messages/unrelated.json").apply{parentFile!!.mkdirs();writeText("{")}
        var done=false;var error:String?=null
        val vm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        vm.discardEditorDraft(draft){error=it;done=true};drive{done}
        assertNotNull(error);assertNull(runBlocking{app.editorDraftRepository.getById(draft.id)})
        assertArrayEquals(byteArrayOf(2,7),source.readBytes())
        return Discard(draft,source,bad)
    }
    private fun repairAndResume(discard:Discard) {
        discard.bad.writeText(Json.encodeToString(ChatMessage.serializer(),ChatMessage(id="unrelated",sessionId="synthetic-session",
            role=MessageRole.ASSISTANT,content="Synthetic repaired record",createdAt=1,updatedAt=1)))
        val before=discard.bad.readBytes()
        ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
        runBlocking{app.deletionCoordinator.resumePending()}
        assertArrayEquals(before,discard.bad.readBytes())
    }

    @Test fun replayDoesNotEnumerateFilesCreatedAfterTheFailedDiscard() {
        val discard=failedDiscard("later-file")
        val later=File(discard.source.parentFile,"newer.bin").apply{writeBytes(byteArrayOf(9,8))}
        repairAndResume(discard)
        assertFalse(discard.source.exists());assertArrayEquals(byteArrayOf(9,8),later.readBytes())
        assertTrue(later.parentFile.isDirectory)
    }

    @Test fun replayRetainsChangedBytesAtTheSameOriginalPath() {
        val discard=failedDiscard("changed-file")
        discard.source.writeBytes(byteArrayOf(6,6,6))
        repairAndResume(discard)
        assertArrayEquals(byteArrayOf(6,6,6),discard.source.readBytes())
    }

    @Test fun aNewDraftInTheOldNamespaceRemainsEditableAndKeepsAllItsBytes() {
        val discard=failedDiscard("newer-draft")
        val newer=runBlocking{app.editorDraftRepository.save(discard.draft.copy(
            characterPayload=discard.draft.characterPayload!!.copy(name="New unsaved edits"),updatedAt=discard.draft.updatedAt+1))}
        val raw=File(app.filesDir,"entities/editor_drafts/${newer.id}.json").readBytes()
        repairAndResume(discard)
        assertEquals(newer,runBlocking{app.editorDraftRepository.getById(newer.id)})
        assertArrayEquals(raw,File(app.filesDir,"entities/editor_drafts/${newer.id}.json").readBytes())
        assertArrayEquals(byteArrayOf(2,7),discard.source.readBytes())
    }

    @Test fun restoringTheResourceRootDoesNotReplayOldDeletionAuthority() {
        val discard=failedDiscard("restored-root")
        val oldRoot=File(app.filesDir,"draft_assets")
        val moved=File(app.filesDir,"synthetic-old-draft-root")
        assertTrue(oldRoot.renameTo(moved))
        discard.source.parentFile!!.mkdirs();discard.source.writeBytes(byteArrayOf(2,7))
        repairAndResume(discard)
        assertArrayEquals(byteArrayOf(2,7),discard.source.readBytes())
        assertArrayEquals(byteArrayOf(2,7),File(moved,"restored-root/original.bin").readBytes())
    }

    @Test fun staleManagementDiscardCannotOverwriteOrDeleteTheNewerDraft() {
        val source=app.editorDraftAssetService.newDraftFile("stale-discard","original.bin").apply{writeBytes(byteArrayOf(4,4))}
        val card=CharacterCard(id="stale-card",name="Synthetic",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        val old=runBlocking{app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(card.id,"stale-discard",
            card.copy(name="Old",avatar=source.absolutePath),card,listOf(source.absolutePath),emptyList(),emptyList()))}
        val newer=runBlocking{app.editorDraftRepository.save(old.copy(characterPayload=old.characterPayload!!.copy(name="Newer"),updatedAt=old.updatedAt+1))}
        var done=false;var error:String?=null
        val vm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        vm.discardEditorDraft(old){error=it;done=true};drive{done}
        assertNotNull(error);assertEquals(newer,runBlocking{app.editorDraftRepository.getById(newer.id)})
        runBlocking{app.deletionCoordinator.resumePending()}
        assertEquals(newer,runBlocking{app.editorDraftRepository.getById(newer.id)})
        assertArrayEquals(byteArrayOf(4,4),source.readBytes())
    }

    @Test fun formalCardDeclaredFileUriReleasesItsOriginalWithoutGrantingRawUriDeletion() = runBlocking {
        val source=app.editorDraftAssetService.newDraftFile("declared-uri","original.bin").apply{writeBytes(byteArrayOf(8,1))}
        val uri=source.toURI().toString()
        assertTrue(app.editorDraftAssetService.deleteUnreferencedDraftAssets(emptyList(),files=setOf(uri)).isEmpty())
        assertArrayEquals(byteArrayOf(8,1),source.readBytes())
        val card=CharacterCard(id="declared-uri-card",name="Synthetic",avatar=uri,createdAt=1,updatedAt=1)
        app.characterRepository.save(card);app.deletionCoordinator.deleteCharacter(card.id)
        assertNull(app.characterRepository.getById(card.id));assertFalse(source.exists())
    }
}
