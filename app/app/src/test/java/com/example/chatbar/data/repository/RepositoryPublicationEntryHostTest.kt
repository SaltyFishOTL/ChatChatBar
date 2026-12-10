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
class RepositoryPublicationEntryHostTest {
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

    @Test fun actualManagementDeleteKeepsTheCommittedRemovalWhenItsScopeEnds(){
        val original=WorldBook(id="w",name="Synthetic delete",createdAt=1,updatedAt=1)
        runBlocking{
            app.worldBookRepository.save(original)
            app.worldBookRepository.save(original.copy(id="other",name="Untouched other"))
            assertEquals(setOf("w","other"),app.worldBookRepository.getAll().map{it.id}.toSet())
        }
        val other=file("world_books","other").readBytes()
        val vm=ManageViewModel().also{models.add(it)}
        val fired=AtomicBoolean(false)
        val observer=CoroutineScope(Dispatchers.Unconfined+Job()).launch{
            app.jsonFileStorage.observeAll("world_books",WorldBook.serializer()).collect{rows->
                if(rows.none{it.id=="w"}&&!file("world_books","w").exists()&&fired.compareAndSet(false,true))
                    vm.viewModelScope.cancel(CancellationException("leave management at actual committed removal"))
            }
        }
        try{
            vm.deleteWorldBook("w")
            drive{fired.get()&&vm.viewModelScope.coroutineContext[Job]!!.isCompleted}
            assertFalse(file("world_books","w").exists())
            assertEquals(setOf("other"),runBlocking{app.worldBookRepository.getAll()}.map{it.id}.toSet())
            assertEquals(setOf("other"),runBlocking{WorldBookRepository(JsonFileStorage(app)).getAll()}.map{it.id}.toSet())
            assertArrayEquals(other,file("world_books","other").readBytes())
        }finally{runBlocking{observer.cancelAndJoin()}}
    }

    @Test fun actualEditorClearUpdatesTheCardProjectionEvenIfItsPageEndsAtCommit(){
        val left=CharacterInfo(id="left",name="Synthetic left",appearance="Clear this imported text",background="Clear this too")
        val right=CharacterInfo(id="right",name="Synthetic right",appearance="Retain right",background="Retain right background")
        val card=CharacterCard(id="c",name="Synthetic source",greeting="Retain greeting",editMode=CharacterEditMode.STRUCTURED,characters=listOf(left,right),createdAt=1,updatedAt=1)
        runBlocking{
            app.worldBookRepository.save(WorldBook(id="w",name="Synthetic editor",createdAt=1,updatedAt=1))
            app.characterRepository.save(card)
            assertEquals("c",app.characterRepository.getAll().single().id)
            assertEquals("w",app.worldBookRepository.getAll().single().id)
        }
        assertFalse(card.usesUnifiedCharacterInfo)
        val bookBytes=file("world_books","w").readBytes()
        val vm=WorldBookEditViewModel("w","synthetic-cache-entry").also{models.add(it)}
        drive{vm.draftReady&&vm.availableCharacterCards.value.any{it.id=="c"}}
        val fired=AtomicBoolean(false)
        val observer=CoroutineScope(Dispatchers.Unconfined+Job()).launch{
            app.jsonFileStorage.observeAll("character_cards",CharacterCard.serializer()).collect{rows->
                val changed=rows.singleOrNull{it.id=="c"}?.characters?.singleOrNull{it.id=="left"}
                if(changed!=null&&changed.appearance==""&&changed.background==""&&fired.compareAndSet(false,true))
                    vm.viewModelScope.cancel(CancellationException("leave editor at actual clear commit"))
            }
        }
        try{
            vm.clearImportedCharacterSections("c",setOf("left")){}
            drive{fired.get()&&vm.viewModelScope.coroutineContext[Job]!!.isCompleted}
            val cold=runBlocking{CharacterRepository(JsonFileStorage(app)).getAll()}.single()
            val warm=runBlocking{app.characterRepository.getAll()}.single()
            assertEquals("",cold.characters.single{it.id=="left"}.appearance)
            assertEquals("Warm card list must match the actual clear commit",cold,warm)
            assertEquals(right,warm.characters.single{it.id=="right"});assertEquals("Retain greeting",warm.greeting)
            assertArrayEquals(bookBytes,file("world_books","w").readBytes())
        }finally{runBlocking{observer.cancelAndJoin()}}
    }
}
