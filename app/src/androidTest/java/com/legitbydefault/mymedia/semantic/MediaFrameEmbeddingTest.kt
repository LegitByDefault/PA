package com.legitbydefault.mymedia.semantic

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFrameEmbeddingTest {
    @Test
    fun capsLargeVideoFramesAndReleasesTheOriginalBitmap() {
        val original = Bitmap.createBitmap(3840, 2160, Bitmap.Config.ARGB_8888)
        val scaled = MediaFrameEmbedding.limitDecodedSize(original)
        try {
            assertNotSame(original, scaled)
            assertEquals(1024, scaled.width)
            assertEquals(576, scaled.height)
            assertTrue(original.isRecycled)
        } finally {
            if (!scaled.isRecycled) scaled.recycle()
        }
    }

    @Test
    fun keepsFramesAlreadyWithinTheDecodeLimit() {
        val original = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val result = MediaFrameEmbedding.limitDecodedSize(original)
        try {
            assertEquals(original, result)
            assertEquals(800, result.width)
            assertEquals(600, result.height)
            assertTrue(!original.isRecycled)
        } finally {
            original.recycle()
        }
    }
}
