package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryPublicationMutableInputTest {
    @get:Rule val temp=TemporaryFolder()
    @Test fun changingCallerOwnedPeopleAfterCommitCannotChangeTheCommittedProjection():Unit=runBlocking {
        val root=temp.newFolder();val context=object:ContextWrapper(null){override fun getFilesDir()=root}
        val storage=JsonFileStorage(context);val repo=CharacterRepository(storage)
        val left=CharacterInfo(id="left",name="Synthetic left",appearance="Retain left")
        val right=CharacterInfo(id="right",name="Synthetic right",appearance="Retain right")
        val callerPeople=mutableListOf(left,right)
        val input=CharacterCard(id="c",name="After",greeting="Retain greeting",characters=callerPeople,createdAt=1,updatedAt=2)
        repo.save(input.copy(name="Before",updatedAt=1))
        repo.save(input.copy(id="other",name="Other",characters=listOf(right),updatedAt=1))
        assertEquals(setOf("c","other"),repo.getAll().map{it.id}.toSet())
        val file=File(root,"entities/character_cards/c.json")
        val other=File(root,"entities/character_cards/other.json");val otherBytes=other.readBytes()
        val observed=AtomicBoolean(false);var peopleAtCommit:List<CharacterInfo>?=null
        val publishing=launch(start=CoroutineStart.LAZY){repo.save(input)}
        val observer=launch(Dispatchers.Unconfined){
            storage.observeAll("character_cards",CharacterCard.serializer()).collect{rows->
                if(rows.any{it.id=="c"&&it.name=="After"}&&observed.compareAndSet(false,true)){
                    peopleAtCommit=storage.json.decodeFromString(CharacterCard.serializer(),file.readText()).characters
                    callerPeople.clear()
                    publishing.cancel(CancellationException("actual commit followed by caller mutation and cancellation"))
                }
            }
        }
        try{publishing.start();withTimeout(15_000){publishing.join()}}finally{observer.cancelAndJoin()}
        assertTrue(observed.get());assertTrue(publishing.isCancelled);assertTrue(callerPeople.isEmpty())
        assertEquals(listOf(left,right),peopleAtCommit)
        val cold=CharacterRepository(JsonFileStorage(context)).getAll().single{it.id=="c"}
        val warm=repo.getAll().single{it.id=="c"}
        assertEquals("After",warm.name);assertEquals(listOf(left,right),cold.characters)
        assertEquals("Caller mutation must not rewrite the committed warm snapshot",cold,warm)
        assertEquals("Retain greeting",warm.greeting);assertArrayEquals(otherBytes,other.readBytes())
    }
}
