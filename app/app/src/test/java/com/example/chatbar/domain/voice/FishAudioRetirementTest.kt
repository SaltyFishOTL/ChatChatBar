package com.example.chatbar.domain.voice

import com.example.chatbar.data.local.entity.*
import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class FishAudioRetirementTest {
    @Test fun explicitS1IsRetainedBeforeRetirementAndBlockedAfterwards() {
        assertEquals("s1", FishAudioTtsModels.requestModel("s1", LocalDate.of(2026, 12, 31)))
        assertThrows(IllegalArgumentException::class.java) {
            FishAudioTtsModels.requestModel("s1", LocalDate.of(2027, 1, 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            FishAudioTtsModels.requestModel("s1", LocalDate.of(2028, 1, 1))
        }
        for (model in listOf("s3-pro", "s3-pro-free", "drama-3", "s2-pro", "s2.1-pro"))
            assertEquals(model, FishAudioTtsModels.requestModel(model, LocalDate.of(2027, 1, 1)))
    }

    @Test fun retirementAndFreeIntentResolutionNeverRewriteSavedModelOrVoiceHistory() {
        for (savedId in listOf("s1", "s2.1-pro-free")) {
            val settings = AppSettings(fishAudioTtsModelId = savedId)
            val voice = GeneratedVoiceMessage.create(sessionId = "synthetic-session", messageId = "message",
                messageVersionId = "version", anchorId = "anchor", sourceOrder = 1,
                sourceSegmentKind = "DIALOGUE", sourceSpeakerName = "Synthetic", sourceText = "hello",
                taggedText = "hello", characterId = "person", characterName = "Synthetic",
                voice = FishAudioVoiceBinding(referenceId = "voice-reference", title = "Synthetic"),
                fishModelId = savedId, audioPath = "synthetic-existing.mp3", durationMs = 1000, byteLength = 12)
            val original = Json.encodeToString(GeneratedVoiceMessage.serializer(), voice)
            runCatching { FishAudioTtsModels.requestModel(savedId, LocalDate.of(2027, 1, 1)) }
            assertEquals(savedId, settings.fishAudioTtsModelId)
            assertEquals(voice, Json.decodeFromString(GeneratedVoiceMessage.serializer(), original))
            assertEquals(original, Json.encodeToString(GeneratedVoiceMessage.serializer(), voice))
            assertEquals("voice-reference", voice.voice.referenceId)
            assertEquals("synthetic-existing.mp3", voice.audioPath)
        }
    }
}
