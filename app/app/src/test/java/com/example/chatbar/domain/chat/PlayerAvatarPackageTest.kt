package com.example.chatbar.domain.chat

import android.content.Context
import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.*
import com.example.chatbar.data.repository.ChatRepository
import com.example.chatbar.domain.voice.FishAudioStorage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real v8 storage with a temporary filesDir, no emulator, Bitmap codec or live app data. */
class PlayerAvatarPackageTest {
    @get:Rule val temporary = TemporaryFolder(File(System.getProperty("java.io.tmpdir")).canonicalFile)

    private fun context(root: File): Context = object : ContextWrapper(null) {
        override fun getFilesDir(): File = root
        override fun getCacheDir(): File = File(root, "cache").also { it.mkdirs() }
        override fun getApplicationContext(): Context = this
    }

    private fun avatar(root: File): File = File(root, "original.png").also {
        it.writeBytes(Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a9WQAAAAASUVORK5CYII="))
    }

    private fun base(image: File) = SaveSlot(id = "slot", sessionId = "source", name = "synthetic", createdAt = 1,
        playerAvatar = PlayerAvatar(PlayerAvatarSource.IMAGE, image.absolutePath, PlayerCharacterReference("card", "person")),
        playerImageProfile = PlayerImageProfile(positivePrompt = "silver_hair"))

    private suspend fun packageSlot(store: SaveSlotPackageStorage, slot: SaveSlot, policy: SaveSlotImagePolicy,
                                    messages: List<ChatMessage> = emptyList()) = store.createPackage(
        slot, policy, includeAudio = false,
        messageSource = { emit -> messages.forEach { emit(it) } }, ragSource = {}, voices = emptyList())

    @Test fun originalAvatarExportsImportsAndMaterializesExactBytesWithLegacyZeroImageCount(): Unit = runBlocking {
        val root = temporary.newFolder()
        val image = avatar(root)
        val before = image.readBytes()
        val store = SaveSlotPackageStorage(context(root))
        val packaged = packageSlot(store, base(image), SaveSlotImagePolicy.ORIGINAL)
        assertEquals(0, packaged.packageRef!!.imageCount)
        assertTrue(packaged.playerAvatar!!.imagePath!!.startsWith(SAVE_SLOT_IMAGE_PREFIX))
        val exported = ByteArrayOutputStream().also { store.export(packaged, it) }.toByteArray()
        val destination = temporary.newFolder()
        val target = SaveSlotPackageStorage(context(destination))
        val imported = target.importPackage(exported.inputStream(), "destination") { it }.slot
        target.openReader(imported).use { reader ->
            reader.validate()
            val restored = reader.materializePlayerAvatar()!!
            assertEquals(packaged.playerAvatar!!.character, restored.character)
            assertEquals(packaged.playerImageProfile, imported.playerImageProfile)
            assertNotEquals(image.absolutePath, restored.imagePath)
            assertTrue(File(restored.imagePath!!).canonicalPath.startsWith(destination.canonicalPath + File.separator))
            assertArrayEquals(before, File(restored.imagePath!!).readBytes())
        }
        assertArrayEquals(before, image.readBytes())
    }

    @Test fun sharedAvatarBackgroundAndMessageKeepLegacyReferenceCountsAndOneMaterializedImage(): Unit = runBlocking {
        val root = temporary.newFolder()
        val image = avatar(root)
        val store = SaveSlotPackageStorage(context(root))
        val message = ChatMessage(id = "message", sessionId = "source", role = MessageRole.USER,
            content = "synthetic body", images = listOf(image.absolutePath), createdAt = 1, updatedAt = 1)
        val packaged = packageSlot(store, base(image).copy(chatBackground = image.absolutePath),
            SaveSlotImagePolicy.ORIGINAL, listOf(message))
        assertEquals(2, packaged.packageRef!!.imageCount)
        val zip = File(root, "save_slot_packages/${packaged.packageRef!!.fileName}")
        ZipFile(zip).use { assertEquals(1, it.entries().asSequence().count { e -> e.name.startsWith("media/images/") }) }
        store.openReader(packaged).use { reader ->
            reader.validate()
            val avatar = reader.materializePlayerAvatar()!!.imagePath
            assertEquals(avatar, reader.materializeBackground())
            val restored = mutableListOf<ChatMessage>()
            reader.streamMessages("destination") { restored += it }
            assertEquals(avatar, restored.single().images.single())
            assertEquals("synthetic body", restored.single().content)
            assertEquals(1, reader.createdImagePaths.size)
        }
    }

    @Test fun nonePolicyOmitsAvatarBytesButRetainsOtherSelectionAndProfile(): Unit = runBlocking {
        val root = temporary.newFolder()
        val image = avatar(root)
        val store = SaveSlotPackageStorage(context(root))
        val original = base(image)
        val packaged = packageSlot(store, original, SaveSlotImagePolicy.NONE)
        assertNull(packaged.playerAvatar!!.imagePath)
        assertEquals(original.playerAvatar!!.character, packaged.playerAvatar!!.character)
        assertEquals(original.playerImageProfile, packaged.playerImageProfile)
        assertEquals(0, packaged.packageRef!!.imageCount)
        store.openReader(packaged).use { reader ->
            reader.validate()
            assertNull(reader.materializePlayerAvatar()!!.imagePath)
        }
        assertTrue(image.isFile)
    }

    @Test fun missingAvatarFailsValidationAndCleanupRemovesOnlyNewMaterializedFiles(): Unit = runBlocking {
        val root = temporary.newFolder()
        val ctx = context(root)
        val image = avatar(root)
        val bytes = image.readBytes()
        val unrelated = File(root, "unrelated.txt").also { it.writeText("keep") }
        val store = SaveSlotPackageStorage(ctx)
        val packaged = packageSlot(store, base(image), SaveSlotImagePolicy.ORIGINAL)
        val broken = packaged.copy(playerAvatar = packaged.playerAvatar!!.copy(imagePath = SAVE_SLOT_IMAGE_PREFIX + "missing"))
        var rejected = false
        store.openReader(broken).use { reader ->
            try { reader.validate() } catch (_: IllegalArgumentException) { rejected = true }
        }
        assertTrue(rejected)
        store.openReader(packaged).use { reader ->
            reader.validate()
            val created = File(reader.materializePlayerAvatar()!!.imagePath!!)
            assertTrue(created.isFile)
            reader.cleanupCreatedFiles(FishAudioStorage(ctx))
            assertFalse(created.exists())
        }
        assertArrayEquals(bytes, image.readBytes())
        assertEquals("keep", unrelated.readText())
    }

    @Test fun missingInactiveAvatarDoesNotBlockImageInclusiveSlotCreation(): Unit = runBlocking {
        val root = temporary.newFolder()
        val missing = File(root, "missing.png")
        val store = SaveSlotPackageStorage(context(root))
        for (policy in listOf(SaveSlotImagePolicy.ORIGINAL, SaveSlotImagePolicy.COMPRESSED)) {
            for (source in listOf(PlayerAvatarSource.NONE, PlayerAvatarSource.CHARACTER)) {
                val original = base(missing).let { it.copy(playerAvatar = it.playerAvatar!!.copy(source = source)) }
                val packaged = packageSlot(store, original, policy)
                assertEquals(0, packaged.packageRef!!.imageCount)
                assertEquals(missing.absolutePath, original.playerAvatar!!.imagePath)
                assertEquals(original.playerImageProfile, packaged.playerImageProfile)
                store.openReader(packaged).use { reader ->
                    reader.validate()
                    assertEquals(original.playerAvatar!!.copy(imagePath = null), reader.materializePlayerAvatar())
                }
            }
            val activeError = runCatching { packageSlot(store, base(missing), policy) }.exceptionOrNull()
            assertTrue(activeError is IllegalArgumentException)
        }
    }

    @Test fun existingInactiveAvatarSurvivesAnOriginalImageArchive(): Unit = runBlocking {
        val root = temporary.newFolder()
        val image = avatar(root)
        val store = SaveSlotPackageStorage(context(root))
        val original = base(image).let { it.copy(playerAvatar = it.playerAvatar!!.copy(source = PlayerAvatarSource.CHARACTER)) }
        val packaged = packageSlot(store, original, SaveSlotImagePolicy.ORIGINAL)
        store.openReader(packaged).use { reader ->
            reader.validate()
            val restored = requireNotNull(reader.materializePlayerAvatar())
            assertEquals(original.playerAvatar, restored.copy(imagePath = image.absolutePath))
            assertArrayEquals(image.readBytes(), File(requireNotNull(restored.imagePath)).readBytes())
        }
    }

    @Test fun packageHoldsAvatarUntilBytesAreCopiedWhenSessionDropsTheImage(): Unit = runBlocking {
        val root = temporary.newFolder()
        val image = avatar(File(root, "images").apply { mkdirs() })
        val bytes = image.readBytes()
        val ctx = context(root)
        val storage = JsonFileStorage(ctx)
        val chats = ChatRepository(storage)
        val slot = base(image)
        val session = chats.createSession(ChatSession(
            id = slot.sessionId, characterCardId = "card", title = "fixture",
            playerAvatar = slot.playerAvatar, createdAt = 1, updatedAt = 1
        ))
        val store = SaveSlotPackageStorage(ctx)
        val packaged = store.createPackage(
            slot, SaveSlotImagePolicy.ORIGINAL, includeAudio = false,
            messageSource = {
                chats.saveSessionSettingsDraft(session, session.copy(playerAvatar = null))
                assertTrue(image.isFile)
            },
            ragSource = {}, voices = emptyList()
        )
        assertNull(chats.getSession(session.id)?.playerAvatar)
        storage.playerAvatarMedia.collectSafely()
        assertFalse(image.exists())
        store.openReader(packaged).use { reader ->
            reader.validate()
            val path = requireNotNull(reader.materializePlayerAvatar()?.imagePath)
            assertArrayEquals(bytes, File(path).readBytes())
        }
    }
}
