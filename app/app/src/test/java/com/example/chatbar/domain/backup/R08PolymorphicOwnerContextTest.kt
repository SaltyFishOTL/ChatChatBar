package com.example.chatbar.domain.backup

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.local.entity.SaveSlotImageResource
import java.io.File
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Global registered-owner scan used by avatar retirement; no model requests. */
class R08PolymorphicOwnerContextTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun imageNamedPolymorphicParameterKeepsUnknownTextOpaque() = runTest { parameter("imageResources", true) }
    @Test fun audioNamedPolymorphicParameterKeepsUnknownTextOpaque() = runTest { parameter("audioResources", true) }
    @Test fun ordinaryParameterNameKeepsTheSameUnknownTextOpaque() = runTest { parameter("ordinary", true) }
    @Test fun imageNamedParameterWithoutUnknownDataRemainsValid() = runTest { parameter("imageResources", false) }

    private suspend fun parameter(key: String, includeData: Boolean) {
        val root = temp.newFolder()
        val raw = buildJsonObject {
            put("id", "synthetic"); put("displayName", "Synthetic")
            put("baseUrl", "https://synthetic.invalid"); put("apiKey", "")
            put("modelName", "local"); put("createdAt", 1)
            put("customParams", buildJsonObject {
                put(key, buildJsonObject {
                    put("type", "string"); put("value", "normal text")
                    if (includeData) put("data", "ordinary text!")
                })
            })
        }.toString()
        val model = json.decodeFromString(ModelConfig.serializer(), raw)
        val owner = owner(root, "model_configs", raw); val ownerBytes = owner.readBytes()
        assertEquals(model, storage(root).loadEntity("model_configs", "synthetic", ModelConfig.serializer(), requireReadable = true))
        val image = image(root); val other = other(root); val otherBytes = other.readBytes()
        val deleted = mutableListOf<String>()
        scan(storage(root), image, deleted)
        assertEquals(listOf(image.canonicalPath), deleted)
        assertFalse(image.exists()); assertArrayEquals(ownerBytes, owner.readBytes())
        assertArrayEquals(otherBytes, other.readBytes()); assertNoScratch(root)
    }

    @Test fun trulyDeclaredInlineDataStillRequiresValidBase64() = runTest {
        val root = temp.newFolder(); val image = image(root); val original = image.readBytes()
        val slot = slot("ordinary text!")
        // DTO shape is readable, but the declared inline-media protocol is corrupt.
        val raw = json.encodeToString(SaveSlot.serializer(), slot)
        assertEquals(slot, json.decodeFromString(SaveSlot.serializer(), raw))
        val owner = owner(root, "save_slots", raw); val ownerBytes = owner.readBytes()
        val deleted = mutableListOf<String>()
        runCatching { scan(storage(root), image, deleted) }
        assertTrue("Declared inline media must still be validated before destructive cleanup", deleted.isEmpty())
        assertArrayEquals(original, image.readBytes()); assertArrayEquals(ownerBytes, owner.readBytes())
        assertNoScratch(root)
    }

    @Test fun validLargeInlineDataKeepsBytesAndDoesNotBlockOrphanCleanup() = runTest {
        val root = temp.newFolder(); val image = image(root)
        val data = Base64.getEncoder().encodeToString(ByteArray(128 * 1024) { (it % 127).toByte() })
        val raw = json.encodeToString(SaveSlot.serializer(), slot(data))
        val owner = owner(root, "save_slots", raw); val ownerBytes = owner.readBytes()
        val deleted = mutableListOf<String>()
        scan(storage(root), image, deleted)
        assertEquals(listOf(image.canonicalPath), deleted)
        assertFalse(image.exists()); assertArrayEquals(ownerBytes, owner.readBytes()); assertNoScratch(root)
    }

    private suspend fun scan(storage: JsonFileStorage, image: File, deleted: MutableList<String>) {
        storage.deleteUnreferencedRegisteredMedia(
            setOf(image.canonicalPath), BackupDataRegistry.entitySerializers.keys,
            delete = { deleted += it; check(File(it).delete()) }
        )
    }
    private fun slot(data: String) = SaveSlot(id = "slot", sessionId = "s", name = "Synthetic", createdAt = 1,
        imageResources = mapOf("unrelated-inline-source" to SaveSlotImageResource("synthetic.bin", data)))
    private fun owner(root: File, type: String, raw: String) = File(root, "entities/$type/synthetic.json").apply { parentFile!!.mkdirs(); writeText(raw) }
    private fun image(root: File) = File(root, "images/player_avatar_orphan.img").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 4, 9, 16)) }
    private fun other(root: File) = File(root, "images/unrelated.img").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(2, 4, 8)) }
    private fun storage(root: File) = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir(): File = root })
    private fun assertNoScratch(root: File) = assertTrue(root.walkTopDown().none { it.name.startsWith(".media-owner-") })
}
