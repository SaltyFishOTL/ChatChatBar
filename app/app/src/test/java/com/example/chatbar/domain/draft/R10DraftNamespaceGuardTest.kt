package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Host-created synthetic links; no user filesystem, device or native-fs claim. */
class R10DraftNamespaceGuardTest {
    @get:Rule val temp = TemporaryFolder()
    private fun service(root: File): EditorDraftAssetService = EditorDraftAssetService(
        object : ContextWrapper(null) { override fun getFilesDir(): File = root }
    )

    @Test fun requestedSessionCannotRedirectCleanupIntoAnotherNamespace() = runBlocking {
        val root = temp.newFolder(); val service = service(root)
        val target = service.newDraftFile("B", "original.bin").apply { writeBytes(byteArrayOf(4, 2, 6)) }
        val requested = File(root, "draft_assets/A").toPath()
        Files.createSymbolicLink(requested, target.parentFile!!.toPath())
        val error = runCatching {
            service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("A"), requireFileDeletion = true)
        }.exceptionOrNull()
        assertNotNull("A linked session must fail before touching the other namespace", error)
        assertArrayEquals(byteArrayOf(4, 2, 6), target.readBytes())
        assertTrue(Files.isSymbolicLink(requested))
    }

    @Test fun explicitLinkedCandidateDoesNotAcquireItsTargetsDeletionAuthority() = runBlocking {
        val root = temp.newFolder(); val service = service(root)
        val target = service.newDraftFile("B", "original.bin").apply { writeBytes(byteArrayOf(9, 3)) }
        val requested = service.newDraftFile("A", "link.bin").toPath()
        Files.createSymbolicLink(requested, target.toPath())
        val removed = service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(requested.toString()), requireFileDeletion = true)
        assertTrue("Canonical resolution must not turn a link into target deletion authority", removed.isEmpty())
        assertArrayEquals(byteArrayOf(9, 3), target.readBytes())
        assertTrue(Files.isSymbolicLink(requested))
    }

    @Test fun normalFilesRemainReclaimableWhenTheManagedRootItselfHasAPlatformAlias() = runBlocking {
        val parent = temp.newFolder(); val physical = File(parent, "physical").apply { mkdirs() }
        val visible = File(parent, "visible").toPath()
        Files.createSymbolicLink(visible, physical.toPath())
        val service = service(visible.toFile())
        val source = service.newDraftFile("normal", "source.bin").apply { writeBytes(byteArrayOf(3)) }
        val removed = service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(source.absolutePath), requireFileDeletion = true)
        assertEquals(setOf(source.absolutePath), removed); assertFalse(source.exists())
        service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("normal"))
        assertFalse(File(physical, "draft_assets/normal").exists())
        assertTrue(Files.isSymbolicLink(visible))
    }

    @Test fun sessionLinkOutsideTheManagedRootStillFailsWithoutChangingItsTarget() = runBlocking {
        val root = temp.newFolder(); val service = service(root)
        service.newDraftFile("normal", "unused")
        val external = temp.newFolder()
        val target = File(external, "source.bin").apply { writeBytes(byteArrayOf(8, 1)) }
        Files.createSymbolicLink(File(root, "draft_assets/A").toPath(), external.toPath())
        val error = runCatching { service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("A")) }.exceptionOrNull()
        assertNotNull(error); assertArrayEquals(byteArrayOf(8, 1), target.readBytes())
    }
}
