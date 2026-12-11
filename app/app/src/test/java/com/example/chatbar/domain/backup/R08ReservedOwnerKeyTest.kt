package com.example.chatbar.domain.backup

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.SaveSlot
import com.example.chatbar.data.local.entity.SaveSlotImageResource
import com.example.chatbar.data.local.entity.TimedEffectState
import com.example.chatbar.data.repository.ChatRepository
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class R08ReservedOwnerKeyTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun imageResourceNamedClockKeyRemainsOrdinaryTimingData() = runTest {
        assertOrdinarySlotReleasesOrphan(slot().copy(
            timedWorldInfo = mapOf("imageResources" to TimedEffectState("imageResources"))
        ))
    }

    @Test
    fun audioResourceNamedClockKeyRemainsOrdinaryTimingData() = runTest {
        assertOrdinarySlotReleasesOrphan(slot().copy(
            timedWorldInfo = mapOf("audioResources" to TimedEffectState("audioResources"))
        ))
    }

    @Test
    fun reservedNameInsideRealRootResourceMapIsAnEntryNotAnotherCollection() = runTest {
        assertOrdinarySlotReleasesOrphan(slot().copy(
            imageResources = mapOf("imageResources" to SaveSlotImageResource("synthetic.bin", "AQIDBA=="))
        ))
    }

    @Test
    fun malformedRealRootResourceRecordStillPreventsDeletion() = runTest {
        val root = temp.newFolder(); val image = image(root)
        val raw = json.parseToJsonElement(json.encodeToString(SaveSlot.serializer(), slot())).jsonObject.toMutableMap().apply {
            this["imageResources"] = buildJsonObject { put("broken", 42) }
        }.let(::JsonObject).toString()
        assertTrue(runCatching { json.decodeFromString(SaveSlot.serializer(), raw) }.isFailure)
        val owner = File(root, "entities/save_slots/slot.json").apply { parentFile!!.mkdirs(); writeText(raw) }
        val ownerBytes = owner.readBytes(); val imageBytes = image.readBytes(); val deleted = mutableListOf<String>()
        runCatching {
            ChatRepository(storage(root)).deleteUnreferencedChatImages(listOf(image.path)) {
                deleted += it; check(File(it).delete())
            }
        }
        assertTrue("True root resource record validation must remain enabled", deleted.isEmpty())
        assertArrayEquals(imageBytes, image.readBytes()); assertArrayEquals(ownerBytes, owner.readBytes())
        assertNoScratch(root)
    }

    private suspend fun assertOrdinarySlotReleasesOrphan(slot: SaveSlot) {
        val root = temp.newFolder(); val image = image(root); val store = storage(root)
        // Persist via the actual serializer/storage and independently cold-read the DTO.
        store.saveEntity("save_slots", slot.id, slot, SaveSlot.serializer())
        val owner = File(root, "entities/save_slots/${slot.id}.json")
        val raw = owner.readBytes()
        assertEquals(slot, storage(root).loadEntity("save_slots", slot.id, SaveSlot.serializer(), requireReadable = true))
        val unrelated = File(image.parentFile, "unrelated.bin").apply { writeBytes(byteArrayOf(2, 4, 8)) }
        val deleted = mutableListOf<String>()
        ChatRepository(store).deleteUnreferencedChatImages(listOf(image.path)) {
            deleted += it; check(File(it).delete())
        }
        assertEquals(listOf(image.canonicalPath), deleted)
        assertFalse(image.exists()); assertArrayEquals(raw, owner.readBytes())
        assertArrayEquals(byteArrayOf(2, 4, 8), unrelated.readBytes())
        assertNoScratch(root)
    }

    private fun slot() = SaveSlot(id = "slot", sessionId = "s", name = "Synthetic normal slot", createdAt = 1)
    private fun image(root: File) = File(root, "images/orphan.bin").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 4, 9, 16)) }
    private fun storage(root: File) = JsonFileStorage(object : ContextWrapper(null) { override fun getFilesDir(): File = root })
    private fun assertNoScratch(root: File) = assertTrue(root.walkTopDown().none { it.name.startsWith(".media-owner-") })
}
