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
import com.example.chatbar.ui.worldbook.WorldBookEditViewModel
import java.security.Permission
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.sync.Mutex
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Actual ViewModel entry methods; synthetic host-only concurrency counter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PR33ManageCharacterSaveHostTest {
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
        archive=File.createTempFile("pr33-synthetic-assets-",".zip",base.cacheDir)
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
    @Test fun retryKeepsNewAndReplacedFilesOutsideTheOriginalCleanup() = retryCleanup(false)

    @Test fun retryWithoutAnInitialSnapshotNeverReenumeratesTheSession() = retryCleanup(true)

    private fun retryCleanup(failBeforeSnapshot: Boolean) {
        val service = app.editorDraftAssetService
        val session = "retry-session"
        val source = service.newDraftFile(session, "source.bin").apply { writeText("original") }
        val unchanged = service.newDraftFile(session, "remove.bin").apply { writeText("unreferenced") }
        val card = CharacterCard(id = "retry", name = "Before", greeting = "Hello",
            momentsEnabled = false, createdAt = 1, updatedAt = 1)
        runBlocking {
            app.characterRepository.save(card)
            val original = checkNotNull(app.characterRepository.getById(card.id))
            val drafts = app.editorDraftRepository
            drafts.save(drafts.characterDraft(card.id, session, original.copy(name = "After"), original,
                listOf(source.path, unchanged.path), emptyList(), emptyList()))
        }
        val editor = CharacterEditViewModel(card.id, session).also { models.add(it) }
        drive { editor.draftReady && editor.restoreDraft != null }
        editor.restoreDraft()
        val broken = File(app.filesDir, if (failBeforeSnapshot) "entities/.draft_asset_retirement_root/root.json"
            else "entities/chat_messages/broken.json")
        broken.parentFile!!.mkdirs()
        broken.writeText("{")
        editor.saveCharacterCard(onSuccess = { fail("Expected incomplete cleanup") })
        drive { !editor.isSaving.value }
        assertTrue(editor.isDraftCleanupPending)
        assertEquals(failBeforeSnapshot, editor.missingRetirementSnapshot)
        assertTrue(unchanged.isFile)
        source.writeText("replacement")
        val added = service.newDraftFile(session, "new.bin").apply { writeText("new") }
        check(broken.delete())
        var done = false
        editor.saveCharacterCard(onSuccess = { done = true })
        drive { done || !editor.isSaving.value }
        assertTrue(done)
        assertEquals(failBeforeSnapshot, unchanged.exists())
        assertEquals("replacement", source.readText())
        assertEquals("new", added.readText())
    }

    @Test fun explicitDiscardKeepsFormalCardAliases() {
        for (mode in listOf("uri", "relative")) {
            val session = "alias-$mode"
            val file = app.editorDraftAssetService.newDraftFile(session, "original image.png")
            file.writeText("original")
            val path = if (mode == "uri") file.toURI().toASCIIString()
                else file.relativeTo(app.filesDir).invariantSeparatorsPath
            val card = CharacterCard(id = session, name = session, greeting = "Hello", avatar = path,
                momentsEnabled = false, createdAt = 1, updatedAt = 1)
            val draft = runBlocking {
                app.characterRepository.save(card)
                val original = checkNotNull(app.characterRepository.getById(card.id))
                val drafts = app.editorDraftRepository
                drafts.save(drafts.characterDraft(card.id, session, original, original,
                    listOf(file.absolutePath), emptyList(), emptyList()))
            }
            val editor = CharacterEditViewModel(card.id, session).also { models.add(it) }
            drive { editor.draftReady && editor.restoreDraft != null }
            var done = false
            editor.discardDraft { done = true }
            drive { done }
            assertNull(runBlocking { app.editorDraftRepository.getById(draft.id) })
            val cold = runBlocking { CharacterRepository(JsonFileStorage(app)).getById(card.id) }
            assertEquals(path, checkNotNull(cold).avatar)
            assertEquals("original", file.readText())
        }
    }

    @Suppress("DEPRECATION", "removal")
    @Test fun unrelatedManagerVersionReadDoesNotDelayCharacterSaveCleanupAndReturn() {
        assertEquals("17",System.getProperty("java.specification.version"))
        val service=app.editorDraftAssetService
        val draftRepo=app.editorDraftRepository
        val storage=app.jsonFileStorage
        val a=CharacterCard(id="discard-A",name="Synthetic A",greeting="Hello A",momentsEnabled=false,createdAt=1,updatedAt=1)
        val b=CharacterCard(id="save-B",name="Synthetic B",botName="Synthetic bot",greeting="Hello B",alternateGreetings=listOf("Alternate B"),basicSetting="Preserved setting",tags=listOf("synthetic"),creator="Synthetic creator",sourcePresetKey="synthetic-key",sourcePresetVersion=2,momentsEnabled=false,createdAt=2,updatedAt=2)
        val target=service.newDraftFile("retire-A-session","ordinary.txt").apply { writeText("Synthetic bytes A".repeat(1024)) }.canonicalFile
        val saved=runBlocking {
            app.characterRepository.save(a);app.characterRepository.save(b)
            val sourceA=app.characterRepository.getById(a.id)!!
            val sourceB=app.characterRepository.getById(b.id)!!
            val discard=draftRepo.save(draftRepo.characterDraft(a.id,"retire-A-session",sourceA.copy(name="Draft A"),sourceA,listOf(target.path),emptyList(),emptyList()))
            val edited=draftRepo.save(draftRepo.characterDraft(b.id,"save-B-session",sourceB.copy(name="Edited B"),sourceB,emptyList(),emptyList(),emptyList()))
            Triple(discard,edited,sourceB)
        }
        val discardedRow=File(app.filesDir,"entities/edit_drafts/${saved.first.id}.json")
        val cardA=File(app.filesDir,"entities/character_cards/${a.id}.json");val originalA=cardA.readBytes()
        val control=File(app.filesDir,"unrelated-control.txt").apply { writeText("Original unrelated bytes") };val originalControl=control.readBytes()
        assertTrue(discardedRow.isFile)
        val editor=CharacterEditViewModel(b.id,"save-B-session").also { models.add(it) }
        drive { editor.draftReady && editor.restoreDraft!=null }
        assertFalse(editor.restoreConflict);editor.restoreDraft()
        assertEquals("Edited B",editor.name)
        assertTrue(editor.validateForSave().isEmpty())
        val manager=com.example.chatbar.ui.manage.ManageViewModel().also { models.add(it) }
        val owner=JsonFileStorage::class.java.getDeclaredMethod("mutexFor",String::class.java).apply { isAccessible=true }.invoke(storage,"character_cards") as Mutex
        val drafts=draftRepo.javaClass.getDeclaredField("mutationMutex").apply { isAccessible=true }.get(draftRepo) as Mutex
        // Optional observations qualify both the incomplete local2c old control
        // and its successor without installing a product hook or forcing a phase.
        fun serviceMutex(name:String):Mutex?=service.javaClass.declaredFields.firstOrNull { it.name==name }?.apply { isAccessible=true }?.get(service) as? Mutex
        val global=serviceMutex("retirementMutex")
        val root=serviceMutex("retirementRootMutex")
        val previous=System.getSecurityManager()
        val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val writerFinished=AtomicBoolean(false);val opens=AtomicInteger();val laterLocked=AtomicInteger()
        var ownerLocked=false;var draftLocked=false;var globalLocked=false;var rootLocked=false
        var callbackBeforeRelease=false;var formalRowBeforeRelease=false;var ownDraftConsumedBeforeRelease=false
        var discardDone=false;var discardError:String?="not finished"
        val observer=object:SecurityManager() {
            override fun checkPermission(permission:Permission) { previous?.checkPermission(permission) }
            override fun checkRead(file:String) {
                previous?.checkRead(file)
                if(file!=target.path) return
                if(Thread.currentThread().stackTrace.none { it.className=="java.io.FileInputStream" && it.methodName=="<init>" }) return
                if(opens.get()==0 && discardedRow.exists()) return
                if(opens.incrementAndGet()==1) {
                    entered.countDown();check(release.await(30,TimeUnit.SECONDS)) { "Synthetic read gate not released" }
                } else if(writerFinished.get() && (owner.isLocked || drafts.isLocked || global?.isLocked==true || root?.isLocked==true)) laterLocked.incrementAndGet()
            }
        }
        try {
            System.setSecurityManager(observer)
            manager.discardEditorDraft(saved.first) { discardError=it;discardDone=true }
            drive { entered.count==0L }
            assertFalse(discardedRow.exists())
            ownerLocked=owner.isLocked;draftLocked=drafts.isLocked;globalLocked=global?.isLocked==true;rootLocked=root?.isLocked==true
            editor.saveCharacterCard(onSuccess={ writerFinished.set(true) })
            val deadline=System.nanoTime()+5_000_000_000L
            while(!writerFinished.get() && errors.isEmpty() && System.nanoTime()<deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.yield()
            }
            callbackBeforeRelease=writerFinished.get()
            // Direct synthetic disk probes, not a repository read that could
            // block Main on the very owner lock being observed.
            val rowB=File(app.filesDir,"entities/character_cards/${b.id}.json")
            formalRowBeforeRelease=rowB.isFile && storage.json.decodeFromString(CharacterCard.serializer(),rowB.readText()).name=="Edited B"
            ownDraftConsumedBeforeRelease=!File(app.filesDir,"entities/edit_drafts/${saved.second.id}.json").exists()
        } finally {
            release.countDown()
            try { drive { discardDone && writerFinished.get() } }
            finally { System.setSecurityManager(previous) }
        }
        assertNull(discardError);assertFalse(editor.isSaving.value);assertFalse(editor.isDraftCleanupPending)
        val cold=CharacterRepository(JsonFileStorage(app))
        val persisted=runBlocking { cold.getById(b.id,requireReadable=true) }!!
        val raw=storage.json.decodeFromString(CharacterCard.serializer(),File(app.filesDir,"entities/character_cards/${b.id}.json").readText())
        assertEquals(persisted,raw);assertEquals("Edited B",persisted.name)
        assertEquals(saved.third.id,persisted.id);assertEquals(saved.third.createdAt,persisted.createdAt)
        assertEquals(saved.third.botName,persisted.botName);assertEquals(saved.third.greeting,persisted.greeting)
        assertEquals(saved.third.alternateGreetings,persisted.alternateGreetings);assertEquals(saved.third.basicSetting,persisted.basicSetting)
        assertEquals(saved.third.tags,persisted.tags);assertEquals(saved.third.creator,persisted.creator)
        assertEquals(saved.third.sourcePresetKey,persisted.sourcePresetKey);assertEquals(saved.third.sourcePresetVersion,persisted.sourcePresetVersion)
        assertEquals(saved.third.customDocuments,persisted.customDocuments);assertEquals(saved.third.avatar,persisted.avatar)
        assertArrayEquals(originalA,cardA.readBytes());assertArrayEquals(originalControl,control.readBytes())
        assertNull(runBlocking { draftRepo.getById(saved.first.id) });assertNull(runBlocking { draftRepo.getById(saved.second.id) })
        assertFalse(target.exists())
        println("PR33_CHARACTER_VM ownerMutexLocked=$ownerLocked draftMutexLocked=$draftLocked globalRetirementLocked=$globalLocked rootMetadataLocked=$rootLocked formalSavedBeforeRelease=$formalRowBeforeRelease ownDraftConsumedBeforeRelease=$ownDraftConsumedBeforeRelease callbackBeforeRelease=$callbackBeforeRelease opens=${opens.get()} laterLockedAfterWriter=${laterLocked.get()} coldKnownFieldsAndControlsPreserved=true")
        assertEquals("Do not hide later globally locked version reads",0,laterLocked.get())
        assertTrue("Actual Character editor must finish its own cleanup and return while unrelated version read is held",callbackBeforeRelease)
    }
}
