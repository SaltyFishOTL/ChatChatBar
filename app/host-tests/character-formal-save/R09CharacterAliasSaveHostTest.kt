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

/** Actual restored editor's formal Save, not Compose taps or a device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class R09CharacterAliasSaveHostTest {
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
    private fun checkFormalSave(mode:String) {
        val session="synthetic-r09-$mode"
        val source=app.editorDraftAssetService.newDraftFile(session,"avatar image.png").apply { writeBytes(byteArrayOf(31,32,33,34)) }
        val bytes=source.readBytes()
        val path=when(mode){"uri"->source.toURI().toASCIIString();"relative"->source.relativeTo(app.filesDir).invariantSeparatorsPath;else->source.absolutePath}
        assertEquals(source.canonicalPath,BackupDataRegistry.canonicalLocalMediaPath(app.filesDir,path))
        val formal=CharacterCard(id="synthetic-$mode",name="Formal $mode",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        val draft=runBlocking {
            app.characterRepository.save(formal)
            app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(formal.id,session,
                formal.copy(name="Recovered draft $mode",avatar=path),formal,listOf(path),emptyList(),emptyList()))
        }
        val vm=CharacterEditViewModel(formal.id,session).also{models.add(it)}
        drive{vm.draftReady};assertNotNull(vm.restoreDraft);vm.restoreDraft()
        assertEquals(path,vm.avatar);assertTrue(vm.validateForSave().isEmpty())
        var done=false;vm.saveCharacterCard({done=true});drive{done||!vm.isSaving.value}
        assertTrue("Actual formal save and cleanup must complete",done)
        assertNull(runBlocking { app.editorDraftRepository.getById(draft.id) })
        assertFalse("Only the consumed synthetic draft session has been reclaimed",source.exists())
        val saved=runBlocking { CharacterRepository(JsonFileStorage(app)).getById(formal.id) }!!
        val resolved=File(checkNotNull(BackupDataRegistry.canonicalLocalMediaPath(app.filesDir,checkNotNull(saved.avatar))))
        assertTrue("Formal referenced image bytes must still exist after consumed draft cleanup",resolved.isFile)
        assertArrayEquals(bytes,resolved.readBytes())
        assertEquals(File(app.filesDir,"images").canonicalFile,resolved.canonicalFile.parentFile)
        assertEquals("Recovered draft $mode",saved.name);assertEquals(formal.greeting,saved.greeting)
        assertFalse(app.editorDraftAssetService.isDraftAsset(saved.avatar))
        done=false;vm.saveCharacterCard({done=true});drive{done||!vm.isSaving.value}
        assertTrue("A second actual formal save must still complete",done)
        assertArrayEquals(bytes,resolved.readBytes())
    }
    @Test fun fileUriDraftImageSurvivesActualFormalSaveAndCleanup()=checkFormalSave("uri")
    @Test fun rootRelativeDraftImageSurvivesActualFormalSaveAndCleanup()=checkFormalSave("relative")
    @Test fun absoluteDraftImageKeepsActualFormalSaveAndCleanupWorking()=checkFormalSave("absolute")

    private fun checkOpenOnly(mode: String, otherAlias: String? = null) {
        val session = "open-only-$mode-${otherAlias ?: "alone"}"
        val source = app.editorDraftAssetService.newDraftFile(session, "image one.png")
        val original = byteArrayOf(11, 12, 13)
        source.writeBytes(original)
        val path = when (mode) {
            "uri" -> source.toURI().toASCIIString()
            "relative" -> source.relativeTo(app.filesDir).invariantSeparatorsPath
            "malformed" -> "file:%ZZ"
            "unrelated" -> null
            else -> source.absolutePath
        }
        val formal = CharacterCard(id = session, name = session, greeting = "Hello",
            avatar = path, createdAt = 1, updatedAt = 1)
        val other = otherAlias?.let {
            val alias = if (it == "uri") source.toURI().toASCIIString()
                else source.relativeTo(app.filesDir).invariantSeparatorsPath
            assertEquals(source.canonicalPath, BackupDataRegistry.canonicalLocalMediaPath(app.filesDir, alias))
            formal.copy(id = "$session-owner", name = "Separate owner", avatar = alias)
        }
        val draft = runBlocking {
            if (other != null) app.characterRepository.save(other)
            app.characterRepository.save(formal)
            val saved = checkNotNull(app.characterRepository.getById(formal.id))
            app.editorDraftRepository.save(app.editorDraftRepository.characterDraft(
                formal.id, session, saved, saved, listOf(source.absolutePath), emptyList(), emptyList()))
        }
        val vm = CharacterEditViewModel(formal.id, session).also { models.add(it) }
        drive { vm.draftReady }
        val remaining = runBlocking { app.editorDraftRepository.getById(draft.id) }
        val cold = runBlocking { CharacterRepository(JsonFileStorage(app)).getById(formal.id) }
        assertEquals(path, checkNotNull(cold).avatar)
        if (mode == "unrelated") {
            assertNull(vm.restoreDraft)
            assertNull(remaining)
            if (other == null) {
                assertFalse(source.exists())
            } else {
                val saved = runBlocking { CharacterRepository(JsonFileStorage(app)).getById(other.id) }
                assertEquals(other.avatar, checkNotNull(saved).avatar)
                assertArrayEquals(original, source.readBytes())
            }
        } else {
            assertEquals(draft.id, vm.restoreDraft?.id)
            assertEquals(draft.id, remaining?.id)
            assertArrayEquals(original, source.readBytes())
        }
    }
    @Test fun openOnlyUri() = checkOpenOnly("uri")
    @Test fun openOnlyRelative() = checkOpenOnly("relative")
    @Test fun openOnlyAbsolute() = checkOpenOnly("absolute")
    @Test fun openOnlyInvalidUriRetainsDraft() = checkOpenOnly("malformed")
    @Test fun openOnlyOtherFormalUri() = checkOpenOnly("unrelated", "uri")
    @Test fun openOnlyOtherFormalRelative() = checkOpenOnly("unrelated", "relative")
    @Test fun openOnlyUnrelatedStillCleansUp() = checkOpenOnly("unrelated")
}
