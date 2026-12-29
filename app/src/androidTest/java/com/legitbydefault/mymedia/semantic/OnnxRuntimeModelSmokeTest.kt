package com.legitbydefault.mymedia.semantic

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import com.legitbydefault.mymedia.MediaItem
import com.legitbydefault.mymedia.MediaKind
import java.io.File
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnnxRuntimeModelSmokeTest {
    @Test(timeout = 600_000)
    fun extractsBundledModelsAndExecutesImageAndTextInferenceOnAndroidCpu() {
        Log.i(TAG, "Starting bundled model extraction and SHA-256 verification")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expectedModelKey = ModelAssetInstaller.modelKey(context)
        val installedModels = ModelAssetInstaller.ensureInstalled(context)
        Log.i(TAG, "Model files extracted and verified: ${installedModels.modelId}")

        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(190, 55, 35))
            TinyClipEncoder(context).use { encoder ->
                assertEquals(expectedModelKey, encoder.modelKey)
                Log.i(TAG, "Image and text ONNX sessions loaded")
                val imageEmbedding = encoder.encodeImage(bitmap)
                assertEquals(512, imageEmbedding.size)
                assertTrue(imageEmbedding.all { it.isFinite() })
                assertEquals(1f, imageEmbedding.sumOf { it.toDouble() * it.toDouble() }.toFloat(), 0.001f)
                Log.i(TAG, "Image preprocessing and CPU inference completed")

                val imageFile = File(context.cacheDir, "tinyclip-frame-smoke.png")
                try {
                    imageFile.outputStream().use { output ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    }
                    val mediaItem = MediaItem(
                        id = 1L,
                        uri = Uri.fromFile(imageFile),
                        name = imageFile.name,
                        mimeType = "image/png",
                        dateAdded = 1L,
                        bucketId = null,
                        bucketName = null,
                        relativePath = null,
                        kind = MediaKind.PHOTO,
                        dateModified = imageFile.lastModified() / 1_000L,
                        sizeBytes = imageFile.length()
                    )
                    val frameEmbedding = MediaFrameEmbedding.encode(context, encoder, mediaItem)
                    assertNotNull(frameEmbedding)
                    assertEquals(512, frameEmbedding!!.size)
                    assertTrue(frameEmbedding.all { it.isFinite() })
                } finally {
                    imageFile.delete()
                }
                Log.i(TAG, "MediaStore-style still-image decode and embedding completed")

                val gifFile = File(context.cacheDir, "tinyclip-animated-smoke.gif")
                try {
                    InstrumentationRegistry.getInstrumentation().context.assets
                        .open("animated-sample.gif").use { input ->
                            gifFile.outputStream().use { output -> input.copyTo(output) }
                        }
                    val gifUri = Uri.fromFile(gifFile)
                    val gifFrames = MediaFrameEmbedding.decodeGifFrames(context, gifUri)
                    assertTrue("Expected multiple decoded GIF frames", gifFrames.size >= 2)
                    gifFrames.forEach { it.recycle() }
                    val gifItem = MediaItem(
                        id = 2L,
                        uri = gifUri,
                        name = gifFile.name,
                        mimeType = "image/gif",
                        dateAdded = 2L,
                        bucketId = null,
                        bucketName = null,
                        relativePath = null,
                        kind = MediaKind.GIF,
                        dateModified = gifFile.lastModified() / 1_000L,
                        sizeBytes = gifFile.length()
                    )
                    val gifEmbedding = MediaFrameEmbedding.encode(context, encoder, gifItem)
                    assertNotNull(gifEmbedding)
                    assertEquals(512, gifEmbedding!!.size)
                } finally {
                    gifFile.delete()
                }
                Log.i(TAG, "Animated GIF frame sampling and embedding completed")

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
