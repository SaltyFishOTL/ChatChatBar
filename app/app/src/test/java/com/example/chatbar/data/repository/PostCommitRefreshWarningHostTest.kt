package com.example.chatbar.data.repository

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.ui.character.CharacterEditViewModel
import com.example.chatbar.ui.manage.ManageViewModel
import com.example.chatbar.ui.worldbook.WorldBookEditViewModel
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Production methods called by the management Delete and editor Clear controls.
 * Host framework only; no Activity/Compose, device, original user data or API. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class PostCommitRefreshWarningHostTest {
    private lateinit var app:ChatBarApp
    private lateinit var fixtureAssets:AssetManager
    private lateinit var fixtureArchive:File
    private val models=mutableListOf<ViewModel>()
    private var previousHandler:Thread.UncaughtExceptionHandler?=null
    private val uncaught=Collections.synchronizedList(mutableListOf<Throwable>())
    @Before fun setup(){
        app=ChatBarApp()
        val runtime=RuntimeEnvironment.getApplication<Application>()
        fixtureArchive=File.createTempFile("refresh-model-manifest-", ".zip", runtime.cacheDir)
        ZipOutputStream(fixtureArchive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("assets/presets/manifest.json"))
            zip.write(Json.encodeToString(PresetManifest.serializer(),PresetManifest(entries=emptyList())).toByteArray())
            zip.closeEntry()
        }
        fixtureAssets=AssetManager::class.java.getDeclaredConstructor().newInstance()
        val cookie=AssetManager::class.java.getDeclaredMethod("addAssetPath",String::class.java)
            .apply{isAccessible=true}.invoke(fixtureAssets,fixtureArchive.absolutePath) as Int
        check(cookie>0)
        val context=object:ContextWrapper(runtime){override fun getAssets()=fixtureAssets}
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext",Context::class.java)
            .apply{isAccessible=true}.invoke(app,context)
        ChatBarApp::class.java.getDeclaredField("instance").apply{isAccessible=true}.set(null,app)
        app.applicationScope.cancel()
        ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
        app.presetCatalogService.javaClass.getDeclaredField("initialized").apply{isAccessible=true}.setBoolean(app.presetCatalogService,true)
        previousHandler=Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _,failure ->
            uncaught.add(failure)
            File("build/origin-safety-evidence/WARNING_TEST_UNCAUGHT.txt").apply {
                parentFile!!.mkdirs();appendText(failure.stackTraceToString()+"\n")
            }
        }
    }
    private fun drive(condition:()->Boolean){
        val deadline=System.nanoTime()+20_000_000_000L
        while(!condition()&&System.nanoTime()<deadline){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.yield()}
        assertTrue("Actual production entry did not reach its controlled boundary",condition())
    }
    @After fun stop(){
        try {
            models.forEach{it.viewModelScope.cancel()}
            drive{models.all{it.viewModelScope.coroutineContext[Job]?.isCompleted!=false}}
            if(::app.isInitialized){app.applicationScope.cancel();runCatching{app.voicePlaybackController.stop()}}
            assertTrue("Unexpected uncaught failure: "+synchronized(uncaught){uncaught.joinToString("\n"){it.stackTraceToString()}},uncaught.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            if(::fixtureAssets.isInitialized)fixtureAssets.close()
            if(::fixtureArchive.isInitialized)fixtureArchive.delete()
        }
    }
    private fun file(type:String,id:String)=File(app.filesDir,"entities/$type/$id.json")

    @Test fun worldBookWarningPreservesLastGoodRowsAndClearsOnlyAfterReadableRefresh() {
        val repo=app.worldBookRepository
        runBlocking {
            repo.save(WorldBook("bad","Retain last-good bad row",createdAt=1,updatedAt=1))
            repo.save(WorldBook("keep","Retain raw sentinel",createdAt=1,updatedAt=1))
            repo.getAll()
        }
        val before=file("world_books","bad").readBytes();val keep=file("world_books","keep").readBytes()
        file("world_books","bad").writeText("{synthetic-invalid")
        val corrupt=file("world_books","bad").readBytes()
        try {
            runBlocking{repo.save(WorldBook("new","Committed new row",createdAt=1,updatedAt=1))}
            assertFalse(runBlocking{repo.refreshWarning.first()}.isNullOrBlank())
            assertEquals(setOf("bad","keep","new"),runBlocking{repo.getAll()}.map{it.id}.toSet())
            assertEquals("Retain last-good bad row",runBlocking{repo.getAll()}.single{it.id=="bad"}.name)
            assertArrayEquals(corrupt,file("world_books","bad").readBytes());assertArrayEquals(keep,file("world_books","keep").readBytes())
        } finally{file("world_books","bad").writeBytes(before)}
        runBlocking{repo.save(WorldBook("new","Readable retry",createdAt=1,updatedAt=1))}
        assertNull(runBlocking{repo.refreshWarning.first()})
        assertArrayEquals(before,file("world_books","bad").readBytes());assertArrayEquals(keep,file("world_books","keep").readBytes())
        assertEquals(runBlocking{repo.getAll()}.toSet(),runBlocking{WorldBookRepository(JsonFileStorage(app)).getAll()}.toSet())
    }
    @Test fun managementExposesCharacterRefreshWarningSeparatelyAndClearsItAfterRepair() {
        val repo=app.characterRepository
        runBlocking {
            repo.save(CharacterCard("bad","Retain last-good card",greeting="Greeting",createdAt=1,updatedAt=1))
            repo.getAll();app.worldBookRepository.getAll()
        }
        val before=file("character_cards","bad").readBytes()
        val vm=ManageViewModel().also{models.add(it)}
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val observer=scope.launch{vm.repositoryRefreshWarnings.collect{}}
        try {
            file("character_cards","bad").writeText("{synthetic-invalid")
            runBlocking{repo.save(CharacterCard("new","Committed new card",greeting="Retain greeting",createdAt=1,updatedAt=1))}
            drive{vm.repositoryRefreshWarnings.value.isNotEmpty()}
            assertEquals(listOf(runBlocking{repo.refreshWarning.first()}),vm.repositoryRefreshWarnings.value)
            assertEquals(setOf("bad","new"),runBlocking{repo.getAll()}.map{it.id}.toSet())
            assertEquals("Retain last-good card",runBlocking{repo.getAll()}.single{it.id=="bad"}.name)
            file("character_cards","bad").writeBytes(before)
            runBlocking{repo.save(CharacterCard("new","Readable retry",greeting="Retain greeting",createdAt=1,updatedAt=1))}
            drive{vm.repositoryRefreshWarnings.value.isEmpty()}
            assertNull(runBlocking{repo.refreshWarning.first()})
            assertArrayEquals(before,file("character_cards","bad").readBytes())
        } finally{file("character_cards","bad").writeBytes(before);observer.cancel();scope.cancel()}
    }
    @Test fun anUncommittedExplicitReloadStillReportsItsReadFailureWithoutErasingRows():Unit=runBlocking {
        val cache=PublishedEntityCache<WorldBook>(compareBy{it.name}){it.id}
        val original=WorldBook("keep","Retain current row",createdAt=1,updatedAt=1)
        cache.published(original)
        val failure=runCatching{cache.reload{throw IOException("controlled read failure")}}.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals(listOf(original),cache.current)
        assertNull(cache.refreshWarning.first())
    }
    @Test fun failedRefreshCannotPublishAnOldWarningOrRowsOverANewerSuccessfulSnapshot():Unit=runBlocking {
        val cache=PublishedEntityCache<WorldBook>(compareBy{it.name}){it.id}
        val old=WorldBook("keep","Before",createdAt=1,updatedAt=1);val newer=old.copy(name="After")
        cache.published(old)
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val attempts=AtomicInteger()
        val reader=launch(Dispatchers.Default){
            cache.reloadAfterCommit("Committed, read incomplete"){
                if(attempts.getAndIncrement()==0){entered.complete(Unit);release.await();throw IOException("old controlled failure")}
                listOf(newer)
            }
        }
        entered.await();cache.published(newer);release.complete(Unit);reader.join()
        assertEquals(2,attempts.get());assertEquals(listOf(newer),cache.current);assertNull(cache.refreshWarning.first())
    }
}
