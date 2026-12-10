package com.example.chatbar.domain.backup

import android.app.Application
import android.content.ContextWrapper
import com.example.chatbar.domain.image.*
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Real export projection validator and incoming validator, using synthetic private roots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupStudioProjectionAdmissionTest {
    @get:Rule val temporary = TemporaryFolder()

    private val extension = buildJsonObject {
        put("importedCharacterCardId", "c".repeat(32769))
        put("aiDesignModelId", "m".repeat(32769))
        put("followDefaultNovelAiImageModel", true)
    }
    private fun draft() = backupJson.encodeToJsonElement(NovelAiStudioDraft(
        stylePrompt = "synthetic style", basePrompt = "synthetic base", negativePrompt = "synthetic negative",
        followDefaultNovelAiImageModel = true, updatedAt = 1)).jsonObject

    @Test fun currentDraftUnknownValuesSurviveExportAdmissionAndIncomingValidation() {
        val copied = exportAndValidate("novelai_studio_draft", JsonObject(draft() + ("future" to extension)))
        assertEquals(extension, copied["future"])
        assertEquals(JsonPrimitive(false), copied["followDefaultNovelAiImageModel"])
    }

    @Test fun undoUnknownValuesSurviveExportAdmissionAndIncomingValidation() {
        val raw = buildJsonObject {
            put("draft", JsonObject(draft() + ("future" to extension)))
            for ((key, value) in extension) put(key, value)
        }
        val copied = exportAndValidate("novelai_studio_history_undo", raw)
        for ((key, value) in extension) assertEquals(value, copied[key])
        val restored = copied["draft"]!!.jsonObject
        assertEquals(extension, restored["future"])
        assertEquals(JsonPrimitive(false), restored["followDefaultNovelAiImageModel"])
    }

    @Test fun guidanceUnknownValuesSurviveExportAdmissionAndIncomingValidation() {
        val raw = backupJson.encodeToJsonElement(NovelAiGuidanceEditorCheckpoint()).jsonObject
        val copied = exportAndValidate("novelai_studio_guidance_checkpoint", JsonObject(raw + extension + ("future" to extension)))
        for ((key, value) in extension) assertEquals(value, copied[key])
        assertEquals(extension, copied["future"])
        assertEquals(raw["guidance"], copied["guidance"])
    }

    @Test fun unknownArraysAndLiteralDottedKeysSurviveBothValidationEntrypoints() {
        val list = JsonArray(listOf(extension, buildJsonObject { put("nested", extension) }))
        val literal = JsonPrimitive("d".repeat(32769))
        val raw = JsonObject(draft() + ("future" to list) + ("draft.aiDesignModelId" to literal))
        val copied = exportAndValidate("novelai_studio_draft", raw)
        assertEquals(list, copied["future"])
        assertEquals(literal, copied["draft.aiDesignModelId"])
    }

    @Test fun designCurrentUnknownValuesSurviveBothValidationEntrypoints() {
        val known = backupJson.encodeToJsonElement(NovelAiDesignCurrentState()).jsonObject
        val raw = JsonObject(known + extension + ("future" to extension))
        assertEquals(raw, exportAndValidate("novelai_design_current", raw))
    }

    @Test fun designConversationUnknownValuesSurviveBothValidationEntrypoints() {
        val known = backupJson.encodeToJsonElement(NovelAiDesignConversation(
            id = "design-1", title = "Synthetic design", createdAt = 1, updatedAt = 1)).jsonObject
        val raw = JsonObject(known + extension + ("future" to extension))
        assertEquals(raw, exportAndValidate("novelai_design_conversations", raw))
    }

    private fun exportAndValidate(name: String, raw: JsonObject): JsonObject = runBlocking {
        val root = temporary.newFolder()
        val noBackup = temporary.newFolder()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = noBackup
        }
        val relative = if (name == "novelai_design_conversations") "entities/$name/design-1.json" else "entities/$name.json"
        val source = File(root, relative).also { it.parentFile!!.mkdirs(); it.writeText(raw.toString()) }
        val before = source.readBytes()
        val plan = BackupExportCatalog.read(root) {}.plan(AppBackupSelection(studioSettings = true))
        BackupEntityValidator.validateTree(context, root, exportSelectionOnly = true, selection = plan) {}
        val archive = BackupArchive({}, { _, _, _ -> }, { File(it).inputStream() })
        val file = temporary.newFile()
        val summary = file.outputStream().use { archive.create(root, temporary.newFolder(), it, null,
            10, "synthetic", BackupPreferences(), plan) }
        val packed = file.readBytes()
        val stage = temporary.newFolder()
        val read = file.inputStream().use { archive.extract(it, null, stage, temporary.newFolder(), 10) }
        assertEquals(summary, read)
        val extracted = File(stage, "files")
        BackupEntityValidator.validateTree(context, extracted) {}
        assertArrayEquals(before, source.readBytes())
        assertArrayEquals(packed, file.readBytes())
        assertTrue(noBackup.walkTopDown().none { it.isFile })
        backupJson.parseToJsonElement(File(extracted, relative).readText()).jsonObject
    }
}
