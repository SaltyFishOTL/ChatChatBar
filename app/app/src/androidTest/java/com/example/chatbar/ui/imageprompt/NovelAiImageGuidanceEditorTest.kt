package com.example.chatbar.ui.imageprompt

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.example.chatbar.domain.image.NovelAiGenerationAction
import com.example.chatbar.domain.image.NovelAiGenerationSettings
import com.example.chatbar.domain.image.NovelAiImageGuidanceDraft
import com.example.chatbar.domain.image.NovelAiImageModel
import com.example.chatbar.domain.image.NovelAiInpaintMode
import com.example.chatbar.domain.image.NovelAiInpaintProcessor
import com.example.chatbar.domain.image.NovelAiPixelBounds
import com.example.chatbar.domain.image.NovelAiStudioAssetRef
import com.example.chatbar.ui.kit.ChatBarTheme
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NovelAiImageGuidanceEditorTest {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()
    private val temporaryImages = mutableListOf<File>()

    @After
    fun removeSyntheticImages() {
        temporaryImages.forEach(File::delete)
    }

    @Test
    fun v5ShowsPreciseReferenceWithV5Controls() {
        composeTestRule.setContent {
            ChatBarTheme {
                NovelAiImageGuidanceEditor(
                    initial = NovelAiImageGuidanceDraft(),
                    settings = NovelAiGenerationSettings(model = NovelAiImageModel.V5_FULL),
                    onDismiss = {},
                    onPickImage = {},
                    stagedAsset = null,
                    onConsumeStagedAsset = {},
                    onSaveBitmap = { _, _, _ -> },
                    onCheckpoint = {},
                    onSave = {}
                )
            }
        }

        composeTestRule.onNode(hasText("图生图") and hasClickAction()).assertIsDisplayed()
        composeTestRule.onNodeWithText("重绘").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("氛围").assertCountEquals(0)
        composeTestRule.onNode(hasText("精确") and hasClickAction()).performClick()
        composeTestRule.onNodeWithText("服装").assertExists()
        composeTestRule.onNodeWithContentDescription("优先相同服装").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("保真度").assertCountEquals(0)
    }

    @Test
    fun v45ShowsAllCompactGuidanceTabs() {
        composeTestRule.setContent {
            ChatBarTheme {
                NovelAiImageGuidanceEditor(
                    initial = NovelAiImageGuidanceDraft(),
                    settings = NovelAiGenerationSettings(),
                    onDismiss = {},
                    onPickImage = {},
                    stagedAsset = null,
                    onConsumeStagedAsset = {},
                    onSaveBitmap = { _, _, _ -> },
                    onCheckpoint = {},
                    onSave = {}
                )
            }
        }

        listOf("图生图", "重绘", "精确", "氛围").forEach { label ->
            composeTestRule.onNode(hasText(label) and hasClickAction()).assertIsDisplayed()
        }
    }

    @Test
    fun activeImageToImageShowsExplicitStateAndClearAction() {
        composeTestRule.setContent {
            ChatBarTheme {
                NovelAiImageGuidanceEditor(
                    initial = NovelAiImageGuidanceDraft(
                        action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
                        baseImage = NovelAiStudioAssetRef(path = "/missing/source.png", width = 832, height = 1216)
                    ),
                    settings = NovelAiGenerationSettings(),
                    onDismiss = {},
                    onPickImage = {},
                    stagedAsset = null,
                    onConsumeStagedAsset = {},
                    onSaveBitmap = { _, _, _ -> },
                    onCheckpoint = {},
                    onSave = {}
                )
            }
        }

        composeTestRule.onNodeWithText("已启用 · 832×1216").assertIsDisplayed()
        composeTestRule.onNodeWithText("清空").assertIsDisplayed()
        composeTestRule.onNodeWithText("完成").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("撤销").assertExists()
        composeTestRule.onNodeWithContentDescription("重做").assertExists()
    }

    @Test
    fun autoFocusRecalculatesAfterPaintAndErase() {
        val saved = showInpaintEditor()
        paintAt(.5f, .5f)
        waitForText("已按蒙版自动框选")
        paintAt(.012f, .5f)
        waitForText("蒙版太靠近图边")

        composeTestRule.onNode(hasText("橡皮") and hasClickAction()).performClick()
        paintAt(.012f, .5f)
        waitForText("已按蒙版自动框选")

        composeTestRule.onNode(hasText("画笔") and hasClickAction()).performClick()
        paintAt(.15f, .15f)
        paintAt(.85f, .85f)
        waitForText("涂抹范围太广或太分散")
        composeTestRule.onNode(hasText("橡皮") and hasClickAction()).performClick()
        paintAt(.15f, .15f)
        paintAt(.85f, .85f)
        waitForText("已按蒙版自动框选")
        composeTestRule.onNodeWithText("完成").performClick()
        composeTestRule.waitUntil(10_000) { saved.get() != null }

        val guidance = requireNotNull(saved.get())
        assertEquals(NovelAiInpaintMode.AUTO_FOCUS, guidance.effectiveInpaintMode)
        assertNotNull(guidance.resolvedFocusRegion())
        assertNull(guidance.validationError(NovelAiGenerationSettings()))
        val request = NovelAiInpaintProcessor.prepare(
            requireNotNull(guidance.baseImage), guidance.maskImage,
            requireNotNull(guidance.resolvedFocusRegion()), guidance.focusedInpaintMinimumContext,
            allowUnpaintedRegion = false
        )
        assertTrue(request.plan.crop.width < SIDE)
        assertTrue(request.plan.crop.height < SIDE)
    }

    @Test
    fun switchingFromInvalidFocusPreservesMaskAndUsesWholeCanvas() {
        val saved = showInpaintEditor()
        paintAt(.5f, .5f)
        waitForText("已按蒙版自动框选")
        paintAt(.012f, .5f)
        waitForText("蒙版太靠近图边")
        composeTestRule.onNodeWithText("切换普通重绘").performClick()
        waitForText("普通重绘 · 整张画布作为上下文")
        paintAt(.7f, .7f)
        composeTestRule.onNodeWithText("完成").performClick()
        composeTestRule.waitUntil(10_000) { saved.get() != null }

        val guidance = requireNotNull(saved.get())
        assertEquals(NovelAiInpaintMode.STANDARD, guidance.effectiveInpaintMode)
        assertNull(guidance.resolvedFocusRegion())
        assertNull(guidance.validationError(NovelAiGenerationSettings()))
        val mask = requireNotNull(guidance.maskImage)
        val bitmap = requireNotNull(BitmapFactory.decodeFile(mask.path))
        try {
            for ((x, y) in listOf(.012f to .5f, .5f to .5f, .7f to .7f)) {
                assertEquals(Color.WHITE, bitmap.getPixel((x * SIDE).toInt(), (y * SIDE).toInt()))
            }
            assertEquals(Color.BLACK, bitmap.getPixel(SIDE / 4, SIDE / 4))
        } finally {
            bitmap.recycle()
        }
        val request = NovelAiInpaintProcessor.prepare(requireNotNull(guidance.baseImage), mask, null, 96)
        assertEquals(NovelAiPixelBounds(0, 0, SIDE, SIDE), request.plan.crop)
        assertEquals(SIDE, request.plan.requestSize.width)
        assertEquals(SIDE, request.plan.requestSize.height)
    }

    private fun showInpaintEditor(): AtomicReference<NovelAiImageGuidanceDraft> {
        val base = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val asset = try {
            base.eraseColor(Color.GRAY)
            saveSyntheticImage(base)
        } finally {
            base.recycle()
        }
        val saved = AtomicReference<NovelAiImageGuidanceDraft>()
        composeTestRule.setContent {
            ChatBarTheme {
                NovelAiImageGuidanceEditor(
                    initial = NovelAiImageGuidanceDraft(action = NovelAiGenerationAction.INPAINT, baseImage = asset),
                    settings = NovelAiGenerationSettings(),
                    onDismiss = {},
                    onPickImage = {},
                    stagedAsset = null,
                    onConsumeStagedAsset = {},
                    onSaveBitmap = { bitmap, _, complete -> complete(saveSyntheticImage(bitmap)) },
                    onCheckpoint = {},
                    onSave = { saved.set(it) }
                )
            }
        }
        return saved
    }

    private fun saveSyntheticImage(bitmap: Bitmap): NovelAiStudioAssetRef {
        val output = File.createTempFile("inpaint-test-", ".png", composeTestRule.activity.cacheDir)
        temporaryImages += output
        output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return NovelAiStudioAssetRef(path = output.absolutePath, width = bitmap.width, height = bitmap.height)
    }

    private fun paintAt(x: Float, y: Float) {
        val description = "图像编辑画布；单指绘制，双指缩放移动"
        composeTestRule.waitUntil(10_000) {
            composeTestRule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(description)
            .performTouchInput {
                val span = minOf(width, height).toFloat()
                click(Offset((width - span) / 2f + x * span, (height - span) / 2f + y * span))
            }
    }

    private fun waitForText(text: String) {
        composeTestRule.waitUntil(10_000) {
            composeTestRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val SIDE = 1024
    }
}
