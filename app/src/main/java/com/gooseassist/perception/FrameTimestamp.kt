package com.gooseassist.perception

/** Normalize producer monotonic timestamps to elapsedRealtime, with a bounded callback-time fallback. */
object FrameTimestamp {
    fun elapsedMs(timestampNs: Long, elapsedNs: Long, nanoNs: Long): Long {
        val window=2_000_000_000L
        val normalized=when {
            timestampNs<=0 -> elapsedNs
            timestampNs in (nanoNs-window)..(nanoNs+5_000_000) -> timestampNs+(elapsedNs-nanoNs)
            timestampNs in (elapsedNs-window)..(elapsedNs+5_000_000) -> timestampNs
            else -> elapsedNs
        }
        return minOf(normalized,elapsedNs)/1_000_000
    }
}
