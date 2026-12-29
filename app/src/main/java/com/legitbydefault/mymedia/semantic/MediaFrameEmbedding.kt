package com.legitbydefault.mymedia.semantic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.legitbydefault.mymedia.EmbeddingVectorCodec
import com.legitbydefault.mymedia.MediaItem
import com.legitbydefault.mymedia.MediaKind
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

    @Suppress("DEPRECATION")
    internal fun decodeGifFrames(context: Context, uri: Uri): List<Bitmap> {
        val movie = try {
            context.contentResolver.openInputStream(uri)?.use { Movie.decodeStream(it) }
        } catch (error: SecurityException) {
            throw error
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val sourceWidth = movie.width().coerceAtLeast(1)
        val sourceHeight = movie.height().coerceAtLeast(1)
        val scale = minOf(1.0, MAX_DECODED_SIDE.toDouble() / max(sourceWidth, sourceHeight))
        val targetWidth = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        val duration = movie.duration().coerceAtLeast(0)
        val lastFrameTime = (duration - 1).coerceAtLeast(0)
        val sampleTimes = if (duration > 1) {
            listOf(0, duration / 2, lastFrameTime).distinct()
        } else listOf(0)

        val frames = ArrayList<Bitmap>(sampleTimes.size)
        return try {
            sampleTimes.forEach { time ->
                movie.setTime(time)
                val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.scale(
                    targetWidth.toFloat() / sourceWidth,
                    targetHeight.toFloat() / sourceHeight
                )
                movie.draw(canvas, 0f, 0f)
                frames += bitmap
            }
            frames
        } catch (error: SecurityException) {
            frames.forEach { it.recycle() }
            throw error
        } catch (error: Exception) {
            frames.forEach { it.recycle() }
            emptyList()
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

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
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
