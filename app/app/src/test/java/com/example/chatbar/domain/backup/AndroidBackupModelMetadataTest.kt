package com.example.chatbar.domain.backup

import java.io.File
import java.io.IOException
import java.nio.file.FileSystemException
import java.nio.file.Files
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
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

    @Test fun `legacy restore recognizes canonical platform destinations under an aliased files directory`() {
        val root = directory.newFolder("files")
        val alias = File(directory.root, "alias")
        try {
            Files.createSymbolicLink(alias.toPath(), root.toPath())
        } catch (error: FileSystemException) {
            assumeNoException(error)
        }
        val relative = "entities/model_configs/custom.json"
        assertEquals(relative, AndroidBackupModelMetadata.legacyPath(alias, File(root, relative)))
        assertNull(AndroidBackupModelMetadata.legacyPath(alias, File(directory.root, relative)))
    }

    @Test fun `snapshot stays until every restored file is replaced and synced`() {
        val root = directory.root
        val snapshot = File(root, AndroidBackupModelMetadata.SNAPSHOT_NAME)
        snapshot.writeText("""
            {
                "entities/app_settings.json": {"defaultModelId":"custom","siliconFlowApiKey":"old-key"},
                "entities/model_configs/custom.json": {"id":"custom","llmAccountId":"account","apiKey":"old-model-key"}
            }
        """.trimIndent())
        val settings = File(root, "entities/app_settings.json")
        val model = File(root, "entities/model_configs/custom.json")
        val obstruction = File(model, "child").apply { parentFile!!.mkdirs(); writeText("blocks replacement") }
        assertThrows(IOException::class.java) { AndroidBackupModelMetadata.restoreSnapshot(root) {} }
        assertTrue(snapshot.isFile)
        assertTrue(obstruction.isFile)
        assertFalse(settings.readText().contains("old-key"))

        Files.delete(obstruction.toPath())
        Files.delete(model.toPath())
        val modelDirectory = model.parentFile!!.canonicalFile
        assertThrows(IOException::class.java) {
            AndroidBackupModelMetadata.restoreSnapshot(root) { dir ->
                if (dir == modelDirectory) throw IOException("fixture sync failure")
            }
        }
        assertTrue(snapshot.isFile)

        AndroidBackupModelMetadata.restoreSnapshot(root) {}
        assertFalse(snapshot.exists())
        assertEquals("""{"id":"custom","llmAccountId":"account","apiKey":""}""", model.readText())
        assertEquals("""{"defaultModelId":"custom","siliconFlowApiKey":""}""", settings.readText())
    }
}
