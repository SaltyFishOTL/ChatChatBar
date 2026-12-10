package com.example.chatbar.data.repository

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.ui.manage.ManageViewModel
import com.example.chatbar.ui.worldbook.WorldBookEditViewModel
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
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
class RepositoryDeletionFailureEntryHostTest {
    private lateinit var app:ChatBarApp
    private val models=mutableListOf<ViewModel>()
    @Before fun setup(){
        app=ChatBarApp()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext",Context::class.java)
            .apply{isAccessible=true}.invoke(app,RuntimeEnvironment.getApplication())
        ChatBarApp::class.java.getDeclaredField("instance").apply{isAccessible=true}.set(null,app)
        app.applicationScope.cancel()
        ChatBarApp::class.java.getDeclaredMethod("initializeDependencies").apply{isAccessible=true}.invoke(app)
        app.presetCatalogService.javaClass.getDeclaredField("initialized").apply{isAccessible=true}.setBoolean(app.presetCatalogService,true)
    }
    private fun drive(condition:()->Boolean){
        val deadline=System.nanoTime()+20_000_000_000L
        while(!condition()&&System.nanoTime()<deadline){Shadows.shadowOf(Looper.getMainLooper()).idle();Thread.yield()}
        assertTrue("Actual production entry did not reach its controlled boundary",condition())
    }
    @After fun stop(){
        models.forEach{it.viewModelScope.cancel()}
        drive{models.all{it.viewModelScope.coroutineContext[Job]?.isCompleted!=false}}
        if(::app.isInitialized){app.applicationScope.cancel();runCatching{app.voicePlaybackController.stop()}}
    }
    private fun file(type:String,id:String)=File(app.filesDir,"entities/$type/$id.json")

    @Test fun refusedWorldBookDeletionReportsFailureWithoutEscapingTheManagementTask(){
        runBlocking{
            app.worldBookRepository.save(WorldBook(id="w",name="Retain refused synthetic book",description="Retain description",createdAt=1,updatedAt=1))
            assertEquals("w",app.worldBookRepository.getAll().single().id)
        }
        val file=file("world_books","w");val before=file.readBytes();val dir=file.parentFile!!.toPath()
        Assume.assumeTrue("POSIX refusal control is executed on the Linux host only",Files.getFileStore(dir).supportsFileAttributeView("posix"))
        val permissions=Files.getPosixFilePermissions(dir)
        val restricted=permissions.toMutableSet().apply{removeAll(setOf(PosixFilePermission.OWNER_WRITE,PosixFilePermission.GROUP_WRITE,PosixFilePermission.OTHERS_WRITE))}
        val vm=ManageViewModel().also{models.add(it)}
        val resultSeen=AtomicBoolean(false);val result=AtomicReference<String?>(null)
        val escaped=Collections.synchronizedList(mutableListOf<Throwable>())
        val previousHandler=Thread.getDefaultUncaughtExceptionHandler()
        var loopFailure:Throwable?=null
        try{
            Files.setPosixFilePermissions(dir,restricted)
            assertFalse("Control: target directory must really reject this user's deletion",Files.isWritable(dir))
            assertTrue(file.isFile);assertTrue(file.canRead())
            Thread.setDefaultUncaughtExceptionHandler{_,error->escaped.add(error)}
            vm.deleteWorldBook("w"){message->result.set(message);resultSeen.set(true)}
            val deadline=System.nanoTime()+20_000_000_000L
            while(!resultSeen.get()&&escaped.isEmpty()&&loopFailure==null&&System.nanoTime()<deadline){
                try{Shadows.shadowOf(Looper.getMainLooper()).idle()}catch(error:Throwable){loopFailure=error}
                Thread.yield()
            }
            val escapedTypes=synchronized(escaped){escaped.map{it.javaClass.name}}
            val event=buildJsonObject{
                put("directoryReallyReadOnly",!Files.isWritable(dir))
                put("callbackSeen",resultSeen.get());put("callbackHasError",!result.get().isNullOrBlank())
                put("uncaughtTypes",JsonArray(escapedTypes.map{JsonPrimitive(it)}))
                put("loopFailureType",loopFailure?.javaClass?.name?.let{JsonPrimitive(it)}?:JsonNull)
                put("originalFileExists",file.exists());put("originalBytesRetained",file.exists()&&before.contentEquals(file.readBytes()))
            }
            File("build/origin-safety-evidence/REFUSED_DELETE_CALLER.json").apply{parentFile!!.mkdirs();writeText(event.toString())}
            assertTrue(file.exists());assertArrayEquals(before,file.readBytes())
            assertTrue("The real management callback must receive the refused deletion",resultSeen.get())
            assertFalse("Refused deletion must not be reported as success",result.get().isNullOrBlank())
            assertNull("No failure may escape through the real UI dispatcher",loopFailure)
            assertTrue("No deletion exception may escape the page task: $escapedTypes",escaped.isEmpty())
            assertEquals("w",runBlocking{app.worldBookRepository.getAll()}.single().id)
        }finally{
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            Files.setPosixFilePermissions(dir,permissions)
        }
    }
    @Test fun referencedWorldBookStillReportsTheBlockOnceWithoutDeleting(){
        runBlocking{
            app.worldBookRepository.save(WorldBook(id="w",name="Referenced synthetic book",createdAt=1,updatedAt=1))
            app.characterRepository.save(CharacterCard(id="holder",name="Synthetic reference holder",greeting="Synthetic greeting",worldBookIds=listOf("w"),createdAt=1,updatedAt=1))
            app.worldBookRepository.getAll();app.characterRepository.getAll()
        }
        val original=file("world_books","w").readBytes()
        val vm=ManageViewModel().also{models.add(it)}
        var calls=0;var failure:String?=null
        vm.deleteWorldBook("w"){value->calls++;failure=value}
        drive{calls>0};Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1,calls);assertFalse(failure.isNullOrBlank())
        assertArrayEquals(original,file("world_books","w").readBytes())
        assertEquals("w",runBlocking{app.worldBookRepository.getAll()}.single().id)
    }

}
