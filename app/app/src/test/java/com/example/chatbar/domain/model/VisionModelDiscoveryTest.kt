package com.example.chatbar.domain.model

import com.example.chatbar.data.local.entity.ModelConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.Json
import org.junit.Test

class VisionModelDiscoveryTest {
    @Test
    fun preservesLegacyModelIdsWhileReadingExplicitImageCapabilities() {
        val response = """{"data":[
            {"id":"Flash","input_modalities":["text","image"]},
            {"id":"pro","input_modalities":["text"]},
            {"id":"unknown"},
            {"id":"unknown","input_modalities":["text"]},
            {"id":"partial","input_modalities":["text",12]},
            {"id":"empty","input_modalities":[]},
            {"id":"Flash"},
            {"id":""}
        ]}"""
        assertEquals(listOf("empty", "Flash", "partial", "pro", "unknown"), parseModelIds(response))
        assertEquals(
            mapOf(
                "empty" to ModelImageInput.UNKNOWN,
                "Flash" to ModelImageInput.SUPPORTED,
                "partial" to ModelImageInput.UNKNOWN,
                "pro" to ModelImageInput.NOT_SUPPORTED,
                "unknown" to ModelImageInput.NOT_SUPPORTED
            ),
            parseDiscoveredModels(response).associate { it.id to it.imageInput }
        )
    }

    @Test
    fun onlySuggestsTheOfficialOpenAiCompatibleDeepSeekModel() {
        for (url in listOf("https://api.deepseek.com", "https://API.DEEPSEEK.COM:443/v1/")) {
            assertEquals("deepseek-flash", officialVisionModelSuggestion(url))
        }
        for (url in listOf(
            "http://api.deepseek.com", "https://api.deepseek.com:8443",
            "https://api.deepseek.com.example.test", "https://api.deepseek.com/anthropic",
            "https://api.deepseek.com/?key=no", "https://secret@api.deepseek.com"
        )) assertNull(url, officialVisionModelSuggestion(url))
        assertEquals("http://[::1]:18080/v1", visionProviderLabel("http://[::1]:18080/v1"))
    }

    @Test
    fun visualModelCanLeaveTheChatListAfterBeingShownAndReopened() {
        val hidden = ModelConfig.create("Vision", "https://api.example.test/v1", "", "flash", isMultimodal = true)
            .copy(selectableForChat = false, requiresExplicitApiKey = true)
        assertTrue(hidden.hasChatVisibilityControl())
        val visible = hidden.copy(selectableForChat = true)
        val reopened = Json.decodeFromString<ModelConfig>(Json.encodeToString(visible))
        assertTrue(reopened.selectableForChat)
        assertTrue(reopened.hasChatVisibilityControl())
        assertEquals(hidden, reopened.copy(selectableForChat = false))
    }
}
