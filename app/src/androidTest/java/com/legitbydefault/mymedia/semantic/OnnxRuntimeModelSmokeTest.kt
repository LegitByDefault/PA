package com.legitbydefault.mymedia.semantic

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnnxRuntimeModelSmokeTest {
    @Test(timeout = 600_000)
    fun extractsBundledModelsAndExecutesImageAndTextInferenceOnAndroidCpu() {
        Log.i(TAG, "Starting bundled model extraction and SHA-256 verification")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val installedModels = ModelAssetInstaller.ensureInstalled(context)
        Log.i(TAG, "Model files extracted and verified: ${installedModels.modelId}")

        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(190, 55, 35))
            TinyClipEncoder(context).use { encoder ->
                Log.i(TAG, "Image and text ONNX sessions loaded")
                val imageEmbedding = encoder.encodeImage(bitmap)
                assertEquals(512, imageEmbedding.size)
                assertTrue(imageEmbedding.all { it.isFinite() })
                assertEquals(1f, imageEmbedding.sumOf { it.toDouble() * it.toDouble() }.toFloat(), 0.001f)
                Log.i(TAG, "Image preprocessing and CPU inference completed")

                val textEmbedding = encoder.encodeText("a red motorcycle parked in green grass")
                assertEquals(512, textEmbedding.size)
                assertTrue(textEmbedding.all { it.isFinite() })
                assertEquals(1f, textEmbedding.sumOf { it.toDouble() * it.toDouble() }.toFloat(), 0.001f)
                Log.i(TAG, "Tokenizer, INT4 text tower and CPU inference completed")
            }
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        private const val TAG = "MyMediaORTSmoke"
    }
}
