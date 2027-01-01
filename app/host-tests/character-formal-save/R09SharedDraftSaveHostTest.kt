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
import com.example.chatbar.data.repository.EditorDraftRepository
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

/** Actual restored editor's formal Save, not Compose taps or a device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R09SharedDraftSaveHostTest {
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
        archive=File.createTempFile("r09-synthetic-assets-",".zip",base.cacheDir)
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
    private fun sharedFormalSave(mode: String) {
        val ownerSession = "synthetic-shared-owner-$mode"
        val borrowerSession = "synthetic-shared-borrower-$mode"
        val image = app.editorDraftAssetService.newDraftFile(ownerSession, "shared image.png").apply { writeBytes(byteArrayOf(31, 32, 33, 34)) }
        val document = app.editorDraftAssetService.newDraftFile(ownerSession, "shared note.txt").apply { writeText("Synthetic shared document\noriginal bytes") }
        val imageBytes = image.readBytes(); val documentBytes = document.readBytes()
        fun spelling(file: File) = when (mode) {
            "uri" -> file.toURI().toASCIIString()
            "relative" -> file.relativeTo(app.filesDir).invariantSeparatorsPath
            else -> file.absolutePath
        }
        val imageAlias = spelling(image); val documentAlias = spelling(document)
        val owner = CharacterCard(id = "owner-$mode", name = "Owner $mode", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1)
        val borrower = CharacterCard(id = "borrower-$mode", name = "Borrower $mode", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1)
        val rows = runBlocking {
            app.characterRepository.save(owner); app.characterRepository.save(borrower)
            val first = app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(owner.id, ownerSession,
                owner.copy(avatar = image.absolutePath), owner, listOf(image.absolutePath, document.absolutePath), emptyList(), emptyList()))
            val second = app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(borrower.id, borrowerSession,
                borrower.copy(avatar = imageAlias, customDocuments = listOf(DocumentInfo("borrowed-doc", "shared note.txt", documentAlias, "txt", 1))),
                borrower, emptyList(), emptyList(), emptyList()))
            first to second
        }
        val borrowerFile = File(app.filesDir, "entities/edit_drafts/${rows.second.id}.json")
        val borrowerBefore = borrowerFile.readBytes()
        val firstVm = CharacterEditViewModel(owner.id, ownerSession).also { models.add(it) }
        drive { firstVm.draftReady }; assertNotNull(firstVm.restoreDraft); firstVm.restoreDraft()
        var saved = false; firstVm.saveCharacterCard({ saved = true }); drive { saved || !firstVm.isSaving.value }
        assertTrue("Actual owner Save and consumed-draft cleanup must complete", saved)
        assertNull(runBlocking { app.editorDraftRepository.getById(rows.first.id) })
        // Record both source states before asserting. The negative result must reach real cleanup.
        assertEquals("The still-persisted borrower must retain shared image and document",
            listOf(true, true), listOf(image.isFile, document.isFile))
        assertArrayEquals(imageBytes, image.readBytes()); assertArrayEquals(documentBytes, document.readBytes())
        assertArrayEquals(borrowerBefore, borrowerFile.readBytes())
        val coldBorrower = runBlocking { EditorDraftRepository(JsonFileStorage(app)).getById(rows.second.id) }!!
        assertEquals(imageAlias, coldBorrower.characterPayload!!.avatar)
        assertEquals(documentAlias, coldBorrower.characterPayload!!.customDocuments.single().filePath)
        val savedOwner = runBlocking { CharacterRepository(JsonFileStorage(app)).getById(owner.id) }!!
        val ownerImage = File(checkNotNull(savedOwner.avatar)); assertArrayEquals(imageBytes, ownerImage.readBytes())

        val secondVm = CharacterEditViewModel(borrower.id, borrowerSession).also { models.add(it) }
        drive { secondVm.draftReady }; assertNotNull(secondVm.restoreDraft); secondVm.restoreDraft()
        assertEquals(imageAlias, secondVm.avatar)
        assertEquals(documentAlias, secondVm.documentsList.single().filePath)
        assertTrue(secondVm.validateForSave().isEmpty())
        saved = false; secondVm.saveCharacterCard({ saved = true }); drive { saved || !secondVm.isSaving.value }
        assertTrue("Cold-opened borrower can perform its actual formal Save", saved)
        assertNull(runBlocking { app.editorDraftRepository.getById(rows.second.id) })
        val savedBorrower = runBlocking { CharacterRepository(JsonFileStorage(app)).getById(borrower.id) }!!
        val borrowerImage = File(checkNotNull(savedBorrower.avatar))
        val borrowerDocument = File(savedBorrower.customDocuments.single().filePath)
        assertEquals(File(app.filesDir, "images").canonicalFile, borrowerImage.canonicalFile.parentFile)
        assertEquals(File(app.filesDir, "documents").canonicalFile, borrowerDocument.canonicalFile.parentFile)
        assertArrayEquals(imageBytes, borrowerImage.readBytes()); assertArrayEquals(documentBytes, borrowerDocument.readBytes())
        // Exercise explicit final-namespace retirement; this is not a claim about a global GC sweep.
        runBlocking { app.editorDraftRepository.withDraftsForAssetCleanup { remaining ->
            app.editorDraftAssetService.deleteUnreferencedDraftAssets(remaining, sessions = listOf(ownerSession), requireFileDeletion = true)
        } }
        assertFalse(image.exists()); assertFalse(document.exists())
        assertArrayEquals(imageBytes, ownerImage.readBytes()); assertArrayEquals(imageBytes, borrowerImage.readBytes())
        assertArrayEquals(documentBytes, borrowerDocument.readBytes())
    }
    @Test fun uriBorrowerSurvivesOwnerFormalSaveAndCanSaveAfterColdReopen() = sharedFormalSave("uri")
    @Test fun relativeBorrowerSurvivesOwnerFormalSaveAndCanSaveAfterColdReopen() = sharedFormalSave("relative")
    @Test fun absoluteBorrowerPreservesExistingSharedFormalSaveBehavior() = sharedFormalSave("absolute")
}
