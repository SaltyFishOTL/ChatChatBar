package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R10DraftRootGuardTest {
    @get:Rule val temp = TemporaryFolder()
    private suspend fun checkRedirect(filesOnly: Boolean) {
        val root = temp.newFolder()
        val images = File(root, "images").apply { mkdirs() }
        val target = File(images, "session/original.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(2, 4, 8)) }
        val draftRoot = File(root, "draft_assets").toPath()
        Files.createSymbolicLink(draftRoot, images.toPath())
        val service = EditorDraftAssetService(object : ContextWrapper(null) { override fun getFilesDir(): File = root })
        val error = runCatching {
            if (filesOnly) service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(File(draftRoot.toFile(), "session/original.bin").absolutePath), requireFileDeletion = true)
            else service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("session"), requireFileDeletion = true)
        }.exceptionOrNull()
        println("R10_ROOT_GUARD filesOnly=$filesOnly targetExists=${target.isFile} rejected=${error != null}")
        assertNotNull("The draft root cannot grant retirement authority over images", error)
        assertArrayEquals(byteArrayOf(2, 4, 8), target.readBytes())
        assertTrue(Files.isSymbolicLink(draftRoot))
    }
    @Test fun redirectedDraftRootCannotRetireAnImagesSession() = runBlocking { checkRedirect(false) }
    @Test fun redirectedDraftRootCannotAuthorizeAnExplicitImagesFile() = runBlocking { checkRedirect(true) }
}
