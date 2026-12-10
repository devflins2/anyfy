package com.example.ui.components

import android.graphics.Bitmap
import coil.size.Size
import coil.transform.Transformation

/**
 * Fast pure-Kotlin Coil transformation producing a smooth, desaturated monochrome
 * blurred ambient backdrop across all Android API levels (26+).
 * Downsampling prior to separable box blurring eliminates oversized text artifacts
 * and sharp cover-art edges while keeping GPU/CPU overhead minimal.
 */
class BackdropBlurTransformation(
    private val targetMaxDim: Int = 96,
    private val blurRadius: Int = 14,
    private val saturation: Float = 0.22f
) : Transformation {

    override val cacheKey: String = "backdrop_blur_${targetMaxDim}_${blurRadius}_${saturation}"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val srcWidth = input.width.coerceAtLeast(1)
        val srcHeight = input.height.coerceAtLeast(1)
        val scale = targetMaxDim.toFloat() / maxOf(srcWidth, srcHeight).toFloat()
        val dstWidth = (srcWidth * scale).toInt().coerceIn(8, targetMaxDim)
        val dstHeight = (srcHeight * scale).toInt().coerceIn(8, targetMaxDim)

        val scaled = Bitmap.createScaledBitmap(input, dstWidth, dstHeight, true)
        val working = if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
            scaled
        } else {
            val copy = scaled.copy(Bitmap.Config.ARGB_8888, true)
            if (scaled !== input && scaled !== copy) scaled.recycle()
            copy
        }

        applyBoxBlurInPlace(
            bitmap = working,
            radius = blurRadius.coerceIn(1, 24),
            passes = 2,
            saturation = saturation.coerceIn(0f, 1f)
        )
        return working
    }

    companion object {
        /**
         * Separable horizontal + vertical sliding-window box blur run in two passes
         * followed by luminance-preserving monochrome desaturation, working consistently
         * across all Android API levels (26+) and JVM environments without RenderScript.
         */
        internal fun applyBoxBlurInPlace(
            bitmap: Bitmap,
            radius: Int,
            passes: Int = 2,
            saturation: Float = 1f
        ) {
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 2 || h <= 2 || radius <= 0) return

            val pixels = IntArray(w * h)
            val temp = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            val div = (2 * radius) + 1
            repeat(passes) {
                // Horizontal pass: pixels -> temp
                for (y in 0 until h) {
                    val rowOffset = y * w
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dx in -radius..radius) {
                        val px = pixels[rowOffset + dx.coerceIn(0, w - 1)]
                        rSum += (px shr 16) and 0xFF
                        gSum += (px shr 8) and 0xFF
                        bSum += px and 0xFF
                    }
                    for (x in 0 until w) {
                        val baseAlpha = (pixels[rowOffset + x] ushr 24) and 0xFF
                        temp[rowOffset + x] = (baseAlpha shl 24) or
                            ((rSum / div) shl 16) or
                            ((gSum / div) shl 8) or
                            (bSum / div)
                        val removeX = (x - radius).coerceIn(0, w - 1)
                        val addX = (x + radius + 1).coerceIn(0, w - 1)
                        val pOut = pixels[rowOffset + removeX]
                        val pIn = pixels[rowOffset + addX]
                        rSum += ((pIn shr 16) and 0xFF) - ((pOut shr 16) and 0xFF)
                        gSum += ((pIn shr 8) and 0xFF) - ((pOut shr 8) and 0xFF)
                        bSum += (pIn and 0xFF) - (pOut and 0xFF)
                    }
                }
                // Vertical pass: temp -> pixels
                for (x in 0 until w) {
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dy in -radius..radius) {
                        val px = temp[dy.coerceIn(0, h - 1) * w + x]
                        rSum += (px shr 16) and 0xFF
                        gSum += (px shr 8) and 0xFF
                        bSum += px and 0xFF
                    }
                    for (y in 0 until h) {
                        val idx = y * w + x
                        val baseAlpha = (temp[idx] ushr 24) and 0xFF
                        pixels[idx] = (baseAlpha shl 24) or
                            ((rSum / div) shl 16) or
                            ((gSum / div) shl 8) or
                            (bSum / div)
                        val removeY = (y - radius).coerceIn(0, h - 1)
                        val addY = (y + radius + 1).coerceIn(0, h - 1)
                        val pOut = temp[removeY * w + x]
                        val pIn = temp[addY * w + x]
                        rSum += ((pIn shr 16) and 0xFF) - ((pOut shr 16) and 0xFF)
                        gSum += ((pIn shr 8) and 0xFF) - ((pOut shr 8) and 0xFF)
                        bSum += (pIn and 0xFF) - (pOut and 0xFF)
                    }
                }
            }
            val clampedSat = saturation.coerceIn(0f, 1f)
            if (clampedSat < 0.99f) {
                for (i in pixels.indices) {
                    val px = pixels[i]
                    val a = (px ushr 24) and 0xFF
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    val luma = 0.299f * r + 0.587f * g + 0.114f * b
                    val outR = (luma + clampedSat * (r - luma)).toInt().coerceIn(0, 255)
                    val outG = (luma + clampedSat * (g - luma)).toInt().coerceIn(0, 255)
                    val outB = (luma + clampedSat * (b - luma)).toInt().coerceIn(0, 255)
                    pixels[i] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }
}
