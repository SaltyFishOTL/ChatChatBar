package com.example.chatbar.domain.backup

import com.example.chatbar.data.local.entity.*
import com.example.chatbar.domain.image.*
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Actual selected export, archive and extraction; only synthetic persisted records. */
class BackupStudioProjectionTest {
    @get:Rule val temporary = TemporaryFolder(File(System.getProperty("java.io.tmpdir")).canonicalFile)

    private val future = buildJsonObject {
        put("importedCharacterCardId", "authored-future-card")
        put("followDefaultNovelAiImageModel", true)
        put("aiDesignModelId", JsonNull)
        put("text", "  authored extension\nkeep this value  ")
    }

    @Test fun unknownNestedDraftFieldsSurviveTheActualArchive() {
        val root = fixture()
        val value = draftJson() + ("future" to future)
        write(root, "entities/novelai_studio_draft.json", JsonObject(value).toString())
        val out = roundTrip(root, AppBackupSelection(studioSettings = true))
        assertEquals("unknown draft subtree must remain authored", future, json(out, "novelai_studio_draft")["future"])
    }

    @Test fun unknownFieldsInsideUndoDraftSurviveTheActualArchive() {
        val root = fixture()
        val raw = buildJsonObject { put("draft", JsonObject(draftJson() + ("future" to future))) }
        write(root, "entities/novelai_studio_history_undo.json", raw.toString())
        val out = roundTrip(root, AppBackupSelection(studioSettings = true))
        assertEquals("unknown undo-draft subtree must remain authored", future,
            json(out, "novelai_studio_history_undo")["draft"]!!.jsonObject["future"])
    }

    @Test fun unknownUndoRootFieldsDoNotBecomeDraftSettings() {
        val root = fixture()
        val undo = backupJson.encodeToJsonElement(NovelAiStudioUndoDraft(draft())).jsonObject
        write(root, "entities/novelai_studio_history_undo.json", JsonObject(undo + future).toString())
        val out = roundTrip(root, AppBackupSelection(studioSettings = true))
        val copied = json(out, "novelai_studio_history_undo")
        for ((field, value) in future) assertEquals("unknown undo root:$field", value, copied[field])
    }

    @Test fun guidanceCheckpointDoesNotAcquireDraftSettingRoles() {
        val root = fixture()
        val checkpoint = backupJson.encodeToJsonElement(NovelAiGuidanceEditorCheckpoint()).jsonObject
        write(root, "entities/novelai_studio_guidance_checkpoint.json", JsonObject(checkpoint + future + ("future" to future)).toString())
        val out = roundTrip(root, AppBackupSelection(studioSettings = true))
        val copied = json(out, "novelai_studio_guidance_checkpoint")
        for ((field, value) in future) assertEquals("checkpoint has no draft role:$field", value, copied[field])
        assertEquals(future, copied["future"])
        assertEquals(checkpoint["guidance"], copied["guidance"])
    }

    @Test fun knownDraftOmittedCardAndGlobalModelHaveTheExistingProjection() = known(false, false)
    @Test fun knownDraftSelectedCardAndGlobalModelKeepTheirBinding() = known(false, true)
    @Test fun knownUndoOmittedCardAndGlobalModelHaveTheExistingProjection() = known(true, false)
    @Test fun knownUndoSelectedCardAndGlobalModelKeepTheirBinding() = known(true, true)

    @Test fun knownDraftDesignModelFallbackStillFollowsTheSelectedGlobalOption() = knownFallback(false)
    @Test fun knownUndoDesignModelFallbackStillFollowsTheSelectedGlobalOption() = knownFallback(true)

    private fun knownFallback(undo: Boolean) {
        for (includeGlobal in listOf(false, true)) {
            val root = fixture()
            val name = if (undo) "novelai_studio_history_undo" else "novelai_studio_draft"
            val original = draft().copy(aiDesignModelId = null)
            write(root, "entities/$name.json", if (undo) backupJson.encodeToString(NovelAiStudioUndoDraft(original))
                else backupJson.encodeToString(original))
            val out = roundTrip(root, AppBackupSelection(studioSettings = true,
                globalOptions = if (includeGlobal) setOf("defaultModelId") else emptySet()))
            val stored = json(out, name)
            val copied = backupJson.decodeFromJsonElement<NovelAiStudioDraft>(if (undo) stored.getValue("draft") else stored)
            assertEquals(original.copy(importedCharacterCardId = null, followDefaultNovelAiImageModel = false,
                aiDesignModelId = if (includeGlobal) null else "default-chat"), copied)
            assertTrue(File(out, "entities/model_configs/default-chat.json").isFile)
        }
    }

    private fun known(undo: Boolean, include: Boolean) {
        val root = fixture()
        val name = if (undo) "novelai_studio_history_undo" else "novelai_studio_draft"
        val original = draft()
        write(root, "entities/$name.json", if (undo) backupJson.encodeToString(NovelAiStudioUndoDraft(original))
            else backupJson.encodeToString(original))
        val selection = AppBackupSelection(studioSettings = true,
            globalOptions = if (include) setOf("novelAiImageModel") else emptySet(),
            characterIds = if (include) setOf("card") else emptySet())
        val out = roundTrip(root, selection)
        val stored = json(out, name)
        val copied = backupJson.decodeFromJsonElement<NovelAiStudioDraft>(if (undo) stored.getValue("draft") else stored)
        assertEquals(if (include) "card" else null, copied.importedCharacterCardId)
        assertEquals(include, copied.followDefaultNovelAiImageModel)
        assertEquals("explicit-design", copied.aiDesignModelId)
        assertEquals(original.stylePrompt, copied.stylePrompt)
        assertEquals(original.basePrompt, copied.basePrompt)
        assertEquals(original.negativePrompt, copied.negativePrompt)
        assertEquals(original.v45Settings, copied.v45Settings)
        assertEquals(original.updatedAt, copied.updatedAt)
        assertTrue(File(out, "entities/model_configs/explicit-design.json").isFile)
        assertEquals(include, File(out, "entities/character_cards/card.json").isFile)
    }

    @Test fun selectingOnlyUnrelatedSettingsDoesNotExportTheStudioRecord() {
        val root = fixture()
        write(root, "entities/novelai_studio_draft.json", JsonObject(draftJson() + ("future" to future)).toString())
        val out = roundTrip(root, AppBackupSelection(globalOptions = setOf("themeMode")))
        assertFalse(File(out, "entities/novelai_studio_draft.json").exists())
        assertFalse(File(out, "entities/model_configs/explicit-design.json").exists())
    }

    @Test fun literalDottedNamesRemainOpaqueWhileTheKnownUndoDraftProjects() {
        val root = fixture()
        val literal = buildJsonObject { put("draft.importedCharacterCardId", "authored-dot-key"); put("draft.followDefaultNovelAiImageModel", true) }
        val undo = backupJson.encodeToJsonElement(NovelAiStudioUndoDraft(draft())).jsonObject
        write(root, "entities/novelai_studio_history_undo.json", JsonObject(undo + literal).toString())
        val out = roundTrip(root, AppBackupSelection(studioSettings = true))
        val copied = json(out, "novelai_studio_history_undo")
        for ((key, value) in literal) assertEquals(value, copied[key])
        assertEquals(JsonNull, copied["draft"]!!.jsonObject["importedCharacterCardId"])
        assertEquals(JsonPrimitive(false), copied["draft"]!!.jsonObject["followDefaultNovelAiImageModel"])
    }

    @Test fun longUnknownImportedCardNameDoesNotBecomeABoundedSetting() = longUnknown("importedCharacterCardId")
    @Test fun longUnknownDesignModelNameDoesNotBecomeABoundedSetting() = longUnknown("aiDesignModelId")
    @Test fun sameLengthUnrelatedUnknownTextHasTheNormalStreamingBehavior() = longUnknown("note")

    private fun longUnknown(field: String) {
        val extension = buildJsonObject { put(field, "x".repeat(32769)) }
        for (location in 0..3) {
            val root = fixture()
            val name = when (location) {
                0 -> "novelai_studio_draft"
                1, 2 -> "novelai_studio_history_undo"
                else -> "novelai_studio_guidance_checkpoint"
            }
            val raw = when (location) {
                0 -> JsonObject(draftJson() + ("future" to extension))
                1 -> buildJsonObject { put("draft", JsonObject(draftJson() + ("future" to extension))) }
                2 -> JsonObject(backupJson.encodeToJsonElement(NovelAiStudioUndoDraft(draft())).jsonObject + extension)
                else -> JsonObject(backupJson.encodeToJsonElement(NovelAiGuidanceEditorCheckpoint()).jsonObject + ("future" to extension))
            }
            write(root, "entities/$name.json", raw.toString())
            val out = roundTrip(root, AppBackupSelection(studioSettings = true))
            val stored = json(out, name)
            val restored = when (location) {
                1 -> stored["draft"]!!.jsonObject["future"]!!.jsonObject
                2 -> buildJsonObject { put(field, stored.getValue(field)) }
                else -> stored["future"]!!.jsonObject
            }
            assertEquals(extension, restored)
        }
    }

    @Test fun declaredSettingStringsKeepTheirExistingCaptureBound() {
        for (undo in listOf(false, true)) for (field in listOf("importedCharacterCardId", "aiDesignModelId")) {
            val root = fixture()
            val draft = JsonObject(draftJson() + (field to JsonPrimitive("x".repeat(32769))))
            val name = if (undo) "novelai_studio_history_undo" else "novelai_studio_draft"
            val raw = if (undo) buildJsonObject { put("draft", draft) } else draft
            val file = write(root, "entities/$name.json", raw.toString())
            val before = file.readBytes()
            val rejected = assertThrows(IllegalStateException::class.java) { BackupExportCatalog.read(root) {} }
            assertTrue(rejected.cause is IllegalArgumentException)
            assertArrayEquals(before, file.readBytes())
        }
    }

    @Test fun designCurrentLongSettingNamesRemainOpaque() = designUnknown(false, true)
    @Test fun designConversationLongSettingNamesRemainOpaque() = designUnknown(true, true)
    @Test fun designCurrentSameLengthUnrelatedTextStillExports() = designUnknown(false, false)
    @Test fun designConversationSameLengthUnrelatedTextStillExports() = designUnknown(true, false)

    private fun designUnknown(conversation: Boolean, settingNames: Boolean) {
        val root = fixture()
        val extension = buildJsonObject {
            if (settingNames) {
                put("aiDesignModelId", "m".repeat(32769))
                put("importedCharacterCardId", "c".repeat(32769))
            } else put("note", "n".repeat(32769))
        }
        val name = if (conversation) "novelai_design_conversations" else "novelai_design_current"
        val value = if (conversation) backupJson.encodeToJsonElement(NovelAiDesignConversation(
            id = "design-1", title = "Synthetic design", createdAt = 1, updatedAt = 1)).jsonObject
        else backupJson.encodeToJsonElement(NovelAiDesignCurrentState("design-1")).jsonObject
        val original = JsonObject(value + extension + ("future" to extension))
        write(root, entityRelative(name), original.toString())
        val out = roundTrip(root, AppBackupSelection(studioSettings = true))
        assertEquals(original, json(out, name))
    }

    @Test fun unselectedWorkspaceLongValuesDoNotBlockUnrelatedSettingsExport() {
        val names = listOf("novelai_studio_draft", "novelai_studio_history_undo", "novelai_studio_guidance_checkpoint",
            "novelai_design_current", "novelai_design_conversations")
        for (name in names) {
            val root = fixture()
            val original = buildJsonObject {
                if (name == "novelai_design_conversations") put("id", "design-1")
                put("future", buildJsonObject { put("aiDesignModelId", "x".repeat(32769)) })
            }
            write(root, entityRelative(name), original.toString())
            val out = roundTrip(root, AppBackupSelection(globalOptions = setOf("themeMode")))
            assertFalse(File(out, entityRelative(name)).exists())
            assertTrue(File(out, "entities/app_settings.json").isFile)
        }
    }

    @Test fun cancellationWhileStreamingUnknownSettingValuePropagatesWithoutEditingSource() {
        val root = temporary.newFolder()
        val raw = buildJsonObject { put("future", buildJsonObject { put("aiDesignModelId", "x".repeat(32769)) }) }
        val source = write(root, "entities/novelai_studio_draft.json", raw.toString())
        val before = source.readBytes()
        val cancellation = java.util.concurrent.CancellationException("synthetic cancellation")
        var checks = 0
        val thrown = assertThrows(java.util.concurrent.CancellationException::class.java) {
            BackupExportCatalog.read(root) { if (++checks == 2) throw cancellation }
        }
        assertSame(cancellation, thrown)
        assertEquals(2, checks)
        assertArrayEquals(before, source.readBytes())
    }

    private fun draft() = NovelAiStudioDraft(stylePrompt = "synthetic style", basePrompt = "synthetic base",
        negativePrompt = "synthetic negative", importedCharacterCardId = "card", aiDesignModelId = "explicit-design",
        followDefaultNovelAiImageModel = true, updatedAt = 1)
    private fun draftJson() = backupJson.encodeToJsonElement(draft()).jsonObject
    private fun fixture(): File {
        val root = temporary.newFolder()
        write(root, "entities/app_settings.json", backupJson.encodeToString(AppSettings(defaultModelId = "default-chat")))
        for (id in listOf("default-chat", "explicit-design")) write(root, "entities/model_configs/$id.json",
            backupJson.encodeToString(ModelConfig(id, "Synthetic $id", "https://synthetic.invalid/v1", "", "synthetic", createdAt = 1)))
        write(root, "entities/character_cards/card.json", backupJson.encodeToString(CharacterCard("card", "Synthetic card", createdAt = 1, updatedAt = 1)))
        return root
    }
    private fun roundTrip(root: File, selection: AppBackupSelection): File {
        val before = snapshot(root)
        val archive = BackupArchive({}, { _, _, _ -> }, { File(it).inputStream() })
        val file = temporary.newFile()
        val summary = file.outputStream().use { archive.create(root, temporary.newFolder(), it, null, 10, "synthetic",
            BackupPreferences(), BackupExportCatalog.read(root) {}.plan(selection)) }
        val packed = file.readBytes()
        val stage = temporary.newFolder()
        val read = file.inputStream().use { archive.extract(it, null, stage, temporary.newFolder(), 10) }
        assertEquals(summary, read)
        assertEquals(2, read.formatVersion)
        assertEquals("export must not change source records", before, snapshot(root))
        assertArrayEquals("extraction must not edit the input package", packed, file.readBytes())
        return File(stage, "files")
    }
    private fun entityRelative(name: String) = if (name == "novelai_design_conversations")
        "entities/$name/design-1.json" else "entities/$name.json"
    private fun json(root: File, name: String) = backupJson.parseToJsonElement(File(root, entityRelative(name)).readText()).jsonObject
    private fun snapshot(root: File) = root.walkTopDown().filter(File::isFile).associate { it.relativeTo(root).invariantSeparatorsPath to it.readBytes().toList() }
    private fun write(root: File, name: String, text: String) = File(root, name).also { it.parentFile!!.mkdirs(); it.writeText(text) }
}
