package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.card.CharacterMediaCleanup
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.KSerializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryCachePublicationBoundaryTest {
    @get:Rule val temp = TemporaryFolder()
    private inner class Fixture {
        val root = temp.newFolder()
        val context = object : ContextWrapper(null) { override fun getFilesDir() = root }
        val storage = JsonFileStorage(context)
        val books = WorldBookRepository(storage)
        val cards = CharacterRepository(storage)
        val book = WorldBook(id="w",name="Before",description="Retain book description",
            entries=listOf(WorldBookEntry(id="entry",content="Retain entry")),createdAt=1,updatedAt=1)
        val card = CharacterCard(id="c",name="Before",greeting="Retain greeting",
            characters=listOf(CharacterInfo(id="person",name="Synthetic",appearance="Retain appearance")),createdAt=1,updatedAt=1)
        fun file(type:String,id:String)=File(root,"entities/$type/$id.json")
        suspend fun seed() {
            storage.saveEntity("world_books","w",book,WorldBook.serializer())
            storage.saveEntity("world_books","other",book.copy(id="other",name="Other"),WorldBook.serializer())
            storage.saveEntity("character_cards","c",card,CharacterCard.serializer())
            storage.saveEntity("character_cards","other",card.copy(id="other",name="Other"),CharacterCard.serializer())
            books.getAll();cards.getAll()
        }
    }

    private suspend fun <T:Any> cancelAtRemoval(f:Fixture,type:String,serializer:KSerializer<T>,
        target:String,ids:(T)->String,remove:suspend()->Unit) = coroutineScope {
        val fired=AtomicBoolean(false)
        val job=launch(start=CoroutineStart.LAZY){remove()}
        val observer=launch(Dispatchers.Unconfined){
            f.storage.observeAll(type,serializer).collect{rows->
                if(rows.none{ids(it)==target}&&!f.file(type,target).exists()&&fired.compareAndSet(false,true))
                    job.cancel(CancellationException("synthetic cancellation at real removal signal"))
            }
        }
        try { job.start();withTimeout(15_000){job.join()} } finally {observer.cancelAndJoin()}
        assertTrue("Actual storage removal signal must be reached",fired.get())
        assertTrue(job.isCancelled);assertFalse(f.file(type,target).exists())
    }

    @Test fun committedBookDeletionRemainsRemovedAfterPublicationCancellation():Unit=runBlocking {
        val f=Fixture();f.seed();val other=f.file("world_books","other").readBytes()
        cancelAtRemoval(f,"world_books",WorldBook.serializer(),"w",{it.id}){f.books.delete("w")}
        assertEquals(setOf("other"),f.books.getAll().map{it.id}.toSet())
        assertEquals(setOf("other"),WorldBookRepository(JsonFileStorage(f.context)).getAll().map{it.id}.toSet())
        assertArrayEquals(other,f.file("world_books","other").readBytes())
    }

    @Test fun committedCardDeletionRemainsRemovedAfterPublicationCancellation():Unit=runBlocking {
        val f=Fixture();f.seed();val other=f.file("character_cards","other").readBytes()
        cancelAtRemoval(f,"character_cards",CharacterCard.serializer(),"c",{it.id}){f.cards.delete("c")}
        assertEquals(setOf("other"),f.cards.getAll().map{it.id}.toSet())
        assertEquals(setOf("other"),CharacterRepository(JsonFileStorage(f.context)).getAll().map{it.id}.toSet())
        assertArrayEquals(other,f.file("character_cards","other").readBytes())
    }

    @Test fun conditionalDeletionKeepsRefusedDataAndPublishesMatchedRemoval():Unit=runBlocking {
        val f=Fixture();f.seed();val bytes=f.file("character_cards","c").readBytes()
        assertFalse(f.cards.deleteWhen("c"){false})
        assertArrayEquals(bytes,f.file("character_cards","c").readBytes())
        assertEquals(setOf("c","other"),f.cards.cachedCharacters.map{it.id}.toSet())
        cancelAtRemoval(f,"character_cards",CharacterCard.serializer(),"c",{it.id}){
            f.cards.deleteWhen("c"){it.greeting=="Retain greeting"}
        }
        assertEquals(setOf("other"),f.cards.cachedCharacters.map{it.id}.toSet())
    }

    @Test fun failedBookRereadKeepsTheNewCommitAndOtherLastGoodRows():Unit=runBlocking {
        val f=Fixture();f.seed();val file=f.file("world_books","other");val original=file.readBytes()
        val broken="{ synthetic unreadable other book }".toByteArray();file.writeBytes(broken)
        try {
            val error=runCatching{f.books.save(f.book.copy(name="After"))}.exceptionOrNull()
            assertNull("Committed write must not become a write failure", error)
            assertFalse(f.books.refreshWarning.first().isNullOrBlank())
            assertEquals(setOf("w","other"),f.books.getAll().map{it.id}.toSet())
            assertEquals("After",f.books.getAll().single{it.id=="w"}.name)
            assertArrayEquals(broken,file.readBytes())
            assertEquals("Retain entry",f.books.getAll().single{it.id=="w"}.entries.single().content)
        } finally {file.writeBytes(original)}
        assertEquals(f.books.getAll().toSet(),WorldBookRepository(JsonFileStorage(f.context)).getAll().toSet())
    }

    @Test fun failedCardRereadKeepsTheNewCommitAndOtherLastGoodRows():Unit=runBlocking {
        val f=Fixture();f.seed();val file=f.file("character_cards","other");val original=file.readBytes()
        val broken="{ synthetic unreadable other card }".toByteArray();file.writeBytes(broken)
        try {
            val error=runCatching{f.cards.update(f.card.copy(name="After"))}.exceptionOrNull()
            assertNull("Committed write must not become a write failure", error)
            assertFalse(f.cards.refreshWarning.first().isNullOrBlank())
            assertEquals(setOf("c","other"),f.cards.getAll().map{it.id}.toSet())
            val saved=f.cards.getAll().single{it.id=="c"}
            assertEquals("After",saved.name);assertEquals("Retain greeting",saved.greeting)
            assertEquals("Retain appearance",saved.characters.single().appearance)
            assertArrayEquals(broken,file.readBytes())
        } finally {file.writeBytes(original)}
        assertEquals(f.cards.getAll().toSet(),CharacterRepository(JsonFileStorage(f.context)).getAll().toSet())
    }

    @Test fun normalOperationsKeepContentsSortSearchAndUnrelatedRawBytes():Unit=runBlocking {
        val f=Fixture();f.seed()
        for(type in listOf("world_books","character_cards")){
            val file=f.file(type,"other");file.writeText(file.readText().dropLast(1)+",\"futureUntouched\":7e+04}")
        }
        val otherBook=f.file("world_books","other").readBytes();val otherCard=f.file("character_cards","other").readBytes()
        f.books.save(f.book.copy(name="After"));f.cards.update(f.card.copy(name="After"))
        assertEquals(listOf("After","Other"),f.books.getAll().map{it.name})
        assertEquals(listOf("After","Other"),f.cards.getAll().map{it.name})
        assertEquals("c",f.cards.search("After").single().id)
        assertEquals("Retain entry",f.books.getById("w",true)!!.entries.single().content)
        assertEquals("Retain greeting",f.cards.getById("c",true)!!.greeting)
        f.books.delete("w");f.cards.delete("c")
        assertEquals(listOf("other"),f.books.getAll().map{it.id});assertEquals(listOf("other"),f.cards.getAll().map{it.id})
        assertArrayEquals(otherBook,f.file("world_books","other").readBytes())
        assertArrayEquals(otherCard,f.file("character_cards","other").readBytes())
    }

    private suspend fun checkConcurrentFirstRead(cards: Boolean) = coroutineScope {
        val f = Fixture()
        val type = if (cards) "character_cards" else "world_books"
        if (cards) f.storage.saveEntity(type, "c", f.card, CharacterCard.serializer())
        else f.storage.saveEntity(type, "w", f.book, WorldBook.serializer())
        val broken = f.file(type, "broken")
        broken.writeText("{ invalid synthetic record }")
        val original = broken.readBytes()
        val directoryReads = AtomicInteger()
        val storage = JsonFileStorage(object : ContextWrapper(null) {
            override fun getFilesDir(): File {
                directoryReads.incrementAndGet()
                return f.root
            }
        })
        val characters = CharacterRepository(storage)
        val books = WorldBookRepository(storage)
        // Both callers enter before runBlocking can resume the first IO read.
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            if (cards) characters.initialize() else books.initialize()
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            if (cards) characters.getAll().map { it.id } else books.getAll().map { it.id }
        }
        first.await()
        assertEquals(listOf(if (cards) "c" else "w"), second.await())
        assertEquals(1, directoryReads.get())
        assertArrayEquals(original, broken.readBytes())

        // A post-commit refresh must still report the unreadable neighbour.
        if (cards) {
            characters.save(f.card.copy(name = "Updated"))
            assertNotNull(characters.refreshWarning.first())
            assertEquals("Updated", characters.getAll().single().name)
        } else {
            books.save(f.book.copy(name = "Updated"))
            assertNotNull(books.refreshWarning.first())
            assertEquals("Updated", books.getAll().single().name)
        }
        assertArrayEquals(original, broken.readBytes())
    }

    @Test fun concurrentFirstCardReadsShareOneLoad(): Unit = runBlocking { checkConcurrentFirstRead(true) }
    @Test fun concurrentFirstBookReadsShareOneLoad(): Unit = runBlocking { checkConcurrentFirstRead(false) }

    @Test fun initialTolerantLoadingStillKeepsHealthyRowsBesideInvalidOnes():Unit=runBlocking {
        val f=Fixture();f.storage.saveEntity("world_books","w",f.book,WorldBook.serializer())
        f.storage.saveEntity("character_cards","c",f.card,CharacterCard.serializer())
        f.file("world_books","broken").writeText("{ synthetic initially invalid book }")
        f.file("character_cards","broken").writeText("{ synthetic initially invalid card }")
        assertEquals(listOf("w"),f.books.getAll().map{it.id});assertEquals(listOf("c"),f.cards.getAll().map{it.id})
        assertTrue(f.file("world_books","broken").exists());assertTrue(f.file("character_cards","broken").exists())
    }

    @Test fun cancellationAfterRealStagingEncodingDoesNotPublish():Unit=runBlocking {
        val f=Fixture();f.seed();val original=f.file("world_books","w").readBytes()
        var encoded=false;lateinit var publishing:Job;val delegate=WorldBook.serializer()
        val cancelling=object:KSerializer<WorldBook>{
            override val descriptor=delegate.descriptor
            override fun serialize(encoder:Encoder,value:WorldBook){delegate.serialize(encoder,value);encoded=true;publishing.cancel()}
            override fun deserialize(decoder:Decoder)=delegate.deserialize(decoder)
        }
        publishing=launch(start=CoroutineStart.LAZY){f.storage.saveEntity("world_books","w",f.book.copy(name="After"),cancelling)}
        publishing.start();publishing.join()
        assertTrue(encoded);assertTrue(publishing.isCancelled)
        assertArrayEquals(original,f.file("world_books","w").readBytes())
        assertEquals("Before",f.books.getAll().single{it.id=="w"}.name)
    }

    private class PausedCharacters(private val person: CharacterInfo) : AbstractList<CharacterInfo>() {
        val entered = CompletableDeferred<Unit>()
        val resume = CountDownLatch(1)
        override val size = 1
        override fun get(index: Int): CharacterInfo {
            require(index == 0)
            if (entered.complete(Unit)) check(resume.await(30, TimeUnit.SECONDS))
            return person
        }
    }

    @Test fun deletionQueuedDuringFreezeCannotBeUndoneByEarlierSave(): Unit = runBlocking {
        val f = Fixture()
        val avatar = File(f.root, "images/owned.png").apply { parentFile.mkdirs(); writeText("synthetic") }
        val original = f.card.copy(avatar = avatar.absolutePath)
        f.cards.save(original)
        val paused = PausedCharacters(original.characters.single())
        val save = async { f.cards.save(original.copy(name = "Progress", characters = paused)) }
        val observed = CompletableDeferred<String>()
        // Start the actual conditional deletion up to its first suspension while
        // the serializer is reading the list. No scheduler sleeps or mock storage.
        val deletion = try {
            withTimeout(30_000) { paused.entered.await() }
            async(start = CoroutineStart.UNDISPATCHED) {
                check(f.cards.deleteWhen(original.id) { observed.complete(it.name); true })
                CharacterMediaCleanup.deleteUnreferenced(f.storage, listOf(avatar.absolutePath))
            }
        } finally {
            paused.resume.countDown()
        }
        deletion.await()
        save.await()
        assertFalse("an earlier save recreated the deleted file", f.file("character_cards", original.id).exists())
        assertEquals("Progress", observed.await())
        assertNull(f.cards.getById(original.id))
        assertTrue(f.cards.cachedCharacters.isEmpty())
        assertNull(CharacterRepository(JsonFileStorage(f.context)).getById(original.id))
        assertFalse(avatar.exists())
        val recreated = f.card.copy(name = "Explicit recreation")
        f.cards.save(recreated)
        assertEquals(recreated, f.cards.cachedCharacters.single())
        assertEquals(recreated, CharacterRepository(JsonFileStorage(f.context)).getById(original.id))
    }

    @Test fun deletionOfOlderSnapshotMustNotRemoveUpdatedCardOrSharedMedia(): Unit = runBlocking {
        val f = Fixture()
        val avatar = File(f.root, "images/shared.png").apply { parentFile.mkdirs(); writeText("shared") }
        val original = f.card.copy(avatar = avatar.absolutePath)
        f.cards.save(original)
        f.cards.save(original.copy(id = "other"))
        val paused = PausedCharacters(original.characters.single())
        val save = async { f.cards.save(original.copy(name = "Progress", characters = paused)) }
        val deletion = try {
            withTimeout(30_000) { paused.entered.await() }
            async(start = CoroutineStart.UNDISPATCHED) { f.cards.deleteWhen(original.id) { it == original } }
        } finally {
            paused.resume.countDown()
        }
        save.await()
        assertFalse(deletion.await())
        assertEquals("Progress", f.cards.getById(original.id)?.name)
        assertTrue(f.cards.deleteWhen(original.id) { it.name == "Progress" })
        CharacterMediaCleanup.deleteUnreferenced(f.storage, listOf(avatar.absolutePath))
        assertEquals("shared", avatar.readText())
        assertEquals("other", f.cards.cachedCharacters.single().id)
    }

    @Test fun cancellingDuringFreezeReleasesOrderWithoutPublishing(): Unit = runBlocking {
        val f = Fixture()
        f.cards.save(f.card)
        val file = f.file("character_cards", f.card.id)
        val original = file.readBytes()
        val paused = PausedCharacters(f.card.characters.single())
        val save = launch { f.cards.save(f.card.copy(name = "Cancelled", characters = paused)) }
        try {
            withTimeout(30_000) { paused.entered.await() }
            save.cancel()
        } finally {
            paused.resume.countDown()
        }
        save.join()
        assertTrue(save.isCancelled)
        assertArrayEquals(original, file.readBytes())
        assertEquals(f.card, f.cards.cachedCharacters.single())
        assertTrue(f.cards.deleteWhen(f.card.id) { it == f.card })
    }
}
