package com.example.chatbar.domain.voice

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FishAudioTtsSendGuardTest {
    @Test fun everyRetryableRejectionMustRevalidateS1AfterTheWait() = runBlocking {
        val attempts = mutableListOf<Int>()
        val stopped = mutableListOf<Boolean>()
        for (status in listOf(408, 425, 429, 500, 503)) {
            var day = LocalDate.of(2026, 12, 31)
            val model = FishAudioTtsModels.requestModel("s1", day)
            var count = 0
            val failure = runCatching {
                retryRejectedVoiceTts(onRetry = { _, _, _ -> day = LocalDate.of(2027, 1, 1) },
                    beforeRequest = { FishAudioTtsModels.requestModel(model, day) }) {
                    count++
                    throw FishAudioApiException(status, "synthetic", retryAfterMillis = 0)
                }
            }.exceptionOrNull()
            attempts += count
            stopped += failure is IllegalArgumentException
        }
        assertEquals(listOf(1, 1, 1, 1, 1), attempts)
        assertTrue(stopped.all { it })
    }

    @Test fun freeAndExplicitPaidS3RemainOnTheirOwnModelAcrossTheSameBoundary() = runBlocking {
        for (model in listOf("s3-pro-free", "s3-pro")) {
            var day = LocalDate.of(2026, 12, 31)
            val sent = mutableListOf<String>()
            val failure = runCatching {
                retryRejectedVoiceTts(onRetry = { _, _, _ -> day = LocalDate.of(2027, 1, 1) },
                    beforeRequest = { FishAudioTtsModels.requestModel(model, day) }) {
                    sent += model
                    throw FishAudioApiException(429, "synthetic", retryAfterMillis = 0)
                }
            }.exceptionOrNull()
            assertEquals(listOf(model, model, model), sent)
            assertTrue(failure is FishAudioApiException)
        }
    }
}
