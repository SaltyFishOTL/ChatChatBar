package com.example.chatbar.domain.card

import android.app.Application
import android.content.Context
import com.example.chatbar.ChatBarApp
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.CharacterInfo
import com.example.chatbar.data.local.entity.FishAudioVoiceBinding
import com.example.chatbar.data.repository.CharacterRepository
import com.example.chatbar.data.repository.FormatCardRepository
import com.example.chatbar.data.repository.WorldBookRepository
import com.example.chatbar.domain.rag.RagRepository
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CharacterUnifiedInfoTransferTest {
    @Test fun fileBackedExportImportRetainsBothRepresentationsAndLegacyDefaults() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        // Attach Android storage without starting ChatBar or loading its built-in data.
        val app = ChatBarApp()
        Application::class.java.getDeclaredMethod("attach", Context::class.java).apply {
            isAccessible = true
        }.invoke(app, context)
        val storage = JsonFileStorage(app)
        val characters = CharacterRepository(storage)
        val transfer = CharacterCardTransferService(
            app, characters, WorldBookRepository(storage), FormatCardRepository(storage), RagRepository(storage),
            Json { ignoreUnknownKeys = true; encodeDefaults = true }
        )
        val portrait = File(app.filesDir, "inline-portrait.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val person = CharacterInfo(
            "person", "人物",
            profile = "分项正文",
            unifiedInfo = "合并正文",
            appearanceImage = portrait.absolutePath,
            fishAudioVoice = FishAudioVoiceBinding("voice", "合成测试音色"),
            imagePrompt = "synthetic_tag",
            enabled = false
        )
        val original = CharacterCard.create("合并卡", characters = listOf(person)).copy(mergeCharacterInfo = true)
        characters.save(original)
        val exported = transfer.decode(transfer.exportJson(original.id))
        val restored = transfer.importNew(exported)
        assertTrue(restored.mergeCharacterInfo)
        val restoredPerson = restored.characters.single()
        assertEquals(person, restoredPerson.copy(id = person.id, appearanceImage = person.appearanceImage))
        assertArrayEquals(portrait.readBytes(), File(requireNotNull(restoredPerson.appearanceImage)).readBytes())

        for (version in 3..10) {
            val legacy = transfer.importNew(transfer.decode(
                """{"schemaVersion":$version,"card":{"name":"旧卡$version","characters":[{"name":"旧人物","profile":"旧简介"}]}}"""
            ))
            assertFalse(legacy.mergeCharacterInfo)
            assertEquals("", legacy.characters.single().unifiedInfo)
            assertEquals("旧简介", legacy.characters.single().profile)
            val encoded = transfer.exportJson(legacy.id)
            assertFalse(encoded.contains("\"mergeCharacterInfo\""))
            assertFalse(encoded.contains("\"unifiedInfo\""))
        }
    }
}
