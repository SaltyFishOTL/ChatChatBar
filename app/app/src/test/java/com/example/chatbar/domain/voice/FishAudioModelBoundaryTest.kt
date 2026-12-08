package com.example.chatbar.domain.voice

import com.example.chatbar.data.local.entity.AppSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class FishAudioModelBoundaryTest {
    @Test fun newAndMissingSettingsChooseConfirmedFreeTier() {
        assertEquals("s3-pro-free", AppSettings().fishAudioTtsModelId)
        assertEquals("s3-pro-free", Json.decodeFromString(AppSettings.serializer(), "{}").fishAudioTtsModelId)
        assertTrue("s3-pro-free" in FishAudioTtsModels.supported)
    }

    @Test fun legacyFreeIntentUsesConfirmedFreeHeaderWithoutRewritingSavedSettings() {
        val original = Json.decodeFromString(AppSettings.serializer(), """{"fishAudioTtsModelId":"s2.1-pro-free"}""")
        val selected = VoiceGenerationPolicy.resolveFishModelId(original.fishAudioTtsModelId)
        assertEquals("s3-pro-free", selected)
        assertEquals("s3-pro-free", request(original.fishAudioTtsModelId).header("model"))
        assertEquals("s2.1-pro-free", original.fishAudioTtsModelId)
        assertEquals(original, Json.decodeFromString(AppSettings.serializer(), Json.encodeToString(AppSettings.serializer(), original)))
    }

    @Test fun explicitKnownPaidSelectionsAreNeverReplacedByFreeOrAnotherPaidModel() {
        for (model in listOf("s2-pro", "s2.1-pro", "s3-pro", "drama-3")) {
            assertEquals(model, VoiceGenerationPolicy.resolveFishModelId(model))
            assertEquals(model, request(model).header("model"))
        }
    }

    @Test fun unknownOrBlankConfigurationIsRejectedByChatResolution() {
        for (id in listOf("", " ", "unknown", "S3-PRO-FREE", "s3-pro-free ")) {
            assertThrows(IllegalArgumentException::class.java) { VoiceGenerationPolicy.resolveFishModelId(id) }
        }
    }

    @Test fun directPreviewOrChatRequestCannotSendUnknownHeaderToPaidServerFallback() {
        for (id in listOf("", " ", "unknown", "S3-PRO-FREE", "s3-pro-free ")) {
            assertThrows(IllegalArgumentException::class.java) { request(id) }
        }
    }

    @Test fun freeAndPaidPayloadsRetainNormalLatencyVoiceTextAndFormat() {
        for (id in listOf("s3-pro-free", "s3-pro", "s2.1-pro-free", "drama-3")) {
            val r = request(id)
            val buffer = Buffer(); r.body!!.writeTo(buffer)
            val payload = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            assertEquals("normal", payload["latency"]!!.jsonPrimitive.content)
            assertEquals("synthetic-voice", payload["reference_id"]!!.jsonPrimitive.content)
            assertEquals("[happy]hello", payload["text"]!!.jsonPrimitive.content)
            assertEquals("mp3", payload["format"]!!.jsonPrimitive.content)
            assertEquals("64", payload["mp3_bitrate"]!!.jsonPrimitive.content)
        }
    }

    @Test fun rateLimitRetriesKeepExactlyTheSameFreeRequestAndNeverPickPaidFallback() = runBlocking {
        val r = request("s3-pro-free")
        val attempts = mutableListOf<String?>()
        val error = runCatching {
            retryRejectedVoiceTts(onRetry = { _, _, _ -> }) {
                attempts += r.header("model")
                throw FishAudioApiException(429, "synthetic rejection", retryAfterMillis = 0)
            }
        }.exceptionOrNull()
        assertTrue(error is FishAudioApiException)
        assertEquals(listOf("s3-pro-free", "s3-pro-free", "s3-pro-free"), attempts)
    }

    @Test fun modelAlignmentKeepsSupportedTagProtocols() {
        for (id in listOf("s3-pro-free", "s3-pro", "drama-3"))
            assertEquals(FishAudioMarkerMode.SQUARE, FishAudioTagPolicy.markerMode(id))
        assertEquals(FishAudioMarkerMode.PARENTHESIS, FishAudioTagPolicy.markerMode("s1"))
    }

    private fun request(model: String) = FishAudioRequestFactory.tts("https://api.fish.audio",
        "synthetic-not-a-real-key", model, "synthetic-voice", "[happy]hello")
}
