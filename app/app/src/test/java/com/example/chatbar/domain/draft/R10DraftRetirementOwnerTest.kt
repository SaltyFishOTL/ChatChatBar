package com.example.chatbar.domain.draft

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R10DraftRetirementOwnerTest {
    @get:Rule val temp = TemporaryFolder()
    private data class Fixture(val root: File, val storage: JsonFileStorage, val service: EditorDraftAssetService)
    private fun fixture(): Fixture {
        val root = temp.newFolder()
        val context = object : ContextWrapper(null) { override fun getFilesDir(): File = root }
        return Fixture(root, JsonFileStorage(context), EditorDraftAssetService(context))
    }
    private fun asset(f: Fixture, name: String = "source.bin") =
        f.service.newDraftFile("session", name).apply { writeBytes(byteArrayOf(1, 3, 5, 7)) }

    @Test fun persistentReferenceReleasesOnlyAfterTheLastOwnerIsDeleted() = runBlocking {
        val f = fixture(); val source = asset(f); val bytes = source.readBytes()
        val owner = CharacterCard(id = "owner", name = "Synthetic", avatar = source.absolutePath, createdAt = 1, updatedAt = 1)
        f.storage.saveEntity("character_cards", owner.id, owner, CharacterCard.serializer())
        val row = File(f.root, "entities/character_cards/owner.json"); val rowBytes = row.readBytes()
        val first = f.service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("session"), files = setOf(source.absolutePath))
        assertTrue("A declared persistent owner must retain this actual candidate", source.isFile)
        assertArrayEquals(bytes, source.readBytes()); assertArrayEquals(rowBytes, row.readBytes())
        assertTrue(first.isEmpty())
        f.storage.deleteEntity<CharacterCard>("character_cards", owner.id)
        assertFalse(row.exists())
        val last = f.service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("session"), files = setOf(source.absolutePath))
        assertFalse(source.exists()); assertFalse(source.parentFile!!.exists())
        assertEquals(setOf(source.absolutePath), last)
    }

    @Test fun remainingDraftStillClaimsItsWholeNamespaceWithoutListingEveryFile() = runBlocking {
        val f = fixture(); val first = asset(f); val second = asset(f, "pending.bin")
        val bytes = second.readBytes()
        val draft = EditorDraft(id = "remaining", entityType = EditorDraftType.CHARACTER_CARD,
            mode = EditorDraftMode.CREATE, draftSessionId = "session",
            characterPayload = CharacterCard(id = "new", name = "Draft", createdAt = 1, updatedAt = 1),
            createdAt = 1, updatedAt = 1)
        val removed = f.service.deleteUnreferencedDraftAssets(listOf(draft), sessions = listOf("session"), files = setOf(first.absolutePath))
        assertTrue(removed.isEmpty()); assertTrue(first.isFile); assertArrayEquals(bytes, second.readBytes())
        f.service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("session"))
        assertFalse(first.exists()); assertFalse(second.exists())
    }

    @Test fun aliasesProtectTheEntireReferencedSession() = runBlocking {
        val f = fixture()
        val source = asset(f)
        val sibling = asset(f, "unlisted.bin")
        for (alias in listOf(source.toURI().toASCIIString(), source.relativeTo(f.root).invariantSeparatorsPath)) {
            val other = EditorDraft(id = "other", entityType = EditorDraftType.CHARACTER_CARD,
                mode = EditorDraftMode.CREATE, draftSessionId = "other", draftAssetPaths = listOf(alias),
                createdAt = 1, updatedAt = 1)
            f.service.deleteUnreferencedDraftAssets(listOf(other), sessions = listOf("session"))
            assertTrue(source.isFile)
            assertTrue(sibling.isFile)
        }
    }

    @Test fun rawDeletionCandidatesDoNotAcquireUriOrExternalAuthority() = runBlocking {
        val f = fixture(); val deletable = asset(f); val uriOnly = asset(f, "uri-only.bin")
        val permanent = File(f.root, "images/permanent.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(11)) }
        val external = temp.newFile().apply { writeBytes(byteArrayOf(13)) }
        val candidates = setOf(deletable.absolutePath, uriOnly.toURI().toASCIIString(),
            permanent.absolutePath, external.absolutePath, File(f.root, "draft_assets").absolutePath)
        val removed = f.service.deleteUnreferencedDraftAssets(emptyList(), files = candidates)
        assertEquals(setOf(deletable.absolutePath), removed); assertFalse(deletable.exists())
        assertTrue(uriOnly.isFile); assertArrayEquals(byteArrayOf(11), permanent.readBytes())
        assertArrayEquals(byteArrayOf(13), external.readBytes())
    }

    @Test fun unreadablePersistentStoreAbortsBeforeAnyCandidateIsDeleted() = runBlocking {
        val f = fixture(); val source = asset(f); val bytes = source.readBytes()
        val owner = File(f.root, "entities/character_cards/owner.json").apply { parentFile!!.mkdirs(); writeText("{") }
        val ownerBytes = owner.readBytes()
        val error = runCatching {
            f.service.deleteUnreferencedDraftAssets(emptyList(), sessions = listOf("session"), files = setOf(source.absolutePath))
        }.exceptionOrNull()
        assertNotNull("Unknown ownership from a broken persistent store must abort retirement", error)
        assertTrue(error is Exception && error !is kotlinx.coroutines.CancellationException)
        assertTrue(generateSequence(error) { it.cause }.any { it.message?.contains("JSON") == true })
        assertArrayEquals(bytes, source.readBytes()); assertArrayEquals(ownerBytes, owner.readBytes())
        assertFalse(f.root.walkTopDown().any { it.name.startsWith(".media-owner-") })
    }
}
