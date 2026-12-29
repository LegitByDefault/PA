package com.legitbydefault.mymedia.semantic

import android.content.Context
import android.graphics.Bitmap
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import kotlin.math.sqrt

/** Local-only TinyCLIP image/text encoder backed by the bundled ONNX models. */
class TinyClipEncoder(context: Context) : Closeable {
    private val environment = OrtEnvironment.getEnvironment()
    private val tokenizer = ClipTokenizer.fromAssets(context.applicationContext.assets)
    private val imageSession: OrtSession
    private val textSession: OrtSession
    private var closed = false

    val modelKey: String

    init {
        val files = ModelAssetInstaller.ensureInstalled(context.applicationContext)
        modelKey = files.modelKey
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        val image = try {
            environment.createSession(files.imageModel.absolutePath, options)
        } catch (error: Exception) {
            options.close()
            throw error
        }
        try {
            textSession = environment.createSession(files.textModel.absolutePath, options)
            imageSession = image
        } catch (error: Exception) {
            image.close()
            throw error
        } finally {
            options.close()
        }
    }

    @Synchronized
    fun encodeText(text: String): FloatArray {
        check(!closed) { "Encoder is closed." }
        val encoded = tokenizer.encode(text)
        OnnxTensor.createTensor(
            environment,
            longBuffer(encoded.inputIds),
            longArrayOf(1, encoded.inputIds.size.toLong())
        ).use { ids ->
            OnnxTensor.createTensor(
                environment,
                longBuffer(encoded.attentionMask),
                longArrayOf(1, encoded.attentionMask.size.toLong())
            ).use { mask ->
                textSession.run(mapOf("input_ids" to ids, "attention_mask" to mask)).use { result ->
                    return normalized((result[0].value as Array<FloatArray>)[0])
                }
            }
        }
    }

    @Synchronized
    fun encodeImage(bitmap: Bitmap): FloatArray {
        check(!closed) { "Encoder is closed." }
        val values = ClipImagePreprocessor.toNormalizedChw(bitmap)
        val buffer = ByteBuffer.allocateDirect(values.size * java.lang.Float.BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        buffer.put(values)
        buffer.flip()
        OnnxTensor.createTensor(
            environment,
            buffer,
            longArrayOf(1, 3, ClipImagePreprocessor.IMAGE_SIZE.toLong(), ClipImagePreprocessor.IMAGE_SIZE.toLong())
        ).use { tensor ->
            imageSession.run(mapOf(imageSession.inputNames.first() to tensor)).use { result ->
                return normalized((result[0].value as Array<FloatArray>)[0])
            }
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        imageSession.close()
        textSession.close()
    }

    private fun normalized(values: FloatArray): FloatArray {
        require(values.isNotEmpty() && values.all { it.isFinite() }) {
            "TinyCLIP returned an invalid embedding."
        }
        val norm = sqrt(values.sumOf { it.toDouble() * it.toDouble() })
        require(norm.isFinite() && norm > 0.0) { "TinyCLIP returned a zero embedding." }
        return FloatArray(values.size) { index -> (values[index] / norm).toFloat() }
    }

    private fun longBuffer(values: LongArray): LongBuffer {
        val buffer = ByteBuffer.allocateDirect(values.size * java.lang.Long.BYTES)
            .order(ByteOrder.nativeOrder()).asLongBuffer()
        buffer.put(values)
        buffer.flip()
        return buffer
    }
}
