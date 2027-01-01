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
import kotlinx.coroutines.*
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
class R10RetirementCancellationHostTest {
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
    private suspend fun setupDraft(session:String):Pair<EditorDraft,File> {
        val source=app.editorDraftAssetService.newDraftFile(session,"source.bin").apply{writeBytes(byteArrayOf(5,1))}
        val card=CharacterCard(id="card-$session",name="Synthetic",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        app.characterRepository.save(card)
        return app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(card.id,session,
            card.copy(name="Edited",avatar=source.absolutePath),card,listOf(source.absolutePath),emptyList(),emptyList())) to source
    }
    private fun cancelActualVm(vm:com.example.chatbar.ui.manage.ManageViewModel) {
        val job=vm.viewModelScope.coroutineContext[Job]!!
        job.cancel();drive{job.isCompleted}
    }
    private fun coldDependencies() {
        ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
    }

    @Test fun cancelAfterPrepareBeforeDraftCasKeepsTheEditableDraftAndLaterNormalDiscardWorks() = runBlocking {
        val (draft,source)=setupDraft("cancel-before-cas")
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        val blocker=launch(Dispatchers.IO){app.editorDraftRepository.withDraftsForAssetCleanup{entered.complete(Unit);release.await()}}
        entered.await()
        val vm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        try {
            vm.discardEditorDraft(draft)
            val requests=File(app.filesDir,"entities/.draft_asset_retirements")
            drive{requests.listFiles().orEmpty().any{it.extension=="json"}}
            cancelActualVm(vm)
        } finally {release.complete(Unit);blocker.join()}
        assertEquals(draft,app.editorDraftRepository.getById(draft.id))
        assertArrayEquals(byteArrayOf(5,1),source.readBytes())
        coldDependencies();app.deletionCoordinator.resumePending()
        assertEquals(draft,app.editorDraftRepository.getById(draft.id))
        assertArrayEquals(byteArrayOf(5,1),source.readBytes())
        var done=false;var error:String?=null
        val freshVm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        freshVm.discardEditorDraft(draft){error=it;done=true};drive{done}
        assertNull(error);assertNull(app.editorDraftRepository.getById(draft.id));assertFalse(source.exists())
    }

    @Test fun cancelAfterDraftCasBeforeOwnerScanKeepsAColdRecoverableRequest() = runBlocking {
        val (draft,source)=setupDraft("cancel-after-cas")
        val card=app.characterRepository.getById(draft.targetId!!)!!
        val cardRow=File(app.filesDir,"entities/character_cards/${card.id}.json");val original=cardRow.readBytes()
        val entered=CompletableDeferred<Unit>();val release=java.util.concurrent.CountDownLatch(1)
        val blocker=launch(Dispatchers.IO){
            app.jsonFileStorage.deleteEntityWhen("character_cards",card.id,CharacterCard.serializer()){
                entered.complete(Unit);release.await();false
            }
        }
        entered.await()
        val vm=com.example.chatbar.ui.manage.ManageViewModel().also{models.add(it)}
        try {
            vm.discardEditorDraft(draft)
            val draftRow=File(app.filesDir,"entities/edit_drafts/${draft.id}.json")
            drive{!draftRow.exists()}
            cancelActualVm(vm)
        } finally {release.countDown();blocker.join()}
        assertNull(app.editorDraftRepository.getById(draft.id))
        assertArrayEquals(byteArrayOf(5,1),source.readBytes());assertArrayEquals(original,cardRow.readBytes())
        coldDependencies();app.deletionCoordinator.resumePending()
        assertNull(app.editorDraftRepository.getById(draft.id));assertFalse(source.exists())
        assertArrayEquals(original,cardRow.readBytes())
    }
}
