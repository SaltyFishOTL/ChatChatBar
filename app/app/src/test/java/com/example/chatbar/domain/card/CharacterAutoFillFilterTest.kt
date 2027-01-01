package com.example.chatbar.domain.card

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.data.local.entity.CharacterCard
import com.example.chatbar.data.local.entity.ModelConfig
import com.example.chatbar.data.repository.ModelRepository
import com.example.chatbar.data.repository.SettingsRepository
import com.example.chatbar.domain.chat.AiStreamProgress
import com.example.chatbar.domain.chat.ModelResponseTruncatedException
import com.example.chatbar.domain.chat.StreamingChatService
import com.example.chatbar.domain.chat.TaskResponseServer
import com.example.chatbar.domain.model.EffectiveModelResolver
import com.example.chatbar.domain.model.PresetModelCatalogService
import com.example.chatbar.domain.prompt.AiTaskFailureKind
import com.example.chatbar.domain.prompt.AiTaskRefusalException
import com.example.chatbar.utils.DebugLogManager
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CharacterAutoFillFilterTest {
    @get:Rule val temp = TemporaryFolder()
    private val progress = AiStreamProgress()
    private val card = CharacterCard.create("Existing")
    private val valid = """{"name":"New","greeting":"Hello","characters":[{"name":"Ada","profile":"Pilot"}]}"""
    private var checkpoint = CharacterAutoFillGenerationCheckpoint()
    private var preview = ""

    private suspend fun fill(
        text: String,
        finish: String = "content_filter",
        refusal: Boolean = false,
        repair: Boolean = false,
        experimental: Boolean = false
    ): CharacterAutoFillDraft {
        val context = object : ContextWrapper(null) {
            override fun getFilesDir(): File = temp.root
        }
        val storage = JsonFileStorage(context)
        val resolver = EffectiveModelResolver(
            ModelRepository(storage), SettingsRepository(storage), PresetModelCatalogService(context, storage.json)
        )
        val service = CharacterAutoFillService(resolver, StreamingChatService({ experimental }, { true }))
        val terminal = if (refusal) """{"refusal":"blocked"}""" else "{}"
        val frames = listOf(
            """{"choices":[{"delta":{"content":${JsonPrimitive(text)}}}]}""",
            """{"choices":[{"delta":$terminal,"finish_reason":"$finish"}]}""",
            "[DONE]"
        ).joinToString("") { "data: $it\n\n" }
        return TaskResponseServer(frames, "text/event-stream").use { server ->
            val model = ModelConfig(id = "fixture", displayName = "fixture", modelName = "fixture",
                baseUrl = server.baseUrl, apiKey = "fixture-key", createdAt = 0)
            withContext(progress) {
                withTimeout(5_000) {
                    service.generateStreaming(
                        "fixture", card, model,
                        resumeFrom = if (repair) CharacterAutoFillGenerationCheckpoint(rawFinalText = "invalid") else null,
                        onCheckpoint = { checkpoint = it },
                        onRawText = { preview = it }
                    )
                }
            }
        }
    }

    @Test fun completeFilteredOutputBecomesManualCandidateWithoutRepair() = runBlocking {
        val draft = fill(valid)
        assertEquals("Hello", draft.greeting)
        assertEquals("Ada", draft.characters.single().name)
        assertEquals("Existing", CharacterAutoFillService.mergeInto(card, draft).name)
        assertEquals(valid, preview)
        assertTrue(checkpoint.rawFinalText.isEmpty())
        val request = progress.snapshots.value.single()
        assertFalse(request.active)
        val log = DebugLogManager.logs.value.single { it.id == request.requestId }
        assertEquals("content_filter", log.finishReason)
        assertNull(log.error)
    }

    @Test fun completeFencedRepairIsAcceptedInExperimentalMode() = runBlocking {
        val result = fill("```json\n$valid\n```", repair = true, experimental = true)
        assertEquals("Hello", result.greeting)
        val id = progress.snapshots.value.single().requestId
        assertEquals("REPAIR", DebugLogManager.logs.value.single { it.id == id }.taskStage)
    }

    @Test fun missingOuterDelimitersAndEmptyOrInvalidDraftsRemainFiltered() = runBlocking {
        for (text in listOf(valid.dropLast(1), valid.dropLast(2), """{"name":"Ada""",
            "{}", """{"greeting":"  "}""", """{"name":"Ada","characters":42}""", "[$valid]", "")) {
            val error = runCatching { fill(text) }.exceptionOrNull()
            assertEquals(AiTaskFailureKind.CONTENT_FILTER, (error as? AiTaskRefusalException)?.kind)
            assertTrue(checkpoint.rawFinalText.isEmpty())
        }
    }

    @Test fun explicitRefusalAndLengthStillFailEvenWithCompleteText() = runBlocking {
        assertTrue(runCatching { fill(valid, refusal = true) }.exceptionOrNull() is AiTaskRefusalException)
        assertTrue(runCatching { fill(valid, finish = "length") }.exceptionOrNull() is ModelResponseTruncatedException)
        assertTrue(checkpoint.rawFinalText.isEmpty())
    }

    @Test fun normalCompletionStillCheckpointsAndUsesExistingParser() = runBlocking {
        val text = "result: $valid"
        assertEquals("Hello", fill(text, finish = "stop").greeting)
        assertEquals(text, checkpoint.rawFinalText)
    }
}
