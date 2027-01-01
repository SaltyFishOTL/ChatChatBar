package com.example.chatbar.domain.draft

import android.app.Application
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.WorldBook
import com.example.chatbar.data.repository.WorldBookRepository
import java.io.File
import java.security.Permission
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Host JDK17 counter only: no product hook, device, real data or timing benchmark. */
@Suppress("DEPRECATION", "removal")
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
class PR33VersionReadOwnerSaveCounterTest {
    @get:Rule val temp = TemporaryFolder()

    private class ContentOpenObservation(
        private val target: String,
        private val previous: SecurityManager?,
        private val ownerMutex: Mutex,
        private val writerFinished: AtomicBoolean,
    ) : SecurityManager() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val contentOpenObservations = AtomicInteger()
        val laterLockedOpensAfterWriterFinished = AtomicInteger()

        // Preserve any existing permission enforcement. This adds an observation
        // only in this disposable test JVM, never in the Android application.
        override fun checkPermission(permission: Permission) { previous?.checkPermission(permission) }
        override fun checkRead(file: String) {
            previous?.checkRead(file)
            if (file != target) return
            val stack = Thread.currentThread().stackTrace
            val versionRead = stack.any { it.className.startsWith(EditorDraftAssetService::class.java.name) }
            val contentOpen = stack.any { it.className == "java.io.FileInputStream" && it.methodName == "<init>" }
            // Source qualification applies only to the first gate. Once reached,
            // follow every target content open until cleanup completes, even when
            // a later reader runs on an independent helper continuation.
            if (contentOpen && (contentOpenObservations.get() > 0 || versionRead)) {
                val attempt = contentOpenObservations.incrementAndGet()
                if (attempt == 1) {
                    entered.countDown()
                    check(release.await(30, TimeUnit.SECONDS)) { "Test content-open gate was not released" }
                } else if (writerFinished.get() && ownerMutex.isLocked) {
                    // A redundant outside-lock prehash must not hide a later
                    // full read which still holds the same owner lock. Only the
                    // cleanup remains active after this fixture's writer settles.
                    laterLockedOpensAfterWriterFinished.incrementAndGet()
                }
            }
        }
    }

    @Test fun versionContentReadDoesNotBlockUnrelatedFormalWorldBookSave() = runBlocking {
        assertEquals("Test worker must actually be JDK17", "17", System.getProperty("java.specification.version"))
        println("PR33_TEST_RUNTIME java=" + System.getProperty("java.version"))
        val root = temp.newFolder().canonicalFile
        val context = object : ContextWrapper(null) { override fun getFilesDir(): File = root }
        val storage = JsonFileStorage(context)
        val service = EditorDraftAssetService(context, storage)
        val books = WorldBookRepository(storage)
        val book = WorldBook(id = "independent-book", name = "Synthetic original", createdAt = 1)
        books.save(book)
        val unrelated = File(root, "unrelated-control.txt").apply { writeText("synthetic exact control") }
        val originalUnrelated = unrelated.readBytes()
        val target = service.newDraftFile("synthetic-retirement", "ordinary.bin").apply {
            writeBytes(ByteArray(65536) { (it * 3).toByte() })
        }.canonicalFile
        // Initial version and durable request are prepared before observing the
        // second actual fileVersion content-stream open in completeRetirement.
        val request = service.prepareRetirement(files = setOf(target.path), requireFileDeletion = true)
        val ownerMutex = JsonFileStorage::class.java.getDeclaredMethod("mutexFor", String::class.java)
            .apply { isAccessible = true }.invoke(storage, "world_books") as Mutex
        val previous = System.getSecurityManager()
        val writerFinished = AtomicBoolean(false)
        val observation = ContentOpenObservation(target.path, previous, ownerMutex, writerFinished)
        val saveStarted = CountDownLatch(1)
        val cleanup = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            service.completeRetirement(request, emptyList())
        }
        val saving = async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            saveStarted.countDown()
            books.save(book.copy(name = "Synthetic edited"))
            writerFinished.set(true)
        }
        var ownerLockedAtContentOpen = false
        var completedWhileContentOpenHeld = false
        try {
            System.setSecurityManager(observation)
            cleanup.start()
            assertTrue("Must reach the actual version content-open site", observation.entered.await(10, TimeUnit.SECONDS))
            ownerLockedAtContentOpen = ownerMutex.isLocked
            saving.start()
            assertTrue("Actual repository save must be scheduled", saveStarted.await(10, TimeUnit.SECONDS))
            completedWhileContentOpenHeld = withTimeoutOrNull(5_000) { saving.await(); true } ?: false
        } finally {
            observation.release.countDown()
            try {
                // A timeout cancels only the await, not the sibling save or cleanup.
                // Keep observing until all completion reads finish, then restore.
                if (!saving.isActive && !saving.isCompleted) saving.start()
                withTimeout(15_000) { saving.await(); cleanup.await() }
            } finally {
                System.setSecurityManager(previous)
            }
        }
        val persisted = WorldBookRepository(JsonFileStorage(context)).getById(book.id, requireReadable = true)
        val diskBook = storage.json.decodeFromString(WorldBook.serializer(),
            File(root, "entities/world_books/${book.id}.json").readText())
        assertEquals("Direct disk JSON must match the fresh repository result", diskBook, persisted)
        assertEquals("Synthetic edited", persisted?.name)
        assertEquals(book.createdAt, persisted?.createdAt)
        assertEquals(book.entries, persisted?.entries)
        assertArrayEquals(originalUnrelated, unrelated.readBytes())
        assertFalse("Unreferenced unchanged candidate should eventually retire", target.exists())
        assertNull("Finished request should not remain pending", JsonFileStorage(context).loadEntity(
            ".draft_asset_retirements", request, DraftAssetRetirement.serializer(), requireReadable = true))
        assertFalse(File(root, "entities/.draft_asset_retirements/$request.json").exists())
        println("PR33_VERSION_OPEN ownerMutexLocked=$ownerLockedAtContentOpen independentSaveCompletedBeforeRelease=$completedWhileContentOpenHeld contentOpenObservations=${observation.contentOpenObservations.get()} laterOwnerLockedAfterWriterFinished=${observation.laterLockedOpensAfterWriterFinished.get()} coldReadAndControlRetained=true")
        assertEquals("An outside-lock prehash must not hide a later owner-locked content read", 0, observation.laterLockedOpensAfterWriterFinished.get())
        assertTrue("Whole-file version content open must not hold unrelated owner saves; ownerMutexLocked=$ownerLockedAtContentOpen", completedWhileContentOpenHeld)
    }
}
