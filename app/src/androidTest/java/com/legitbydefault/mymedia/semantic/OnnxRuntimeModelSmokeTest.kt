package com.legitbydefault.mymedia.semantic

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Log
import android.os.SystemClock
import android.util.Base64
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
    @Test(timeout = 300_000)
    fun extractsBundledModelsAndExecutesImageAndTextInferenceOnAndroidCpu() {
        Log.i(TAG, "PHASE 1/7: starting bundled model extraction and SHA-256 verification")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expectedModelKey = ModelAssetInstaller.modelKey(context)
        val installedModels = ModelAssetInstaller.ensureInstalled(context)
        Log.i(TAG, "PHASE 1/7 COMPLETE: model files extracted and verified: ${installedModels.modelId}")

        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(190, 55, 35))
            Log.i(TAG, "PHASE 2/7: opening ONNX Runtime sessions (image + text)")
            TinyClipEncoder(context).use { encoder ->
                assertEquals(expectedModelKey, encoder.modelKey)
                Log.i(TAG, "PHASE 2/7 COMPLETE: image and text ONNX sessions loaded")
                Log.i(TAG, "PHASE 3/7: starting image-tower CPU inference")
                val imageEmbedding = encoder.encodeImage(bitmap)
                assertEquals(512, imageEmbedding.size)
                assertTrue(imageEmbedding.all { it.isFinite() })
                assertEquals(1f, imageEmbedding.sumOf { it.toDouble() * it.toDouble() }.toFloat(), 0.001f)
                Log.i(TAG, "PHASE 3/7 COMPLETE: image-tower CPU inference completed")
                // Warmed-up on-device model latency sample. Report measurements without
                // imposing brittle timing thresholds on shared hosted emulator hardware.
                val imageLatencyMs = (1..7).map {
                    val started = SystemClock.elapsedRealtimeNanos()
                    encoder.encodeImage(bitmap)
                    (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
                }.sorted()
                val textLatencyMs = (1..7).map {
                    val started = SystemClock.elapsedRealtimeNanos()
                    encoder.encodeText("a red motorcycle parked in green grass")
                    (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
                }.sorted()
                Log.i(TAG, "PERF warmed image encode ms median=${imageLatencyMs[3]} p95=${imageLatencyMs[6]}; text encode ms median=${textLatencyMs[3]} p95=${textLatencyMs[6]}")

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
                    Log.i(TAG, "PHASE 4/7: starting still-image decode and embedding")
                    val frameEmbedding = MediaFrameEmbedding.encode(context, encoder, mediaItem)
                    assertNotNull(frameEmbedding)
                    assertEquals(512, frameEmbedding!!.size)
                    assertTrue(frameEmbedding.all { it.isFinite() })
                } finally {
                    imageFile.delete()
                }
                Log.i(TAG, "PHASE 4/7 COMPLETE: still-image decode and embedding completed")

                val gifFile = File(context.cacheDir, "tinyclip-animated-smoke.gif")
                try {
                    // Keep the smoke fixture self-contained and valid. The previous
                    // checked-in GIF was truncated inside its first image-data sub-block.
                    val gifBytes = Base64.decode(ANIMATED_GIF_FIXTURE_BASE64, Base64.DEFAULT)
                    gifFile.outputStream().use { output -> output.write(gifBytes) }
                    assertTrue("Generated GIF fixture is empty", gifFile.length() > 0L)
                    val gifUri = Uri.fromFile(gifFile)
                    Log.i(TAG, "PHASE 5/7: starting animated GIF frame decode")
                    val gifFrames = MediaFrameEmbedding.decodeGifFrames(context, gifUri)
                    assertTrue("Expected multiple sampled frames from the animated GIF", gifFrames.size >= 2)
                    assertTrue("GIF samples should be bounded to three frames", gifFrames.size <= 3)
                    // Timed samples can land on the same frame as the initial capture
                    // because GIF delays are quantized and emulator scheduling is not exact.
                    // Require at least one later sample to show a genuinely different frame.
                    assertTrue(
                        "Animated GIF sampling must include at least one distinct later frame",
                        gifFrames.drop(1).any { later -> !gifFrames.first().sameAs(later) }
                    )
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
                    Log.i(TAG, "PHASE 6/7: starting GIF frame embedding")
                    val gifEmbedding = MediaFrameEmbedding.encode(context, encoder, gifItem)
                    assertNotNull(gifEmbedding)
                    assertEquals(512, gifEmbedding!!.size)
                } finally {
                    gifFile.delete()
                }
                Log.i(TAG, "PHASE 6/7 COMPLETE: GIF frame sampling and embedding completed")

                Log.i(TAG, "PHASE 7/7: starting tokenizer + INT4 text-tower CPU inference")
                val textEmbedding = encoder.encodeText("a red motorcycle parked in green grass")
                assertEquals(512, textEmbedding.size)
                assertTrue(textEmbedding.all { it.isFinite() })
                assertEquals(1f, textEmbedding.sumOf { it.toDouble() * it.toDouble() }.toFloat(), 0.001f)
                Log.i(TAG, "PHASE 7/7 COMPLETE: tokenizer + INT4 text-tower CPU inference completed")
            }
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        private const val TAG = "MyMediaORTSmoke"
        private const val ANIMATED_GIF_FIXTURE_BASE64 =
            "R0lGODlhIAAgAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAAIAAgAAAINQABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyBDihxJsqTJkyhTqlzJUmRAACH5BAEKAAEALAAAAAAgACAAgQD/AAAAAAAAAAAAAAg1AAEIHEiwoMGDCBMqXMiwocOHECNKnEixosWLGDNq3Mixo8ePIEOKHEmypMmTKFOqXMlSZEAAOw=="
    }
}
