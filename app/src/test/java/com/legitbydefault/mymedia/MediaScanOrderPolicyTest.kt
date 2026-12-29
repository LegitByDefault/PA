package com.legitbydefault.mymedia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaScanOrderPolicyAdditionalTest {
    @Test
    fun acceptsOnlyScansNewerThanTheLastCommittedScan() {
        assertTrue(MediaScanOrderPolicy.shouldCommit(200L, 100L))
        assertFalse(MediaScanOrderPolicy.shouldCommit(100L, 100L))
        assertFalse(MediaScanOrderPolicy.shouldCommit(99L, 100L))
        assertTrue(MediaScanOrderPolicy.shouldCommit(1L, 0L))
    }
}
