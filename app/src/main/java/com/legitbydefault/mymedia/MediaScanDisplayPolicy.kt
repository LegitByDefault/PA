package com.legitbydefault.mymedia

/** Controls whether a partial scan may replace the currently visible library. */
internal object MediaScanDisplayPolicy {
    fun shouldReplaceVisibleMedia(
        scanComplete: Boolean,
        hasAnyAccess: Boolean,
        hasFullAccess: Boolean
    ): Boolean = !hasAnyAccess || scanComplete || !hasFullAccess
}
