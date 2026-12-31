package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.assist.GameMap
import com.gooseassist.assist.GameMaps
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.KeyPoint
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot

/*
 * Generic single-frame mini-map localizer: one implementation for every map, a map only
 * contributes packaged static data (reference image, optional mask, optional .sift).
 *
 * It answers "what does this frame geometrically support", never "does this frame pass".
 * The checks in FrameGeometryMath.legal (finite transform, scale 0.75..1.25, |rotation| <
 * 0.15 rad, inliers >= 6, support >= 0.45) describe a plausible viewport-to-map deformation.
 * They are shape legality, not a publish threshold: a weak frame still returns its best
 * hypothesis and the batch solver corrects it from the neighbouring strong frames. A frame
 * with no green self marker returns no pose at all, because a pose that cannot be attributed
 * to the player is not a route observation.
 *
 * Reference features and the two OpenCV engines are built once per instance and reused;
 * the per-frame path only allocates keypoint/match wrappers. One instance belongs to one
 * solve (replay) and should not be recreated per frame.
 *
 * Two matching scopes share the same geometry tests. The default is global (every reference
 * keypoint). A batch caller that already has a pose can pass it as the prior plus a
 * localSearchPixels of 48: the reference set is then restricted to the window that frame can
 * show and the caller gets usedLocalSearch=true, with an automatic global retry whenever the
 * window is too small or finds nothing. On the 240-frame ship scan this was both cheaper and
 * more complete than global matching (located 97.1% vs 92.5%).
 */
class MapFrameLocalizer(private val context: Context, mapId: String) : AutoCloseable {
    private val map: GameMap = requireNotNull(GameMaps.find(mapId)) { "Unknown map $mapId" }

    /** Map this localizer serves; the only per-map input is [GameMap]'s packaged assets. */
    val mapId: String get() = map.id

    /**
     * One frame's evidence. [markerX]/[markerY] are the self-marker centre in the 300x310
     * working frame (0,0 when no marker was seen); [hypotheses] are reference-normalized and
     * ordered by support, except that an optional prior may lift a legal alternative inside
     * its noise band. No marker, or no legal deformation, yields an empty list.
     * [usedLocalSearch] only reports which reference set produced [hypotheses]; it is not a
     * quality signal and says nothing when the list is empty.
     */
    data class Result(
        val markerFound: Boolean,
        val markerX: Float,
        val markerY: Float,
        val hypotheses: List<FrameHypothesis>,
        val usedLocalSearch: Boolean = false
    ) {
        val best: FrameHypothesis? get() = hypotheses.firstOrNull()
    }

    private var loaded = false
    private var closed = false
    private lateinit var sift: SIFT
    private lateinit var matcher: DescriptorMatcher
    private lateinit var circle: Mat
    private lateinit var markerLow: Scalar
    private lateinit var markerHigh: Scalar
    private lateinit var frameRaw: Mat
    private lateinit var frameRgba: Mat
    private lateinit var frameGray: Mat
    private lateinit var frameRgb: Mat
    private lateinit var frameHsv: Mat
    private lateinit var greenMask: Mat
    private lateinit var queryKeys: MatOfKeyPoint
    private lateinit var queryDescriptors: Mat
    private lateinit var referenceKeys: Array<KeyPoint>
    private lateinit var referenceDescriptors: Mat
    private lateinit var referencePointX: DoubleArray
    private lateinit var referencePointY: DoubleArray
    private var referenceValuesCache: FloatArray? = null
    private var referenceWidth = 0
    private var referenceHeight = 0

    /** One ratio-tested descriptor match, kept in the 300x310 query frame and reference pixels. */
    private class Candidate(
        val trainIdx: Int,
        val query: Point,
        val reference: Point,
        val distance: Float
    )

    /** One RANSAC fit; the reading is null when the deformation was not legal on its own. */
    private class RawFit(
        val inlierIndices: IntArray,
        val pose: FrameGeometryMath.Pose?,
        val hypothesis: FrameHypothesis?
    )

    /**
     * Localize one 300x310 mini-map crop. Synchronized because the working Mats and the
     * matcher are shared state of one instance; the batch solver may call it from any worker.
     *
     * [localSearchPixels] > 0 together with a [prior] restricts the reference descriptors to
     * the window this frame can show while the player stays within that many reference pixels
     * of the prior pose. That is the production local-search window: the 300x310 viewport plus
     * the slack on every side. A window with fewer than
     * [FrameGeometryMath.MIN_LOCAL_REFERENCE_KEYPOINTS] points, or one that yields no legal
     * deformation, is retried once against the whole reference; the result then reports
     * usedLocalSearch=false. The fallback is a retry, not a rejection: no extra frame is lost.
     *
     * Support in local mode is divided by this frame's own good-match count (both modes use
     * "inliers / good matches of this run"), so the two modes' support values are not directly
     * comparable: the local window removes decoy matches and therefore raises the ratio. It is
     * still an inlier ratio and still not a publish gate.
     */
    @Synchronized
    fun localize(bitmap: Bitmap, prior: FrameHypothesis? = null, localSearchPixels: Float = 0f): Result {
        check(!closed) { "MapFrameLocalizer is closed" }
        ensureLoaded()
        Utils.bitmapToMat(bitmap, frameRaw)
        Imgproc.resize(frameRaw, frameRgba, Size(FRAME_WIDTH.toDouble(), FRAME_HEIGHT.toDouble()))
        Imgproc.cvtColor(frameRgba, frameGray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.cvtColor(frameRgba, frameRgb, Imgproc.COLOR_RGBA2RGB)
        Imgproc.cvtColor(frameRgb, frameHsv, Imgproc.COLOR_RGB2HSV)
        val marker = selfMarker() ?: return Result(false, 0f, 0f, emptyList())
        // Reusing the keypoint/descriptor Mats keeps a replay batch from reallocating a
        // 3000x128 descriptor block on every frame.
        sift.detectAndCompute(frameGray, circle, queryKeys, queryDescriptors)
        if (queryDescriptors.empty() || queryKeys.empty()) {
            return Result(true, marker.x.toFloat(), marker.y.toFloat(), emptyList())
        }
        val scope = solveFrame(queryKeys.toArray(), marker, prior, localSearchPixels.toDouble())
        return Result(true, marker.x.toFloat(), marker.y.toFloat(), scope.hypotheses, scope.usedLocalSearch)
    }

    /** Largest green blob inside the circular mini-map, i.e. the player's own marker. */
    private fun selfMarker(): Point? {
        Core.inRange(frameHsv, markerLow, markerHigh, greenMask)
        Core.bitwise_and(greenMask, circle, greenMask)
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        try {
            Imgproc.findContours(greenMask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
            var best: Point? = null
            var bestArea = 0.0
            for (contour in contours) {
                val area = Imgproc.contourArea(contour)
                if (area !in MARKER_MIN_AREA..MARKER_MAX_AREA || area <= bestArea) continue
                val moments = Imgproc.moments(contour)
                if (moments.m00 <= 0.0) continue
                best = Point(moments.m10 / moments.m00, moments.m01 / moments.m00)
                bestArea = area
            }
            return best?.takeIf { it.x.isFinite() && it.y.isFinite() }
        } finally {
            contours.forEach { it.release() }
            hierarchy.release()
        }
    }

    /**
     * Lowe ratio test, then one vote per reference keypoint. Repeated symbols must not vote
     * twice for the same reference point: duplicates let RANSAC prefer a collapsed transform.
     * [referenceIndices] maps a match's trainIdx back to a full-reference keypoint when the
     * descriptor set was a local subset; null means the matcher ran on the whole reference.
     */
    private fun candidates(queryKeypoints: Array<KeyPoint>, matches: List<MatOfDMatch>,
        referenceIndices: IntArray?): List<Candidate> {
        val voted = ArrayList<Candidate>(matches.size)
        for (match in matches) {
            val pair = match.toArray()
            if (pair.size != 2) continue
            val best = pair[0]
            if (best.distance >= pair[1].distance * RATIO_TEST) continue
            if (best.queryIdx !in queryKeypoints.indices) continue
            val referenceIdx = if (referenceIndices == null) best.trainIdx else referenceIndices.getOrNull(best.trainIdx) ?: continue
            if (referenceIdx !in referenceKeys.indices) continue
            voted += Candidate(referenceIdx, queryKeypoints[best.queryIdx].pt, referenceKeys[referenceIdx].pt, best.distance)
        }
        voted.sortBy { it.distance }
        val seen = HashSet<Int>(voted.size)
        return voted.filter { seen.add(it.trainIdx) }
    }

    /** Which reference set produced the readings, for the caller's diagnostics. */
    private class SolveScope(val hypotheses: List<FrameHypothesis>, val usedLocalSearch: Boolean)

    /**
     * Local first when a prior and a positive window are given, global otherwise. A local
     * window that is too small or produced no legal deformation is not evidence of absence,
     * so that frame is solved once against the whole reference instead.
     */
    private fun solveFrame(query: Array<KeyPoint>, marker: Point, prior: FrameHypothesis?,
        slackPixels: Double): SolveScope {
        val localPrior = if (FrameGeometryMath.localSearchEnabled(prior != null, slackPixels)) prior else null
        if (localPrior != null) {
            val indices = localReferenceIndices(localPrior, marker, slackPixels)
            if (!FrameGeometryMath.localSearchNeedsGlobalFallback(indices.size)) {
                val descriptors = subsetDescriptors(indices)
                try {
                    val local = solveAgainst(query, descriptors, indices, marker, localPrior)
                    if (FrameGeometryMath.localSearchUsed(local.size)) return SolveScope(local, true)
                } finally {
                    descriptors.release()
                }
            }
        }
        return SolveScope(solveAgainst(query, referenceDescriptors, null, marker, prior), false)
    }

    /** Reference keypoints inside the viewport window the prior allows; see [FrameGeometryMath.frameWindow]. */
    private fun localReferenceIndices(prior: FrameHypothesis, marker: Point, slackPixels: Double): IntArray {
        val window = FrameGeometryMath.frameWindow(
            prior.referenceX.toDouble() * referenceWidth,
            prior.referenceY.toDouble() * referenceHeight,
            marker.x,
            marker.y,
            FRAME_WIDTH,
            FRAME_HEIGHT,
            slackPixels
        )
        return FrameGeometryMath.indicesInWindow(referencePointX, referencePointY, window)
    }

    private fun solveAgainst(query: Array<KeyPoint>, descriptors: Mat, referenceIndices: IntArray?,
        marker: Point, prior: FrameHypothesis?): List<FrameHypothesis> {
        val rawMatches = ArrayList<MatOfDMatch>()
        try {
            matcher.knnMatch(queryDescriptors, descriptors, rawMatches, 2)
            return solve(candidates(query, rawMatches, referenceIndices), marker, prior)
        } finally {
            rawMatches.forEach { it.release() }
        }
    }

    /** Descriptor rows for [indices], copied so a local run pays only for its own subset. */
    private fun subsetDescriptors(indices: IntArray): Mat {
        val values = referenceValues()
        val columns = referenceDescriptors.cols()
        val subset = FloatArray(indices.size * columns)
        for (row in indices.indices) {
            System.arraycopy(values, indices[row] * columns, subset, row * columns, columns)
        }
        val descriptors = Mat(indices.size, columns, CvType.CV_32F)
        descriptors.put(0, 0, subset)
        return descriptors
    }

    /** Reference descriptors as one float array; built once, and only when a local run needs it. */
    private fun referenceValues(): FloatArray {
        referenceValuesCache?.let { return it }
        val values = FloatArray(referenceDescriptors.total().toInt())
        referenceDescriptors.get(0, 0, values)
        referenceValuesCache = values
        return values
    }

    /**
     * Up to MAX_HYPOTHESES legal deformations. The first fit uses every good match; each
     * later one drops the previous inliers and re-runs RANSAC on what is left, so a second
     * visually plausible place for the same crop can still be offered to the solver.
     * Support is always divided by the full good-match count, which keeps alternatives
     * comparable instead of rewarding a small leftover subset.
     */
    private fun solve(good: List<Candidate>, marker: Point, prior: FrameHypothesis?): List<FrameHypothesis> {
        if (good.size < FrameGeometryMath.MIN_INLIERS) return emptyList()
        var remaining = good
        val readings = ArrayList<Pair<FrameGeometryMath.Pose, FrameHypothesis>>(FrameGeometryMath.MAX_HYPOTHESES)
        while (readings.size < FrameGeometryMath.MAX_HYPOTHESES && remaining.size >= FrameGeometryMath.MIN_INLIERS) {
            val fit = estimate(remaining, good.size, marker) ?: break
            if (fit.inlierIndices.isEmpty()) break
            val keep = BooleanArray(remaining.size) { true }
            fit.inlierIndices.forEach { keep[it] = false }
            remaining = remaining.filterIndexed { index, _ -> keep[index] }
            val pose = fit.pose
            val hypothesis = fit.hypothesis
            if (pose != null && hypothesis != null) readings += pose to hypothesis
        }
        if (readings.isEmpty()) return emptyList()
        val ordered = readings.sortedByDescending { it.second.support }
        val kept = FrameGeometryMath.distinctPoses(ordered.map { it.first }).map { ordered[it] }
        return applyPrior(kept.take(FrameGeometryMath.MAX_HYPOTHESES).map { it.second }, prior)
    }

    /** One RANSAC fit over [remaining]; returns the inliers even when the deformation is illegal. */
    private fun estimate(remaining: List<Candidate>, goodMatches: Int, marker: Point): RawFit? {
        val from = MatOfPoint2f()
        val to = MatOfPoint2f()
        val inliers = Mat()
        try {
            from.fromArray(*Array(remaining.size) { remaining[it].query })
            to.fromArray(*Array(remaining.size) { remaining[it].reference })
            val matrix = Calib3d.estimateAffinePartial2D(from, to, inliers, Calib3d.RANSAC, RANSAC_PIXEL_THRESHOLD)
            if (matrix == null || matrix.empty()) {
                matrix?.release()
                return null
            }
            val transform = try {
                FrameGeometryMath.affineOf(
                    doubleArrayOf(
                        matrix.get(0, 0)[0], matrix.get(0, 1)[0], matrix.get(0, 2)[0],
                        matrix.get(1, 0)[0], matrix.get(1, 1)[0], matrix.get(1, 2)[0]
                    )
                )
            } finally {
                matrix.release()
            } ?: return null
            val flags = ByteArray(remaining.size)
            inliers.get(0, 0, flags)
            val inlierIndices = ArrayList<Int>(remaining.size)
            for (index in flags.indices) if (flags[index].toInt() != 0) inlierIndices += index
            val queryX = DoubleArray(remaining.size) { remaining[it].query.x }
            val queryY = DoubleArray(remaining.size) { remaining[it].query.y }
            val referenceX = DoubleArray(remaining.size) { remaining[it].reference.x }
            val referenceY = DoubleArray(remaining.size) { remaining[it].reference.y }
            val residual = FrameGeometryMath.residualPixels(transform, queryX, queryY, referenceX, referenceY, inlierFlags(flags))
            val reading = readingOf(transform, inlierIndices.size, goodMatches, residual, marker)
            return RawFit(inlierIndices.toIntArray(), reading?.first, reading?.second)
        } finally {
            from.release()
            to.release()
            inliers.release()
        }
    }

    private fun readingOf(
        transform: FrameGeometryMath.Affine,
        inliers: Int,
        goodMatches: Int,
        residualPixels: Double,
        marker: Point
    ): Pair<FrameGeometryMath.Pose, FrameHypothesis>? {
        if (!FrameGeometryMath.legal(transform, inliers, goodMatches, residualPixels)) return null
        val pose = FrameGeometryMath.Pose(transform.mapX(marker.x, marker.y), transform.mapY(marker.x, marker.y))
        val normalized = FrameGeometryMath.normalize(pose, referenceWidth, referenceHeight) ?: return null
        return pose to FrameHypothesis(
            referenceX = normalized.first,
            referenceY = normalized.second,
            inliers = inliers,
            support = FrameGeometryMath.support(inliers, goodMatches).toFloat(),
            residualPixels = residualPixels.toFloat(),
            scale = transform.scale.toFloat(),
            rotationRadians = transform.rotation.toFloat()
        )
    }

    /**
     * The prior never creates, filters or rescues evidence. It only promotes a hypothesis
     * that is already legal and whose support is inside the noise band of the leader, so a
     * frame that is genuinely ambiguous can hand the trajectory the candidate it expects.
     * Real temporal correction stays in the batch solver.
     */
    private fun applyPrior(hypotheses: List<FrameHypothesis>, prior: FrameHypothesis?): List<FrameHypothesis> {
        if (prior == null || hypotheses.size < 2) return hypotheses
        val leader = hypotheses.first()
        val consistent = hypotheses.drop(1).firstOrNull {
            distancePixels(it, prior) <= PRIOR_AGREE_PIXELS && leader.support - it.support <= PRIOR_SUPPORT_BAND
        } ?: return hypotheses
        return listOf(consistent) + hypotheses.filter { it !== consistent }
    }

    private fun distancePixels(a: FrameHypothesis, b: FrameHypothesis): Double =
        hypot((a.referenceX - b.referenceX) * referenceWidth.toDouble(), (a.referenceY - b.referenceY) * referenceHeight.toDouble())

    private fun inlierFlags(flags: ByteArray): BooleanArray = BooleanArray(flags.size) { flags[it].toInt() != 0 }

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        OpenCvRuntime.ensureReady()
        sift = SIFT.create(SIFT_FEATURES)
        matcher = DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE)
        markerLow = Scalar(35.0, 190.0, 170.0)
        markerHigh = Scalar(90.0, 255.0, 255.0)
        circle = Mat(FRAME_HEIGHT, FRAME_WIDTH, CvType.CV_8UC1)
        Imgproc.circle(circle, Point(CIRCLE_X, CIRCLE_Y), CIRCLE_RADIUS, Scalar(255.0), -1)
        frameRaw = Mat()
        frameRgba = Mat()
        frameGray = Mat()
        frameRgb = Mat()
        frameHsv = Mat()
        greenMask = Mat()
        queryKeys = MatOfKeyPoint()
        queryDescriptors = Mat()
        val reference = decodeBitmap(map.referenceAsset)
        referenceWidth = reference.width
        referenceHeight = reference.height
        val rgba = Mat()
        val gray = Mat()
        var mask: Mat? = null
        try {
            Utils.bitmapToMat(reference, rgba)
            val packaged = packagedFeatures(referenceWidth, referenceHeight)
            if (packaged != null) {
                referenceKeys = packaged.keys
                referenceDescriptors = packaged.descriptors
            } else {
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
                // The reference pixels live in gray from here on: dropping the colour copy and
                // the decoded bitmap early keeps the one-time load peak down on large references.
                rgba.release()
                reference.recycle()
                val fullMask = maskOf(referenceWidth, referenceHeight)
                mask = fullMask
                val keys = MatOfKeyPoint()
                val descriptors = Mat()
                sift.detectAndCompute(gray, fullMask, keys, descriptors)
                referenceKeys = keys.toArray()
                referenceDescriptors = descriptors
                keys.release()
            }
            require(!referenceDescriptors.empty()) { "No reference features for ${map.id}" }
            referencePointX = DoubleArray(referenceKeys.size) { referenceKeys[it].pt.x }
            referencePointY = DoubleArray(referenceKeys.size) { referenceKeys[it].pt.y }
        } finally {
            rgba.release()
            gray.release()
            mask?.release()
            reference.recycle()
        }
        loaded = true
    }

    /**
     * Packaged .sift is used as-is when it matches the reference pixels and the map ships no
     * mask. A masked map (the ship) must be recomputed: the file cannot express the mask, so
     * its features are not the validated set. Maps without a packaged file fall back to the
     * same one-time computation.
     */
    private fun packagedFeatures(width: Int, height: Int): MapReferenceFeatures? {
        if (map.maskAsset != null) return null
        val prepared = runCatching { MapReferenceFeatures.load(context, map) }.getOrNull() ?: return null
        if (prepared.width != width || prepared.height != height) {
            prepared.descriptors.release()
            return null
        }
        return prepared
    }

    private fun maskOf(width: Int, height: Int): Mat {
        val asset = map.maskAsset ?: return Mat(height, width, CvType.CV_8UC1).also { it.setTo(Scalar(255.0)) }
        val bitmap = decodeBitmap(asset)
        require(bitmap.width == width && bitmap.height == height) {
            "Mask and reference sizes disagree for ${map.id}"
        }
        val rgba = Mat()
        try {
            Utils.bitmapToMat(bitmap, rgba)
            val mask = Mat()
            Imgproc.cvtColor(rgba, mask, Imgproc.COLOR_RGBA2GRAY)
            return mask
        } finally {
            rgba.release()
            bitmap.recycle()
        }
    }

    private fun decodeBitmap(asset: String): Bitmap =
        requireNotNull(context.assets.open(asset).use { BitmapFactory.decodeStream(it) }) { "Unreadable asset $asset" }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        if (!loaded) return
        loaded = false
        frameRaw.release()
        frameRgba.release()
        frameGray.release()
        frameRgb.release()
        frameHsv.release()
        greenMask.release()
        queryKeys.release()
        queryDescriptors.release()
        circle.release()
        referenceDescriptors.release()
        referenceKeys = emptyArray()
        referencePointX = DoubleArray(0)
        referencePointY = DoubleArray(0)
        referenceValuesCache = null
        sift.clear()
        matcher.clear()
    }

    private companion object {
        const val FRAME_WIDTH = 300
        const val FRAME_HEIGHT = 310
        const val CIRCLE_X = 150.0
        const val CIRCLE_Y = 155.0
        const val CIRCLE_RADIUS = 120
        const val SIFT_FEATURES = 3000
        const val RATIO_TEST = 0.72f
        const val RANSAC_PIXEL_THRESHOLD = 4.0
        const val MARKER_MIN_AREA = 12.0
        const val MARKER_MAX_AREA = 2500.0

        /** Distance band in which a prior may promote an already-legal alternative. */
        const val PRIOR_AGREE_PIXELS = 48.0
        const val PRIOR_SUPPORT_BAND = 0.05f
    }
}

/**
 * Pure geometry of one frame reading: no Android, no OpenCV, so every rule below is unit
 * tested on the JVM. Units are reference pixels until [normalize], which converts once to
 * the 0..1 space the solver stores.
 *
 * Everything here is a shape-legality check, never a publish gate. A hypothesis that fails
 * [legal] is unusable as geometry (degenerate or impossible deformation); a hypothesis that
 * passes it is merely possible and may still be wrong. Weak evidence is the solver's job.
 */
object FrameGeometryMath {
    /** Fewer inliers cannot support a 4-dof similarity at all. */
    const val MIN_INLIERS = 6
    const val MIN_SUPPORT = 0.45
    const val MIN_SCALE = 0.75
    const val MAX_SCALE = 1.25
    const val MAX_ABS_ROTATION = 0.15
    const val POSE_SEPARATION_PIXELS = 4.0
    const val NORMALIZE_PIXEL_TOLERANCE = 2.0
    const val RESIDUAL_PERCENTILE = 0.75

    /** How many mutually distinct readings one frame may offer the batch solve. */
    const val MAX_HYPOTHESES = 3

    /**
     * A local reference window below this many keypoints carries too little evidence to fit
     * a deformation; the caller then retries against the whole reference. This is a fallback
     * trigger, not a rejection: no frame is dropped because of it.
     */
    const val MIN_LOCAL_REFERENCE_KEYPOINTS = 24

    /**
     * Reference rectangle (pixels, inclusive bounds) a frame can show while the player stays
     * within the slack of the prior pose. The self marker sits at markerX/markerY, so the
     * frame origin is roughly `prior - marker`; the rectangle is the whole viewport plus the
     * slack on every side, which is the production local-search window.
     */
    data class ReferenceWindow(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        fun contains(x: Double, y: Double): Boolean =
            x.isFinite() && y.isFinite() && x >= left && x <= right && y >= top && y <= bottom
    }

    fun frameWindow(
        priorReferenceX: Double,
        priorReferenceY: Double,
        markerX: Double,
        markerY: Double,
        frameWidth: Int,
        frameHeight: Int,
        slackPixels: Double
    ): ReferenceWindow {
        require(slackPixels.isFinite() && slackPixels >= 0.0) { "Window slack must be finite and non-negative" }
        require(frameWidth > 0 && frameHeight > 0) { "Frame size must be positive" }
        val left = priorReferenceX - markerX - slackPixels
        val top = priorReferenceY - markerY - slackPixels
        return ReferenceWindow(left, top, left + frameWidth + 2 * slackPixels, top + frameHeight + 2 * slackPixels)
    }

    /** Indices of the reference keypoints that fall inside [window], in reference order. */
    fun indicesInWindow(xs: DoubleArray, ys: DoubleArray, window: ReferenceWindow): IntArray {
        val size = minOf(xs.size, ys.size)
        val indices = ArrayList<Int>(minOf(size, 512))
        for (index in 0 until size) if (window.contains(xs[index], ys[index])) indices += index
        return indices.toIntArray()
    }

    /** A local pass needs both a prior pose and a positive, finite window. */
    fun localSearchEnabled(hasPrior: Boolean, localSearchPixels: Double): Boolean =
        hasPrior && localSearchPixels.isFinite() && localSearchPixels > 0.0

    /** A local window that is too small cannot fit a deformation; the caller goes global. */
    fun localSearchNeedsGlobalFallback(subsetSize: Int): Boolean = subsetSize < MIN_LOCAL_REFERENCE_KEYPOINTS

    /**
     * Only a local pass that produced evidence is reported as local: a local attempt that
     * found nothing was retried globally, and the returned hypotheses are then global ones.
     */
    fun localSearchUsed(localHypotheses: Int): Boolean = localHypotheses > 0

    /** Row-major 2x3 similarity as returned by estimateAffinePartial2D. */
    data class Affine(
        val m00: Double,
        val m01: Double,
        val m02: Double,
        val m10: Double,
        val m11: Double,
        val m12: Double
    ) {
        val finite: Boolean
            get() = m00.isFinite() && m01.isFinite() && m02.isFinite() &&
                m10.isFinite() && m11.isFinite() && m12.isFinite()

        val scale: Double get() = hypot(m00, m10)
        val rotation: Double get() = atan2(m10, m00)
        fun mapX(x: Double, y: Double): Double = m00 * x + m01 * y + m02
        fun mapY(x: Double, y: Double): Double = m10 * x + m11 * y + m12
    }

    /** A pose in reference pixels; converted to normalized space only when it is accepted. */
    data class Pose(val x: Double, val y: Double)

    /** Compact 2x3 matrix or null when the size is wrong or any entry is not finite. */
    fun affineOf(values: DoubleArray): Affine? {
        if (values.size != 6) return null
        return Affine(values[0], values[1], values[2], values[3], values[4], values[5]).takeIf { it.finite }
    }

    fun support(inliers: Int, goodMatches: Int): Double =
        if (goodMatches <= 0 || inliers <= 0) 0.0 else (inliers.toDouble() / goodMatches).coerceIn(0.0, 1.0)

    /**
     * Nearest-rank P75 of the inlier reprojection error in reference pixels. P75 rather than
     * the median so a deformation that only fits most inliers tightly is not over-credited.
     * NaN when no inlier exists, which [legal] then rejects.
     */
    fun residualPixels(
        transform: Affine,
        queryX: DoubleArray,
        queryY: DoubleArray,
        referenceX: DoubleArray,
        referenceY: DoubleArray,
        inlier: BooleanArray
    ): Double {
        val size = minOf(queryX.size, queryY.size, referenceX.size, referenceY.size, inlier.size)
        if (size == 0) return Double.NaN
        val errors = ArrayList<Double>(size)
        for (index in 0 until size) {
            if (!inlier[index]) continue
            errors += hypot(
                transform.mapX(queryX[index], queryY[index]) - referenceX[index],
                transform.mapY(queryX[index], queryY[index]) - referenceY[index]
            )
        }
        if (errors.isEmpty()) return Double.NaN
        errors.sort()
        val rank = ceil(errors.size * RESIDUAL_PERCENTILE).toInt().coerceIn(1, errors.size)
        return errors[rank - 1]
    }

    /** Shape legality only; see the object comment. Never used to drop weak evidence. */
    fun legal(transform: Affine, inliers: Int, goodMatches: Int, residualPixels: Double): Boolean =
        transform.finite &&
            inliers >= MIN_INLIERS &&
            support(inliers, goodMatches) >= MIN_SUPPORT &&
            transform.scale in MIN_SCALE..MAX_SCALE &&
            abs(transform.rotation) < MAX_ABS_ROTATION &&
            residualPixels.isFinite() && residualPixels >= 0.0

    fun distancePixels(a: Pose, b: Pose): Double = hypot(a.x - b.x, a.y - b.y)

    /**
     * Indices of the poses that stay, in input order, first occurrence wins. Poses closer
     * than [separationPixels] are the same reading seen twice, not two alternatives.
     */
    fun distinctPoses(poses: List<Pose>, separationPixels: Double = POSE_SEPARATION_PIXELS): List<Int> {
        val kept = ArrayList<Int>(poses.size)
        for (index in poses.indices) {
            val pose = poses[index]
            if (!pose.x.isFinite() || !pose.y.isFinite()) continue
            if (kept.none { distancePixels(poses[it], pose) <= separationPixels }) kept += index
        }
        return kept
    }

    /**
     * Reference pixels to 0..1. A pose up to [tolerancePixels] outside the reference is
     * clamped (the marker centre can legitimately sit on the border); anything further away
     * is not a pose on this map and returns null.
     */
    fun normalize(
        pose: Pose,
        width: Int,
        height: Int,
        tolerancePixels: Double = NORMALIZE_PIXEL_TOLERANCE
    ): Pair<Float, Float>? {
        if (width <= 0 || height <= 0 || tolerancePixels < 0.0) return null
        if (!pose.x.isFinite() || !pose.y.isFinite()) return null
        if (pose.x < -tolerancePixels || pose.x > width + tolerancePixels) return null
        if (pose.y < -tolerancePixels || pose.y > height + tolerancePixels) return null
        val nx = (pose.x.coerceIn(0.0, width.toDouble()) / width).toFloat()
        val ny = (pose.y.coerceIn(0.0, height.toDouble()) / height).toFloat()
        return if (nx in 0f..1f && ny in 0f..1f) nx to ny else null
    }
}
