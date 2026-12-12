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
class PR33ManageWorldBookSaveHostTest {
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
    @Suppress("DEPRECATION", "removal")
    @Test fun managerRetirementContentReadDoesNotBlockRestoredWorldBookEditorSave() {
        assertEquals("17", System.getProperty("java.specification.version"))
        val service = app.editorDraftAssetService
        val draftRepo = app.editorDraftRepository
        val storage = app.jsonFileStorage
        val card = CharacterCard(id="discarded-card", name="Discarded synthetic card", greeting="Hello", createdAt=1, updatedAt=1)
        val session = "discarded-synthetic-session"
        val target = service.newDraftFile(session,"ordinary.txt").apply { writeText("Synthetic orphan content".repeat(1024)) }.canonicalFile
        val book = WorldBook(id="saving-book", name="Original book", description="Keep description", entries=listOf(WorldBookEntry(id="entry",content="Keep entry",extensions="synthetic-extension")), scanDepth=6, tokenBudget=700, recursiveScanning=true, caseSensitive=true, matchWholeWords=true, sourcePresetKey="synthetic-key",sourcePresetVersion=3,createdAt=1,updatedAt=1)
        val saved = runBlocking {
            app.characterRepository.save(card)
            app.worldBookRepository.save(book)
            val currentCard = app.characterRepository.getById(card.id)!!
            val currentBook = app.worldBookRepository.getById(book.id)!!
            val discard = draftRepo.save(draftRepo.characterDraft(card.id,session,currentCard.copy(name="Discard draft"),currentCard,listOf(target.path),emptyList(),emptyList()))
            val editing = draftRepo.save(draftRepo.worldBookDraft(book.id,"saving-session",currentBook.copy(name="Edited book"),currentBook))
            Triple(discard,editing,currentBook)
        }
        val discardedRow = File(app.filesDir,"entities/edit_drafts/${saved.first.id}.json")
        val cardRow = File(app.filesDir,"entities/character_cards/${card.id}.json")
        val cardBytes = cardRow.readBytes()
        val control = File(app.filesDir,"unrelated-control.txt").apply { writeText("Control original bytes") }
        val controlBytes = control.readBytes()
        assertTrue(discardedRow.isFile)
        val editor = WorldBookEditViewModel(book.id,"saving-session").also { models.add(it) }
        drive { editor.draftReady && editor.restoreDraft != null }
        assertFalse(editor.restoreConflict)
        editor.restoreDraft()
        assertEquals("Edited book",editor.name)
        val manager = com.example.chatbar.ui.manage.ManageViewModel().also { models.add(it) }
        val ownerMutex = JsonFileStorage::class.java.getDeclaredMethod("mutexFor",String::class.java).apply { isAccessible=true }.invoke(storage,"world_books") as Mutex
        val draftMutex = draftRepo.javaClass.getDeclaredField("mutationMutex").apply { isAccessible=true }.get(draftRepo) as Mutex
        val previous = System.getSecurityManager()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writerFinished = AtomicBoolean(false)
        val opens = AtomicInteger()
        val laterLocked = AtomicInteger()
        var ownerLocked = false
        var draftLocked = false
        var beforeRelease = false
        var discardDone = false
        var discardError: String? = "not finished"
        val observer = object : SecurityManager() {
            override fun checkPermission(permission:Permission) { previous?.checkPermission(permission) }
            override fun checkRead(file:String) {
                previous?.checkRead(file)
                if(file != target.path) return
                val trace=Thread.currentThread().stackTrace
                if(trace.none { it.className=="java.io.FileInputStream" && it.methodName=="<init>" }) return
                // Actual durable row consumption distinguishes complete from the
                // earlier prepare-time full read, without product hooks or phase flags.
                if(opens.get()==0 && discardedRow.exists()) return
                val attempt=opens.incrementAndGet()
                if(attempt==1) {
                    entered.countDown()
                    check(release.await(30,TimeUnit.SECONDS)) { "Host read gate not released" }
                } else if(writerFinished.get() && (ownerMutex.isLocked || draftMutex.isLocked)) {
                    laterLocked.incrementAndGet()
                }
            }
        }
        try {
            System.setSecurityManager(observer)
            manager.discardEditorDraft(saved.first) { discardError=it;discardDone=true }
            drive { entered.count==0L }
            assertFalse("Actual manager must consume only its selected draft before completion",discardedRow.exists())
            ownerLocked=ownerMutex.isLocked
            draftLocked=draftMutex.isLocked
            editor.save(onSuccess={ writerFinished.set(true) })
            val deadline=System.nanoTime()+5_000_000_000L
            while(!writerFinished.get() && errors.isEmpty() && System.nanoTime()<deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.yield()
            }
            beforeRelease=writerFinished.get()
        } finally {
            release.countDown()
            try { drive { discardDone && writerFinished.get() } }
            finally { System.setSecurityManager(previous) }
        }
        assertNull("Actual manager discard should finish after release",discardError)
        assertNull("Actual editor save should finish without draft error",editor.draftError)
        assertFalse(editor.isSaving.value)
        val cold = com.example.chatbar.data.repository.WorldBookRepository(JsonFileStorage(app))
        val persisted=runBlocking { cold.getById(book.id,requireReadable=true) }!!
        assertEquals(saved.third.copy(name="Edited book",updatedAt=persisted.updatedAt),persisted)
        val raw=storage.json.decodeFromString(WorldBook.serializer(),File(app.filesDir,"entities/world_books/${book.id}.json").readText())
        assertEquals(persisted,raw)
        assertArrayEquals(cardBytes,cardRow.readBytes())
        assertArrayEquals(controlBytes,control.readBytes())
        assertNull(runBlocking { draftRepo.getById(saved.first.id) })
        assertNull(runBlocking { draftRepo.getById(saved.second.id) })
        assertFalse(target.exists())
        println("PR33_ACTUAL_VM ownerMutexLocked=$ownerLocked draftMutationLocked=$draftLocked saveCallbackBeforeRelease=$beforeRelease opens=${opens.get()} laterLockedAfterWriter=${laterLocked.get()} coldKnownFieldsAndControlsPreserved=true")
        assertEquals("Do not conceal later locked full reads behind a lock-free prehash",0,laterLocked.get())
        assertTrue("Actual editor save callback must not wait for unrelated manager version read; owner=$ownerLocked drafts=$draftLocked",beforeRelease)
    }
}
