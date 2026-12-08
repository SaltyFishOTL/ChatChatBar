package com.example.chatbar.domain.image

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import java.io.ByteArrayOutputStream

data class NovelAiPreparedInpaintMask(
    val requestMaskBase64: String,
    val blendMaskAlpha: ByteArray
)

object NovelAiInpaintMaskEncoder {
    fun paintedBounds(mask: Bitmap): NovelAiPixelBounds? {
        val row = IntArray(mask.width)
        var left = mask.width
        var top = mask.height
        var right = 0
        var bottom = 0
        for (y in 0 until mask.height) {
            mask.getPixels(row, 0, mask.width, 0, y, mask.width, 1)
            for (x in row.indices) {
                if (!isSelected(row[x], LEGACY_THRESHOLD - 1)) continue
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x + 1)
                bottom = y + 1
            }
        }
        return if (right > left) NovelAiPixelBounds(left, top, right, bottom) else null
    }

    internal fun prepareMask(
        fullResolutionMask: Bitmap?,
        plan: NovelAiInpaintPlan,
        allowUnpaintedRegion: Boolean = true
    ): NovelAiPreparedInpaintMask {
        if (fullResolutionMask != null) {
            require(
                fullResolutionMask.width == plan.sourceWidth &&
                    fullResolutionMask.height == plan.sourceHeight
            ) { "重绘蒙版与规划尺寸不一致" }
        }
        val latentWidth = plan.requestSize.width / LATENT_SCALE
        val latentHeight = plan.requestSize.height / LATENT_SCALE
        val inner = plan.innerMaskBounds
        val sourcePixels = fullResolutionMask?.let { bitmap ->
            IntArray(bitmap.width * bitmap.height).also { pixels ->
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            }
        }
        val hasPaint = sourcePixels?.let { pixels ->
            var found = false
            for (y in inner.top until inner.bottom) {
                val sourceY = plan.crop.top + y
                for (x in inner.left until inner.right) {
                    val sourceX = plan.crop.left + x
                    if (isSelected(pixels[sourceY * plan.sourceWidth + sourceX], API_THRESHOLD)) {
                        found = true
                        break
                    }
                }
                if (found) break
            }
            found
        } ?: false
        require(hasPaint || allowUnpaintedRegion) { "涂抹范围为空，或蒙版没有落在聚焦框内" }
        val latentSelection = BooleanArray(latentWidth * latentHeight)
        for (y in 0 until latentHeight) {
            val cropY = ((y + 0.5f) * plan.crop.height / latentHeight).toInt()
                .coerceIn(0, plan.crop.height - 1)
            for (x in 0 until latentWidth) {
                val cropX = ((x + 0.5f) * plan.crop.width / latentWidth).toInt()
                    .coerceIn(0, plan.crop.width - 1)
                if (cropX !in inner.left until inner.right || cropY !in inner.top until inner.bottom) continue
                latentSelection[y * latentWidth + x] = if (!hasPaint) {
                    true
                } else {
                    val sourceX = plan.crop.left + cropX
                    val sourceY = plan.crop.top + cropY
                    isSelected(requireNotNull(sourcePixels)[sourceY * plan.sourceWidth + sourceX], API_THRESHOLD)
                }
            }
        }
        require(latentSelection.any { it }) { "涂抹范围太细，重绘采样后没有有效像素，请加粗蒙版" }
        val requestSelection = BooleanArray(plan.requestSize.width * plan.requestSize.height)
        for (y in 0 until plan.requestSize.height) {
            val latentY = (y / LATENT_SCALE).coerceAtMost(latentHeight - 1)
            for (x in 0 until plan.requestSize.width) {
                val latentX = (x / LATENT_SCALE).coerceAtMost(latentWidth - 1)
                requestSelection[y * plan.requestSize.width + x] =
                    latentSelection[latentY * latentWidth + latentX]
            }
        }
        return NovelAiPreparedInpaintMask(
            requestMaskBase64 = encodeBinaryMask(
                requestSelection,
                plan.requestSize.width,
                plan.requestSize.height
            ),
            blendMaskAlpha = officialBlendMask(latentSelection, latentWidth, latentHeight)
        )
    }

    private fun officialBlendMask(selection: BooleanArray, width: Int, height: Int): ByteArray {
        val dilated = BooleanArray(selection.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var selected = false
                for (dy in -DILATION_RADIUS..DILATION_RADIUS) {
                    val sampleY = y + dy
                    if (sampleY !in 0 until height) continue
                    for (dx in -DILATION_RADIUS..DILATION_RADIUS) {
                        val sampleX = x + dx
                        if (sampleX in 0 until width && selection[sampleY * width + sampleX]) {
                            selected = true
                            break
                        }
                    }
                    if (selected) break
                }
                dilated[y * width + x] = selected
            }
        }
        val scaledWidth = width * LATENT_SCALE
        val scaledHeight = height * LATENT_SCALE
        var alpha = IntArray(scaledWidth * scaledHeight)
        for (y in 0 until scaledHeight) {
            val latentY = y / LATENT_SCALE
            for (x in 0 until scaledWidth) {
                alpha[y * scaledWidth + x] =
                    if (dilated[latentY * width + x / LATENT_SCALE]) 255 else 0
            }
        }
        repeat(BLUR_ITERATIONS) {
            alpha = boxBlur(alpha, scaledWidth, scaledHeight, BLUR_RADIUS)
        }
        return ByteArray(alpha.size) { index -> alpha[index].coerceIn(0, 255).toByte() }
    }

    private fun boxBlur(source: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val horizontal = IntArray(source.size)
        for (y in 0 until height) {
            var sum = 0
            for (x in -radius..radius) {
                sum += source[y * width + x.coerceIn(0, width - 1)]
            }
            for (x in 0 until width) {
                horizontal[y * width + x] = sum / (radius * 2 + 1)
                val removeX = (x - radius).coerceIn(0, width - 1)
                val addX = (x + radius + 1).coerceIn(0, width - 1)
                sum += source[y * width + addX] - source[y * width + removeX]
            }
        }
        val output = IntArray(source.size)
        for (x in 0 until width) {
            var sum = 0
            for (y in -radius..radius) {
                sum += horizontal[y.coerceIn(0, height - 1) * width + x]
            }
            for (y in 0 until height) {
                output[y * width + x] = sum / (radius * 2 + 1)
                val removeY = (y - radius).coerceIn(0, height - 1)
                val addY = (y + radius + 1).coerceIn(0, height - 1)
                sum += horizontal[addY * width + x] - horizontal[removeY * width + x]
            }
        }
        return output
    }

    private fun encodeBinaryMask(selection: BooleanArray, width: Int, height: Int): String {
        require(selection.size == width * height) { "Inpaint 蒙版数据尺寸无效" }
        val pixels = IntArray(selection.size) { index -> if (selection[index]) Color.WHITE else Color.BLACK }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Inpaint 蒙版 PNG 编码失败" }
            Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        } finally {
            bitmap.recycle()
        }
    }

    private fun isSelected(color: Int, threshold: Int): Boolean {
        val intensity = (Color.red(color) + Color.green(color) + Color.blue(color)) / 3
        return Color.alpha(color) > threshold && intensity > threshold
    }

    private const val LATENT_SCALE = 8
    private const val API_THRESHOLD = 155
    private const val LEGACY_THRESHOLD = 128
    private const val DILATION_RADIUS = 4
    private const val BLUR_RADIUS = 20
    private const val BLUR_ITERATIONS = 2
}
