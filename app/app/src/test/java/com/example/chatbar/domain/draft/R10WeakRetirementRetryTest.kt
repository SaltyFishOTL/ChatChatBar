package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R10WeakRetirementRetryTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun weakPhysicalFailureReturnsOnlySuccessAndColdRetryCanFinish() = runBlocking {
        assumeTrue("Requires an actual POSIX delete-denial fixture, not an assumed weak failure",
            "posix" in FileSystems.getDefault().supportedFileAttributeViews())
        val root = temp.newFolder()
        val context = object : ContextWrapper(null) { override fun getFilesDir(): File = root }
        val service = EditorDraftAssetService(context, JsonFileStorage(context))
        val removed = service.newDraftFile("weak-success", "removed.bin").apply { writeBytes(byteArrayOf(8)) }
        val held = service.newDraftFile("weak-denied", "retained.bin").apply { writeBytes(byteArrayOf(2, 6)) }
        val directory = held.parentFile!!.toPath()
        val permissions = Files.getPosixFilePermissions(directory)
        try {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-xr-xr-x"))
            assertArrayEquals(byteArrayOf(2, 6), held.readBytes())
            assertFalse("Fixture must actually deny File.delete before testing the product", held.delete())
            val result = runCatching {
                service.deleteUnreferencedDraftAssets(emptyList(), files = linkedSetOf(removed.absolutePath, held.absolutePath))
            }
            assertTrue("Weak physical failure must return the successful original-path subset, not throw: ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(setOf(removed.absolutePath), result.getOrThrow())
            assertFalse(removed.exists())
            assertArrayEquals(byteArrayOf(2, 6), held.readBytes())
        } finally { Files.setPosixFilePermissions(directory, permissions) }
        // Fresh service/storage must use persisted original candidates, not an in-memory list.
        EditorDraftAssetService(context, JsonFileStorage(context)).resumeRetirements(emptyList())
        assertFalse("Releasing the actual temporary denial must let recovery finish", held.exists())
        assertFalse(removed.exists())
    }
}
