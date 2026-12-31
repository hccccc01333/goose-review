package com.gooseassist.assist

/** Source of a recording boundary, independent of the source label used by archived events. */
enum class RecordingDeathSource { SCREEN, PUBLIC_MEETING, STRUCTURED_LIFE }

data class RecordingLifeSnapshot(
    val cutoffElapsed: Long?,
    val deathSource: RecordingDeathSource?,
    val aliveOverrideElapsed: Long?,
    val bannerOverridden: Boolean,
)

/**
 * Source-time gate shared by the capture writers. This class never writes a life event itself.
 * A true [observeBanner] result means the caller should append one screen-death event.
 * Compare [cutoffElapsed] before/after either observation to stop or resume the route buffer.
 *
 * A pending screen boundary is separate from the resolver's event snapshot: an empty/old
 * UNKNOWN snapshot cannot erase a death while its event is still being persisted. A public
 * meeting death is derived from the current own seat and can be retracted by UNKNOWN.
 */
class RecordingLifeGate {
    private data class Boundary(val at: Long, val source: RecordingDeathSource)
    private data class StatusKey(
        val state: SelfLifeState,
        val round: Int?,
        val offset: Long?,
        val wall: Long?,
        val id: String?,
        val source: String?,
    )

    private var screenPending: Boundary? = null
    private var structured: Boundary? = null
    private var latestAliveAt: Long? = null
    private var latestAliveKey: StatusKey? = null
    private var overrideBanner = false
    private var latestBannerAt = Long.MIN_VALUE
    private var mappedKey: StatusKey? = null
    private var mappedAt = 0L

    private fun boundary(): Boundary? = listOfNotNull(screenPending, structured).minByOrNull { it.at }

    val cutoffElapsed: Long? get() = boundary()?.at
    val deathSource: RecordingDeathSource? get() = boundary()?.source
    val aliveOverrideElapsed: Long? get() = latestAliveAt
    val bannerOverridden: Boolean get() = overrideBanner
    val snapshot: RecordingLifeSnapshot
        get() = RecordingLifeSnapshot(cutoffElapsed, deathSource, latestAliveAt, overrideBanner)

    /**
     * Wall/elapsed clocks must be sampled together by the caller. Future wall times clamp to
     * now; events predating this boot clamp to zero. Legacy records without a wall time stop
     * recording from now rather than treating their in-round offset as a device timestamp.
     * Reobserving the same source keeps its first mapping, even if the system clock changes.
     */
    fun observeStatus(life: SelfLifeStatus, nowElapsed: Long, nowWall: Long): RecordingLifeSnapshot {
        require(nowElapsed >= 0)
        if (life.state == SelfLifeState.UNKNOWN) {
            if (structured?.source == RecordingDeathSource.PUBLIC_MEETING) structured = null
            return snapshot
        }
        val key = StatusKey(life.state, life.sinceRound, life.sinceOffsetMs,
            life.sinceWallClock, life.sinceId, life.source)
        val at = if (key == mappedKey) mappedAt.coerceAtMost(nowElapsed) else {
            sourceElapsed(life.sinceWallClock, nowElapsed, nowWall).also {
                mappedKey = key
                mappedAt = it
            }
        }
        when (life.state) {
            SelfLifeState.ALIVE -> {
                // ALIVE matters even when no death has reached this consumer yet.
                // Otherwise a slow pre-correction death frame can truncate valid route points.
                if (latestAliveKey == key || latestAliveAt?.let { at < it } == true) return snapshot
                latestAliveAt = at
                latestAliveKey = key
                if (screenPending?.let { it.at <= at } == true) screenPending = null
                if (structured?.let { it.at <= at } == true) structured = null
                // An old ALIVE snapshot cannot undo a newer accepted death candidate.
                if (cutoffElapsed == null) overrideBanner = true
            }
            SelfLifeState.DEAD -> {
                if (latestAliveAt?.let { at <= it } == true) return snapshot
                structured = Boundary(at, if (life.source == "PUBLIC_MEETING")
                    RecordingDeathSource.PUBLIC_MEETING else RecordingDeathSource.STRUCTURED_LIFE)
                overrideBanner = false
            }
            SelfLifeState.UNKNOWN -> Unit
        }
        return snapshot
    }

    /**
     * Only fresh source frames advance the banner state. A player's alive correction suppresses
     * the current banner until a non-death frame captured strictly after that correction.
     * Optional [nowElapsed] clamps a malformed future capture timestamp before it becomes a gate.
     */
    fun observeBanner(at: Long, visible: Boolean, nowElapsed: Long = at): Boolean {
        if (at < 0 || nowElapsed < 0) return false
        val sourceAt = minOf(at, nowElapsed)
        if (sourceAt <= latestBannerAt) return false
        latestBannerAt = sourceAt
        if (!visible) {
            if (latestAliveAt?.let { sourceAt > it } == true) overrideBanner = false
            return false
        }
        if (latestAliveAt?.let { sourceAt <= it } == true || overrideBanner || cutoffElapsed != null) return false
        screenPending = Boundary(sourceAt, RecordingDeathSource.SCREEN)
        return true
    }

    fun reset() {
        screenPending = null
        structured = null
        latestAliveAt = null
        latestAliveKey = null
        overrideBanner = false
        latestBannerAt = Long.MIN_VALUE
        mappedKey = null
        mappedAt = 0L
    }

    private fun sourceElapsed(sourceWall: Long?, nowElapsed: Long, nowWall: Long): Long {
        if (sourceWall == null || sourceWall <= 0 || sourceWall >= nowWall) return nowElapsed
        // Subtract only a bounded positive duration, avoiding Long overflow on malformed clocks.
        val age = if (nowWall > 0) nowWall - sourceWall else 0L
        return nowElapsed - minOf(age, nowElapsed)
    }
}
