package com.example.chatbar.domain.image

import org.junit.Assert.assertEquals
import org.junit.Test

class NovelAiImageCostEstimatorTest {
    @Test
    fun standardInpaintingPricesFullBaseInsteadOfSmallerOutputSetting() {
        val base = NovelAiStudioAssetRef(path = "base.png", width = 1536, height = 1024)
        val settings = NovelAiGenerationSettings(model = NovelAiImageModel.V4_5_FULL)
        val standard = NovelAiImageGuidanceDraft(
            action = NovelAiGenerationAction.INPAINT,
            baseImage = base,
            maskImage = base.copy(path = "mask.png"),
            inpaintMode = NovelAiInpaintMode.STANDARD
        )
        val cost = NovelAiImageCostEstimator.estimate(settings, opus(), standard)
        assertEquals(NovelAiGenerationChargeKind.ANLAS, cost.kind)
        assertEquals(30, cost.anlas)
    }

    @Test
    fun normalV45UsesCurrentPixelPrice() {
        val cost = NovelAiImageCostEstimator.estimate(
            NovelAiGenerationSettings(model = NovelAiImageModel.V4_5_FULL),
            account = null
        )

        assertEquals(NovelAiGenerationChargeKind.ANLAS, cost.kind)
        assertEquals(20, cost.anlas)
    }

    @Test
    fun activeOpusV5UsesAllowanceForEligibleSingleImage() {
        val cost = NovelAiImageCostEstimator.estimate(
            NovelAiGenerationSettings(model = NovelAiImageModel.V5_FULL),
            account = opus(v5Percent = 50.0)
        )

        assertEquals(NovelAiGenerationChargeKind.V5_ALLOWANCE, cost.kind)
        assertEquals(0, cost.anlas)
    }

    @Test
    fun exhaustedV5AllowanceFallsBackToAnlas() {
        val cost = NovelAiImageCostEstimator.estimate(
            NovelAiGenerationSettings(model = NovelAiImageModel.V5_FULL),
            account = opus(v5Percent = 0.0, exhausted = true)
        )

        assertEquals(NovelAiGenerationChargeKind.ANLAS, cost.kind)
        assertEquals(30, cost.anlas)
    }

    @Test
    fun opusBatchIncludesOneFreeSample() {
        val cost = NovelAiImageCostEstimator.estimate(
            NovelAiGenerationSettings(model = NovelAiImageModel.V5_FULL, count = 3),
            account = opus(v5Percent = 50.0)
        )

        assertEquals(NovelAiGenerationChargeKind.ANLAS, cost.kind)
        assertEquals(60, cost.anlas)
    }

    @Test
    fun higherStepsDisableFreeSample() {
        val cost = NovelAiImageCostEstimator.estimate(
            NovelAiGenerationSettings(model = NovelAiImageModel.V4_5_FULL, steps = 29),
            account = opus()
        )

        assertEquals(NovelAiGenerationChargeKind.ANLAS, cost.kind)
        assertEquals(20, cost.anlas)
    }

    @Test
    fun v45ImageToImageUsesOpusFreeSample() {
        val asset = NovelAiStudioAssetRef(path = "base.png", sha256 = "hash", width = 832, height = 1216)
        val cost = NovelAiImageCostEstimator.estimate(
            settings = NovelAiGenerationSettings(model = NovelAiImageModel.V4_5_FULL),
            account = opus(),
            imageGuidance = NovelAiImageGuidanceDraft(
                action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
                baseImage = asset
            )
        )

        assertEquals(NovelAiGenerationChargeKind.FREE, cost.kind)
        assertEquals(0, cost.anlas)
    }

    @Test
    fun focusedInpaintingOnLargeSourceUsesOpusFreeSample() {
        val asset = NovelAiStudioAssetRef(path = "base.png", sha256 = "hash", width = 1024, height = 1536)
        val mask = NovelAiStudioAssetRef(path = "mask.png", sha256 = "mask", width = 1024, height = 1536)
        val cost = NovelAiImageCostEstimator.estimate(
            settings = NovelAiGenerationSettings(
                model = NovelAiImageModel.V4_5_FULL,
                sizeTier = NovelAiSizeTier.LARGE
            ),
            account = opus(),
            imageGuidance = NovelAiImageGuidanceDraft(
                action = NovelAiGenerationAction.INPAINT,
                baseImage = asset,
                maskImage = mask
            )
        )

        assertEquals(NovelAiGenerationChargeKind.FREE, cost.kind)
        assertEquals(0, cost.anlas)
    }

    @Test
    fun focusedInpaintingWithoutOpusPricesTheFocusedRequest() {
        val cost = NovelAiImageCostEstimator.estimate(
            settings = NovelAiGenerationSettings(
                model = NovelAiImageModel.V4_5_FULL,
                sizeTier = NovelAiSizeTier.WALLPAPER
            ),
            account = null,
            imageGuidance = NovelAiImageGuidanceDraft(action = NovelAiGenerationAction.INPAINT)
        )

        assertEquals(NovelAiGenerationChargeKind.ANLAS, cost.kind)
        assertEquals(20, cost.anlas)
    }

    @Test
    fun preciseCostScalesPerReferenceAndOutput() {
        val asset = NovelAiStudioAssetRef(path = "ref.png", sha256 = "hash", width = 1024, height = 1024)
        val precise = NovelAiImageGuidanceDraft(
            referenceMode = NovelAiReferenceMode.PRECISE,
            preciseReference = NovelAiPreciseReferenceDraft(asset = asset)
        )
        val cost = NovelAiImageCostEstimator.estimate(
            settings = NovelAiGenerationSettings(count = 2),
            account = null,
            imageGuidance = precise
        )

        assertEquals(50, cost.anlas)
        assertEquals(0, cost.encodingAnlas)
        assertEquals(30, NovelAiImageCostEstimator.estimate(NovelAiGenerationSettings(count = 2), opus(), precise).anlas)
        val v5 = NovelAiGenerationSettings(model = NovelAiImageModel.V5_FULL, count = 2)
        val baseline = NovelAiImageCostEstimator.estimate(v5, account = null)
        assertEquals(baseline.anlas + 10, NovelAiImageCostEstimator.estimate(v5, null, precise).anlas)
        val medium = v5.copy(effort = NovelAiEffort.MEDIUM)
        assertEquals(
            NovelAiImageCostEstimator.estimate(medium, null),
            NovelAiImageCostEstimator.estimate(medium, null, precise)
        )
    }

    @Test
    fun v5MultiplePreciseReferencesAddEachFeeToTheOpusBatch() {
        val settings = NovelAiGenerationSettings(
            model = NovelAiImageModel.V5_FULL, count = 2, customWidth = 1024, customHeight = 1024
        )
        val guidance = NovelAiImageGuidanceDraft(
            action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
            referenceMode = NovelAiReferenceMode.PRECISE,
            preciseReference = NovelAiPreciseReferenceDraft(
                asset = NovelAiStudioAssetRef(path = "character.png", width = 1024, height = 1024)
            ),
            additionalPreciseReferences = listOf(NovelAiPreciseReferenceDraft(
                asset = NovelAiStudioAssetRef(path = "outfit.png", width = 1024, height = 1024),
                v5Type = NovelAiPreciseReferenceType.OUTFIT
            ))
        )
        assertEquals(35, NovelAiImageCostEstimator.estimate(settings, opus(50.0), guidance).anlas)
        assertEquals(50, NovelAiImageCostEstimator.estimate(settings, null, guidance).anlas)
        assertEquals(8, NovelAiImageCostEstimator.estimate(
            settings.copy(effort = NovelAiEffort.MEDIUM), opus(50.0), guidance
        ).anlas)
    }

    @Test
    fun uncachedVibeEncodingCostIsIncludedInDisplayedTotal() {
        val cost = NovelAiImageCostEstimator.estimate(
            settings = NovelAiGenerationSettings(count = 2),
            account = null,
            vibeCacheMisses = 2
        )

        assertEquals(44, cost.anlas)
        assertEquals(4, cost.encodingAnlas)
    }

    @Test
    fun fifthAndLaterVibesAddPerOutputCost() {
        val vibes = List(5) { index ->
            NovelAiVibeReferenceDraft(
                asset = NovelAiStudioAssetRef(
                    path = "vibe-$index.png",
                    sha256 = "hash-$index",
                    width = 1024,
                    height = 1024
                )
            )
        }
        val cost = NovelAiImageCostEstimator.estimate(
            settings = NovelAiGenerationSettings(count = 2),
            account = null,
            imageGuidance = NovelAiImageGuidanceDraft(
                referenceMode = NovelAiReferenceMode.VIBE,
                vibes = vibes
            )
        )

        assertEquals(44, cost.anlas)
        assertEquals(4, cost.extraVibeAnlas)
        val cachedVibes = NovelAiImageGuidanceDraft(referenceMode = NovelAiReferenceMode.VIBE, vibes = vibes.take(4))
        assertEquals(0, NovelAiImageCostEstimator.estimate(NovelAiGenerationSettings(), opus(), cachedVibes).anlas)
        assertEquals(2, NovelAiImageCostEstimator.estimate(
            NovelAiGenerationSettings(), opus(), cachedVibes, vibeCacheMisses = 1
        ).anlas)
    }

    private fun opus(
        v5Percent: Double? = null,
        exhausted: Boolean = false
    ) = NovelAiAccountUsage(
        anlas = 10_000,
        tier = 3,
        active = true,
        v5AllowancePercent = v5Percent,
        v5AllowanceExhausted = exhausted
    )
}
