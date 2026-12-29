package com.legitbydefault.mymedia

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaScanOrderPolicyTest {
    @Test
    fun acceptsOnlyScansNewerThanTheLastCommittedScan() {
        assertTrue(MediaScanOrderPolicy.shouldCommit(101L, 100L))
        assertFalse(MediaScanOrderPolicy.shouldCommit(100L, 100L))
        assertFalse(MediaScanOrderPolicy.shouldCommit(99L, 100L))
    }

    @Test
    fun acceptsFirstScanWhenNoPriorScanExists() {
        assertTrue(MediaScanOrderPolicy.shouldCommit(1L, 0L))
    }
}

class MediaStreamVerifierTest {
    @Test
    fun copiesAndVerifiesExactContent() {
        val original = ByteArray(300_123) { index -> (index % 251).toByte() }
        val output = ByteArrayOutputStream()

        val fingerprint = MediaStreamVerifier.copyAndFingerprint(
            ByteArrayInputStream(original),
            output
        )

        assertEquals(original.size.toLong(), fingerprint.byteCount)
        assertTrue(original.contentEquals(output.toByteArray()))
        MediaStreamVerifier.verify(ByteArrayInputStream(output.toByteArray()), fingerprint)
    }

    @Test
    fun rejectsContentThatChangesAfterCopy() {
        val fingerprint = MediaStreamVerifier.copyAndFingerprint(
            ByteArrayInputStream("original media".toByteArray()),
            ByteArrayOutputStream()
        )
        val error = runCatching {
            MediaStreamVerifier.verify(
                ByteArrayInputStream("corrupted media".toByteArray()),
                fingerprint
            )
        }.exceptionOrNull()

        assertTrue(error is IOException)
    }

    @Test
    fun verifiesEmptyFiles() {
        val output = ByteArrayOutputStream()
        val fingerprint = MediaStreamVerifier.copyAndFingerprint(
            ByteArrayInputStream(byteArrayOf()),
            output
        )

        assertEquals(0L, fingerprint.byteCount)
        MediaStreamVerifier.verify(ByteArrayInputStream(byteArrayOf()), fingerprint)
    }
}
