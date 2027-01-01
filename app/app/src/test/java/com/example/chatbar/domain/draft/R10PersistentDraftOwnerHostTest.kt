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

/** Actual formal Save; an existing readable persistent owner may still use draft-root media. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R10PersistentDraftOwnerHostTest {
    private lateinit var app:ChatBarApp
    private lateinit var fixtureAssets:AssetManager
    private lateinit var archive:File
    private val models=mutableListOf<CharacterEditViewModel>()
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
    private fun actualSaveWithPersistentOwner(kind:String) {
        val session="synthetic-r10-$kind"
        val image=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGPgEpH7DwABpAE8k4sOtwAAAABJRU5ErkJggg==")
        val source=app.editorDraftAssetService.newDraftFile(session,"consumed.png").apply { writeBytes(image) }
        val borrowed=if(kind=="sibling") app.editorDraftAssetService.newDraftFile(session,"borrowed.png").apply{writeBytes(image)} else source
        val card=CharacterCard(id="r10-A-$kind",name="Synthetic A $kind",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        val foreignCard=CharacterCard(id="r10-B-$kind",name="Synthetic B $kind",greeting="Synthetic greeting",avatar=borrowed.absolutePath,createdAt=1,updatedAt=1)
        val slot=SaveSlot(id="r10-slot-$kind",sessionId="r10-session-$kind",name="Synthetic archive",createdAt=1,chatBackground=borrowed.absolutePath)
        val ownerFile:File?=when(kind){
            "shared","sibling"->File(app.filesDir,"entities/character_cards/${foreignCard.id}.json")
            "archive"->File(app.filesDir,"entities/save_slots/${slot.id}.json")
            else->null
        }
        val draft=runBlocking {
            if(kind=="shared"||kind=="sibling") app.characterRepository.save(foreignCard)
            if(kind=="archive") {
                val storage=JsonFileStorage(app)
                val linkedSession=ChatSession.create(card.id,"Synthetic archive session").copy(id=slot.sessionId)
                storage.saveEntity("chat_sessions",linkedSession.id,linkedSession,ChatSession.serializer())
                storage.saveEntity("save_slots",slot.id,slot,SaveSlot.serializer())
                assertEquals(slot,storage.loadEntity("save_slots",slot.id,SaveSlot.serializer(),requireReadable=true))
            }
            app.characterRepository.save(card)
            app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(card.id,session,
                card.copy(name="Edited $kind",avatar=source.absolutePath),card,listOf(source.absolutePath),emptyList(),emptyList()))
        }
        val ownerBytes=ownerFile?.readBytes()
        if(kind!="none") {
            assertTrue(BackupDataRegistry.roots.contains("draft_assets"))
            val referenceCandidates=mutableSetOf(borrowed.canonicalPath)
            BackupDataRegistry.retainReferencedMedia(app.filesDir,referenceCandidates,
                setOf(if(kind=="archive") "save_slots" else "character_cards"))
            assertTrue("Existing production resource policy must recognize the foreign persistent reference",referenceCandidates.isEmpty())
        }
        val other=File(app.filesDir,"images/r10-unrelated-$kind.png").apply{parentFile!!.mkdirs();writeBytes(image)}
        val vm=CharacterEditViewModel(card.id,session).also{models.add(it)}
        drive{vm.draftReady};assertNotNull(vm.restoreDraft);vm.restoreDraft()
        assertEquals(source.absolutePath,vm.avatar);assertTrue(vm.validateForSave().isEmpty())
        var saved=false;vm.saveCharacterCard({saved=true});drive{saved||!vm.isSaving.value}
        assertTrue("Actual A formal Save and consumed-draft cleanup must finish",saved)
        assertNull(runBlocking{app.editorDraftRepository.getById(draft.id)})
        val persisted=runBlocking{CharacterRepository(JsonFileStorage(app)).getById(card.id)}!!
        val permanent=File(checkNotNull(persisted.avatar))
        assertEquals(File(app.filesDir,"images").canonicalFile,permanent.canonicalFile.parentFile)
        assertArrayEquals(image,permanent.readBytes());assertArrayEquals(image,other.readBytes())
        ownerFile?.let{assertArrayEquals(ownerBytes,it.readBytes())}
        if(kind=="archive") assertEquals(slot,runBlocking{JsonFileStorage(app).loadEntity("save_slots",slot.id,SaveSlot.serializer(),requireReadable=true)})
        if(kind=="shared"||kind=="sibling") assertEquals(foreignCard,runBlocking{CharacterRepository(JsonFileStorage(app)).getById(foreignCard.id)})
        if(kind!="none") {
            val exists=borrowed.isFile
            println("R10_PERSISTENT_OWNER kind=$kind formalSave=$saved consumed=true foreignBytesUnchanged=true mediaExists=$exists")
            assertTrue("A cleanup must retain the actual image still declared by another readable persistent $kind owner",exists)
            assertArrayEquals(image,borrowed.readBytes())
        }
        if(kind=="none"||kind=="sibling") assertFalse("An unreferenced consumed source must remain reclaimable",source.exists())
        if(kind=="none") assertFalse(source.parentFile!!.exists())
    }
    @Test fun anotherFormalCardRetainsSharedDraftRootImage()=actualSaveWithPersistentOwner("shared")
    @Test fun conversationArchiveRetainsItsDraftRootImage()=actualSaveWithPersistentOwner("archive")
    @Test fun siblingPersistentImageSurvivesWhileConsumedSourceIsReclaimed()=actualSaveWithPersistentOwner("sibling")
    @Test fun unownedConsumedSourceRetiresWithoutDamagingPermanentImage()=actualSaveWithPersistentOwner("none")
}
