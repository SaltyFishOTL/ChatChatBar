package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryConditionalDeleteCancellationTest {
    @get:Rule val temp=TemporaryFolder()
    private suspend fun checkCancelledPredicate(matches:Boolean) = coroutineScope {
        val root=temp.newFolder();val context=object:ContextWrapper(null){override fun getFilesDir()=root}
        val storage=JsonFileStorage(context);val repo=CharacterRepository(storage)
        val card=CharacterCard(id="c",name="Retain original",greeting="Synthetic greeting",createdAt=1,updatedAt=1)
        repo.save(card);assertEquals("c",repo.getAll().single().id)
        val file=File(root,"entities/character_cards/c.json");val bytes=file.readBytes()
        var matched=false;lateinit var deleting:Job
        deleting=launch(start=CoroutineStart.LAZY){
            repo.deleteWhen("c"){
                matched=true
                deleting.cancel(CancellationException("controlled cancellation at actual predicate, before deletion"))
                matches
            }
        }
        deleting.start();withTimeout(15_000){deleting.join()}
        assertTrue("Actual repository predicate must run",matched);assertTrue(deleting.isCancelled)
        assertTrue("A request canceled before deletion must retain its original file",file.exists())
        assertArrayEquals(bytes,file.readBytes())
        assertEquals(card,repo.getAll().single())
        assertEquals(card,CharacterRepository(JsonFileStorage(context)).getAll().single())
    }
    @Test fun aMatchingPredicateCannotDeleteAfterCancellingTheActualRequest():Unit=runBlocking{checkCancelledPredicate(true)}
    @Test fun aRefusedPredicateStillRetainsItsBytesWhenTheRequestIsCancelled():Unit=runBlocking{checkCancelledPredicate(false)}
}
