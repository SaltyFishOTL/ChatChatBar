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
class CommittedOperationRefreshEntryHostTest {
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

    private fun event(label:String, values: Map<String,String>) {
        File("build/origin-safety-evidence/COMMITTED_REFRESH_$label.json").apply {
            parentFile!!.mkdirs();writeText(buildJsonObject { values.forEach { (key,value)->put(key,value) } }.toString())
        }
    }
    private fun seedBooks() = runBlocking {
        app.worldBookRepository.save(WorldBook("bad", "Synthetic later corrupt row", createdAt=1, updatedAt=1))
        app.worldBookRepository.save(WorldBook("keep", "Retain synthetic original", createdAt=1, updatedAt=1))
        app.worldBookRepository.getAll();app.characterRepository.getAll()
    }
    @Test fun committedNewWorldBookSaveCompletesTheActualEditorDespiteUnrelatedReadFailure() {
        seedBooks()
        val keep=file("world_books","keep").readBytes()
        val vm=WorldBookEditViewModel(null,"synthetic-committed-new-world").also{models.add(it)}
        drive{vm.draftReady}
        vm.name="Synthetic committed new book"
        file("world_books","bad").writeText("{synthetic-invalid")
        val corrupt=file("world_books","bad").readBytes()
        var successes=0
        vm.save({successes++})
        drive{!vm.isSaving.value}
        val warm=runBlocking{app.worldBookRepository.getAll()}.single{it.name=="Synthetic committed new book"}
        val cold=runBlocking{WorldBookRepository(JsonFileStorage(app)).getById(warm.id,requireReadable=true)}!!
        event("NEW_WORLD",mapOf("callbacks" to successes.toString(),"savedId" to warm.id,"coldSaved" to (cold.name==warm.name).toString()))
        assertArrayEquals(keep,file("world_books","keep").readBytes())
        assertArrayEquals(corrupt,file("world_books","bad").readBytes())
        assertEquals("Committed new world book must finish the actual editor",1,successes)
        assertEquals(warm,cold)
        assertNull(vm.draftError)
    }
    @Test fun committedDeleteReportsSuccessToTheActualManagementCallback() {
        seedBooks()
        runBlocking{app.worldBookRepository.save(WorldBook("remove","Remove synthetic row",createdAt=1,updatedAt=1))}
        val keep=file("world_books","keep").readBytes()
        val vm=ManageViewModel().also{models.add(it)}
        file("world_books","bad").writeText("{synthetic-invalid")
        val corrupt=file("world_books","bad").readBytes()
        var calls=0;var result:String?="not-completed"
        vm.deleteWorldBook("remove"){message->result=message;calls++}
        drive{calls>0}
        event("DELETE",mapOf("callbacks" to calls.toString(),"failure" to result.orEmpty(),"fileRemoved" to (!file("world_books","remove").exists()).toString()))
        assertFalse(file("world_books","remove").exists())
        assertArrayEquals(keep,file("world_books","keep").readBytes())
        assertArrayEquals(corrupt,file("world_books","bad").readBytes())
        assertEquals(1,calls)
        assertNull("A committed removal cannot be reported as an uncommitted failure",result)
        assertFalse(runBlocking{app.worldBookRepository.getAll()}.any{it.id=="remove"})
    }
    @Test fun committedCharacterSaveCompletesTheActualEditorDespiteUnrelatedReadFailure() {
        runBlocking {
            app.characterRepository.save(CharacterCard("bad","Synthetic later corrupt card",greeting="Greeting",createdAt=1,updatedAt=1))
            app.characterRepository.save(CharacterCard("keep","Retain synthetic card",greeting="Greeting",createdAt=1,updatedAt=1))
            app.characterRepository.getAll();app.worldBookRepository.getAll()
        }
        val keep=file("character_cards","keep").readBytes()
        val vm=CharacterEditViewModel(null,"synthetic-committed-new-character").also{models.add(it)}
        drive{vm.draftReady}
        vm.name="Synthetic committed new card";vm.greeting="Synthetic greeting"
        assertTrue(vm.validateForSave().isEmpty())
        file("character_cards","bad").writeText("{synthetic-invalid")
        val corrupt=file("character_cards","bad").readBytes()
        var successes=0
        vm.saveCharacterCard({successes++})
        drive{!vm.isSaving.value}
        val warm=runBlocking{app.characterRepository.getAll()}.single{it.name=="Synthetic committed new card"}
        val cold=runBlocking{CharacterRepository(JsonFileStorage(app)).getById(warm.id,requireReadable=true)}!!
        event("NEW_CHARACTER",mapOf("callbacks" to successes.toString(),"savedId" to warm.id,"coldSaved" to (cold.name==warm.name).toString()))
        assertArrayEquals(keep,file("character_cards","keep").readBytes())
        assertArrayEquals(corrupt,file("character_cards","bad").readBytes())
        assertEquals("Committed character save must finish the actual editor",1,successes)
        assertEquals(warm,cold)
    }
    @Test fun publicationSnapshotCodecRunsOffTheActualUiDispatcher() {
        val observed=Collections.synchronizedList(mutableListOf<Pair<String,Boolean>>())
        val delegate=WorldBook.serializer()
        val codec=object:KSerializer<WorldBook> {
            override val descriptor=delegate.descriptor
            override fun serialize(encoder:Encoder,value:WorldBook) {
                observed.add("encode" to (Looper.myLooper()==Looper.getMainLooper()))
                delegate.serialize(encoder,value)
            }
            override fun deserialize(decoder:Decoder):WorldBook {
                observed.add("decode" to (Looper.myLooper()==Looper.getMainLooper()))
                return delegate.deserialize(decoder)
            }
        }
        val input=WorldBook("snapshot","Synthetic snapshot",entries=listOf(WorldBookEntry("entry",content="Retain body",constant=true)),createdAt=1,updatedAt=1)
        val done=AtomicBoolean(false);var error:Throwable?=null;var published:WorldBook?=null
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
        try {
            scope.launch {
                try {app.jsonFileStorage.saveEntityWithPublication("world_books",input.id,input,codec){published=it}}
                catch(failure:Throwable){error=failure}
                finally{done.set(true)}
            }
            drive{done.get()}
            val calls=synchronized(observed){observed.toList()}
            event("CODEC_THREAD",mapOf("calls" to calls.toString(),"saved" to file("world_books","snapshot").exists().toString()))
            assertNull(error)
            assertTrue(calls.size>=3)
            assertEquals(listOf("encode","decode"),calls.take(2).map{it.first})
            assertFalse("The full snapshot codec cannot block the actual UI dispatcher",calls.take(2).any{it.second})
            val cold=runBlocking{WorldBookRepository(JsonFileStorage(app)).getById(input.id,requireReadable=true)}!!
            assertEquals(input,published);assertEquals(published,cold)
        } finally {scope.cancel()}
    }
}
