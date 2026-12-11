package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.DocumentInfo
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R10DraftRetirementBoundaryTest {
    @get:Rule val temp = TemporaryFolder()
    private fun service(root: File): Pair<JsonFileStorage, EditorDraftAssetService> {
        val context = object : ContextWrapper(null) { override fun getFilesDir(): File = root }
        return JsonFileStorage(context) to EditorDraftAssetService(context)
    }

    @Test fun filesOnlyCleanupRetainsFormalDocumentAndReclaimsOnlyRequestedOrphan() = runBlocking {
        val root = temp.newFolder(); val (storage, service) = service(root)
        val retained = service.newDraftFile("draft", "retained.txt").apply { writeText("retained original") }
        val orphan = service.newDraftFile("draft", "orphan.txt").apply { writeText("orphan") }
        val unrequested = service.newDraftFile("draft", "unrequested.txt").apply { writeText("unrequested") }
        val owner = CharacterCard(id = "formal", name = "Synthetic", createdAt = 1, updatedAt = 1,
            customDocuments = listOf(DocumentInfo(id = "document", fileName = "Synthetic.txt", filePath = retained.absolutePath, fileType = "txt", addedAt = 1)))
        storage.saveEntity("character_cards", owner.id, owner, CharacterCard.serializer())
        val row = File(root, "entities/character_cards/formal.json"); val before = row.readBytes()
        val removed = service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(retained.absolutePath, orphan.absolutePath), requireFileDeletion = true)
        assertTrue("A persistent document must also protect the files-only entry", retained.isFile)
        assertEquals("retained original", retained.readText()); assertFalse(orphan.exists())
        assertEquals(setOf(orphan.absolutePath), removed)
        assertEquals("unrequested", unrequested.readText()); assertArrayEquals(before, row.readBytes())
    }

    @Test fun retainedNestedFileKeepsParentsAndUnownedNestedFilesStillRetire() = runBlocking {
        val root = temp.newFolder(); val (storage, service) = service(root)
        val session = service.newDraftFile("nested", "unused").parentFile!!
        val retained = File(session, "one/two/retained.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(9, 8, 7)) }
        val orphan = File(session, "one/orphan.bin").apply { writeBytes(byteArrayOf(1, 2)) }
        val empty = File(session, "empty/deep").apply { mkdirs() }
        val owner = CharacterCard(id = "formal", name = "Synthetic", avatar = retained.absolutePath, createdAt = 1, updatedAt = 1)
        storage.saveEntity("character_cards", owner.id, owner, CharacterCard.serializer())
        service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("nested"))
        assertTrue("A nested persistent file must keep all its parents", retained.isFile)
        assertArrayEquals(byteArrayOf(9, 8, 7), retained.readBytes())
        assertFalse(orphan.exists()); assertFalse(empty.exists()); assertFalse(empty.parentFile!!.exists())
        storage.deleteEntity<CharacterCard>("character_cards", owner.id)
        service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("nested"))
        assertFalse(session.exists())
    }

    @Test fun declaredDirectoryConservativelyRetainsDescendantsWithoutRetainingSibling() = runBlocking {
        val root = temp.newFolder(); val (storage, service) = service(root)
        val session = service.newDraftFile("directory", "unused").parentFile!!
        val retained = File(session, "owned/source.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(5, 6)) }
        val orphan = File(session, "unowned.bin").apply { writeBytes(byteArrayOf(2)) }
        // Malformed-as-an-image but readable metadata must not grant deletion of its subtree.
        val owner = CharacterCard(id = "formal", name = "Synthetic", avatar = retained.parentFile!!.absolutePath, createdAt = 1, updatedAt = 1)
        storage.saveEntity("character_cards", owner.id, owner, CharacterCard.serializer())
        service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("directory"))
        assertTrue("A retained directory sentinel must protect descendants", retained.isFile)
        assertArrayEquals(byteArrayOf(5, 6), retained.readBytes()); assertFalse(orphan.exists())
    }

    @Test fun explicitNonemptyDirectoryKeepsStrictFailureAndWeakReturnContract() = runBlocking {
        val root = temp.newFolder(); val (_, service) = service(root)
        val source = service.newDraftFile("strict", "source.bin").apply { writeBytes(byteArrayOf(7)) }
        val directory = source.parentFile!!.absolutePath
        val weak = service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(directory))
        assertTrue(weak.isEmpty()); assertTrue(source.isFile)
        val error = runCatching {
            service.deleteUnreferencedDraftAssets(emptyList(), files = setOf(directory), requireFileDeletion = true)
        }.exceptionOrNull()
        assertTrue(error is java.nio.file.DirectoryNotEmptyException)
        assertArrayEquals(byteArrayOf(7), source.readBytes())
    }
}
