package com.legitbydefault.mymedia.semantic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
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

    fun encode(context: Context, encoder: TinyClipEncoder, item: MediaItem): FloatArray? {
        return when (item.kind) {
            MediaKind.PHOTO -> encodeStill(context, encoder, item.uri)
            MediaKind.GIF -> encodeAnimated(context, encoder, item.uri, fallbackToStill = true)
            MediaKind.VIDEO -> encodeAnimated(context, encoder, item.uri, fallbackToStill = false)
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

    private fun encodeAnimated(
        context: Context,
        encoder: TinyClipEncoder,
        uri: Uri,
        fallbackToStill: Boolean
    ): FloatArray? {
        val frames = extractRepresentativeFrames(context, uri)
        if (frames.isEmpty()) {
            return if (fallbackToStill) encodeStill(context, encoder, uri) else null
        }
        val vectors = ArrayList<FloatArray>(frames.size)
        frames.forEach { frame ->
            val input = if (frame.config == Bitmap.Config.HARDWARE) {
                frame.copy(Bitmap.Config.ARGB_8888, false)
            } else frame
            try {
                if (input != null) vectors += encoder.encodeImage(input)
            } finally {
                if (input !== frame) input?.recycle()
                frame.recycle()
            }
        }
        if (vectors.isEmpty()) return null
        val pooled = FloatArray(vectors.first().size)
        vectors.forEach { vector ->
            if (vector.size != pooled.size) return null
            for (index in pooled.indices) pooled[index] += vector[index] / vectors.size
        }
        return EmbeddingVectorCodec.normalize(pooled)
    }

    private fun extractRepresentativeFrames(context: Context, uri: Uri): List<Bitmap> {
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
