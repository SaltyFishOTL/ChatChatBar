package com.example.chatbar.data.repository

import android.content.ContextWrapper
import com.example.chatbar.data.local.JsonFileStorage
import com.example.chatbar.domain.image.DesignedCharacterCenter
import com.example.chatbar.domain.image.NovelAiCharacterCaption
import com.example.chatbar.domain.image.NovelAiCharacterPromptDraft
import com.example.chatbar.domain.image.NovelAiImageStorage
import com.example.chatbar.domain.image.NovelAiPromptPlan
import com.example.chatbar.domain.image.NovelAiGenerationHistoryEntry
import com.example.chatbar.domain.image.NovelAiGenerationHistoryImage
import com.example.chatbar.domain.image.NovelAiGenerationRecipe
import com.example.chatbar.domain.image.NovelAiHistoryImageSelection
import com.example.chatbar.domain.image.toRecipe
import com.example.chatbar.domain.image.applyImportedMetadata
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NovelAiStudioRepositoryTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test fun managedTransparentImportPersistsLogicalPromptAndUndoWithoutChangingRawMetadata() = runTest {
        val files = temp.newFolder()
        val repo = repository(files)
        val original = repo.loadDraft()
        repo.saveUndoDraft(original)
        val metadata = com.example.chatbar.domain.image.NovelAiStudioPngMetadata(
            "/synthetic.png", "scene, transparent background",
            settings = com.example.chatbar.domain.image.NovelAiImportedGenerationSettings(
                model = com.example.chatbar.domain.image.NovelAiImageModel.V5_FULL, transparentBackground = true),
            width = 1024, height = 1024)
        val imported = repo.updateDraft { it.applyImportedMetadata(metadata,
            com.example.chatbar.domain.image.NovelAiStudioMetadataSelection(
                transparentSuffix = com.example.chatbar.domain.image.NovelAiTransparentSuffixImport.MANAGE_WITH_SWITCH)) }
        val entry = NovelAiGenerationHistoryEntry(recipe = imported.toRecipe())
        repo.saveHistory(entry)
        val reopened = repository(files)
        val restored = reopened.loadDraft()
        assertEquals("scene", restored.basePrompt)
        assertTrue(restored.activeSettings.transparentBackground)
        assertEquals("scene", reopened.loadHistory(entry.id)?.recipe?.basePrompt)
        val off = reopened.updateDraft { it.withActiveSettings(it.activeSettings.copy(transparentBackground = false)) }
        assertEquals("scene", off.basePrompt)
        assertFalse(repository(files).loadDraft().activeSettings.transparentBackground)
        assertEquals(original.basePrompt, reopened.loadUndoDraft()?.basePrompt)
        assertEquals("scene, transparent background", metadata.positivePrompt)
    }

    @Test fun combinedMediumTransparencyPersistsThroughPngHistoryReopenAndUndo() = runTest {
        val files = temp.newFolder()
        val repository = repository(files)
        repository.loadDraft()
        val high = repository.updateDraft { it.copy(basePrompt = "synthetic scene", negativePrompt = "saved negative")
            .withActiveSettings(it.v5Settings.copy(steps = 41, cfgRescale = 0.6f)) }
        repository.saveUndoDraft(high)
        val combined = repository.updateDraft { it.withActiveSettings(it.activeSettings.copy(
            effort = com.example.chatbar.domain.image.NovelAiEffort.MEDIUM, transparentBackground = true)) }
        val request = kotlinx.serialization.json.Json.parseToJsonElement(
            com.example.chatbar.domain.image.NovelAiImageService().buildRequestBody(
                NovelAiPromptPlan("synthetic scene", emptyList()), combined.activeSettings.imageSize(), combined.activeSettings
            )).jsonObject
        val comment = kotlinx.serialization.json.JsonObject(request.getValue("parameters").jsonObject +
            mapOf("model" to request.getValue("model")))
        val metadata = requireNotNull(com.example.chatbar.domain.image.NovelAiPngMetadataReader.parseStudioComment(
            comment.toString(), "/synthetic.png"))
        val imported = repository.updateDraft { it.applyImportedMetadata(metadata,
            com.example.chatbar.domain.image.NovelAiStudioMetadataSelection()) }
        val entry = NovelAiGenerationHistoryEntry(recipe = imported.toRecipe())
        repository.saveHistory(entry)
        val reopened = repository(files)
        val restored = reopened.loadDraft()
        assertTrue(restored.activeSettings.isMediumEffort)
        assertTrue(restored.activeSettings.transparentBackground)
        val history = requireNotNull(reopened.loadHistory(entry.id)).recipe
        assertTrue(history.settings.isMediumEffort)
        assertTrue(history.settings.transparentBackground)
        assertEquals("synthetic scene, transparent background", restored.basePrompt)
        val undo = requireNotNull(reopened.loadUndoDraft())
        reopened.updateDraft { undo }
        val undone = repository(files).loadDraft()
        assertFalse(undone.activeSettings.isMediumEffort)
        assertFalse(undone.activeSettings.transparentBackground)
        assertEquals(41, undone.activeSettings.steps)
        assertEquals(0.6f, undone.activeSettings.cfgRescale)
        assertEquals("saved negative", undone.negativePrompt)
    }

    @Test fun novelAiSamplingDefaultsApplyOnlyToNewDraftsAndResetIsUndoable() = runTest {
        val files = temp.newFolder()
        val repository = repository(files)
        val fresh = repository.loadDraft()
        assertEquals(23, fresh.v45Settings.steps)
        assertEquals(5f, fresh.v45Settings.guidance)
        assertEquals(23, fresh.v5Settings.steps)
        assertEquals(7f, fresh.v5Settings.guidance)
        val edited = repository.updateDraft { it.withActiveSettings(it.activeSettings.copy(steps = 41, guidance = 9f)) }
        assertEquals(41, repository(files).loadDraft().activeSettings.steps)
        repository.saveUndoDraft(edited)
        repository.updateDraft { it.withActiveSettings(it.activeSettings.withDefaultSampling()) }
        assertEquals(23, repository(files).loadDraft().activeSettings.steps)
        val undo = requireNotNull(repository.loadUndoDraft())
        repository.updateDraft { undo }
        assertEquals(41, repository(files).loadDraft().activeSettings.steps)
        assertEquals(9f, repository(files).loadDraft().activeSettings.guidance)
    }

    @Test fun mediumEffortReopensAndUndoRestoresHighSettings() = runTest {
        val files = temp.newFolder()
        val repository = repository(files)
        repository.loadDraft()
        val high = repository.updateDraft { it.withActiveSettings(it.v5Settings.copy(steps = 41, cfgRescale = 0.6f)) }
        repository.saveUndoDraft(high)
        val medium = repository.updateDraft { it.withActiveSettings(it.activeSettings.copy(
            effort = com.example.chatbar.domain.image.NovelAiEffort.MEDIUM)) }
        val reopened = repository(files)
        assertTrue(reopened.loadDraft().activeSettings.isMediumEffort)
        assertEquals(41, reopened.loadDraft().activeSettings.steps)
        val entry = NovelAiGenerationHistoryEntry(recipe = medium.toRecipe())
        repository.saveHistory(entry)
        assertTrue(requireNotNull(reopened.loadHistory(entry.id)).recipe.settings.isMediumEffort)
        val undo = requireNotNull(reopened.loadUndoDraft())
        reopened.updateDraft { undo }
        assertFalse(repository(files).loadDraft().activeSettings.isMediumEffort)
        assertEquals(41, repository(files).loadDraft().activeSettings.steps)
        assertEquals(0.6f, repository(files).loadDraft().activeSettings.cfgRescale)
    }

    @Test fun transparentPngAndItsRecipeSurviveHistoryAndDraftReopen() = runTest {
        val files = temp.newFolder()
        val png = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAD0lEQVR4nGP4zwAE/xkaAAt+An+rqPSSAAAAAElFTkSuQmCC")
        val storage = NovelAiImageStorage(TestContext(files))
        val repository = repository(files)
        repository.loadDraft()
        val draft = repository.updateDraft { it.withActiveSettings(it.v5Settings.copy(transparentBackground = true)) }
        val path = storage.save("synthetic", png)
        val entry = NovelAiGenerationHistoryEntry(images = listOf(NovelAiGenerationHistoryImage(path, 42)),
            recipe = draft.toRecipe())
        repository.saveHistory(entry)
        val reopened = repository(files)
        assertTrue(reopened.loadDraft().activeSettings.transparentBackground)
        assertTrue(requireNotNull(reopened.loadHistory(entry.id)).recipe.settings.transparentBackground)
        assertArrayEquals(png, File(path).readBytes())
        val image = javax.imageio.ImageIO.read(File(path))
        assertEquals(0, image.getRGB(0, 0) ushr 24)
        assertEquals(128, image.getRGB(1, 0) ushr 24)
    }

    @Test
    fun mixedMetadataAndOriginalDeletionKeepsRemainingRecipeWithoutStagingOmittedFiles() = runTest {
        val files = temp.newFolder()
        val images = NovelAiImageStorage(TestContext(files))
        val repository = repository(files)
        val original = NovelAiGenerationHistoryImage(images.save("mixed", byteArrayOf(1, 2, 3)), 11)
        val omitted = NovelAiGenerationHistoryImage(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX + "one", 12)
        val survivor = NovelAiGenerationHistoryImage(com.example.chatbar.domain.chat.OMITTED_SAVE_SLOT_IMAGE_PREFIX + "two", 13)
        val entry = NovelAiGenerationHistoryEntry(id = "mixed", images = listOf(original, omitted, survivor),
            recipe = NovelAiGenerationRecipe(basePrompt = "retained recipe"), createdAt = 100)
        repository.saveHistory(entry)
        val result = repository.deleteHistoryImages(listOf(
            NovelAiHistoryImageSelection("mixed", original.path), NovelAiHistoryImageSelection("mixed", omitted.path)))
        assertEquals(2, result.deletedCount)
        assertEquals(0, result.cleanupFailureCount)
        assertFalse(File(original.path).exists())
        assertEquals(entry.copy(images = listOf(survivor)), repository.loadHistory(entry.id))
    }

    @Test
    fun `delayed flush persists latest staged revision instead of captured older draft`() = runTest {
        val files = temp.newFolder("latest-${System.nanoTime()}")
        val repository = repository(files)
        repository.loadDraft()

        val first = repository.stageDraft { it.copy(basePrompt = "first") }
        val second = repository.stageDraft { it.copy(basePrompt = "second") }
        val flushed = repository.flushLatestDraft()
        val reloaded = repository(files).loadDraft()

        assertTrue(second.contentRevision > first.contentRevision)
        assertEquals("second", flushed.basePrompt)
        assertEquals(second.contentRevision, flushed.contentRevision)
        assertEquals("second", reloaded.basePrompt)
        assertEquals(second.contentRevision, reloaded.contentRevision)
    }

    @Test
    fun `reverse replacement advances prompt revision and invalidates older editor generation`() = runTest {
        val repository = repository(temp.newFolder("reverse-${System.nanoTime()}"))
        repository.loadDraft()
        val edited = repository.stageDraft {
            it.copy(
                stylePrompt = "style",
                basePrompt = "old base",
                characters = listOf(
                    NovelAiCharacterPromptDraft(
                        id = "role",
                        prompt = "old role",
                        negativePrompt = "negative"
                    )
                )
            )
        }

        val applied = repository.applyReversePrompt(
            NovelAiPromptPlan(
                baseCaption = "new base",
                characterCaptions = listOf(
                    NovelAiCharacterCaption(
                        prompt = "new role",
                        center = DesignedCharacterCenter(0.5f, 0.5f)
                    )
                )
            )
        )

        assertTrue(applied.contentRevision > edited.contentRevision)
        assertEquals(applied.contentRevision, applied.promptContentRevision)
        assertEquals("style", applied.stylePrompt)
        assertEquals("new base", applied.basePrompt)
        assertEquals("role", applied.characters.single().id)
        assertEquals("new role", applied.characters.single().prompt)
        assertEquals("negative", applied.characters.single().negativePrompt)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun batchDeletePublishesOnceAndPreservesUnselectedMediaAndRecipes() = runTest {
        val files = temp.newFolder()
        val context = TestContext(files)
        val images = NovelAiImageStorage(context)
        val repository = repository(files)
        val a = NovelAiGenerationHistoryEntry(
            id = "a", createdAt = 3L,
            images = List(3) { index -> NovelAiGenerationHistoryImage(images.save("a", byteArrayOf(index.toByte())), index.toLong()) },
            recipe = NovelAiGenerationRecipe(basePrompt = "keep recipe")
        )
        val b = NovelAiGenerationHistoryEntry(id = "b", createdAt = 2L,
            images = listOf(NovelAiGenerationHistoryImage(images.save("b", byteArrayOf(4)), 4L)))
        val c = NovelAiGenerationHistoryEntry(id = "c", createdAt = 1L,
            images = listOf(NovelAiGenerationHistoryImage(images.save("c", byteArrayOf(5)), 5L)))
        listOf(a, b, c).forEach { repository.saveHistory(it) }
        val survivorBytes = File(a.images[1].path).readBytes()
        val revisions = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.historyWrites.collect { revisions += it.revision }
        }

        val result = repository.deleteHistoryImages(listOf(
            NovelAiHistoryImageSelection("a", a.images[0].path),
            NovelAiHistoryImageSelection("b", b.images[0].path),
            NovelAiHistoryImageSelection("a", a.images[2].path),
            NovelAiHistoryImageSelection("a", a.images[0].path)
        ))
        runCurrent()
        val retainedA = a.copy(images = listOf(a.images[1]))
        assertEquals(3, result.deletedCount)
        assertEquals(0, result.cleanupFailureCount)
        assertEquals(2, revisions.size)
        assertEquals(revisions.first() + 1, revisions.last())
        assertArrayEquals(survivorBytes, File(a.images[1].path).readBytes())
        assertTrue(File(c.images.single().path).isFile)
        assertFalse(File(a.images[0].path).exists())
        assertFalse(File(files, "images/generated/b").exists())
        val reloaded = repository(files)
        assertEquals(retainedA, reloaded.loadHistory(a.id))
        assertNull(reloaded.loadHistory(b.id))
        assertEquals(c, reloaded.loadHistory(c.id))
    }

    @Test
    fun stagingFailureRestoresEarlierFilesAndLeavesHistoryUntouched() = runTest {
        val files = temp.newFolder()
        val owned = NovelAiImageStorage(TestContext(files)).save("batch", byteArrayOf(1, 2, 3))
        val external = temp.newFile().apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val repository = repository(files)
        val entry = NovelAiGenerationHistoryEntry(id = "batch", images = listOf(
            NovelAiGenerationHistoryImage(owned, 1L), NovelAiGenerationHistoryImage(external.absolutePath, 2L)
        ))
        repository.saveHistory(entry)
        val error = runCatching { repository.deleteHistoryImages(entry.images.map {
            NovelAiHistoryImageSelection(entry.id, it.path)
        }) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertArrayEquals(byteArrayOf(1, 2, 3), File(owned).readBytes())
        assertArrayEquals(byteArrayOf(4, 5, 6), external.readBytes())
        assertEquals(entry, repository.loadHistory(entry.id))
        assertEquals(1, File(owned).parentFile!!.list()!!.size)
    }

    private fun repository(files: File): NovelAiStudioRepository {
        val context = TestContext(files)
        return NovelAiStudioRepository(
            storage = JsonFileStorage(context),
            imageStorage = NovelAiImageStorage(context),
            historyIndexFile = File(files, "test-index.sqlite")
        )
    }

    private class TestContext(private val dir: File) : ContextWrapper(null) {
        override fun getFilesDir(): File = dir
    }
}
