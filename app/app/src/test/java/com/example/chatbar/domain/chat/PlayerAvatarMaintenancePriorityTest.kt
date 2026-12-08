package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.PlayerAvatar
import com.example.chatbar.data.local.entity.PlayerAvatarSource
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.SettingsRepository
import com.example.chatbar.domain.backup.BackupDataRegistry
import com.example.chatbar.domain.backup.LocalDataMaintenance
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerAvatarMaintenancePriorityTest {
    @get:Rule val temp = TemporaryFolder()
    private fun context(root: File): Context = object : ContextWrapper(null) {
        override fun getFilesDir() = root
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private fun image(root: File, name: String) = File(root, "images/$name.img").apply {
        parentFile!!.mkdirs(); writeText("synthetic-$name")
    }
    private fun storageMutex(storage: JsonFileStorage, type: String): Mutex =
        storage.javaClass.getDeclaredMethod("mutexFor", String::class.java)
            .apply { isAccessible = true }.invoke(storage, type) as Mutex
    private fun flag(owner: Any, name: String): Boolean {
        val scheduling = owner.javaClass.getDeclaredField("scheduling").apply { isAccessible = true }.get(owner)
        return synchronized(scheduling) {
            owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.getBoolean(owner)
        }
    }

    @Test fun backupAdmissionPreemptsAvatarScanAndCleanupResumes() = maintenanceGetsPriority(false)
    @Test fun restoreAdmissionPreemptsAvatarScanAndCleanupResumes() = maintenanceGetsPriority(true)

    private fun maintenanceGetsPriority(restore: Boolean): Unit = runBlocking {
        val root = temp.newFolder(); val ctx = context(root); val storage = JsonFileStorage(ctx)
        val settings = SettingsRepository(storage)
        val old = image(root, "old"); val shared = image(root, "shared"); val first = image(root, "first")
        val original = PlayerSetting(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, old.path))
        storage.saveSingleton("player_setting", original, PlayerSetting.serializer())
        val session = ChatSession(id="shared-owner", characterCardId="synthetic", title="Synthetic",
            playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE, shared.path), createdAt=1, updatedAt=1)
        storage.saveEntity("chat_sessions", session.id, session, ChatSession.serializer())
        storage.playerAvatarMedia.registerCandidates(listOf(shared.path))
        val gate = storageMutex(storage, "chat_messages"); gate.lock()
        val earlier = storageMutex(storage, BackupDataRegistry.entitySerializers.keys.sorted().first { it < "chat_messages" })
        val releaseMaintenance = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        var late: File? = null; var kept: File? = null
        try {
            val saving = launch(Dispatchers.IO) { settings.savePlayerSetting(original.copy(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE, first.path))) }
            withTimeout(30_000) { settings.playerSetting.first { it.playerAvatar?.imagePath == first.path } }
            withTimeout(30_000) { while (!earlier.isLocked) delay(10) }
            withTimeout(2_000) { saving.join() }
            // Introduced after the first scan snapshot, then superseded before maintenance starts.
            val lateImage = image(root, "late"); val keptImage = image(root, "kept")
            late = lateImage; kept = keptImage
            settings.savePlayerSetting(original.copy(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE, lateImage.path)))
            settings.savePlayerSetting(original.copy(playerAvatar=PlayerAvatar(PlayerAvatarSource.IMAGE, keptImage.path)))
            supervisorScope {
                val maintenance = async(Dispatchers.IO) {
                    if (restore) LocalDataMaintenance.restoreSessionExclusively {
                        // Actual restore admission propagates ownership across IO suspension.
                        withContext(Dispatchers.IO) {
                            assertEquals(keptImage.path, SettingsRepository(JsonFileStorage(ctx)).getPlayerSetting().playerAvatar!!.imagePath)
                        }
                        entered.complete(Unit); releaseMaintenance.await()
                    } else LocalDataMaintenance.acquire().use {
                        entered.complete(Unit); releaseMaintenance.await()
                    }
                }
                try {
                    try {
                        withTimeout(10_000) { select<Unit> {
                            entered.onAwait { }
                            maintenance.onAwait { error("Maintenance returned without entering") }
                        } }
                    } catch (error: Exception) {
                        throw AssertionError("Queued user maintenance must enter before the low-priority reference gate is released", error)
                    }
                    println("PR17_MAINTENANCE_ENTERED restore=$restore gateStillHeld=${gate.isLocked}")
                    assertTrue(gate.isLocked)
                    assertTrue(LocalDataMaintenance.blocked.value)
                    repeat(5) { storage.playerAvatarMedia.collectSafely() }
                    listOf(old, first, lateImage, keptImage, shared).forEach { assertTrue(it.exists()) }
                    assertEquals("synthetic-shared", shared.readText())
                } finally {
                    releaseMaintenance.complete(Unit)
                    maintenance.join()
                }
            }
        } finally {
            releaseMaintenance.complete(Unit)
            gate.unlock()
        }
        withTimeout(10_000) {
            while (old.exists() || first.exists() || late!!.exists() ||
                flag(storage.playerAvatarMedia, "collectionRunning") || flag(storage.playerAvatarMedia, "deferred")) delay(10)
        }
        assertFalse(flag(storage.playerAvatarMedia, "collectionRequested"))
        val finalKept = requireNotNull(kept)
        assertEquals("synthetic-kept", finalKept.readText())
        assertEquals("synthetic-shared", shared.readText())
        assertEquals(session, ChatRepository(JsonFileStorage(ctx)).getSession(session.id))
        assertEquals(finalKept.path, SettingsRepository(JsonFileStorage(ctx)).getPlayerSetting().playerAvatar!!.imagePath)
        assertFalse(LocalDataMaintenance.blocked.value)
    }
}
