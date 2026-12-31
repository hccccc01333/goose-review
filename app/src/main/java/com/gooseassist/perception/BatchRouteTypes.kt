package com.gooseassist.perception

import com.gooseassist.roleintel.WalkGrid
import com.gooseassist.roleintel.WalkGraph
import kotlin.math.ceil
import kotlin.math.hypot

/*
 * Shared contract for the post-meeting mini-map batch solve.
 *
 * One generic geometry pipeline, no per-map model: every map only supplies its packaged
 * static reference, walk cells and room table. In-action play only buffers frames; the
 * numbers below are produced after the bell, when a continuous trajectory can be fitted
 * over the whole round instead of a single frame at a time.
 *
 * Reference-normalized coordinates (0..1 over the packaged reference image) are the same
 * space stored in RoutePoint.x/y, so solved points can be written without a second
 * coordinate conversion.
 */

/** One geometric reading of a single mini-map frame; no temporal reasoning yet. */
data class FrameHypothesis(
    val referenceX: Float,
    val referenceY: Float,
    val inliers: Int,
    /** Inlier ratio in 0..1. Evidence weight for the batch solve, never an accept gate. */
    val support: Float,
    val residualPixels: Float,
    val scale: Float,
    val rotationRadians: Float
) {
    init {
        require(referenceX in 0f..1f && referenceY in 0f..1f)
        require(inliers >= 0)
        require(support.isFinite() && support in 0f..1f)
        require(residualPixels.isFinite() && residualPixels >= 0f)
        require(scale.isFinite() && scale > 0f && rotationRadians.isFinite())
    }
}

/**
 * A buffered frame as the solver sees it. [best] is null when the frame was captured but
 * the locator could not read any pose; that still constrains motion in time, so it is an
 * observation, not a dropped frame.
 */
data class MinimapObservation(
    val at: Long,
    val best: FrameHypothesis?,
    val alternatives: List<FrameHypothesis> = emptyList(),
    /** OCR room label at capture time, when one was readable. */
    val room: String? = null,
    /** True when the green self marker was present; without it a pose cannot be attributed. */
    val markerFound: Boolean = true,
    val source: String = SOURCE_DIRECT
) {
    init {
        require(at >= 0)
        require(source.isNotBlank())
        require(best == null || markerFound) {"A pose without the self marker is not attributable"}
    }

    companion object {
        const val SOURCE_DIRECT = "direct"
        const val SOURCE_FLOW = "flow"
        const val SOURCE_REPLAY = "replay"
    }
}

/** Why a stretch of the round has no solved points. Only real absence is unknown. */
data class UnknownSpan(val fromAt: Long, val toAt: Long, val reason: String) {
    init {
        require(fromAt >= 0 && toAt >= fromAt)
        require(reason.isNotBlank())
    }
}

enum class SolvedPointKind {
    /** A direct absolute registration carried the point; neighbours agreed with it. */
    MEASURED,

    /** A measured but weak/ambiguous frame that the surrounding trajectory pulled into place. */
    CORRECTED,

    /** No usable pose on this frame; the point lies on the feasible walk path between neighbours. */
    INFERRED
}

    /**
     * A solved route point. [node] is the nearest walk-graph node and is kept as the
     * walkability witness; [referenceX]/[referenceY] may sit inside that node's cell rather
     * than on its centre, so the route follows the measured pose instead of a 0.4 unit lattice.
     */
    data class SolvedPoint(
    val at: Long,
    val referenceX: Float,
    val referenceY: Float,
    val kind: SolvedPointKind,
    val support: Float,
    val node: Int
) {
    init {
        require(at >= 0 && referenceX in 0f..1f && referenceY in 0f..1f)
        require(support.isFinite() && support in 0f..1f)
        require(node >= 0)
    }
}

/**
 * Whole-round solve output. [points] is strictly increasing in time and is contiguous inside
 * each segment; [unknownSpans] are the only discontinuities, and they must correspond to a
 * real absence of evidence (no frames at all, or no physically possible link between them).
 */
data class SolvedTrack(
    val mapId: String,
    val points: List<SolvedPoint>,
    val unknownSpans: List<UnknownSpan>,
    val status: String,
    val measuredFrames: Int = 0,
    val unlocalizedFrames: Int = 0,
    /** Frames whose absolute pose was rejected as inconsistent with all feasible links. */
    val conflictingFrames: Int = 0
) {
    init {
        require(mapId.isNotBlank())
        require(status.isNotBlank())
        require(points.zipWithNext().all { (a, b) -> b.at > a.at }) {"Points must be time ordered"}
        require(unknownSpans.zipWithNext().all { (a, b) -> b.fromAt >= a.toAt }) {"Unknown spans must not overlap"}
    }

    val inferredCount get() = points.count { it.kind == SolvedPointKind.INFERRED }
    val correctedCount get() = points.count { it.kind == SolvedPointKind.CORRECTED }

    companion object {
        const val STATUS_SOLVED = "solved"
        const val STATUS_PARTIAL = "partial"
        const val STATUS_NO_OBSERVATIONS = "no_observations"
        const val STATUS_NO_GEOMETRY = "no_geometry"
    }
}

/**
 * Static per-map data the batch solve needs: packaged walk cells, reference pixel size and an
 * optional room table. Built once per map and reused by every round of that map.
 */
class MiniMapGeometry(
    val mapId: String,
    val referenceWidth: Int,
    val referenceHeight: Int,
    val grid: WalkGrid,
    val graph: WalkGraph = WalkGraph(grid),
    private val roomLookup: ((Float, Float) -> String?)? = null
) {
    private val bucketColumns: Int
    private val bucketRows: Int
    private val buckets: Array<IntArray>

    init {
        require(mapId == grid.mapId) {"Walk cells belong to another map"}
        require(referenceWidth in 300..8192 && referenceHeight in 300..8192)
        require(graph.size > 0)
        bucketColumns = (referenceWidth + BUCKET_PIXELS - 1) / BUCKET_PIXELS
        bucketRows = (referenceHeight + BUCKET_PIXELS - 1) / BUCKET_PIXELS
        val counts = IntArray(bucketColumns * bucketRows)
        for (node in 0 until graph.size) {
            val bucket = bucketOf(node)
            counts[bucket]++
        }
        buckets = Array(counts.size) { IntArray(counts[it]) }
        val filled = IntArray(counts.size)
        for (node in 0 until graph.size) {
            val bucket = bucketOf(node)
            buckets[bucket][filled[bucket]++] = node
        }
    }

    fun worldOf(referenceX: Float, referenceY: Float) = grid.world(referenceX, referenceY)

    fun referenceOf(worldX: Float, worldY: Float) = grid.reference(worldX, worldY)

    fun nodeReference(node: Int) = graph.reference(node)

    fun roomAt(referenceX: Float, referenceY: Float): String? = roomLookup?.invoke(referenceX, referenceY)

    /** Walk nodes whose reference position lies within [radiusPixels] of the given pose. */
    fun nodesWithin(referenceX: Float, referenceY: Float, radiusPixels: Float): IntArray {
        require(referenceX in 0f..1f && referenceY in 0f..1f)
        require(radiusPixels.isFinite() && radiusPixels >= 0f)
        val centerX = (referenceX * referenceWidth / BUCKET_PIXELS).toInt()
        val centerY = (referenceY * referenceHeight / BUCKET_PIXELS).toInt()
        val spanX = ceil(radiusPixels / BUCKET_PIXELS).toInt()
        val spanY = spanX
        val found = ArrayList<Int>(16)
        for (by in (centerY - spanY)..(centerY + spanY)) {
            if (by !in 0 until bucketRows) continue
            for (bx in (centerX - spanX)..(centerX + spanX)) {
                if (bx !in 0 until bucketColumns) continue
                for (node in buckets[by * bucketColumns + bx]) {
                    val dx = (graph.referenceX[node] - referenceX) * referenceWidth
                    val dy = (graph.referenceY[node] - referenceY) * referenceHeight
                    if (hypot(dx, dy) <= radiusPixels) found += node
                }
            }
        }
        return found.toIntArray()
    }

    /** True when some walk node is within [radiusPixels]; cheap "is this inside the map" test. */
    fun onWalk(referenceX: Float, referenceY: Float, radiusPixels: Float = 1f) =
        nodesWithin(referenceX, referenceY, radiusPixels).isNotEmpty()

    /**
     * True when the point falls inside a free walk cell, at sub-cell resolution. This is the
     * guarantee a continuous (not lattice-snapped) route point must satisfy: interpolating
     * between two graph-adjacent nodes stays inside the supercover-verified cells, so the
     * routed line never steps onto a wall even though its points are not node centres.
     */
    fun insideWalkable(referenceX: Float, referenceY: Float): Boolean {
        if (referenceX !in 0f..1f || referenceY !in 0f..1f) return false
        val world = grid.world(referenceX, referenceY)
        val column = kotlin.math.floor(world.x / grid.cellSize).toInt() - grid.originX
        val row = kotlin.math.floor(world.y / grid.cellSize).toInt() - grid.originY
        return grid.free(column, row)
    }

    private fun bucketOf(node: Int): Int {
        val x = (graph.referenceX[node] * referenceWidth / BUCKET_PIXELS).toInt().coerceIn(0, bucketColumns - 1)
        val y = (graph.referenceY[node] * referenceHeight / BUCKET_PIXELS).toInt().coerceIn(0, bucketRows - 1)
        return y * bucketColumns + x
    }

    companion object {
        /** Reference pixels per spatial bucket; small enough for tight radius queries. */
        const val BUCKET_PIXELS = 8
    }
}
