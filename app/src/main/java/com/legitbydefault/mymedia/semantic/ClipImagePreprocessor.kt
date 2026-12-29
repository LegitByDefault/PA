package com.legitbydefault.mymedia.semantic

import android.graphics.Bitmap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Converts an Android bitmap to the normalized CHW float tensor expected by TinyCLIP.
 * Uses CLIP's 224px shortest-edge resize and center crop with a separable bicubic
 * resampler (a = -0.5), matching the pinned Hugging Face/Pillow preprocessing.
 */
internal object ClipImagePreprocessor {
    const val IMAGE_SIZE = 224
    private val mean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val std = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    private data class Contributions(val indices: IntArray, val weights: FloatArray)

    fun toNormalizedChw(source: Bitmap): FloatArray {
        require(!source.isRecycled) { "Source bitmap has been recycled." }
        require(source.width > 0 && source.height > 0) { "Source bitmap is empty." }

        val scale = IMAGE_SIZE.toDouble() / minOf(source.width, source.height)
        val resizedWidth = if (source.width >= source.height) {
            max(IMAGE_SIZE, (source.width * scale).toInt())
        } else IMAGE_SIZE
        val resizedHeight = if (source.height >= source.width) {
            max(IMAGE_SIZE, (source.height * scale).toInt())
        } else IMAGE_SIZE
        val cropLeft = centerOffset(resizedWidth)
        val cropTop = centerOffset(resizedHeight)

        val sourcePixels = IntArray(source.width * source.height)
        source.getPixels(sourcePixels, 0, source.width, 0, 0, source.width, source.height)

        val xContributions = Array(resizedWidth) { index ->
            contributions(source.width, resizedWidth, index)
        }
        val horizontal = IntArray(resizedWidth * source.height)
        for (y in 0 until source.height) {
            val sourceRow = y * source.width
            val targetRow = y * resizedWidth
            for (x in 0 until resizedWidth) {
                val contribution = xContributions[x]
                var red = 0.0
                var green = 0.0
                var blue = 0.0
                for (sample in contribution.indices.indices) {
                    val pixel = sourcePixels[sourceRow + contribution.indices[sample]]
                    val weight = contribution.weights[sample].toDouble()
                    red += ((pixel shr 16) and 0xff) * weight
                    green += ((pixel shr 8) and 0xff) * weight
                    blue += (pixel and 0xff) * weight
                }
                horizontal[targetRow + x] = pack(red, green, blue)
            }
        }

        val yContributions = Array(IMAGE_SIZE) { index ->
            contributions(source.height, resizedHeight, cropTop + index)
        }
        val output = FloatArray(3 * IMAGE_SIZE * IMAGE_SIZE)
        val planeSize = IMAGE_SIZE * IMAGE_SIZE
        for (y in 0 until IMAGE_SIZE) {
            val contribution = yContributions[y]
            for (x in 0 until IMAGE_SIZE) {
                var red = 0.0
                var green = 0.0
                var blue = 0.0
                for (sample in contribution.indices.indices) {
                    val pixel = horizontal[contribution.indices[sample] * resizedWidth + cropLeft + x]
                    val weight = contribution.weights[sample].toDouble()
                    red += ((pixel shr 16) and 0xff) * weight
                    green += ((pixel shr 8) and 0xff) * weight
                    blue += (pixel and 0xff) * weight
                }
                val pixel = pack(red, green, blue)
                val index = y * IMAGE_SIZE + x
                output[index] = ((((pixel shr 16) and 0xff) / 255f) - mean[0]) / std[0]
                output[planeSize + index] = ((((pixel shr 8) and 0xff) / 255f) - mean[1]) / std[1]
                output[2 * planeSize + index] = (((pixel and 0xff) / 255f) - mean[2]) / std[2]
            }
        }
        return output
    }

    private fun centerOffset(size: Int): Int = round((size - IMAGE_SIZE) / 2.0).toInt()

    private fun contributions(sourceSize: Int, destinationSize: Int, destinationIndex: Int): Contributions {
        val filterScale = max(1.0, sourceSize.toDouble() / destinationSize.toDouble())
        val center = (destinationIndex + 0.5) * sourceSize.toDouble() / destinationSize.toDouble() - 0.5
        val support = 2.0 * filterScale
        val first = ceil(center - support).toInt()
        val last = floor(center + support).toInt()
        val indices = IntArray(last - first + 1)
        val weights = FloatArray(indices.size)
        var total = 0.0
        for (offset in indices.indices) {
            val sourceIndex = first + offset
            val weight = cubic((center - sourceIndex) / filterScale) / filterScale
            indices[offset] = sourceIndex.coerceIn(0, sourceSize - 1)
            weights[offset] = weight.toFloat()
            total += weight
        }
        if (total != 0.0) {
            for (index in weights.indices) weights[index] = (weights[index] / total).toFloat()
        }
        return Contributions(indices, weights)
    }

    private fun cubic(value: Double): Double {
        val x = kotlin.math.abs(value)
        return when {
            x < 1.0 -> 1.5 * x * x * x - 2.5 * x * x + 1.0
            x < 2.0 -> -0.5 * x * x * x + 2.5 * x * x - 4.0 * x + 2.0
            else -> 0.0
        }
    }

    private fun pack(red: Double, green: Double, blue: Double): Int {
        val r = red.roundToInt().coerceIn(0, 255)
        val g = green.roundToInt().coerceIn(0, 255)
        val b = blue.roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }
}
