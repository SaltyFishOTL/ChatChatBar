package com.example.chatbar.domain.draft

import android.app.Application
import android.content.ContextWrapper
import android.net.Uri
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.EditorDraftRepository
import java.io.File
import java.security.Permission
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Suppress("DEPRECATION", "removal")
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],application=Application::class,manifest=Config.NONE)
class PR33VersionCommitPreservationHostTest {
    @get:Rule val temp=TemporaryFolder()

    private fun context(root:File)=object:ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir()=root
    }

    private class Gate(private val target:String,private val previous:SecurityManager?):SecurityManager() {
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        private val first=AtomicBoolean(true)
        val targetContentOpens=AtomicInteger()
        override fun checkPermission(permission:Permission) { previous?.checkPermission(permission) }
        override fun checkRead(file:String) {
            previous?.checkRead(file)
            if(file==target && Thread.currentThread().stackTrace.any {
                it.className=="java.io.FileInputStream" && it.methodName=="<init>"
            }) {
                targetContentOpens.incrementAndGet()
                if(first.compareAndSet(true,false)) {
                    entered.countDown()
                    check(release.await(30,TimeUnit.SECONDS)) { "Synthetic content-open gate not released" }
                }
            }
        }
    }

    @Test fun draftSavedDuringVersionReadIsRecheckedAndItsCompleteNamespaceSurvives()=runBlocking {
        val root=temp.newFolder().canonicalFile
        val context=context(root)
        val storage=JsonFileStorage(context)
        val service=EditorDraftAssetService(context,storage)
        val drafts=EditorDraftRepository(storage)
        val target=File(service.writeDocumentToDraft("old-session","kept.txt","Original kept bytes")).canonicalFile
        val sibling=File(service.writeDocumentToDraft("old-session","unlisted.txt","Unlisted sibling bytes"))
        val other=File(service.writeDocumentToDraft("unowned-session","orphan.txt","Orphan"))
        val targetBytes=target.readBytes();val siblingBytes=sibling.readBytes()
        val request=service.prepareRetirement(sessions=listOf("old-session","unowned-session"))
        val previous=System.getSecurityManager();val gate=Gate(target.path,previous)
        val cleanup=async(Dispatchers.IO,start=CoroutineStart.LAZY) { service.completeRetirement(request,drafts) }
        var saved:EditorDraft?=null
        try {
            System.setSecurityManager(gate);cleanup.start()
            assertTrue("Must reach the real completion content read",gate.entered.await(10,TimeUnit.SECONDS))
            val card=CharacterCard(id="new-draft-owner",name="New draft owner",greeting="Hello",createdAt=1,updatedAt=1)
            saved=withTimeout(5_000) { withContext(Dispatchers.IO) {
                drafts.save(drafts.characterDraft(card.id,"different-live-session",card.copy(avatar=target.path),card,listOf(target.path),emptyList(),emptyList()))
            } }
        } finally {
            gate.release.countDown()
            try { withTimeout(15_000) { cleanup.await() } }
            finally { System.setSecurityManager(previous) }
        }
        assertNotNull(saved)
        assertEquals(saved,EditorDraftRepository(JsonFileStorage(context)).getById(saved!!.id))
        assertArrayEquals(targetBytes,target.readBytes())
        assertArrayEquals("A live draft protects the complete referenced namespace",siblingBytes,sibling.readBytes())
        assertFalse("An unrelated unowned namespace still retires",other.exists())
    }

    @Test fun equalLengthAndTimestampReplacementStillRequiresFrozenContentSha()=runBlocking {
        val root=temp.newFolder().canonicalFile;val context=context(root)
        val storage=JsonFileStorage(context);val service=EditorDraftAssetService(context,storage)
        val target=File(service.writeDocumentToDraft("version-session","changed.txt","OLD-CONTENT"))
        val orphan=File(service.writeDocumentToDraft("version-session","orphan.txt","Unchanged orphan"))
        val control=temp.newFile("control.txt").apply { writeText("Outside control") };val bytes=control.readBytes()
        val time=Files.getLastModifiedTime(target.toPath())
        val size=target.length()
        val request=service.prepareRetirement(sessions=listOf("version-session"))
        target.writeText("NEW-CONTENT")
        Files.setLastModifiedTime(target.toPath(),time)
        assertEquals(size,target.length());assertEquals(time,Files.getLastModifiedTime(target.toPath()))
        // A cold service must use the persisted frozen SHA, not a process-local hash cache.
        EditorDraftAssetService(context,JsonFileStorage(context)).completeRetirement(request,EditorDraftRepository(JsonFileStorage(context)))
        assertEquals("NEW-CONTENT",target.readText())
        assertFalse(orphan.exists());assertArrayEquals(bytes,control.readBytes())
    }

    @Test fun sameSessionWriterWaitsForStableProofWhileAnotherSessionCanPublish()=runBlocking {
        val root=temp.newFolder().canonicalFile;val context=context(root)
        val storage=JsonFileStorage(context);val service=EditorDraftAssetService(context,storage)
        val target=File(service.writeDocumentToDraft("retiring-session","same.txt","Old bytes")).canonicalFile
        val request=service.prepareRetirement(sessions=listOf("retiring-session"))
        val previous=System.getSecurityManager();val gate=Gate(target.path,previous)
        val cleanup=async(Dispatchers.IO,start=CoroutineStart.LAZY) { service.completeRetirement(request,EditorDraftRepository(storage)) }
        val writer=async(Dispatchers.IO,start=CoroutineStart.LAZY) {
            service.writeDocumentToDraft("retiring-session","same.txt","New published bytes")
        }
        var sameFinished=false;var otherPath:String?=null
        try {
            System.setSecurityManager(gate);cleanup.start()
            assertTrue(gate.entered.await(10,TimeUnit.SECONDS))
            writer.start()
            val session=target.parentFile.canonicalFile.toPath()
            withTimeout(5_000) { while(contentSessionUsers(session)!=2) yield() }
            assertFalse("Actual same-session writer is admitted behind the held content lease",writer.isCompleted)
            otherPath=withTimeout(5_000) { service.writeDocumentToDraft("independent-session","new.txt","Independent new bytes") }
            assertEquals("Both actual operations remain registered in that session",2,contentSessionUsers(session))
            sameFinished=writer.isCompleted
        } finally {
            gate.release.countDown()
            try {
                if(!writer.isActive && !writer.isCompleted)writer.start()
                withTimeout(15_000) { cleanup.await();writer.await() }
            } finally { System.setSecurityManager(previous) }
        }
        assertFalse("Same-session content cannot change between full proof and final commit",sameFinished)
        val newPath=writer.await()
        assertEquals("New published bytes",File(newPath).readText())
        assertEquals("Independent new bytes",File(otherPath!!).readText())
        assertNull(storage.loadEntity(".draft_asset_retirements",request,DraftAssetRetirement.serializer(),requireReadable=true))
    }

    @Test fun normalCopyStageAndFailedNewWritePreserveTheirOriginals()=runBlocking {
        val root=temp.newFolder().canonicalFile;val context=context(root)
        val service=EditorDraftAssetService(context,JsonFileStorage(context))
        val input=temp.newFile("source.txt").apply { writeText("Original source bytes") };val bytes=input.readBytes()
        val written=service.writeDocumentToDraft("normal","same.txt","First file")
        val copied=service.copyDocumentToDraft("normal",Uri.fromFile(input),"same.txt")
        val staged=service.stageExistingFile("normal",input.path,"fallback.txt")
        assertEquals(3,setOf(written,copied,staged).size)
        assertEquals("First file",File(written).readText())
        assertArrayEquals(bytes,File(copied).readBytes());assertArrayEquals(bytes,File(staged).readBytes())
        var failed=false
        try { service.writeDraftFile("normal","failed.txt") { it.writeText("Partial");throw java.io.IOException("Synthetic write failure") } }
        catch (_:java.io.IOException) { failed=true }
        assertTrue(failed)
        assertFalse(File(root,"draft_assets/normal/failed.txt").exists())
        val retry=service.writeDocumentToDraft("normal","failed.txt","Complete retry")
        assertEquals("Complete retry",File(retry).readText())
        assertArrayEquals(bytes,input.readBytes())
        assertEquals("First file",File(written).readText())
        assertArrayEquals(bytes,File(copied).readBytes())
    }

    private fun contentSessionUsers(path:java.nio.file.Path):Int {
        val map=DraftAssetContentAccess::class.java.getDeclaredField("entries").apply { isAccessible=true }.get(DraftAssetContentAccess) as Map<*,*>
        return synchronized(map) {
            val entry=map[path] ?: return@synchronized 0
            entry.javaClass.getDeclaredField("users").apply { isAccessible=true }.getInt(entry)
        }
    }

    // Test orchestration only: confirm actual APIs reached the scoped request
    // mutex, rather than using a sleep to assume their snapshots were captured.
    private fun requestUsers(id:String):Int {
        val map=DraftAssetContentAccess::class.java.getDeclaredField("requests").apply { isAccessible=true }.get(DraftAssetContentAccess) as Map<*,*>
        return synchronized(map) {
            val entry=map.entries.singleOrNull { (key,_) ->
                key!!.javaClass.getDeclaredField("id").apply { isAccessible=true }.get(key)==id
            }?.value ?: return@synchronized 0
            entry.javaClass.getDeclaredField("users").apply { isAccessible=true }.getInt(entry)
        }
    }

    @Test fun resumeRetainsAnUnconsumedEmptyRequestAndReleasesItOnlyAfterDraftConsumption()=runBlocking {
        val root=temp.newFolder().canonicalFile;val context=context(root)
        val storage=JsonFileStorage(context);val service=EditorDraftAssetService(context,storage);val drafts=EditorDraftRepository(storage)
        val card=CharacterCard(id="empty-owner",name="Empty owner",greeting="Hello",createdAt=1,updatedAt=1)
        val draft=drafts.save(drafts.characterDraft(card.id,"empty-session",card,card,emptyList(),emptyList(),emptyList()))
        val request=service.prepareRetirement(sessions=listOf(draft.draftSessionId),discardedDraft=draft)
        val row=File(root,"entities/.draft_asset_retirements/$request.json");val original=row.readBytes()
        service.resumeRetirements(drafts)
        assertArrayEquals("An unconsumed no-resource intent is still owned",original,row.readBytes())
        assertEquals(draft,EditorDraftRepository(JsonFileStorage(context)).getById(draft.id))
        assertTrue(drafts.deleteIfUnchanged(draft))
        service.resumeRetirements(drafts)
        assertFalse(row.exists())
        assertNull(JsonFileStorage(context).loadEntity(".draft_asset_retirements",request,DraftAssetRetirement.serializer(),requireReadable=true))
    }

    @Test fun duplicateCompletionUsesOnlyTheSameDurableIntentOnce()=runBlocking {
        val root=temp.newFolder().canonicalFile;val context=context(root)
        val storage=JsonFileStorage(context);val service=EditorDraftAssetService(context,storage);val drafts=EditorDraftRepository(storage)
        val target=File(service.writeDocumentToDraft("once-session","orphan.txt","Ordinary orphan")).canonicalFile
        val request=service.prepareRetirement(files=setOf(target.path))
        val previous=System.getSecurityManager();val gate=Gate(target.path,previous)
        val first=async(Dispatchers.IO,start=CoroutineStart.LAZY) { service.completeRetirement(request,drafts) }
        val second=async(Dispatchers.IO,start=CoroutineStart.LAZY) { service.completeRetirement(request,drafts) }
        try {
            System.setSecurityManager(gate);first.start()
            assertTrue(gate.entered.await(10,TimeUnit.SECONDS))
            second.start()
            withTimeout(5_000) { while(requestUsers(request)!=2) yield() }
            assertFalse("Same-request completion waits for its live predecessor",second.isCompleted)
        } finally {
            gate.release.countDown()
            try {
                if(!second.isActive && !second.isCompleted)second.start()
                withTimeout(15_000) { first.await();second.await() }
            } finally { System.setSecurityManager(previous) }
        }
        assertEquals("A consumed intent cannot be rehashed from a stale snapshot",1,gate.targetContentOpens.get())
        assertFalse(target.exists())
        assertNull(JsonFileStorage(context).loadEntity(".draft_asset_retirements",request,DraftAssetRetirement.serializer(),requireReadable=true))
        assertEquals(0,requestUsers(request))
    }

    @Test fun cancellationAfterResumeListsARequestCannotReplayItsStaleSnapshot()=runBlocking {
        val root=temp.newFolder().canonicalFile;val context=context(root)
        val storage=JsonFileStorage(context);val service=EditorDraftAssetService(context,storage);val drafts=EditorDraftRepository(storage)
        val target=File(service.writeDocumentToDraft("cancel-session","kept.txt","Must remain after cancel"))
        val bytes=target.readBytes();val request=service.prepareRetirement(files=setOf(target.path))
        val requestRow=File(root,"entities/.draft_asset_retirements/$request.json").canonicalFile
        val rowOpens=AtomicInteger();val previous=System.getSecurityManager()
        val observer=object:SecurityManager() {
            override fun checkPermission(permission:Permission) { previous?.checkPermission(permission) }
            override fun checkRead(file:String) {
                previous?.checkRead(file)
                if (file == requestRow.path) {
                    // The request row is decoded by JsonFileStorage through NIO.
                    val frames = Thread.currentThread().stackTrace
                    if (frames.any { it.className == "java.nio.file.Files" && it.methodName == "newInputStream" } &&
                        frames.any { it.className == JsonFileStorage::class.java.name && it.methodName == "openSerializedInput" }
                    ) rowOpens.incrementAndGet()
                }
            }
        }
        try {
            System.setSecurityManager(observer)
            withContext(Dispatchers.IO) {
                lateinit var cancellation:Deferred<Unit>
                lateinit var resuming:Deferred<Unit>
                DraftAssetContentAccess.withRequest(root.toPath(),request) {
                    // Same IO dispatcher + UNDISPATCHED reaches each real API's
                    // first suspension. Confirm queue admission rather than assume.
                    cancellation=async(start=CoroutineStart.UNDISPATCHED) { service.cancelRetirement(request) }
                    assertEquals(2,requestUsers(request))
                    resuming=async(start=CoroutineStart.UNDISPATCHED) { service.resumeRetirements(drafts) }
                    assertEquals(3,requestUsers(request))
                    assertTrue("Resume must have read the actual listed request before cancellation",rowOpens.get()>0)
                    assertTrue(requestRow.isFile)
                }
                withTimeout(15_000) { cancellation.await();resuming.await() }
            }
        } finally { System.setSecurityManager(previous) }
        assertFalse(requestRow.exists())
        assertArrayEquals("A cancelled listed snapshot cannot acquire delete authority",bytes,target.readBytes())
        assertEquals(0,requestUsers(request))
        service.resumeRetirements(drafts)
        assertArrayEquals(bytes,target.readBytes())
    }
}
