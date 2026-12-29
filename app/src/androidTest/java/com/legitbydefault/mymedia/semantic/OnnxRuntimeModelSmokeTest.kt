package com.legitbydefault.mymedia.semantic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnnxRuntimeModelSmokeTest {
    @Test(timeout = 600_000)
    fun executesBundledImageAndInt4TextTowersOnAndroidCpu() {
        Log.i(TAG, "Starting bundled model extraction and SHA-256 verification")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        val installedModels = ModelAssetInstaller.ensureInstalled(context)
        Log.i(TAG, "Model files extracted and verified")
        val imageSession = environment.createSession(installedModels.imageModel.absolutePath, options)
        val textSession = environment.createSession(installedModels.textModel.absolutePath, options)
        Log.i(TAG, "Image and text ONNX sessions loaded")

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
            Log.i(TAG, "Image tower CPU inference completed")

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
                    Log.i(TAG, "INT4 text tower CPU inference completed")
                }
            }
        } finally {
            imageSession.close()
            textSession.close()
            options.close()
        }
    }

    companion object {
        private const val TAG = "MyMediaORTSmoke"
    }

    private fun longBuffer(values: LongArray): LongBuffer {
        val buffer = ByteBuffer.allocateDirect(values.size * java.lang.Long.BYTES)
            .order(ByteOrder.nativeOrder()).asLongBuffer()
        values.forEach(buffer::put)
        buffer.flip()
        return buffer
    }

}
