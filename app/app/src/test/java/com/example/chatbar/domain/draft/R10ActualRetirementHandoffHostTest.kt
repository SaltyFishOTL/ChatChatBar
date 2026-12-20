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
class R10ActualRetirementHandoffHostTest {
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
    @Test fun deletingTheLastFormalOwnerRetiresItsPreservedDraftRootImage() = runBlocking {
        val source=app.editorDraftAssetService.newDraftFile("handoff-last","original.bin").apply{writeBytes(byteArrayOf(1,4,9))}
        val owner=CharacterCard(id="last-owner",name="Synthetic",avatar=source.absolutePath,createdAt=1,updatedAt=1)
        app.characterRepository.save(owner)
        assertTrue(app.editorDraftRepository.getAll().isEmpty())
        val unrelated=File(app.filesDir,"images/unrelated.bin").apply{parentFile!!.mkdirs();writeBytes(byteArrayOf(7))}
        // This is the production coordinator called by ManageViewModel.deleteCharacterCard,
        // not a manual second call to the draft asset service.
        app.deletionCoordinator.deleteCharacter(owner.id)
        assertNull(app.characterRepository.getById(owner.id))
        assertNull(CharacterRepository(JsonFileStorage(app)).getById(owner.id))
        assertArrayEquals(byteArrayOf(7),unrelated.readBytes())
        println("R10_LAST_OWNER deleted=true draftRecordAbsent=true sourceExists=${source.isFile}")
        assertFalse("Actual formal-card deletion must reclaim its last unreferenced draft-root file",source.exists())
    }

    @Test fun deletingOneOwnerStillRetainsTheOtherFormalOwnersOriginal() = runBlocking {
        val source=app.editorDraftAssetService.newDraftFile("handoff-shared","original.bin").apply{writeBytes(byteArrayOf(6,2))}
        val first=CharacterCard(id="first-owner",name="Synthetic one",avatar=source.absolutePath,createdAt=1,updatedAt=1)
        val other=first.copy(id="other-owner",name="Synthetic two")
        app.characterRepository.save(first);app.characterRepository.save(other)
        val row=File(app.filesDir,"entities/character_cards/${other.id}.json");val before=row.readBytes()
        app.deletionCoordinator.deleteCharacter(first.id)
        assertNull(app.characterRepository.getById(first.id))
        assertEquals(other,CharacterRepository(JsonFileStorage(app)).getById(other.id))
        assertArrayEquals(before,row.readBytes());assertArrayEquals(byteArrayOf(6,2),source.readBytes())
    }

    @Test fun discardedDraftScanFailureCanRetryAfterRepairWithColdDependencies() {
        val source=app.editorDraftAssetService.newDraftFile("handoff-retry","original.bin").apply{writeBytes(byteArrayOf(3,5,8))}
        val card=CharacterCard(id="retry-card",name="Synthetic",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        val foreignSession=ChatSession.create(card.id,"Synthetic foreign").copy(id="foreign-session")
        val storage=app.jsonFileStorage
        val draft=runBlocking {
            app.characterRepository.save(card)
            storage.saveEntity("chat_sessions",foreignSession.id,foreignSession,ChatSession.serializer())
            app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(card.id,"handoff-retry",
                card.copy(name="Edited",avatar=source.absolutePath),card,listOf(source.absolutePath),emptyList(),emptyList()))
        }
        val bad=File(app.filesDir,"entities/chat_messages/unrelated.json").apply{parentFile!!.mkdirs();writeText("{")}
        val vm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        var done=false;var error:String?=null
        vm.discardEditorDraft(draft){error=it;done=true};drive{done}
        assertNotNull("The failed reference scan must be reported",error)
        assertNull(runBlocking{app.editorDraftRepository.getById(draft.id)})
        assertArrayEquals(byteArrayOf(3,5,8),source.readBytes())
        val repaired=ChatMessage(id="unrelated",sessionId=foreignSession.id,role=MessageRole.ASSISTANT,
            content="Synthetic repaired record",createdAt=1,updatedAt=1)
        bad.writeText(Json.encodeToString(ChatMessage.serializer(),repaired));val repairedBytes=bad.readBytes()
        // Reconstruct the actual repositories/coordinator over the same persisted files.
        // This models cold dependencies, not a process-kill or Android startup test.
        ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
        runBlocking{app.deletionCoordinator.resumePending()}
        assertArrayEquals(repairedBytes,bad.readBytes())
        assertEquals(card,runBlocking{CharacterRepository(JsonFileStorage(app)).getById(card.id)})
        println("R10_DISCARD_RETRY errorReported=true draftGone=true sourceExists=${source.isFile}")
        assertFalse("The actual pending-recovery entry must reclaim discarded resources after scan repair",source.exists())
    }
}
