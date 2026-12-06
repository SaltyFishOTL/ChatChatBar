package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Movie
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.chatbar.data.local.entity.PlayerAvatar
import com.example.chatbar.data.local.entity.PlayerAvatarSource
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.local.entity.SaveSlotImagePolicy
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ChatSession
import com.example.chatbar.data.local.entity.PlayerSetting
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.data.repository.SettingsRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerAvatarArchiveGifTest {
    private lateinit var app: Context
    private lateinit var root: File

    @Before fun setup() {
        app = ApplicationProvider.getApplicationContext()
        root = File(app.cacheDir, "player-avatar-gif-postmerge-${UUID.randomUUID()}").apply { check(mkdirs()) }
    }
    @After fun cleanup() { if (::root.isInitialized) root.deleteRecursively() }

    private fun context(dir: File): Context = object : ContextWrapper(app) {
        override fun getFilesDir() = dir.apply { mkdirs() }
        override fun getCacheDir() = File(dir, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private fun gif(file: File): File = file.apply {
        val hex = "47494638396101000100800000000000ffffff21ff0b4e45545343415045322e300301000000" +
            "21f904000a0000002c0000000001000100000202440100" +
            "21f904000a0000002c00000000010001000002024c01003b"
        writeBytes(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        assertTrue("The synthetic source must contain animation", Movie.decodeFile(path)!!.duration() > 0)
    }
    private suspend fun roundTrip(source: File, policy: SaveSlotImagePolicy, label: String): File {
        val store = SaveSlotPackageStorage(context(File(root, "source-$label")))
        val archived = store.createPackage(
            SaveSlot.create("synthetic", "Synthetic").copy(playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, source.path)),
            policy, false, {}, {}, emptyList()
        )
        val bytes = ByteArrayOutputStream().also { store.export(archived, it) }.toByteArray()
        val target = SaveSlotPackageStorage(context(File(root, "target-$label")))
        val imported = target.importPackage(bytes.inputStream(), "synthetic-$label") { it }.slot
        return target.openReader(imported).use { reader ->
            reader.validate(); File(reader.materializePlayerAvatar()!!.imagePath!!)
        }
    }
    @Test fun compressedImgRetainsAnimatedGifBytes() = runBlocking<Unit> {
        val source = gif(File(root, "source.img")); val bytes = source.readBytes()
        val restored = roundTrip(source, SaveSlotImagePolicy.COMPRESSED, "compressed")
        assertArrayEquals(bytes, restored.readBytes()); assertTrue(Movie.decodeFile(restored.path)!!.duration() > 0)
        assertArrayEquals(bytes, source.readBytes())
    }
    @Test fun previouslyArchivedImgRetainsAnimatedGifBytes() = runBlocking<Unit> {
        val source = gif(File(root, "source.img")); val bytes = source.readBytes()
        val archived = roundTrip(source, SaveSlotImagePolicy.ORIGINAL, "original")
        val legacy = File(root, "already-archived.img").apply { writeBytes(archived.readBytes()) }
        val restored = roundTrip(legacy, SaveSlotImagePolicy.COMPRESSED, "repacked")
        assertArrayEquals(bytes, restored.readBytes()); assertTrue(Movie.decodeFile(restored.path)!!.duration() > 0)
        assertArrayEquals(bytes, source.readBytes())
    }
    @Test fun compressedStaticImgStillProducesADecodableJpeg() = runBlocking<Unit> {
        val source = File(root, "static.img")
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.CYAN)
            source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        val bytes = source.readBytes()
        val restored = roundTrip(source, SaveSlotImagePolicy.COMPRESSED, "static")
        val actual = restored.readBytes()
        assertEquals(255, actual[0].toInt() and 255); assertEquals(216, actual[1].toInt() and 255)
        val decoded = requireNotNull(BitmapFactory.decodeFile(restored.path))
        try { assertEquals(2, decoded.width); assertEquals(2, decoded.height) } finally { decoded.recycle() }
        assertArrayEquals(bytes, source.readBytes())
    }

    private suspend fun awaitCompletedReferenceScan(storage: JsonFileStorage, ctx: Context, phase: String) {
        // A fresh unreferenced witness can disappear only after a successful reference scan.
        // Deferral or unreadable references leave it queued instead of falsely passing the image check.
        val witness = File(ctx.filesDir, "images/scan-witness-$phase.img").apply { writeText("synthetic-unreferenced-witness") }
        storage.playerAvatarMedia.registerCandidates(listOf(witness.path))
        storage.playerAvatarMedia.collectSafely()
        kotlinx.coroutines.withTimeout(10_000) { while (witness.exists()) kotlinx.coroutines.delay(10) }
    }

    @Test fun sharedGlobalAndTwoSessionsKeepTheImageUntilLastDeletion() = runBlocking<Unit> {
        val ctx = context(File(root, "shared-references")); val storage = JsonFileStorage(ctx)
        val image = File(ctx.filesDir, "images/shared.img").apply { parentFile!!.mkdirs(); writeText("synthetic-shared") }
        val avatar = PlayerAvatar(PlayerAvatarSource.IMAGE, image.path)
        val settings = SettingsRepository(storage); val chats = ChatRepository(storage)
        settings.savePlayerSetting(PlayerSetting(playerAvatar=avatar))
        for (id in listOf("one", "two")) {
            chats.createSession(ChatSession(id=id, characterCardId="synthetic", title="Synthetic", playerAvatar=avatar, createdAt=1, updatedAt=1))
        }
        settings.savePlayerSetting(settings.getPlayerSetting().copy(playerAvatar=null))
        awaitCompletedReferenceScan(storage, ctx, "after-global-removal")
        assertEquals("synthetic-shared", image.readText())
        chats.deleteSessionRecord("one")
        awaitCompletedReferenceScan(storage, ctx, "after-first-session-removal")
        assertEquals("The second session still owns the image", "synthetic-shared", image.readText())
        chats.deleteSessionRecord("two")
        kotlinx.coroutines.withTimeout(10_000) { while (image.exists()) kotlinx.coroutines.delay(10) }
        assertNull(ChatRepository(JsonFileStorage(ctx)).getSession("one"))
        assertNull(ChatRepository(JsonFileStorage(ctx)).getSession("two"))
        assertFalse(image.exists())
    }
}
