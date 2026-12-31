package com.gooseassist.perception

/** Invalidates asynchronous map work at both match and pose boundaries. */
internal class MapTrackingEpoch {
    @Volatile var generation = 0L
        private set
    private var boundary: String? = null
    private var pending: String? = null
    private var pendingCount = 0
    private var paused = false

    fun scene(label: String, confidence: Float): Boolean {
        val next = label.takeIf { confidence >= .9f && it in setOf("LOBBY", "ROLE", "OUTRO") }
        if (next == null) {
            // Back in gameplay: clear both committed and pending boundaries.
            boundary = null; pending = null; pendingCount = 0
            return false
        }
        // A single misclassified OUTRO/ROLE frame must not discard a valid map pose.
        if (next != pending) { pending = next; pendingCount = 1; return false }
        pendingCount++
        if (pendingCount < 2) return false
        val changed = next != boundary
        boundary = next
        if (changed) generation++
        return changed
    }

    fun pause(): Boolean {
        if (paused) return false
        paused = true
        generation++
        return true
    }

    fun resume() { paused = false }
    fun invalidate() { generation++; boundary = null; pending = null; pendingCount = 0 }
    fun close() { generation++ }
    fun accepts(candidate: Long) = candidate == generation
}
