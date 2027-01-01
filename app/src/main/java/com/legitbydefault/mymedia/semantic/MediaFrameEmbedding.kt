package com.legitbydefault.mymedia.semantic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.legitbydefault.mymedia.EmbeddingVectorCodec
import com.legitbydefault.mymedia.MediaItem
import com.legitbydefault.mymedia.MediaKind
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Extracts representative visual frames and pools them into one per-item embedding. */
internal object MediaFrameEmbedding {
    private const val MAX_DECODED_SIDE = 1024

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
            // Animated GIFs must be decoded as Drawables; decodeBitmap rejects animated
            // sources on Android. Do not start the animation: draw its initial frame
            // into a bounded software bitmap for deterministic indexing.
            val source = imageSource(context, uri) ?: return emptyList()
            val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val scale = minOf(1.0, MAX_DECODED_SIDE.toDouble() / max(width, height))
                val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
                val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
                decoder.setTargetSize(targetWidth, targetHeight)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val width = drawable.intrinsicWidth.coerceAtLeast(1)
            val height = drawable.intrinsicHeight.coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                drawable.setBounds(0, 0, width, height)
                drawable.draw(Canvas(bitmap))
                listOf(bitmap)
            } catch (error: Exception) {
                bitmap.recycle()
                throw error
            }
        } catch (error: SecurityException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "ImageDecoder GIF frame extraction failed; trying bounded BitmapFactory fallback", error)
            decodeGifWithBitmapFactory(context, uri)?.let(::listOf) ?: emptyList()
        }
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
