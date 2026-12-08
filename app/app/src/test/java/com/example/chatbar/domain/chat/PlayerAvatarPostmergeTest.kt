package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.SettingsRepository
import java.io.File
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerAvatarPostmergeTest {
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
    private suspend fun awaitCollectorSnapshot(storage: JsonFileStorage) {
        // Snapshot takes registered locks in sorted order, then waits at our chat_messages lock.
        // Seeing an earlier lock proves the candidate rows were read before the next save starts.
        val earlierType = com.example.chatbar.domain.backup.BackupDataRegistry.entitySerializers.keys.sorted()
            .first { it < "chat_messages" }
        val earlierLock = storageMutex(storage, earlierType)
        withTimeout(30_000) { while (!earlierLock.isLocked) delay(10) }
    }

    @Test fun avatarSaveReturnsWhileRegisteredMessageStoreScanIsBlocked(): Unit = runBlocking {
        val root = temp.newFolder(); val storage = JsonFileStorage(context(root)); val settings = SettingsRepository(storage)
        val old = image(root, "old"); val middle = image(root, "middle"); val next = image(root, "next")
        // Seed a valid persisted setting without starting a setup-time background collector.
        storage.saveSingleton("player_setting", PlayerSetting(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, old.path)), PlayerSetting.serializer())
        val before = settings.getPlayerSetting()
        // Hold the actual registered-message mutex the collector must acquire. Avatar publication
        // uses player_setting, so this models a busy reference scan without mocking save/cleanup.
        val lock = storageMutex(storage, "chat_messages")
        lock.lock()
        var completed = false
        val saving = launch(Dispatchers.Default) {
            settings.savePlayerSetting(before.copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, middle.path)))
        }
        var secondSave: Job? = null
        try {
            // Begin the return-time check only after durable publication, not after filesystem IO starts.
            withTimeout(30_000) { settings.playerSetting.first { it.playerAvatar?.imagePath == middle.path } }
            awaitCollectorSnapshot(storage)
            secondSave = launch(Dispatchers.Default) {
                settings.savePlayerSetting(before.copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, next.path)))
            }
            completed = withTimeoutOrNull(2_000) { saving.join(); secondSave!!.join(); true } ?: false
            assertTrue("Blocked scan cannot delete the previous file", old.exists())
        } finally { lock.unlock(); saving.join(); secondSave?.join() }
        withTimeout(10_000) { while (old.exists() || middle.exists()) delay(10) }
        assertEquals(next.path, SettingsRepository(JsonFileStorage(context(root))).getPlayerSetting().playerAvatar!!.imagePath)
        assertEquals("synthetic-next", next.readText())
        assertTrue("Avatar save must not await a registered-message reference scan", completed)
    }

    @Test fun sessionAvatarSaveReturnsWhileRegisteredMessageStoreScanIsBlocked(): Unit = runBlocking {
        val root = temp.newFolder(); val storage = JsonFileStorage(context(root)); val chats = ChatRepository(storage)
        val old = image(root, "session-old"); val next = image(root, "session-next")
        val before = ChatSession(id = "synthetic-session", characterCardId = "synthetic-card", title = "Synthetic",
            playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, old.path), createdAt = 1, updatedAt = 1)
        storage.saveEntity("chat_sessions", before.id, before, ChatSession.serializer())
        val lock = storageMutex(storage, "chat_messages"); lock.lock()
        val persisted = CompletableDeferred<Unit>()
        val saving = launch(Dispatchers.Default) {
            chats.saveSessionSettingsDraft(before, before.copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, next.path))) {
                persisted.complete(Unit)
            }
        }
        var completed = false
        try {
            withTimeout(30_000) { persisted.await() }
            awaitCollectorSnapshot(storage)
            completed = withTimeoutOrNull(2_000) { saving.join(); true } ?: false
            assertTrue("Blocked scan cannot delete the session's previous file", old.exists())
        } finally { lock.unlock(); saving.join() }
        withTimeout(10_000) { while (old.exists()) delay(10) }
        assertEquals(next.path, ChatRepository(JsonFileStorage(context(root))).getSession(before.id)!!.playerAvatar!!.imagePath)
        assertEquals("synthetic-session-next", next.readText())
        assertTrue("Session avatar save must not await a registered-message reference scan", completed)
    }

    @Test fun trailingScanReclaimsCandidateIntroducedAfterSnapshotThenSuperseded(): Unit = runBlocking {
        val root = temp.newFolder(); val storage = JsonFileStorage(context(root)); val settings = SettingsRepository(storage)
        val old = image(root, "old"); val first = image(root, "first")
        val before = PlayerSetting(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, old.path))
        storage.saveSingleton("player_setting", before, PlayerSetting.serializer())
        val lock = storageMutex(storage, "chat_messages"); lock.lock()
        val saving = launch(Dispatchers.Default) {
            settings.savePlayerSetting(before.copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, first.path)))
        }
        lateinit var late: File
        lateinit var kept: File
        try {
            withTimeout(30_000) { settings.playerSetting.first { it.playerAvatar?.imagePath == first.path } }
            awaitCollectorSnapshot(storage)
            withTimeout(2_000) { saving.join() }
            // This file does not even exist until the collector has read its first candidate rows.
            late = image(root, "introduced-after-snapshot")
            withTimeout(2_000) { settings.savePlayerSetting(before.copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, late.path))) }
            kept = image(root, "kept")
            withTimeout(2_000) { settings.savePlayerSetting(before.copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, kept.path))) }
            assertTrue("The first scan is blocked; the late, now-unreferenced candidate still exists", late.isFile)
            assertEquals(kept.path, settings.getPlayerSetting().playerAvatar!!.imagePath)
        } finally { lock.unlock(); saving.join() }
        val retired = withTimeoutOrNull(5_000) {
            while (late.exists()) delay(10)
            true
        } ?: false
        assertTrue("A trailing scan must reclaim the candidate introduced after the first snapshot and subsequently superseded", retired)
        assertEquals("synthetic-kept", kept.readText())
        assertEquals(kept.path, SettingsRepository(JsonFileStorage(context(root))).getPlayerSetting().playerAvatar!!.imagePath)
    }

    private fun animatedGif(file: File) = file.apply {
        parentFile!!.mkdirs()
        val hex = "47494638396101000100800000000000ffffff21ff0b4e45545343415045322e300301000000" +
            "21f904000a0000002c0000000001000100000202440100" +
            "21f904000a0000002c00000000010001000002024c01003b"
        writeBytes(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
    }
    private suspend fun compressedRoundTrip(source: File, label: String): File {
        val store = SaveSlotPackageStorage(context(temp.newFolder()))
        val slot = SaveSlot.create("synthetic", "Synthetic").copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, source.path))
        val packaged = store.createPackage(slot, SaveSlotImagePolicy.COMPRESSED, false, {}, {}, emptyList())
        val output = java.io.ByteArrayOutputStream().also { store.export(packaged, it) }.toByteArray()
        val target = SaveSlotPackageStorage(context(temp.newFolder()))
        val imported = target.importPackage(output.inputStream(), "synthetic-$label") { it }.slot
        return target.openReader(imported).use { reader -> reader.validate(); File(reader.materializePlayerAvatar()!!.imagePath!!) }
    }
    @Test fun compressedImgGifKeepsExactAnimatedBytes(): Unit = runBlocking {
        val source = animatedGif(File(temp.newFolder(), "selected.img")); val before = source.readBytes()
        val restored = compressedRoundTrip(source, "source")
        assertArrayEquals("GIF contents must bypass lossy JPEG compression", before, restored.readBytes())
        assertArrayEquals(before, source.readBytes())
    }
    @Test fun previouslyArchivedImgGifKeepsExactAnimatedBytes(): Unit = runBlocking {
        val source = animatedGif(File(temp.newFolder(), "selected.img")); val before = source.readBytes()
        val first = SaveSlotPackageStorage(context(temp.newFolder()))
        val archived = first.createPackage(SaveSlot.create("synthetic", "Synthetic").copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, source.path)),
            SaveSlotImagePolicy.ORIGINAL, false, {}, {}, emptyList())
        val bytes = java.io.ByteArrayOutputStream().also { first.export(archived, it) }.toByteArray()
        val importedStore = SaveSlotPackageStorage(context(temp.newFolder()))
        val imported = importedStore.importPackage(bytes.inputStream(), "synthetic-restored") { it }.slot
        val materialized = importedStore.openReader(imported).use { it.validate(); File(it.materializePlayerAvatar()!!.imagePath!!) }
        val legacyImg = File(temp.newFolder(), "restored-legacy.img").apply { writeBytes(materialized.readBytes()) }
        val restored = compressedRoundTrip(legacyImg, "repacked")
        assertArrayEquals(before, restored.readBytes()); assertArrayEquals(before, source.readBytes())
    }
}
