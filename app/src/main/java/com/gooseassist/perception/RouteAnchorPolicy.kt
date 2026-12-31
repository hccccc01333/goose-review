package com.gooseassist.perception

/**
 * Optical flow is useful between absolute registrations, but it must not become the
 * first/only source of route truth. Numeric scores are retained as legacy metadata only.
 * Physical ground membership and source-time continuity govern acceptance.
 * Off-map poses are invalid even when their feature-match score is high.
 */
object RouteAnchorPolicy {
    const val MAX_FLOW_SINCE_ANCHOR_MS = 3_000L

    private val flowSources = setOf("flow", "wall_flow", "recovered_flow_async")

    fun isFlow(source: String): Boolean = source in flowSources

    @Suppress("UNUSED_PARAMETER")
    fun canStart(source: String, confidence: Float,onWalk: Boolean?=null): Boolean =
        !isFlow(source) && onWalk!=false

    @Suppress("UNUSED_PARAMETER")
    fun canPublishFlow(source: String, confidence: Float, lastStrongAnchorAt: Long, at: Long): Boolean {
        if (!isFlow(source)) return true
        if (lastStrongAnchorAt <= 0L) return false
        val age = at - lastStrongAnchorAt
        return age in 0..MAX_FLOW_SINCE_ANCHOR_MS
    }
}
