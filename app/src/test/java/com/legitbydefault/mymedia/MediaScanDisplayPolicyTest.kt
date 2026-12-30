package com.legitbydefault.mymedia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaScanDisplayPolicyTest {
    @Test
    fun completeScanReplacesVisibleLibrary() {
        assertTrue(MediaScanDisplayPolicy.shouldReplaceVisibleMedia(true, true, true))
    }

    @Test
    fun incompleteFullAccessScanKeepsLastCompleteLibrary() {
        assertFalse(MediaScanDisplayPolicy.shouldReplaceVisibleMedia(false, true, true))
    }

    @Test
    fun incompletePartialAccessScanShowsOnlyCurrentlyReturnedItems() {
        assertTrue(MediaScanDisplayPolicy.shouldReplaceVisibleMedia(false, true, false))
    }

    @Test
    fun revokedAccessClearsVisibleLibrary() {
        assertTrue(MediaScanDisplayPolicy.shouldReplaceVisibleMedia(false, false, false))
    }
}
