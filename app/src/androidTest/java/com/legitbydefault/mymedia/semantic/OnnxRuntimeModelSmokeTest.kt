package com.legitbydefault.mymedia.semantic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnnxRuntimeModelSmokeTest {
    @Test
    fun executesBundledImageAndInt4TextTowersOnAndroidCpu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        val imageSession = createSession(context, "model/tinyclip_image.onnx", environment, options)
        val textSession = createSession(context, "model/tinyclip_text.onnx", environment, options)

        try {
            val imageBuffer = ByteBuffer.allocateDirect(3 * 224 * 224 * java.lang.Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            repeat(3 * 224 * 224) { imageBuffer.put(0f) }
            imageBuffer.flip()
            OnnxTensor.createTensor(environment, imageBuffer, longArrayOf(1, 3, 224, 224)).use { tensor ->
                imageSession.run(mapOf(imageSession.inputNames.first() to tensor)).use { result ->
                    val embedding = result[0].value as Array<FloatArray>
                    assertEquals(1, embedding.size)
                    assertEquals(512, embedding[0].size)
                    assertTrue(embedding[0].all { it.isFinite() })
                }
            }

            val encoded = ClipTokenizer.fromAssets(context.assets)
                .encode("a red motorcycle parked in green grass")
            OnnxTensor.createTensor(environment, longBuffer(encoded.inputIds), longArrayOf(1, 77)).use { idsTensor ->
                OnnxTensor.createTensor(environment, longBuffer(encoded.attentionMask), longArrayOf(1, 77)).use { maskTensor ->
                    val inputs = mapOf("input_ids" to idsTensor, "attention_mask" to maskTensor)
                    textSession.run(inputs).use { result ->
                        val embedding = result[0].value as Array<FloatArray>
                        assertEquals(1, embedding.size)
                        assertEquals(512, embedding[0].size)
                        assertTrue(embedding[0].all { it.isFinite() })
                    }
                }
            }
        } finally {
            imageSession.close()
            textSession.close()
            options.close()
        }
    }

    private fun longBuffer(values: LongArray): LongBuffer {
        val buffer = ByteBuffer.allocateDirect(values.size * java.lang.Long.BYTES)
            .order(ByteOrder.nativeOrder()).asLongBuffer()
        values.forEach(buffer::put)
        buffer.flip()
        return buffer
    }

    private fun createSession(
        context: Context,
        assetPath: String,
        environment: OrtEnvironment,
        options: OrtSession.SessionOptions
    ): OrtSession {
        val file = File(context.cacheDir, assetPath.substringAfterLast('/'))
        context.assets.open(assetPath).use { input ->
            file.outputStream().use { output -> input.copyTo(output, 1024 * 1024) }
        }
        return environment.createSession(file.absolutePath, options)
    }
}
