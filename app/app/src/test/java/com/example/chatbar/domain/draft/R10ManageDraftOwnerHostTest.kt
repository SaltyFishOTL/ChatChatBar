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

/** Actual management-page draft discard with a readable foreign persistent owner. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R10ManageDraftOwnerHostTest {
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
        archive=File.createTempFile("r10-synthetic-assets-",".zip",base.cacheDir)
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
    @Test fun managementDiscardRetainsPersistentMediaAndStillReclaimsUnownedSibling() {
        val session="r10-manager"
        val bytes=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGPgEpH7DwABpAE8k4sOtwAAAABJRU5ErkJggg==")
        val source=app.editorDraftAssetService.newDraftFile(session,"shared.png").apply{writeBytes(bytes)}
        val orphan=app.editorDraftAssetService.newDraftFile(session,"unowned.png").apply{writeBytes(bytes)}
        val card=CharacterCard(id="r10-manager-A",name="Synthetic A",greeting="Greeting",createdAt=1,updatedAt=1)
        val foreign=card.copy(id="r10-manager-B",name="Synthetic B",avatar=source.absolutePath)
        val draft=runBlocking {
            app.characterRepository.save(card);app.characterRepository.save(foreign)
            app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(card.id,session,
                card.copy(name="Edited A",avatar=source.absolutePath),card,listOf(source.absolutePath),emptyList(),emptyList()))
        }
        val row=File(app.filesDir,"entities/character_cards/${foreign.id}.json");val rowBytes=row.readBytes()
        val references=mutableSetOf(source.canonicalPath)
        BackupDataRegistry.retainReferencedMedia(app.filesDir,references,setOf("character_cards"))
        assertTrue(references.isEmpty())
        val vm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        var done=false;var error:String?="not completed"
        vm.discardEditorDraft(draft){error=it;done=true};drive{done}
        assertNull("Actual manager discard must finish normally",error)
        assertNull(runBlocking{app.editorDraftRepository.getById(draft.id)})
        assertArrayEquals(rowBytes,row.readBytes())
        assertEquals(foreign,runBlocking{CharacterRepository(JsonFileStorage(app)).getById(foreign.id)})
        println("R10_MANAGER_DISCARD consumed=true foreignBytesUnchanged=true mediaExists=${source.isFile}")
        assertTrue("Manager discard must retain the image still owned by a formal card",source.isFile)
        assertArrayEquals(bytes,source.readBytes())
        assertFalse("Unowned sibling should still be reclaimed",orphan.exists())
    }
}
