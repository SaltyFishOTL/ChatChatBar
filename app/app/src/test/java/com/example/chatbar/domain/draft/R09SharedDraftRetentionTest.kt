package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.backup.BackupDataRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R09SharedDraftRetentionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun uriPayloadProtectsBorrowedImageAndDocument(): Unit = runBlocking { shared("uri", "payload") }
    @Test fun relativePayloadProtectsBorrowedImageAndDocument(): Unit = runBlocking { shared("relative", "payload") }
    @Test fun uriAssetListAndPendingDeleteProtectTheirOwnNamespaces(): Unit = runBlocking { shared("uri", "lists") }
    @Test fun relativeAssetListAndPendingDeleteProtectTheirOwnNamespaces(): Unit = runBlocking { shared("relative", "lists") }
    @Test fun uriModalSelectionProtectsOnlyItsBorrowedNamespace(): Unit = runBlocking { shared("uri", "modal") }
    @Test fun relativeModalSelectionProtectsOnlyItsBorrowedNamespace(): Unit = runBlocking { shared("relative", "modal") }
    @Test fun absoluteSharingAndLastOwnerReleaseKeepExistingBehavior(): Unit = runBlocking { shared("absolute", "payload") }

    private suspend fun shared(mode: String, carrier: String) {
        val root = temp.newFolder()
        val service = service(root)
        val image = service.newDraftFile("image-owner", "shared image.png").apply { writeBytes(byteArrayOf(1, 3, 5, 7)) }
        val doc = service.newDraftFile("document-owner", "shared note.txt").apply { writeText("Synthetic document\noriginal bytes") }
        val imageBytes = image.readBytes(); val docBytes = doc.readBytes()
        fun spelling(file: File) = when (mode) {
            "uri" -> file.toURI().toASCIIString()
            "relative" -> file.relativeTo(root).invariantSeparatorsPath
            else -> file.absolutePath
        }.also { assertEquals(file.canonicalPath, BackupDataRegistry.canonicalLocalMediaPath(root, it)) }
        val imageRef = spelling(image); val docRef = spelling(doc)
        val payload = card().let {
            if (carrier == "payload") it.copy(avatar = imageRef,
                customDocuments = listOf(DocumentInfo("document", "shared note.txt", docRef, "txt", 1))) else it
        }
        val draft = EditorDraft(
            id = "character_card_survivor", entityType = EditorDraftType.CHARACTER_CARD,
            mode = EditorDraftMode.EDIT, targetId = "survivor", draftSessionId = "survivor-session",
            characterPayload = payload,
            draftAssetPaths = if (carrier == "lists") listOf(imageRef) else emptyList(),
            pendingDeletedAssets = if (carrier == "lists") listOf(docRef) else emptyList(),
            createdAt = 1, updatedAt = 1,
            openModalState = if (carrier == "modal") Json.encodeToString(CharacterOpenModalState.serializer(),
                CharacterOpenModalState(CharacterOpenModalKind.CHARACTER,
                    character = CharacterInfo(id = "person", name = "Synthetic", profile = "profile", appearanceImage = imageRef))) else null
        )
        val originalDraft = Json.encodeToString(EditorDraft.serializer(), draft)
        val removed = service.deleteUnreferencedDraftAssets(
            listOf(draft), sessions = listOf("image-owner", "document-owner"),
            files = setOf(image.absolutePath, doc.absolutePath), requireFileDeletion = true
        )
        val expectedDoc = carrier != "modal"
        // Observe both files before the assertion, so the old result records both states.
        assertEquals("Borrowed namespaces must survive; unreferenced namespaces may retire",
            listOf(true, expectedDoc), listOf(image.isFile, doc.isFile))
        assertArrayEquals(imageBytes, image.readBytes())
        if (expectedDoc) assertArrayEquals(docBytes, doc.readBytes())
        assertEquals(if (expectedDoc) emptySet<String>() else setOf(doc.absolutePath), removed)
        assertEquals(originalDraft, Json.encodeToString(EditorDraft.serializer(), draft))
        service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("image-owner", "document-owner"), requireFileDeletion = true)
        assertFalse("Last-owner release still permits explicit namespace reclamation", image.exists())
        assertFalse(doc.exists())
    }

    @Test fun referenceResolutionDoesNotExpandDeletionCandidateAuthority(): Unit = runBlocking {
        val root = temp.newFolder(); val service = service(root)
        val candidate = service.newDraftFile("candidate", "delete.txt").apply { writeText("eligible") }
        val uriOnly = service.newDraftFile("uri-candidate", "keep.txt").apply { writeText("raw URI is not a deletion candidate") }
        val external = File(temp.newFolder(), "external.txt").apply { writeText("external") }
        val permanent = File(root, "documents/permanent.txt").apply { parentFile!!.mkdirs(); writeText("permanent") }
        val outsideBefore = external.readBytes(); val permanentBefore = permanent.readBytes(); val uriBytes = uriOnly.readBytes()
        val removed = service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(
            candidate.absolutePath, uriOnly.toURI().toASCIIString(), external.absolutePath,
            permanent.absolutePath, File(root, "draft_assets").absolutePath
        ), requireFileDeletion = true)
        assertEquals(setOf(candidate.absolutePath), removed)
        assertFalse(candidate.exists()); assertArrayEquals(uriBytes, uriOnly.readBytes())
        assertArrayEquals(outsideBefore, external.readBytes()); assertArrayEquals(permanentBefore, permanent.readBytes())
    }

    @Test fun malformedRecognizedFileReferenceCannotAuthorizeAnyDeletion(): Unit = runBlocking {
        val root = temp.newFolder(); val service = service(root)
        val image = service.newDraftFile("owner", "keep.png").apply { writeBytes(byteArrayOf(8, 6, 4)) }
        val bytes = image.readBytes()
        val invalid = "file://["
        assertTrue(runCatching { BackupDataRegistry.canonicalLocalMediaPath(root, invalid) }.isFailure)
        val draft = EditorDraft("character_card_survivor", EditorDraftType.CHARACTER_CARD, EditorDraftMode.EDIT,
            targetId = "survivor", draftSessionId = "survivor-session", draftAssetPaths = listOf(invalid), createdAt = 1, updatedAt = 1)
        val failure = runCatching {
            service.deleteUnreferencedDraftAssets(listOf(draft), sessions = listOf("owner"), files = setOf(image.absolutePath), requireFileDeletion = true)
        }.exceptionOrNull()
        assertNotNull("Unresolvable recognized local reference must surface before cleanup", failure)
        assertArrayEquals(bytes, image.readBytes())
    }

    private fun card() = CharacterCard("survivor", "Synthetic", greeting = "Synthetic greeting", createdAt = 1, updatedAt = 1)
    private fun service(root: File) = EditorDraftAssetService(object : ContextWrapper(null) { override fun getFilesDir(): File = root })
}
