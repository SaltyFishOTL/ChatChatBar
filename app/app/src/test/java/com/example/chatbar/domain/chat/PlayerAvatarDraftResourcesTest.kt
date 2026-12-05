package com.example.chatbar.domain.chat

import com.example.chatbar.data.local.entity.PlayerAvatar
import com.example.chatbar.data.local.entity.PlayerAvatarSource
import com.example.chatbar.domain.backup.LocalDataMaintenance
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerAvatarDraftResourcesTest {
    @get:Rule val temp = TemporaryFolder()
    private val bytes = byteArrayOf(0x50, 0x4e, 0x47, 1, 2, 3)
    private fun avatar(file: File) = PlayerAvatar(PlayerAvatarSource.IMAGE, file.absolutePath)
    private suspend fun imported(owner: PlayerAvatarDraftResources): File {
        var result: File? = null
        assertTrue(owner.importImage({ ByteArrayInputStream(bytes) }, { assertArrayEquals(bytes, it.readBytes()) }) {
            result = it; true
        })
        return requireNotNull(result)
    }
    private fun old(images: File) = File(images, "existing-avatar.png").apply { writeText("existing saved bytes") }
    private fun assertOld(file: File) = assertEquals("existing saved bytes", file.readText())

    @Test fun discardAndDisposeOnlyRemoveThisDraftsUncommittedFiles() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images)
        val a = imported(owner)
        owner.discard(); owner.close(); owner.close()
        assertFalse(a.exists()); assertOld(old)
    }

    @Test fun savingBCollectsAAndKeepsBothCommittedBAndExistingImage() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images)
        val a = imported(owner); val b = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(b)))
        lease.committed(avatar(b)); lease.failed(); owner.close()
        assertFalse(a.exists()); assertArrayEquals(bytes, b.readBytes()); assertOld(old)
    }

    @Test fun failedSaveKeepsAnOpenDraftRetryableAndDiscardCleansIt() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images); val a = imported(owner)
        requireNotNull(owner.beginSave(avatar(a))).failed()
        assertArrayEquals(bytes, a.readBytes())
        owner.discard()
        assertFalse(a.exists()); assertOld(old)
    }

    @Test fun disposalDuringSaveCannotDeleteTheImageThenSuccessfulCommitRetainsIt() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images); val a = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(a)))
        owner.close(); assertTrue(a.exists())
        lease.committed(avatar(a)); lease.failed(); owner.close()
        assertArrayEquals(bytes, a.readBytes()); assertOld(old)
    }

    @Test fun disposalDuringSaveFollowedByFailureCleansOnlyNewImage() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images); val a = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(a)))
        owner.close(); assertTrue(a.exists())
        lease.failed(); assertFalse(a.exists()); assertOld(old)
    }

    @Test fun anErrorAfterTheDurableCommitCannotCollectTheCommittedImage() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images); val a = imported(owner)
        val lease = requireNotNull(owner.beginSave(avatar(a)))
        owner.close()
        runCatching { lease.committed(avatar(a)); throw IOException("synthetic cache refresh failure") }
        lease.failed(); owner.discard(); owner.close()
        assertArrayEquals(bytes, a.readBytes()); assertOld(old)
    }

    @Test fun successfulSaveToAnExistingAvatarCollectsOnlyThisDraftsUnusedImage() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images); val a = imported(owner)
        requireNotNull(owner.beginSave(avatar(old))).committed(avatar(old))
        owner.close(); assertFalse(a.exists()); assertOld(old)
    }

    @Test fun aNewImportAfterSaveSnapshotDoesNotGetCollectedByTheEarlierSave() = runBlocking {
        val images = temp.newFolder(); val owner = PlayerAvatarDraftResources(images)
        val a = imported(owner); val lease = requireNotNull(owner.beginSave(avatar(a)))
        val b = imported(owner)
        lease.committed(avatar(a)); assertTrue(a.exists()); assertTrue(b.exists())
        owner.close(); assertTrue(a.exists()); assertFalse(b.exists())
    }

    @Test fun staleCallbackAndValidationFailureLeaveNoNewFilesOrChangesToOldImage() = runBlocking {
        val images = temp.newFolder(); val old = old(images); val owner = PlayerAvatarDraftResources(images)
        assertFalse(owner.importImage({ ByteArrayInputStream(bytes) }, {}) { false })
        assertTrue(runCatching { owner.importImage({ ByteArrayInputStream(bytes) }, { error("synthetic invalid image") }) { true } }.isFailure)
        owner.close(); assertEquals(listOf(old), images.listFiles()!!.toList()); assertOld(old)
    }

    @Test fun nameCollisionDoesNotTruncateOrDeleteAnExistingFile() = runBlocking {
        val images = temp.newFolder(); val old = old(images)
        val owner = PlayerAvatarDraftResources(images) { old.name }
        assertTrue(runCatching { imported(owner) }.isFailure)
        owner.discard(); owner.close(); assertOld(old)
    }

    @Test fun cancellationDuringTheCopyThenDisposalCleansTheUndeliveredFile() = runBlocking {
        val images = temp.newFolder(); val old = old(images); val owner = PlayerAvatarDraftResources(images)
        val entered = CountDownLatch(1); val release = CountDownLatch(1); var delivered = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            owner.importImage({ object : ByteArrayInputStream(bytes) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                    return super.read(buffer, offset, length)
                }
            } }, {}) { delivered = true; true }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS)); owner.close(); job.cancel()
        } finally { release.countDown() }
        job.join(); assertFalse(delivered); assertEquals(listOf(old), images.listFiles()!!.toList()); assertOld(old)
    }

    @Test fun discardInvalidatesAnInFlightImportButDoesNotCloseTheReusableHost() = runBlocking {
        val images = temp.newFolder(); val owner = PlayerAvatarDraftResources(images)
        val entered = CountDownLatch(1); val release = CountDownLatch(1); var oldDelivered = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            assertFalse(owner.importImage({ object : ByteArrayInputStream(bytes) {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS))
                    return super.read(buffer, offset, length)
                }
            } }, {}) { oldDelivered = true; true })
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS)); owner.discard()
        val b = try { imported(owner) } finally { release.countDown() }
        job.join(); assertFalse(oldDelivered); assertEquals(listOf(b), images.listFiles()!!.toList())
        owner.close(); assertFalse(b.exists())
    }

    @Test fun migrationDefersCleanupWithoutBypassingItsAdmissionBarrier() = runBlocking {
        val images = temp.newFolder(); val old = old(images); val owner = PlayerAvatarDraftResources(images)
        val a = imported(owner); val exclusive = LocalDataMaintenance.acquire()
        try { owner.close(); assertTrue(a.exists()); assertOld(old) } finally { exclusive.close() }
        withTimeout(3000) { while (a.exists()) delay(10) }
        assertOld(old)
    }
}
