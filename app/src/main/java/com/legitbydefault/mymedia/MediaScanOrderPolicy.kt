package com.legitbydefault.mymedia

internal object MediaScanOrderPolicy {
    fun shouldCommit(scanStartedAt: Long, lastCommittedScanStartedAt: Long): Boolean =
        scanStartedAt > lastCommittedScanStartedAt
}
