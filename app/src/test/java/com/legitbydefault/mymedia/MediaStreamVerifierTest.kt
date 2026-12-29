package com.legitbydefault.mymedia

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MediaStreamVerifierAdditionalTest {
    @Test
    fun verifiesAnExactCopy() {
        val original = ByteArray(256 * 1024 + 17) { (it % 251).toByte() }
        val destination = ByteArrayOutputStream()
        val fingerprint = MediaStreamVerifier.copyAndFingerprint(
            ByteArrayInputStream(original), destination
        )

        assertEquals(original.size.toLong(), fingerprint.byteCount)
        assertArrayEquals(original, destination.toByteArray())
        MediaStreamVerifier.verify(ByteArrayInputStream(destination.toByteArray()), fingerprint)
    }

    @Test
    fun rejectsTruncatedDestination() {
        val original = "original media bytes".toByteArray()
        val fingerprint = MediaStreamVerifier.copyAndFingerprint(
            ByteArrayInputStream(original), ByteArrayOutputStream()
        )
        assertThrows(IOException::class.java) {
            MediaStreamVerifier.verify(ByteArrayInputStream("short".toByteArray()), fingerprint)
        }
    }

    @Test
    fun rejectsSameLengthCorruption() {
        val original = "original media bytes".toByteArray()
        val fingerprint = MediaStreamVerifier.copyAndFingerprint(
            ByteArrayInputStream(original), ByteArrayOutputStream()
        )
        val corrupted = original.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        assertThrows(IOException::class.java) {
            MediaStreamVerifier.verify(ByteArrayInputStream(corrupted), fingerprint)
        }
    }
}
