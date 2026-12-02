package com.example.chatbar.domain.backup

import java.io.File
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AndroidBackupModelMetadataTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun `platform backup preserves settings, IDs and bindings while redacting legacy keys`() {
        val root = directory.root
        val settingsPath = "entities/app_settings.json"
        val modelPath = "entities/model_configs/text.json"
        val legacyPath = "entities/retrieval_model_config/default.json"
        fun write(relative: String, json: String) {
            File(root, relative).apply { parentFile!!.mkdirs(); writeText(json) }
        }
        write(settingsPath, """{"defaultModelId":"text","siliconFlowApiKey":"legacy-default","futureSetting":42}""")
        write(modelPath, """{"id":"text","llmAccountId":"account-id","visionModelId":"vision","apiKey":"legacy-model"}""")
        write(legacyPath, """{"id":"old","apiKey":"legacy-retrieval"}""")
        write("entities/.app-settings-staging/interrupted.json", """{"siliconFlowApiKey":"pending"}""")
        val records = AndroidBackupModelMetadata.capture(root)
        assertEquals(setOf(settingsPath, modelPath, legacyPath), records.keys)
        assertEquals("text", records.getValue(settingsPath)["defaultModelId"]?.jsonPrimitive?.content)
        assertEquals("42", records.getValue(settingsPath)["futureSetting"]?.jsonPrimitive?.content)
        assertEquals("account-id", records.getValue(modelPath)["llmAccountId"]?.jsonPrimitive?.content)
        assertEquals("vision", records.getValue(modelPath)["visionModelId"]?.jsonPrimitive?.content)
        assertFalse(records.toString().contains("legacy-"))
        assertTrue(File(root, modelPath).readText().contains("legacy-model"))
        assertFalse(AndroidBackupModelMetadata.contains("entities/model_configs/../app_settings.json"))
    }
}
