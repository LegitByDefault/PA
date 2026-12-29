package com.legitbydefault.mymedia.semantic

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipImagePreprocessorTest {
    @Test
    fun producesNormalizedChwTensorForSolidRedImage() {
        val bitmap = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.RED)
            val values = ClipImagePreprocessor.toNormalizedChw(bitmap)
            val plane = 224 * 224
            assertEquals(3 * plane, values.size)
            assertEquals((1f - 0.48145466f) / 0.26862954f, values[0], 0.0001f)
            assertEquals((0f - 0.4578275f) / 0.26130258f, values[plane], 0.0001f)
            assertEquals((0f - 0.40821073f) / 0.27577711f, values[2 * plane], 0.0001f)
            assertTrue(values.all { it.isFinite() })
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun centerCropsNonSquareBitmapToTheModelInputShape() {
        val bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(20, 120, 220))
            val values = ClipImagePreprocessor.toNormalizedChw(bitmap)
            assertEquals(3 * 224 * 224, values.size)
            assertTrue(values.all { it.isFinite() })
        } finally {
            bitmap.recycle()
        }
    }
}
