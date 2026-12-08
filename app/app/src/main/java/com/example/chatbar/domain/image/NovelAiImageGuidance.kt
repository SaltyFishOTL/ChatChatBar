package com.example.chatbar.domain.image

import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable
enum class NovelAiGenerationAction(val apiId: String, val displayName: String) {
    TEXT_TO_IMAGE("generate", "文生图"),
    IMAGE_TO_IMAGE("img2img", "图生图"),
    INPAINT("infill", "重绘")
}

@Serializable
enum class NovelAiInpaintMode { AUTO_FOCUS, MANUAL_FOCUS, STANDARD }

@Serializable
enum class NovelAiReferenceMode { NONE, PRECISE, VIBE }

@Serializable
enum class NovelAiPreciseReferenceType(val wireCaption: String, val displayName: String) {
    CHARACTER("character", "角色"),
    STYLE("style", "画风"),
    CHARACTER_AND_STYLE("character&style", "角色与画风"),
    OUTFIT("costume", "服装");

    val includesCharacter: Boolean get() = this == CHARACTER || this == CHARACTER_AND_STYLE
}

enum class NovelAiImageUseTarget(val displayName: String) {
    IMAGE_TO_IMAGE("图生图"),
    INPAINT("重绘"),
    PRECISE_REFERENCE("精确参考"),
    VIBE_REFERENCE("氛围参考");

    fun isAvailableFor(model: NovelAiImageModel): Boolean =
        this != VIBE_REFERENCE || model == NovelAiImageModel.V4_5_FULL
}

@Serializable
data class NovelAiStudioAssetRef(
    val id: String = UUID.randomUUID().toString(),
    val path: String = "",
    val sha256: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val containsPaint: Boolean = true
) {
    val isUsable: Boolean get() = path.isNotBlank() && width > 0 && height > 0
}

@Serializable
data class NovelAiFocusedInpaintRegion(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
) {
    val isValid: Boolean
        get() = x.isFinite() && y.isFinite() && width.isFinite() && height.isFinite() &&
            x >= 0f && y >= 0f && width > 0f && height > 0f &&
            x + width <= 1.0001f && y + height <= 1.0001f
}

@Serializable
data class NovelAiPreciseReferenceDraft(
    val asset: NovelAiStudioAssetRef? = null,
    val type: NovelAiPreciseReferenceType = NovelAiPreciseReferenceType.CHARACTER,
    val strength: Float = 1f,
    val fidelity: Float = 1f,
    val v5Type: NovelAiPreciseReferenceType? = null,
    val v5Strength: Float? = null,
    val v5PreferSameOutfit: Boolean = false
) {
    fun typeFor(model: NovelAiImageModel): NovelAiPreciseReferenceType =
        if (model == NovelAiImageModel.V5_FULL) v5Type ?: type else type

    fun strengthFor(model: NovelAiImageModel): Float =
        if (model == NovelAiImageModel.V5_FULL) v5Strength ?: strength else strength
}

@Serializable
data class NovelAiVibeReferenceDraft(
    val id: String = UUID.randomUUID().toString(),
    val asset: NovelAiStudioAssetRef? = null,
    val encodedVibe: String? = null,
    val informationExtracted: Float = 1f,
    val strength: Float = 0.6f
) {
    val informationEditable: Boolean get() = asset?.isUsable == true
    val isUsable: Boolean get() = asset?.isUsable == true || !encodedVibe.isNullOrBlank()
}

@Serializable
data class NovelAiImageGuidanceDraft(
    val action: NovelAiGenerationAction = NovelAiGenerationAction.TEXT_TO_IMAGE,
    val baseImage: NovelAiStudioAssetRef? = null,
    val maskImage: NovelAiStudioAssetRef? = null,
    val imageToImageStrength: Float = 0.5f,
    val imageToImageNoise: Float = 0.1f,
    val inpaintStrength: Float = 1f,
    val focusedInpaintRegion: NovelAiFocusedInpaintRegion? = null,
    val focusedInpaintMinimumContext: Int = 96,
    val referenceMode: NovelAiReferenceMode = NovelAiReferenceMode.NONE,
    val preciseReference: NovelAiPreciseReferenceDraft = NovelAiPreciseReferenceDraft(),
    val vibes: List<NovelAiVibeReferenceDraft> = emptyList(),
    val normalizeVibeStrengths: Boolean = true,
    val additionalPreciseReferences: List<NovelAiPreciseReferenceDraft> = emptyList(),
    val inpaintMode: NovelAiInpaintMode? = null,
    val inpaintMaskBounds: NovelAiPixelBounds? = null
) {
    val hasBaseImage: Boolean get() = baseImage?.isUsable == true
    val hasMask: Boolean get() = maskImage?.isUsable == true && maskImage.containsPaint
    val effectiveInpaintMode: NovelAiInpaintMode
        get() = inpaintMode ?: if (focusedInpaintRegion != null) NovelAiInpaintMode.MANUAL_FOCUS
        else NovelAiInpaintMode.AUTO_FOCUS
    val usesFocusedInpaint: Boolean
        get() = action == NovelAiGenerationAction.INPAINT && effectiveInpaintMode != NovelAiInpaintMode.STANDARD

    fun inpaintCanvasSize(): NovelAiImageSize? = baseImage?.takeIf(NovelAiStudioAssetRef::isUsable)?.let {
        NovelAiImageSize(it.width, it.height, if (usesFocusedInpaint) "聚焦重绘" else "普通重绘")
    }

    fun automaticFocus(): NovelAiAutomaticFocus? = inpaintCanvasSize()?.let {
        NovelAiFocusedInpaintPlanner.fromMask(it.width, it.height, inpaintMaskBounds, focusedInpaintMinimumContext)
    }

    fun resolvedFocusRegion(): NovelAiFocusedInpaintRegion? = when (effectiveInpaintMode) {
        NovelAiInpaintMode.AUTO_FOCUS -> automaticFocus()?.region
        NovelAiInpaintMode.MANUAL_FOCUS -> focusedInpaintRegion
        NovelAiInpaintMode.STANDARD -> null
    }

    fun focusedRequestSize(): NovelAiImageSize? {
        if (!usesFocusedInpaint) return null
        val canvas = inpaintCanvasSize() ?: return null
        val region = resolvedFocusRegion() ?: return null
        return runCatching {
            NovelAiFocusedInpaintPlanner.plan(canvas.width, canvas.height, region, focusedInpaintMinimumContext).requestSize
        }.getOrNull()
    }

    fun preciseReferencesFor(model: NovelAiImageModel): List<NovelAiPreciseReferenceDraft> =
        if (model == NovelAiImageModel.V5_FULL) listOf(preciseReference) + additionalPreciseReferences
        else listOf(preciseReference)

    fun activePreciseReferences(settings: NovelAiGenerationSettings): List<NovelAiPreciseReferenceDraft> =
        if (effectiveReferenceMode(settings) == NovelAiReferenceMode.PRECISE) {
            preciseReferencesFor(settings.model).filter { it.asset?.isUsable == true }
        } else emptyList()

    fun effectiveReferenceMode(settings: NovelAiGenerationSettings): NovelAiReferenceMode = when (referenceMode) {
        NovelAiReferenceMode.PRECISE -> referenceMode.takeIf {
            NovelAiPreciseReferenceWirePolicy.unavailableReason(settings, action) == null
        } ?: NovelAiReferenceMode.NONE
        NovelAiReferenceMode.VIBE -> referenceMode.takeIf {
            NovelAiImageUseTarget.VIBE_REFERENCE.isAvailableFor(settings.model)
        } ?: NovelAiReferenceMode.NONE
        NovelAiReferenceMode.NONE -> NovelAiReferenceMode.NONE
    }

    fun summary(settings: NovelAiGenerationSettings): String = buildList {
        when (action) {
            NovelAiGenerationAction.IMAGE_TO_IMAGE -> add("图生图")
            NovelAiGenerationAction.INPAINT -> add(if (usesFocusedInpaint) "聚焦重绘" else "普通重绘")
            NovelAiGenerationAction.TEXT_TO_IMAGE -> Unit
        }
        when (effectiveReferenceMode(settings)) {
            NovelAiReferenceMode.PRECISE -> {
                val count = preciseReferencesFor(settings.model).size
                add(if (count > 1) "精确参考×$count" else "精确参考")
            }
            NovelAiReferenceMode.VIBE -> vibes.count(NovelAiVibeReferenceDraft::isUsable)
                .takeIf { it > 0 }?.let { add("氛围×$it") }
            NovelAiReferenceMode.NONE -> Unit
        }
    }.joinToString(" · ")

    fun validationError(settings: NovelAiGenerationSettings): String? {
        val model = settings.model
        val mode = effectiveReferenceMode(settings)
        val preciseSources = activePreciseReferences(settings)
        val focus = if (usesFocusedInpaint) resolvedFocusRegion() else null
        return when {
            action != NovelAiGenerationAction.TEXT_TO_IMAGE && !hasBaseImage -> "请先选择图生图基图"
            action == NovelAiGenerationAction.INPAINT && baseImage != null && maskImage != null &&
                (baseImage.width != maskImage.width || baseImage.height != maskImage.height) ->
                "重绘蒙版尺寸必须与基图一致"
            action == NovelAiGenerationAction.INPAINT && !usesFocusedInpaint && !hasMask -> "请先涂抹重绘范围"
            action == NovelAiGenerationAction.INPAINT && !usesFocusedInpaint && baseImage != null &&
                (NovelAiStudioSizePolicy.validationError(baseImage.width, baseImage.height) != null ||
                    baseImage.width % NovelAiStudioSizePolicy.STEP != 0 ||
                    baseImage.height % NovelAiStudioSizePolicy.STEP != 0) ->
                "基图尺寸不支持普通重绘，请调整画布尺寸"
            usesFocusedInpaint && focusedInpaintMinimumContext !in 32..96 ->
                "Minimum Context 必须在 32–96 像素之间"
            usesFocusedInpaint && focus?.isValid != true ->
                if (effectiveInpaintMode == NovelAiInpaintMode.AUTO_FOCUS) {
                    automaticFocus()?.issue?.message ?: "请先涂抹重绘范围"
                } else "请使用聚焦工具框选重绘区域"
            usesFocusedInpaint && baseImage != null && focus != null &&
                ((focus.width * baseImage.width).roundToInt() <= focusedInpaintMinimumContext * 2 ||
                    (focus.height * baseImage.height).roundToInt() <= focusedInpaintMinimumContext * 2) ->
                "聚焦区域必须大于 Minimum Context 边界"
            usesFocusedInpaint && baseImage != null && focus != null &&
                (focus.width * baseImage.width).roundToInt().toLong() * (focus.height * baseImage.height).roundToInt() >
                NovelAiFocusedInpaintPlanner.MAX_FOCUSED_SOURCE_PIXELS ->
                "聚焦区域超过官方面积上限"
            imageToImageStrength !in 0f..1f -> "图生图 Strength 必须在 0.0–1.0 之间"
            imageToImageNoise !in 0f..1f -> "图生图 Noise 必须在 0.0–1.0 之间"
            inpaintStrength !in 0f..1f -> "Focused Inpainting Strength 必须在 0.0–1.0 之间"
            mode == NovelAiReferenceMode.PRECISE && preciseSources.isEmpty() ->
                "精确参考图片不可用"
            mode == NovelAiReferenceMode.PRECISE && model == NovelAiImageModel.V5_FULL &&
                preciseSources.any { it.strengthFor(model) !in NovelAiPreciseReferenceWirePolicy.strengthRange(model) } ->
                "精确参考强度必须在 0.0–5.0 之间"
            mode == NovelAiReferenceMode.VIBE && vibes.none(NovelAiVibeReferenceDraft::isUsable) ->
                "氛围参考图片不可用"
            model == NovelAiImageModel.V4_5_FULL && vibes.size > MAX_VIBES -> "氛围参考最多 $MAX_VIBES 张"
            model == NovelAiImageModel.V4_5_FULL &&
                (preciseReference.strength !in 0f..1f || preciseReference.fidelity !in 0f..1f) ->
                "精确参考参数必须在 0.0–1.0 之间"
            model == NovelAiImageModel.V4_5_FULL &&
                vibes.any { it.informationExtracted !in 0f..1f || it.strength !in 0f..1f } ->
                "氛围参考参数必须在 0.0–1.0 之间"
            else -> null
        }
    }

    fun effectiveVibeStrengths(): List<Float> {
        val values = vibes.filter(NovelAiVibeReferenceDraft::isUsable).map { it.strength.coerceIn(0f, 1f) }
        val sum = values.sum()
        return if (normalizeVibeStrengths && sum > 1f) values.map { it / sum } else values
    }

    companion object {
        const val MAX_VIBES = 16
    }
}

fun NovelAiImageGuidanceDraft.withSharedImageSources(
    baseAsset: NovelAiStudioAssetRef,
    referenceAsset: NovelAiStudioAssetRef
): NovelAiImageGuidanceDraft {
    val matchingVibe = vibes.indexOfFirst { vibe ->
        val existing = vibe.asset ?: return@indexOfFirst false
        referenceAsset.sha256.isNotBlank() && existing.sha256 == referenceAsset.sha256
    }
    require(matchingVibe >= 0 || vibes.size < NovelAiImageGuidanceDraft.MAX_VIBES) {
        "氛围参考已满；请进入图像引导管理"
    }
    val updatedVibes = if (matchingVibe >= 0) {
        vibes.mapIndexed { index, vibe ->
            if (index == matchingVibe) vibe.copy(asset = referenceAsset, encodedVibe = null) else vibe
        }
    } else {
        vibes + NovelAiVibeReferenceDraft(asset = referenceAsset)
    }
    return copy(
        action = NovelAiGenerationAction.IMAGE_TO_IMAGE,
        baseImage = baseAsset,
        maskImage = null,
        focusedInpaintRegion = null,
        inpaintMaskBounds = null,
        preciseReference = preciseReference.copy(asset = referenceAsset),
        vibes = updatedVibes
    )
}

fun NovelAiImageGuidanceDraft.withoutImageSource(target: NovelAiImageUseTarget): NovelAiImageGuidanceDraft =
    when (target) {
        NovelAiImageUseTarget.IMAGE_TO_IMAGE,
        NovelAiImageUseTarget.INPAINT -> copy(
            action = NovelAiGenerationAction.TEXT_TO_IMAGE,
            baseImage = null,
            maskImage = null,
            focusedInpaintRegion = null,
            inpaintMaskBounds = null
        )
        NovelAiImageUseTarget.PRECISE_REFERENCE -> copy(
            referenceMode = if (referenceMode == NovelAiReferenceMode.PRECISE) {
                NovelAiReferenceMode.NONE
            } else {
                referenceMode
            },
            preciseReference = preciseReference.copy(asset = null),
            additionalPreciseReferences = emptyList()
        )
        NovelAiImageUseTarget.VIBE_REFERENCE -> copy(
            referenceMode = if (referenceMode == NovelAiReferenceMode.VIBE) {
                NovelAiReferenceMode.NONE
            } else {
                referenceMode
            },
            vibes = emptyList()
        )
    }

data class NovelAiPreparedVibeReference(
    val encoding: String,
    val informationExtracted: Float,
    val strength: Float
)

data class NovelAiPreparedPreciseReference(
    val imageBase64: String,
    val type: NovelAiPreciseReferenceType,
    val strength: Float,
    val fidelity: Float = 1f,
    val preferSameOutfit: Boolean = false
)

data class NovelAiPreparedImageGuidance(
    val action: NovelAiGenerationAction,
    val imageBase64: String? = null,
    val maskBase64: String? = null,
    val imageToImageStrength: Float = 0.5f,
    val imageToImageNoise: Float = 0.1f,
    val inpaintStrength: Float = 1f,
    val preciseReferences: List<NovelAiPreparedPreciseReference> = emptyList(),
    val vibes: List<NovelAiPreparedVibeReference> = emptyList()
) {
    companion object {
        val NONE = NovelAiPreparedImageGuidance(NovelAiGenerationAction.TEXT_TO_IMAGE)
    }
}

object NovelAiPreciseReferenceWirePolicy {
    fun unavailableReason(settings: NovelAiGenerationSettings, action: NovelAiGenerationAction): String? = when {
        settings.model != NovelAiImageModel.V5_FULL -> null
        settings.isMediumEffort -> "V5 Medium 暂不支持精确参考"
        action == NovelAiGenerationAction.INPAINT -> "V5 重绘暂不支持精确参考"
        else -> null
    }

    fun strengthRange(model: NovelAiImageModel): ClosedFloatingPointRange<Float> =
        if (model == NovelAiImageModel.V5_FULL) 0f..5f else 0f..1f

    fun caption(model: NovelAiImageModel, type: NovelAiPreciseReferenceType, preferSameOutfit: Boolean): String = when {
        model != NovelAiImageModel.V5_FULL -> type.wireCaption
        type == NovelAiPreciseReferenceType.CHARACTER && preferSameOutfit -> V5_CHARACTER_SAME_OUTFIT
        type == NovelAiPreciseReferenceType.CHARACTER_AND_STYLE && !preferSameOutfit -> V5_CHARACTER_STYLE_ANY_OUTFIT
        else -> type.wireCaption
    }

    fun readType(caption: String?): NovelAiPreciseReferenceType? = when (caption) {
        V5_CHARACTER_SAME_OUTFIT -> NovelAiPreciseReferenceType.CHARACTER
        V5_CHARACTER_STYLE_ANY_OUTFIT -> NovelAiPreciseReferenceType.CHARACTER_AND_STYLE
        else -> NovelAiPreciseReferenceType.entries.firstOrNull { it.wireCaption == caption }
    }

    fun readV5PreferSameOutfit(caption: String?): Boolean =
        caption == V5_CHARACTER_SAME_OUTFIT || caption == NovelAiPreciseReferenceType.CHARACTER_AND_STYLE.wireCaption

    fun secondaryStrength(fidelity: Float): Float = 1f - fidelity.coerceIn(0f, 1f)
    fun fidelity(secondaryStrength: Float): Float = 1f - secondaryStrength.coerceIn(0f, 1f)

    fun targetSize(
        sourceWidth: Int,
        sourceHeight: Int,
        model: NovelAiImageModel = NovelAiImageModel.V4_5_FULL
    ): NovelAiImageSize {
        require(sourceWidth > 0 && sourceHeight > 0) { "精确参考图片尺寸无效" }
        if (model == NovelAiImageModel.V5_FULL) {
            val sourceLogRatio = ln(sourceWidth.toDouble() / sourceHeight)
            val (width, height) = v5Sizes.minBy { (width, height) ->
                abs(sourceLogRatio - ln(width.toDouble() / height))
            }
            return NovelAiImageSize(width, height, "${width}×${height}")
        }
        val sourceRatio = sourceWidth.toDouble() / sourceHeight
        return NovelAiAspectRatio.entries
            .map { aspect ->
                NovelAiGenerationSettings(
                    sizeTier = NovelAiSizeTier.LARGE,
                    aspectRatio = aspect
                ).imageSize()
            }
            .minBy { size -> abs(sourceRatio - size.width.toDouble() / size.height) }
    }

    private const val V5_CHARACTER_SAME_OUTFIT = "character_mainoutfit"
    private const val V5_CHARACTER_STYLE_ANY_OUTFIT = "character&style_anyoutfit"

    // V5's roughly one-megapixel, 64-pixel-aligned aspect buckets in selection order.
    private val v5Sizes = buildList {
        val portraitBands = listOf(
            256 to (4096 downTo 3328), 320 to (3264 downTo 2752), 384 to (2688 downTo 2368),
            448 to (2304 downTo 2112), 512 to (2048 downTo 1856), 576 to (1792 downTo 1664)
        )
        val portrait = portraitBands.flatMap { (width, heights) ->
            (heights step 64).map { height -> width to height }
        } + listOf(
            640 to 1600, 640 to 1536, 704 to 1472, 704 to 1408, 768 to 1344,
            768 to 1280, 832 to 1216, 896 to 1152, 960 to 1088
        )
        addAll(portrait)
        add(1024 to 1024)
        addAll(portrait.asReversed().map { (width, height) -> height to width })
    }
}

fun NovelAiImageGuidanceDraft.ownedAssetPaths(): Set<String> = buildSet {
    baseImage?.path?.takeIf(String::isNotBlank)?.let(::add)
    maskImage?.path?.takeIf(String::isNotBlank)?.let(::add)
    preciseReference.asset?.path?.takeIf(String::isNotBlank)?.let(::add)
    additionalPreciseReferences.forEach { reference ->
        reference.asset?.path?.takeIf(String::isNotBlank)?.let(::add)
    }
    vibes.forEach { vibe -> vibe.asset?.path?.takeIf(String::isNotBlank)?.let(::add) }
}
