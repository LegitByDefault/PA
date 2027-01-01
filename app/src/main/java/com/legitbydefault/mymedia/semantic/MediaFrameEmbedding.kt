package com.legitbydefault.mymedia.semantic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.legitbydefault.mymedia.EmbeddingVectorCodec
import com.legitbydefault.mymedia.MediaItem
import com.legitbydefault.mymedia.MediaKind
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/** Extracts representative visual frames and pools them into one per-item embedding. */
internal object MediaFrameEmbedding {
    private const val MAX_DECODED_SIDE = 1024
    private const val MAX_GIF_FRAMES = 3
    private const val MAX_GIF_SAMPLE_WINDOW_MS = 3_000L

    /** Takes ownership of a decoded frame and caps retained frame memory before preprocessing. */
    internal fun limitDecodedSize(bitmap: Bitmap): Bitmap {
        val longestSide = max(bitmap.width, bitmap.height)
        if (longestSide <= MAX_DECODED_SIDE) return bitmap
        val scale = MAX_DECODED_SIDE.toDouble() / longestSide
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    fun encode(context: Context, encoder: TinyClipEncoder, item: MediaItem): FloatArray? {
        return when (item.kind) {
            MediaKind.PHOTO -> encodeStill(context, encoder, item.uri)
            MediaKind.GIF -> encodeGif(context, encoder, item.uri)
            MediaKind.VIDEO -> encodeFrames(encoder, extractVideoFrames(context, item.uri))
        }
    }

    private fun encodeStill(context: Context, encoder: TinyClipEncoder, uri: Uri): FloatArray? {
        val bitmap = decodeBitmap(context, uri) ?: return null
        return try {
            encoder.encodeImage(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun encodeGif(context: Context, encoder: TinyClipEncoder, uri: Uri): FloatArray? {
        val frames = decodeGifFrames(context, uri)
        return if (frames.isEmpty()) encodeStill(context, encoder, uri) else encodeFrames(encoder, frames)
    }

    /**
     * Decodes the first GIF frame with ImageDecoder. The legacy Movie API can segfault
     * in Android 15's native HWUI path when drawing into a software bitmap. A stable
     * representative frame keeps GIF indexing/search available without risking a
     * process-wide native crash.
     */
    internal fun decodeGifFrames(context: Context, uri: Uri): List<Bitmap> {
        return try {
            decodeAnimatedGifFrames(context, uri).also { frames ->
                if (frames.isEmpty()) Log.w(TAG, "Animated GIF decoder produced no frames")
            }
        } catch (error: SecurityException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "AnimatedImageDrawable sampling failed; trying bounded first-frame fallback", error)
            decodeGifWithBitmapFactory(context, uri)?.let(::listOf) ?: emptyList()
        }
    }

    /**
     * Samples up to three frames from an animated GIF on the main looper. AnimatedImageDrawable
     * advances through its Drawable.Callback scheduling contract; the worker waits off-main
     * while the main looper draws bounded software bitmaps at representative animation offsets.
     */
    private fun decodeAnimatedGifFrames(context: Context, uri: Uri): List<Bitmap> {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw IllegalStateException("GIF frame sampling must not block the main thread")
        }
        val handler = Handler(Looper.getMainLooper())
        val completed = CountDownLatch(1)
        val result = AtomicReference<List<Bitmap>>(emptyList())
        val failure = AtomicReference<Exception?>(null)
        val timeoutReference = AtomicReference<Runnable?>(null)
        handler.post {
            val frames = mutableListOf<Bitmap>()
            var animated: AnimatedImageDrawable? = null
            try {
                val source = imageSource(context, uri)
                    ?: throw IllegalArgumentException("GIF source is unavailable")
                val decoded = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                    val width = info.size.width
                    val height = info.size.height
                    val scale = minOf(1.0, MAX_DECODED_SIDE.toDouble() / max(width, height))
                    decoder.setTargetSize(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1)
                    )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                animated = decoded as? AnimatedImageDrawable
                    ?: throw IllegalArgumentException("GIF decoder did not return an animated drawable")
                val drawable = animated!!
                val width = drawable.intrinsicWidth.coerceAtLeast(1)
                val height = drawable.intrinsicHeight.coerceAtLeast(1)
                drawable.setBounds(0, 0, width, height)
                drawable.callback = object : Drawable.Callback {
                    override fun invalidateDrawable(who: Drawable) = Unit
                    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                        handler.postAtTime(what, `when`)
                    }
                    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                        handler.removeCallbacks(what)
                    }
                }
                fun captureFrame() {
                    if (frames.size >= MAX_GIF_FRAMES) return
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        drawable.draw(Canvas(bitmap))
                        frames += bitmap
                    } catch (error: Exception) {
                        bitmap.recycle()
                        throw error
                    }
                }
                captureFrame()
                // AnimatedImageDrawable exposes no total-duration property. Use fixed,
                // bounded offsets so frame sampling works across Android API levels and
                // looping/non-looping GIFs without parsing container metadata ourselves.
                val sampleTimes = listOf(100L, 250L)
                    .filter { it <= MAX_GIF_SAMPLE_WINDOW_MS }
                drawable.start()
                var remaining = sampleTimes.size
                sampleTimes.forEach { sampleAt ->
                    handler.postDelayed({
                        try {
                            captureFrame()
                        } catch (error: Exception) {
                            failure.compareAndSet(null, error)
                        }
                        remaining -= 1
                        if (remaining == 0) {
                            drawable.stop()
                            drawable.callback = null
                            result.set(frames.toList())
                            completed.countDown()
                        }
                    }, sampleAt)
                }
                val timeout = Runnable {
                    drawable.stop()
                    drawable.callback = null
                    result.set(frames.toList())
                    completed.countDown()
                }
                timeoutReference.set(timeout)
                handler.postDelayed(timeout, MAX_GIF_SAMPLE_WINDOW_MS + 500L)
            } catch (error: Exception) {
                animated?.stop()
                animated?.callback = null
                frames.forEach { if (!it.isRecycled) it.recycle() }
                failure.set(error)
                completed.countDown()
            }
        }
        if (!completed.await(MAX_GIF_SAMPLE_WINDOW_MS + 2_000L, TimeUnit.MILLISECONDS)) {
            throw IllegalStateException("Timed out while sampling animated GIF frames")
        }
        timeoutReference.get()?.let(handler::removeCallbacks)
        failure.get()?.let { error ->
            result.get().forEach { if (!it.isRecycled) it.recycle() }
            throw error
        }
        return result.get()
    }

    /**
     * Some Android builds reject animated sources in decodeDrawable. BitmapFactory's
     * GIF codec can still return the first frame; decode bounds first so large source
     * files cannot allocate an unbounded bitmap during indexing.
     */
    private fun decodeGifWithBitmapFactory(context: Context, uri: Uri): Bitmap? {
        fun open(): java.io.InputStream? {
            return if (uri.scheme == "file") {
                val path = uri.path ?: return null
                File(path).inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            }
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = open() ?: return null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while (max(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_DECODED_SIDE * 2) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = open()?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
            limitDecodedSize(decoded)
        } catch (error: SecurityException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "BitmapFactory GIF fallback failed", error)
            null
        }
    }

    private fun extractVideoFrames(context: Context, uri: Uri): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val durationUs = durationMs * 1_000L
            val positions = if (durationUs > 0L) {
                listOf(0L, durationUs / 2L, max(0L, durationUs - 1L)).distinct()
            } else listOf(0L)
            positions.mapNotNull { position ->
                try {
                    retriever.getFrameAtTime(position, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?.let(::limitDecodedSize)
                } catch (error: SecurityException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        } catch (error: SecurityException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun encodeFrames(encoder: TinyClipEncoder, frames: List<Bitmap>): FloatArray? {
        if (frames.isEmpty()) return null
        val vectors = ArrayList<FloatArray>(frames.size)
        try {
            frames.forEach { frame ->
                val input = if (frame.config == Bitmap.Config.HARDWARE) {
                    frame.copy(Bitmap.Config.ARGB_8888, false)
                } else frame
                try {
                    if (input != null) {
                        try {
                            vectors += encoder.encodeImage(input)
                        } catch (error: SecurityException) {
                            throw error
                        } catch (_: Exception) {
                            // Keep valid frames even when one decoded frame cannot be encoded.
                        }
                    }
                } finally {
                    if (input !== frame) input?.recycle()
                    frame.recycle()
                }
            }
        } finally {
            frames.forEach { if (!it.isRecycled) it.recycle() }
        }
        if (vectors.isEmpty()) return null
        val pooled = FloatArray(vectors.first().size)
        vectors.forEach { vector ->
            if (vector.size != pooled.size) return null
            for (index in pooled.indices) pooled[index] += vector[index] / vectors.size
        }
        return EmbeddingVectorCodec.normalize(pooled)
    }

    private const val TAG = "MediaFrameEmbedding"

    private fun imageSource(context: Context, uri: Uri): ImageDecoder.Source? {
        return if (uri.scheme == "file") {
            val path = uri.path ?: return null
            ImageDecoder.createSource(File(path))
        } else {
            ImageDecoder.createSource(context.contentResolver, uri)
        }
    }

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            // ImageDecoder's ContentResolver source is for content/resource URIs. The
            // instrumentation smoke test and app-owned cache files use file:// URIs.
            val source = imageSource(context, uri) ?: return null
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val scale = minOf(1.0, MAX_DECODED_SIDE.toDouble() / max(width, height))
                val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
                val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
                decoder.setTargetSize(targetWidth, targetHeight)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (error: SecurityException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }
}
