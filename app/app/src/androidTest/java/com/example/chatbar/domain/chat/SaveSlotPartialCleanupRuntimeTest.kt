package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.chatbar.data.local.entity.ChatMessage
import com.example.chatbar.data.local.entity.MessageRole
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.local.entity.SaveSlotImagePolicy
import java.io.File
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Android permits unlinking an open stage, unlike the Windows host used by JVM tests. */
@RunWith(AndroidJUnit4::class)
class SaveSlotPartialCleanupRuntimeTest {
    private suspend fun isolated(block: suspend (Context, File) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val root = File(app.cacheDir, "partial-cleanup-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val context = object : ContextWrapper(app) {
            override fun getFilesDir(): File = root
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
            override fun getApplicationContext(): Context = this
        }
        try { block(context, root) } finally { root.deleteRecursively() }
    }

    private fun base(id: String = "synthetic") = SaveSlot(id=id, sessionId="source", name="synthetic", createdAt=1)
    private fun message() = ChatMessage(id="message", sessionId="source", role=MessageRole.USER,
        content="keep synthetic text", createdAt=1, updatedAt=1)

    private suspend fun readable(store: SaveSlotPackageStorage, root: File, slot: SaveSlot) {
        ZipFile(File(root, "save_slot_packages/${requireNotNull(slot.packageRef).fileName}")).use { zip ->
            for (entry in zip.entries().asSequence()) {
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                assertEquals(entry.crc, CRC32().apply { update(bytes) }.value)
            }
        }
        store.openReader(slot).use { reader ->
            reader.validate()
            val rows = mutableListOf<ChatMessage>()
            reader.streamMessages("target") { rows += it }
            assertEquals(listOf(message().copy(sessionId="target")), rows)
        }
    }

    @Test fun cleanupCannotUnlinkAnOpenCreateStage(): Unit = runBlocking {
        isolated { context, root ->
            val writer = SaveSlotPackageStorage(context)
            val cleaner = SaveSlotPackageStorage(context)
            var reached = false
            val result = writer.createPackage(base(), SaveSlotImagePolicy.NONE, false, {
                val part = File(root,"save_slot_packages").listFiles()!!.single { it.extension=="part" }
                reached = true
                cleaner.cleanupPartialFiles()
                assertTrue("Cleanup must not unlink an open create stage", part.isFile)
                it(message())
            }, {}, emptyList())
            assertTrue(reached)
            readable(writer, root, result)
        }
    }

    @Test fun closedImportStageSurvivesCleanupAndOriginalBytesRemain(): Unit = runBlocking {
        isolated { context, root ->
            val store = SaveSlotPackageStorage(context)
            val original = store.createPackage(base(), SaveSlotImagePolicy.NONE, false,
                { it(message()) }, {}, emptyList())
            val file = File(root,"save_slot_packages/${requireNotNull(original.packageRef).fileName}")
            val before = file.readBytes()
            val cleaner = SaveSlotPackageStorage(context)
            val imported = store.importPackage(before.inputStream(), "target") { name ->
                val part = File(root,"save_slot_packages").listFiles()!!.single { it.extension=="part" }
                cleaner.cleanupPartialFiles()
                assertTrue("Cleanup must retain a closed active import stage", part.isFile)
                name
            }.slot
            readable(store, root, imported)
            assertArrayEquals(before, file.readBytes())
        }
    }

    @Test fun dotPrefixedCompletePackageSurvivesWhileAbandonedPartIsRemoved(): Unit = runBlocking {
        isolated { context, root ->
            val store = SaveSlotPackageStorage(context)
            val result = store.createPackage(base(".opaque"), SaveSlotImagePolicy.NONE, false,
                { it(message()) }, {}, emptyList())
            val file = File(root,"save_slot_packages/${requireNotNull(result.packageRef).fileName}")
            val before = file.readBytes()
            val abandoned = File(root,"save_slot_packages/.crash.part").apply { writeText("crash residue") }
            store.cleanupPartialFiles()
            assertTrue("Complete dot-prefixed archive must remain", file.isFile)
            assertFalse(abandoned.exists())
            assertArrayEquals(before, file.readBytes())
            readable(store, root, result)
        }
    }
}
