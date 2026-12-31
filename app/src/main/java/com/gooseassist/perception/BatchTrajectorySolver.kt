package com.gooseassist.perception

import com.gooseassist.roleintel.WalkGraph
import java.util.BitSet
import kotlin.math.*

/*
 * Whole-round mini-map batch solve.
 *
 * The round is solved as one continuous optimisation instead of per-frame accept/reject:
 * each frame contributes a (possibly wide) set of walk nodes, consecutive frames are linked
 * by an exact speed-limited forward/backward feasible-set pass, and a deterministic witness
 * route is densified on the walk graph. Weak frames widen their node set and are never dropped;
 * a frame is only disregarded when its pose cannot be reconciled with any physically possible
 * link, and even then the removal is bounded (see [BatchSolveConfig] and the conflict retry).
 *
 * The output points are walk-graph nodes, so a solved route can never leave the ship.
 */
private const val REASON_NO_EVIDENCE = "no_evidence"
private const val REASON_INFEASIBLE = "infeasible"

/** Ordinary demotion allowance before only weak frames may be demoted. */
private const val BASE_DEMOTE_FRACTION = .05f

/**
 * Tuning for [BatchTrajectorySolver]. All values are explicit model assumptions, not calibrated
 * probabilities. Defaults target the ship reference (1540x1090) at walking speed.
 */
data class BatchSolveConfig(
    /** Physical upper bound on travel inside the map. */
    val maxSpeedWorld: Float = 8f,
    /** Spacing of the densified witness route. Frames are still emitted at their own timestamps. */
    val outputSpacingMs: Long = 250L,
    /** Registration / marker geometry error floor in reference pixels. */
    val referenceErrorPixels: Float = 4f,
    /**
     * Extra search radius for the walk lattice, expressed as a fraction of the graph cell radius.
     * The lattice samples every `stride` cells, so a position between samples is still on walkable
     * ground; raise this only when a map's reference registration is coarser than the lattice.
     */
    val nodeRadiusFactor: Float = 0f,
    /** Below this support a frame's candidate set is widened, never dropped. */
    val weakSupport: Float = .6f,
    /** Boundary of the "medium" widening band; [strongSupport] is the measurement floor. */
    val midSupport: Float = .75f,
    /** Support at or above this can be reported as MEASURED when it also matches its nodes. */
    val strongSupport: Float = .75f,
    /** Radius multiplier for support < [weakSupport]. */
    val weakRadiusFactor: Float = 2.5f,
    /** Radius multiplier for support < [midSupport]; no widening by default above the weak band. */
    val midRadiusFactor: Float = 1f,
    /** Hard cap on candidate radius, bounding the node set of a single frame. */
    val maxRadiusPixels: Float = 24f,
    /** Observations beyond this are truncated (STATUS_PARTIAL), never silently sampled. */
    val maxObservations: Int = 3000,
    /** A gap longer than this is not bridged from one side alone; it splits the track. */
    val maxLinkGapMs: Long = 6_000L,
    /** How far back a conflict may be resolved by demoting a low-support frame. */
    val conflictWindow: Int = 32,
    /** Bound on trial demotions per conflict; the applied demotions have their own budget. */
    val maxConflictTrials: Int = 48,
    /**
     * Total demotion allowance: `max(8, ceil(frames * fraction))`. Demotion only applies to a
     * frame that contradicts both neighbours; it is not a confidence gate.
     *
     * The first 5% (base allowance) may demote any frame. Demotions beyond that allowance
     * are restricted to weak frames (`support < [midSupport]`), so a strong measurement is never
     * dropped just to keep the route continuous: the extra allowance exists because a weak frame
     * pulled into place by its strong neighbours is exactly what this solver is for, while a
     * strong frame that contradicts the walk graph is real evidence and the track should break.
     */
    val demoteBudgetFraction: Float = .08f,
    /**
     * Consecutive demotions before the segment is split instead. Isolated bad readings are
     * repaired in place; a run of them means the walk graph itself no longer links the two
     * sides (for example a static door the round walked through), so a declared gap is honest.
     */
    val maxConflictRun: Int = 2,
    /** Weight of the measured-pose distance in the witness score (0 = pure shortest link). */
    val witnessPoseBias: Float = 1f
) {
    init {
        require(maxSpeedWorld.isFinite() && maxSpeedWorld > 0f && maxSpeedWorld <= 100f)
        require(outputSpacingMs > 0)
        require(referenceErrorPixels.isFinite() && referenceErrorPixels >= 0f)
        require(nodeRadiusFactor.isFinite() && nodeRadiusFactor >= 0f)
        require(weakSupport in 0f..1f && midSupport in 0f..1f && strongSupport in 0f..1f)
        require(weakSupport <= midSupport && midSupport <= strongSupport)
        require(weakRadiusFactor >= 1f && midRadiusFactor >= 1f)
        require(maxRadiusPixels.isFinite() && maxRadiusPixels >= .5f)
        require(maxObservations > 0)
        require(maxLinkGapMs >= 0)
        require(conflictWindow >= 1 && maxConflictTrials >= 1)
        require(maxConflictRun >= 1)
        require(demoteBudgetFraction.isFinite() && demoteBudgetFraction in BASE_DEMOTE_FRACTION..1f)
        require(witnessPoseBias.isFinite() && witnessPoseBias >= 0f)
    }

    /** Total applied demotions allowed for one solve: `max(8, ceil(frames * fraction))`. */
    internal fun degradationBudget(frames: Int) =
        max(8, ceil(frames * demoteBudgetFraction).toInt())

    /** Part of the allowance that may demote any frame, weak or strong. */
    internal fun baseDegradationBudget(frames: Int) =
        max(8, ceil(frames * BASE_DEMOTE_FRACTION).toInt())

    /** Candidate radius of one hypothesis: geometry error + residual, widened for weak support. */
    internal fun radiusPixels(hypothesis: FrameHypothesis, latticePixels: Float): Float {
        val factor = when {
            hypothesis.support < weakSupport -> weakRadiusFactor
            hypothesis.support < midSupport -> midRadiusFactor
            else -> 1f
        }
        return ((referenceErrorPixels + latticePixels + hypothesis.residualPixels) * factor)
            .coerceIn(.5f, maxRadiusPixels)
    }
}

object BatchTrajectorySolver {
    fun solve(
        geometry: MiniMapGeometry,
        observations: List<MinimapObservation>,
        config: BatchSolveConfig = BatchSolveConfig(),
        check: () -> Unit = {}
    ): SolvedTrack {
        check()
        if (observations.isEmpty()) {
            return SolvedTrack(geometry.mapId, emptyList(), emptyList(), SolvedTrack.STATUS_NO_OBSERVATIONS)
        }
        val sorted = observations.sortedWith(compareBy { it.at })
        val truncated = sorted.size > config.maxObservations
        val input = if (truncated) sorted.subList(0, config.maxObservations) else sorted
        val gate = CheckGate(check)
        val latticePixels = latticeRadiusPixels(geometry, config)
        val built = buildFrames(geometry, input, config, latticePixels, gate)
        val run = Run(
            geometry, built.frames, config, gate,
            baseBudget = config.baseDegradationBudget(built.frames.size),
            totalBudget = config.degradationBudget(built.frames.size)
        )
        val pieces = run.solve()
        val points = ArrayList<SolvedPoint>()
        for (piece in pieces) points.addAll(piece.points)
        val spans = unknownSpans(built.frames, pieces, points)
        // Coverage contract: every buffered observation timestamp is a solved point or lies in an
        // UnknownSpan. The emit pass places them by construction; this is a bounded safety net.
        val covered = coverUnplacedFrames(geometry, built.frames, points, spans)
        val conflicting = built.duplicateConflicts +
            built.frames.count { it.hypothesis != null && it.candidates == null }
        val status = when {
            truncated -> SolvedTrack.STATUS_PARTIAL
            covered.isEmpty() -> SolvedTrack.STATUS_PARTIAL
            else -> SolvedTrack.STATUS_SOLVED
        }
        return SolvedTrack(
            geometry.mapId, covered, spans, status,
            measuredFrames = run.measuredFrames,
            unlocalizedFrames = built.unlocalizedFrames,
            conflictingFrames = conflicting
        )
    }

    /** Last-resort guarantee that no observation timestamp is silently absent from the output. */
    private fun coverUnplacedFrames(
        geometry: MiniMapGeometry,
        frames: List<PoseFrame>,
        points: List<SolvedPoint>,
        spans: List<UnknownSpan>
    ): List<SolvedPoint> {
        if (points.isEmpty()) return points
        val times = HashSet<Long>(points.size * 2)
        for (point in points) times.add(point.at)
        var merged: ArrayList<SolvedPoint>? = null
        for (frame in frames) {
            if (frame.at in times) continue
            if (spans.any { frame.at >= it.fromAt && frame.at <= it.toAt }) continue
            val previous = points.lastOrNull { it.at < frame.at }
            val next = points.firstOrNull { it.at > frame.at }
            val node = previous?.node ?: next?.node ?: continue
            val output = merged ?: ArrayList<SolvedPoint>(points.size + 4).also {
                it.addAll(points)
                merged = it
            }
            val kind = if (frame.hypothesis == null) SolvedPointKind.INFERRED else SolvedPointKind.CORRECTED
            output.add(
                SolvedPoint(
                    frame.at,
                    geometry.graph.referenceX[node].coerceIn(0f, 1f),
                    geometry.graph.referenceY[node].coerceIn(0f, 1f),
                    kind,
                    frame.hypothesis?.support ?: 0f,
                    node
                )
            )
            times.add(frame.at)
        }
        val result = merged ?: return points
        result.sortWith(compareBy { it.at })
        return result
    }

    /** Reference pixels covered by one graph cell radius, used only when [nodeRadiusFactor] > 0. */
    private fun latticeRadiusPixels(geometry: MiniMapGeometry, config: BatchSolveConfig): Float {
        if (config.nodeRadiusFactor <= 0f) return 0f
        val affine = geometry.grid.affine
        val width = geometry.referenceWidth.toFloat()
        val height = geometry.referenceHeight.toFloat()
        val perWorldX = hypot(affine[0] * width, affine[3] * height)
        val perWorldY = hypot(affine[1] * width, affine[4] * height)
        val perWorld = (perWorldX + perWorldY) / 2f
        if (!perWorld.isFinite() || perWorld <= 1e-4f) return 0f
        return geometry.graph.cellRadius * perWorld * config.nodeRadiusFactor
    }

    private class CandidateNodes(val nodes: BitSet, val radiusPixels: Float)

    private class HypothesisCandidate(
        val hypothesis: FrameHypothesis,
        val nodes: BitSet?,
        val radiusPixels: Float
    )

    private class FrameSet(val frames: List<PoseFrame>, val unlocalizedFrames: Int, val duplicateConflicts: Int)

    private fun buildFrames(
        geometry: MiniMapGeometry,
        input: List<MinimapObservation>,
        config: BatchSolveConfig,
        latticePixels: Float,
        gate: CheckGate
    ): FrameSet {
        val frames = ArrayList<PoseFrame>(input.size)
        var unlocalized = 0
        var duplicateConflicts = 0
        var index = 0
        while (index < input.size) {
            gate.tick()
            var end = index + 1
            while (end < input.size && input[end].at == input[index].at) end++
            val hypotheses = ArrayList<HypothesisCandidate>(end - index)
            for (i in index until end) {
                val observation = input[i]
                val best = observation.best ?: continue
                val candidate = candidateNodes(geometry, config, observation, latticePixels)
                hypotheses.add(
                    HypothesisCandidate(best, candidate?.nodes, candidate?.radiusPixels ?: 0f)
                )
            }
            var selected = -1
            for (i in hypotheses.indices) {
                if (selected < 0 || preferred(hypotheses[i], hypotheses[selected])) selected = i
            }
            val primary = if (selected >= 0) hypotheses[selected] else null
            if (primary == null) {
                unlocalized++
            } else if (primary.nodes == null) {
                // A pose with no walkable node nearby cannot be placed, so it stays a timing-only
                // frame. A whole tail of high-support poses sitting on the same off-walk spot is
                // almost always an upstream lock (round-end UI/occlusion), not a walk-grid gap:
                // the solve then ends with an `infeasible` span instead of fabricating points
                // outside the ship.
            } else {
                for (i in hypotheses.indices) {
                    if (i == selected) continue
                    val other = hypotheses[i].nodes ?: continue
                    if (!other.intersects(primary.nodes)) duplicateConflicts++
                }
            }
            val hypothesis = primary?.hypothesis
            val world = hypothesis?.let { geometry.worldOf(it.referenceX, it.referenceY) }
            frames.add(
                PoseFrame(
                    input[index].at,
                    hypothesis,
                    primary?.nodes,
                    hypothesis?.support ?: 0f,
                    primary?.radiusPixels ?: 0f,
                    world?.x,
                    world?.y
                )
            )
            index = end
        }
        return FrameSet(frames, unlocalized, duplicateConflicts)
    }

    /** Usable candidates first, then the usual support/residual ordering; ties are positional. */
    private fun preferred(a: HypothesisCandidate, b: HypothesisCandidate): Boolean {
        if (a.nodes == null && b.nodes != null) return false
        if (a.nodes != null && b.nodes == null) return true
        if (a.hypothesis.support != b.hypothesis.support) return a.hypothesis.support > b.hypothesis.support
        if (a.hypothesis.residualPixels != b.hypothesis.residualPixels) {
            return a.hypothesis.residualPixels < b.hypothesis.residualPixels
        }
        if (a.hypothesis.inliers != b.hypothesis.inliers) return a.hypothesis.inliers > b.hypothesis.inliers
        if (a.hypothesis.referenceX != b.hypothesis.referenceX) return a.hypothesis.referenceX < b.hypothesis.referenceX
        return a.hypothesis.referenceY < b.hypothesis.referenceY
    }

    /**
     * Every walk node near any hypothesis of the frame. Alternatives are unioned rather than
     * re-ranked, so a weak reading widens the set instead of gating the frame away.
     */
    private fun candidateNodes(
        geometry: MiniMapGeometry,
        config: BatchSolveConfig,
        observation: MinimapObservation,
        latticePixels: Float
    ): CandidateNodes? {
        val best = observation.best ?: return null
        val nodes = BitSet(geometry.graph.size)
        val hypotheses = ArrayList<FrameHypothesis>(4)
        hypotheses.add(best)
        for (alternative in observation.alternatives) {
            if (hypotheses.size >= 4) break
            hypotheses.add(alternative)
        }
        for (hypothesis in hypotheses) {
            val radius = config.radiusPixels(hypothesis, latticePixels)
            for (node in geometry.nodesWithin(hypothesis.referenceX, hypothesis.referenceY, radius)) {
                nodes.set(node)
            }
        }
        if (nodes.isEmpty) return null
        return CandidateNodes(nodes, config.radiusPixels(best, latticePixels))
    }

    private fun unknownSpans(
        frames: List<PoseFrame>,
        pieces: List<Piece>,
        points: List<SolvedPoint>
    ): List<UnknownSpan> {
        if (frames.isEmpty()) return emptyList()
        val firstAt = frames.first().at
        val lastAt = frames.last().at
        val spans = ArrayList<UnknownSpan>(pieces.size + 2)
        if (points.isEmpty()) {
            if (lastAt >= firstAt) {
                val reason = if (frames.any { it.candidates != null }) REASON_INFEASIBLE else REASON_NO_EVIDENCE
                spans.add(UnknownSpan(firstAt, lastAt, reason))
            }
            return spans
        }
        val firstPointAt = points.first().at
        if (firstPointAt > firstAt) {
            val reason = if (frames.any { it.at < firstPointAt && it.hypothesis != null }) REASON_INFEASIBLE else REASON_NO_EVIDENCE
            spans.add(UnknownSpan(firstAt, firstPointAt, reason))
        }
        for (i in 1 until pieces.size) {
            val from = pieces[i - 1].points.last().at
            val to = pieces[i].points.first().at
            if (to > from) spans.add(UnknownSpan(from, to, pieces[i].reasonBefore ?: REASON_INFEASIBLE))
        }
        val lastPointAt = points.last().at
        if (lastAt > lastPointAt) {
            val reason = if (frames.any { it.at > lastPointAt && it.hypothesis != null }) REASON_INFEASIBLE else REASON_NO_EVIDENCE
            spans.add(UnknownSpan(lastPointAt, lastAt, reason))
        }
        return spans
    }
}

/** One buffered frame after grouping duplicate timestamps and building its walk node set. */
private class PoseFrame(
    val at: Long,
    val hypothesis: FrameHypothesis?,
    var candidates: BitSet?,
    val support: Float,
    val radiusPixels: Float,
    val worldX: Float?,
    val worldY: Float?
)

/**
 * One output sample before the global speed pass. [mandatory] samples are buffered frame
 * timestamps and may never be dropped. A measured pose carries an [anchor]: the witness node
 * centre it may be blended to if emitting the raw pose would imply a super-speed step.
 */
private class SolvedSample(
    val at: Long,
    var node: Int,
    var referenceX: Float,
    var referenceY: Float,
    val kind: SolvedPointKind,
    val support: Float,
    val mandatory: Boolean,
    val anchorX: Float,
    val anchorY: Float,
    val anchorNode: Int
) {
    /** True while the position still holds a measured-pose offset from the witness anchor. */
    var offset = abs(referenceX - anchorX) > 1e-6f || abs(referenceY - anchorY) > 1e-6f

    fun snapToAnchor() {
        referenceX = anchorX
        referenceY = anchorY
        node = anchorNode
        offset = false
    }
}

/** A continuous position on a witness edge. */
private class PathPosition(val referenceX: Float, val referenceY: Float)

private class Piece(val points: List<SolvedPoint>, val reasonBefore: String?)

private class SegmentOutcome(val endExclusive: Int, val breakReason: String)

private class CheckGate(private val check: () -> Unit) {
    private var iterations = 0

    /** Cooperative cancellation: the caller's check runs once per 1024 graph iterations. */
    fun tick() {
        if (++iterations >= 1024) {
            iterations = 0
            check()
        }
    }
}

private fun BitSet.cloneBits(): BitSet = this.clone() as BitSet

/** Witness construction and route emission for one bounded segment of the round. */
private class Run(
    private val geometry: MiniMapGeometry,
    private val frames: List<PoseFrame>,
    private val config: BatchSolveConfig,
    private val gate: CheckGate,
    private val baseBudget: Int,
    totalBudget: Int
) {
    private val graph = geometry.graph
    private val n = frames.size
    private val forward = arrayOfNulls<BitSet>(n)
    private var remainingBudget = totalBudget
    private var usedBudget = 0
    var measuredFrames = 0
        private set

    fun solve(): List<Piece> {
        val pieces = ArrayList<Piece>()
        var pendingReason: String? = null
        var start = 0
        while (start < n) {
            var anchor = start
            while (anchor < n && frames[anchor].candidates == null) anchor++
            if (anchor >= n) break
            val outcome = solveSegment(anchor)
            val points = emit(anchor, outcome.endExclusive)
            if (points.isNotEmpty()) {
                pieces.add(Piece(points, pendingReason))
                pendingReason = if (outcome.endExclusive < n) outcome.breakReason else null
            }
            start = outcome.endExclusive
        }
        return pieces
    }

    /**
     * Exact forward pass: anchor has no speed constraint, every later frame is intersected with
     * the walk cells reachable from the previous feasible set. Returns the exclusive end or the
     * frame at which a break had to be taken.
     */
    private fun solveSegment(anchor: Int): SegmentOutcome {
        forward[anchor] = frames[anchor].candidates!!.cloneBits()
        var conflictRun = 0
        var i = anchor + 1
        while (i < n) {
            gate.tick()
            val dt = frames[i].at - frames[i - 1].at
            if (dt > config.maxLinkGapMs) return SegmentOutcome(i, REASON_NO_EVIDENCE)
            val reachable = graph.reachable(forward[i - 1]!!, limit(dt), gate::tick)
            val candidates = frames[i].candidates
            if (candidates == null) {
                forward[i] = reachable
                i++
                continue
            }
            val feasible = intersect(candidates, reachable)
            if (feasible.isEmpty) {
                // A chain of immediate conflicts is not isolated noise: the walk graph has no
                // physically possible link here, so break the track instead of eating evidence.
                conflictRun++
                if (conflictRun > config.maxConflictRun) return SegmentOutcome(i, REASON_INFEASIBLE)
                if (!resolve(anchor, i)) return SegmentOutcome(i, REASON_INFEASIBLE)
                i++
                continue
            }
            conflictRun = 0
            forward[i] = feasible
            i++
        }
        return SegmentOutcome(n, REASON_INFEASIBLE)
    }

    /**
     * Conflict resolution: demote the most likely bad frame of the conflict window and retry.
     * Frames whose own measured jump already breaks the speed bound are tried first, so an
     * isolated corrupt reading is demoted in place; low support only breaks ties. Only demotions
     * that actually restore feasibility are kept. The first 5% of demotions may hit any frame;
     * beyond that only weak frames (support < [BatchSolveConfig.midSupport]) are eligible, so a
     * strong measurement is never dropped merely to keep the route continuous. As a last resort
     * the conflicting frame itself is demoted, so one bad reading degrades continuity instead of
     * breaking the route.
     */
    private fun resolve(anchor: Int, conflict: Int): Boolean {
        val first = max(anchor + 1, conflict - config.conflictWindow)
        val trials = ArrayList<Int>(conflict - first + 1)
        for (i in first..conflict) if (frames[i].candidates != null) trials.add(i)
        // A frame whose own measured jump already exceeds the speed bound is the most likely
        // culprit; support only breaks ties between physically plausible candidates.
        trials.sortWith(
            compareByDescending<Int> { jumpRatio(it) }
                .thenBy { frames[it].support }
                .thenByDescending { it }
        )
        var attempted = 0
        for (trial in trials) {
            if (attempted >= config.maxConflictTrials || remainingBudget <= 0) break
            if (!canDemote(trial)) continue
            attempted++
            val saved = frames[trial].candidates!!
            frames[trial].candidates = null
            // Replay from the window start so every cached forward set matches the current
            // demotion state, whichever trial order the support sort produced.
            if (recompute(first, conflict)) {
                applyDemotion()
                return true
            }
            frames[trial].candidates = saved
        }
        if (canDemote(conflict)) {
            if (first <= conflict - 1 && !recompute(first, conflict - 1)) return false
            frames[conflict].candidates = null
            forward[conflict] = graph.reachable(
                forward[conflict - 1]!!,
                limit(frames[conflict].at - frames[conflict - 1].at),
                gate::tick
            )
            applyDemotion()
            return true
        }
        return false
    }

    /** Weak frames may use the whole allowance; strong frames only its ordinary 5% part. */
    private fun canDemote(index: Int): Boolean =
        remainingBudget > 0 &&
            (usedBudget < baseBudget || frames[index].support < config.midSupport)

    private fun applyDemotion() {
        remainingBudget--
        usedBudget++
    }

    /** Observed world displacement over the speed budget between this and the previous pose. */
    private fun jumpRatio(index: Int): Float {
        val frame = frames[index]
        val x = frame.worldX ?: return -1f
        val y = frame.worldY ?: return -1f
        var previous = index - 1
        while (previous >= 0 && frames[previous].worldX == null) previous--
        if (previous < 0) return -1f
        val previousFrame = frames[previous]
        val dt = (frame.at - previousFrame.at) / 1000f
        if (dt <= 0f) return -1f
        val px = previousFrame.worldX ?: return -1f
        val py = previousFrame.worldY ?: return -1f
        return hypot(x - px, y - py) / (config.maxSpeedWorld * dt)
    }

    /** Replays the forward pass from [from] (demoted to unconstrained) through [to]. */
    private fun recompute(from: Int, to: Int): Boolean {
        for (i in from..to) {
            gate.tick()
            val reachable = graph.reachable(
                forward[i - 1]!!, limit(frames[i].at - frames[i - 1].at), gate::tick
            )
            val candidates = frames[i].candidates
            if (candidates == null) {
                forward[i] = reachable
                continue
            }
            val feasible = intersect(candidates, reachable)
            if (feasible.isEmpty) return false
            forward[i] = feasible
        }
        return true
    }

    /**
     * Backward contraction over the frames that really carry a position constraint, then a
     * deterministic witness chain between them. Frames without a usable pose (unlocalized or
     * demoted as conflicting) stay on the timeline: their points are read off the witness path
     * at their own timestamp, so the route is continuous there without inventing a position.
     */
    private fun emit(anchor: Int, endExclusive: Int): List<SolvedPoint> {
        val constrained = ArrayList<Int>(endExclusive - anchor)
        for (i in anchor until endExclusive) if (frames[i].candidates != null) constrained.add(i)
        if (constrained.isEmpty()) return emptyList()
        val count = constrained.size

        val smooth = arrayOfNulls<BitSet>(count)
        smooth[count - 1] = forward[constrained[count - 1]]!!.cloneBits()
        for (position in count - 2 downTo 0) {
            gate.tick()
            val current = constrained[position]
            val next = constrained[position + 1]
            val reachable = graph.reachable(
                smooth[position + 1]!!, limit(frames[next].at - frames[current].at), gate::tick
            )
            val feasible = forward[current]!!.cloneBits()
            feasible.and(reachable)
            // The forward/backward sets are exact, so this fallback is a numerical guard only.
            smooth[position] = if (feasible.isEmpty) forward[current]!!.cloneBits() else feasible
        }

        val chosen = IntArray(count)
        chosen[count - 1] = closestToObserved(smooth[count - 1]!!, frames[constrained[count - 1]])
        val samples = ArrayList<SolvedSample>()
        samples.add(observedSample(constrained[count - 1], chosen[count - 1]))
        for (position in count - 2 downTo 0) {
            gate.tick()
            val current = constrained[position]
            val next = constrained[position + 1]
            val seed = BitSet(graph.size).also { it.set(chosen[position + 1]) }
            val distances = graph.expand(
                seed, limit(frames[next].at - frames[current].at), parents = true, check = gate::tick
            )
            chosen[position] = choosePredecessor(smooth[position]!!, distances, frames[current], chosen[position + 1])
            val path = tracePath(distances, chosen[position], chosen[position + 1])
            addIntervalSamples(samples, path, current, next)
            samples.add(observedSample(current, chosen[position]))
        }
        samples.sortWith(compareBy { it.at })
        val gated = enforceOutputSpeed(samples)
        val points = ArrayList<SolvedPoint>(gated.size)
        var lastAt = Long.MIN_VALUE
        for (sample in gated) {
            if (sample.at <= lastAt) continue
            lastAt = sample.at
            points.add(
                SolvedPoint(
                    sample.at,
                    sample.referenceX.coerceIn(0f, 1f),
                    sample.referenceY.coerceIn(0f, 1f),
                    sample.kind,
                    sample.support,
                    sample.node
                )
            )
        }
        return points
    }

    /**
     * Final speed gate on the continuous output. Optional 250ms samples may be dropped when they
     * would sit next to a measured pose with an implied super-speed step; a measured pose that
     * still conflicts with a mandatory neighbour is pulled back to its witness node centre.
     * Buffered observation timestamps are mandatory and are never dropped.
     */
    private fun enforceOutputSpeed(samples: List<SolvedSample>): List<SolvedSample> {
        val kept = ArrayList<SolvedSample>(samples.size)
        for (sample in samples) {
            if (sample.mandatory) {
                while (kept.isNotEmpty() && !kept.last().mandatory && !withinSpeed(kept.last(), sample)) {
                    kept.removeAt(kept.lastIndex)
                }
                kept.add(sample)
            } else {
                val previous = kept.lastOrNull() ?: continue
                if (withinSpeed(previous, sample)) kept.add(sample)
            }
        }
        var pass = 0
        var changed = true
        while (changed && pass++ < 4) {
            changed = false
            for (i in 1 until kept.size) {
                val previous = kept[i - 1]
                val current = kept[i]
                if (withinSpeed(previous, current)) continue
                when {
                    current.offset -> {
                        current.snapToAnchor()
                        changed = true
                    }
                    previous.offset -> {
                        previous.snapToAnchor()
                        changed = true
                    }
                }
            }
        }
        return kept
    }

    private fun withinSpeed(previous: SolvedSample, current: SolvedSample): Boolean {
        val dt = (current.at - previous.at) / 1000f
        if (dt <= 0f) return true
        val from = geometry.worldOf(previous.referenceX, previous.referenceY)
        val to = geometry.worldOf(current.referenceX, current.referenceY)
        val distance = hypot(from.x - to.x, from.y - to.y)
        return distance <= config.maxSpeedWorld * dt + 1e-4f
    }

    /**
     * Point emitted for a frame that owns a position constraint. The measured pose is emitted
     * as-is when it lies inside a walkable cell (sub-cell precision, no 0.4 unit snapping); the
     * node stays the nearest walk node as the walkability witness. A pose outside the walkable
     * cells (or none at all) falls back to the node centre.
     */
    private fun observedSample(index: Int, node: Int): SolvedSample {
        val frame = frames[index]
        val anchorX = graph.referenceX[node]
        val anchorY = graph.referenceY[node]
        val hypothesis = frame.hypothesis
            ?: return SolvedSample(
                frame.at, node, anchorX, anchorY, SolvedPointKind.INFERRED, 0f,
                mandatory = true, anchorX = anchorX, anchorY = anchorY, anchorNode = node
            )
        val measured = frame.candidates != null && hypothesis.support >= config.strongSupport &&
            referenceDistancePixels(frame, node) <= frame.radiusPixels + .5f
        if (measured) measuredFrames++
        val kind = if (measured) SolvedPointKind.MEASURED else SolvedPointKind.CORRECTED
        return if (geometry.insideWalkable(hypothesis.referenceX, hypothesis.referenceY)) {
            // Keep the chosen witness node: the continuous coordinates are sub-cell, but `node`
            // still has to be the node that anchors the chain so the node-level speed invariant
            // (and the walkability witness) stays provable.
            SolvedSample(
                frame.at, node, hypothesis.referenceX, hypothesis.referenceY, kind, hypothesis.support,
                mandatory = true, anchorX = anchorX, anchorY = anchorY, anchorNode = node
            )
        } else {
            // The pose is geometrically off the walkable cells; emit the nearest node centre.
            SolvedSample(
                frame.at, node, anchorX, anchorY, kind, hypothesis.support,
                mandatory = true, anchorX = anchorX, anchorY = anchorY, anchorNode = node
            )
        }
    }

    /**
     * Samples one witness edge. Buffered frame timestamps are *mandatory*: the route contract
     * says every buffered observation is either a solved point or covered by an UnknownSpan.
     * Positions are continuous along the witness path (fractional interpolation between adjacent
     * walk nodes) instead of node centres, which removes the 0.4 world-unit lattice quantisation.
     * Every emitted position is verified with [MiniMapGeometry.insideWalkable]; otherwise the
     * nearest node centre is used, so a point never leaves walkable ground.
     */
    private fun addIntervalSamples(samples: MutableList<SolvedSample>, path: IntArray, from: Int, to: Int) {
        val fromAt = frames[from].at
        val toAt = frames[to].at
        if (toAt <= fromAt) return
        val cumulative = FloatArray(path.size)
        for (i in 1 until path.size) {
            cumulative[i] = cumulative[i - 1] + graph.distance(path[i - 1], path[i])
        }
        val total = cumulative[cumulative.lastIndex]
        val speed = config.maxSpeedWorld
        val duration = (toAt - fromAt).toFloat()

        // Two parallel tracks: the witness node must form a speed-feasible lattice chain (the
        // contract's node-level guarantee), while the emitted coordinates are continuous and only
        // need the continuous distance window. Keeping them separate avoids lattice quantisation
        // leaking back into the output without weakening the node witness.
        val boundaryAt = ArrayList<Long>(8)
        val boundaryNodeDistance = ArrayList<Float>(8)
        val boundaryDistance = ArrayList<Float>(8)
        boundaryAt.add(fromAt)
        boundaryNodeDistance.add(0f)
        boundaryDistance.add(0f)
        var previousNodeDistance = 0f
        var previousNodeAt = fromAt
        var previousDistance = 0f
        var previousAt = fromAt
        for (i in from + 1 until to) {
            val at = frames[i].at
            if (at <= fromAt || at >= toAt) continue
            val target = (at - fromAt).toFloat() / duration * total
            val nodeUpper = min(previousNodeDistance + speed * (at - previousNodeAt).toFloat() / 1000f, total)
            val nodeLower = max(previousNodeDistance, total - speed * (toAt - at).toFloat() / 1000f)
            var nodeIndex = nearestCumulative(cumulative, nodeLower, nodeUpper, target)
            if (nodeIndex < 0) nodeIndex = fallbackNodeIndex(
                cumulative, target, nodeLower, nodeUpper, at, toAt, previousNodeAt, previousNodeDistance, total
            )
            val nodeDistance = cumulative[nodeIndex]
            val upper = min(previousDistance + speed * (at - previousAt).toFloat() / 1000f, total)
            val lower = max(previousDistance, total - speed * (toAt - at).toFloat() / 1000f)
            val distance = continuousDistance(target, lower, upper)
            val position = positionAlong(path, cumulative, distance, path[nodeIndex])
            val hypothesis = frames[i].hypothesis
            samples.add(
                SolvedSample(
                    at, path[nodeIndex], position.referenceX, position.referenceY,
                    if (hypothesis == null) SolvedPointKind.INFERRED else SolvedPointKind.CORRECTED,
                    hypothesis?.support ?: 0f,
                    mandatory = true,
                    anchorX = position.referenceX, anchorY = position.referenceY,
                    anchorNode = path[nodeIndex]
                )
            )
            boundaryAt.add(at)
            boundaryNodeDistance.add(nodeDistance)
            boundaryDistance.add(distance)
            previousNodeDistance = nodeDistance
            previousNodeAt = at
            previousDistance = distance
            previousAt = at
        }
        boundaryAt.add(toAt)
        boundaryNodeDistance.add(total)
        boundaryDistance.add(total)

        // Optional 250ms densification inside each mandatory-to-mandatory gap. It is dropped only
        // when the lattice node chain cannot make that step (the coordinates themselves always
        // fit), so observation timestamps are never affected.
        val spacing = config.outputSpacingMs
        for (k in 1 until boundaryAt.size) {
            val gapFromAt = boundaryAt[k - 1]
            val gapToAt = boundaryAt[k]
            val gapFromNodeDistance = boundaryNodeDistance[k - 1]
            val gapToNodeDistance = boundaryNodeDistance[k]
            val gapFromDistance = boundaryDistance[k - 1]
            val gapToDistance = boundaryDistance[k]
            if (gapToAt - gapFromAt <= 0) continue
            val gapDuration = (gapToAt - gapFromAt).toFloat()
            var gridAt = (gapFromAt / spacing + 1) * spacing
            var previousGridAt = gapFromAt
            var previousGridNodeDistance = gapFromNodeDistance
            var previousGridDistance = gapFromDistance
            while (gridAt < gapToAt) {
                val fraction = (gridAt - gapFromAt).toFloat() / gapDuration
                val nodeTarget = gapFromNodeDistance + (gapToNodeDistance - gapFromNodeDistance) * fraction
                val nodeUpper = min(
                    previousGridNodeDistance + speed * (gridAt - previousGridAt).toFloat() / 1000f,
                    gapToNodeDistance
                )
                val nodeLower = max(
                    previousGridNodeDistance,
                    gapToNodeDistance - speed * (gapToAt - gridAt).toFloat() / 1000f
                )
                val nodeIndex = nearestCumulative(cumulative, nodeLower, nodeUpper, nodeTarget)
                if (nodeIndex >= 0) {
                    val target = gapFromDistance + (gapToDistance - gapFromDistance) * fraction
                    val upper = min(
                        previousGridDistance + speed * (gridAt - previousGridAt).toFloat() / 1000f,
                        gapToDistance
                    )
                    val lower = max(
                        previousGridDistance,
                        gapToDistance - speed * (gapToAt - gridAt).toFloat() / 1000f
                    )
                    val distance = continuousDistance(target, lower, upper)
                    val position = positionAlong(path, cumulative, distance, path[nodeIndex])
                    samples.add(
                        SolvedSample(
                            gridAt, path[nodeIndex], position.referenceX, position.referenceY,
                            SolvedPointKind.INFERRED, 0f,
                            mandatory = false,
                            anchorX = position.referenceX, anchorY = position.referenceY,
                            anchorNode = path[nodeIndex]
                        )
                    )
                    previousGridNodeDistance = cumulative[nodeIndex]
                    previousGridDistance = distance
                }
                previousGridAt = gridAt
                gridAt += spacing
            }
        }
    }

    /**
     * Node whose centre is used as the lattice witness when the strict node-speed window contains
     * no node. Both neighbours of the strict window are scored by their implied speed overshoot;
     * the smaller one is kept so the node-level chain stays close to the model.
     */
    private fun fallbackNodeIndex(
        cumulative: FloatArray,
        target: Float,
        lower: Float,
        upper: Float,
        at: Long,
        toAt: Long,
        previousAt: Long,
        previousCumulative: Float,
        total: Float
    ): Int {
        val below = cumulativeLowerBound(cumulative, lower)
        val above = cumulativeUpperBound(cumulative, upper)
        if (below < 0 && above < 0) return 0
        if (below < 0) return above
        if (above < 0) return below
        val belowScore = fallbackOvershoot(cumulative, below, at, toAt, previousAt, previousCumulative, total)
        val aboveScore = fallbackOvershoot(cumulative, above, at, toAt, previousAt, previousCumulative, total)
        return when {
            belowScore < aboveScore - 1e-4f -> below
            aboveScore < belowScore - 1e-4f -> above
            abs(cumulative[below] - target) <= abs(cumulative[above] - target) -> below
            else -> above
        }
    }

    /** Largest path index whose cumulative distance is at or below [value]. */
    private fun cumulativeLowerBound(cumulative: FloatArray, value: Float): Int {
        var low = 0
        var high = cumulative.size - 1
        var found = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (cumulative[middle] <= value + 1e-5f) {
                found = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return found
    }

    /** Smallest path index whose cumulative distance is at or above [value]. */
    private fun cumulativeUpperBound(cumulative: FloatArray, value: Float): Int {
        var low = 0
        var high = cumulative.size - 1
        var found = -1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (cumulative[middle] >= value - 1e-5f) {
                found = middle
                high = middle - 1
            } else {
                low = middle + 1
            }
        }
        return found
    }

    /** Worst speed overshoot implied by snapping the lattice witness to [index]. */
    private fun fallbackOvershoot(
        cumulative: FloatArray,
        index: Int,
        at: Long,
        toAt: Long,
        previousAt: Long,
        previousCumulative: Float,
        total: Float
    ): Float {
        val distance = cumulative[index]
        val past = (distance - previousCumulative) /
            max(1e-3f, config.maxSpeedWorld * (at - previousAt).toFloat() / 1000f)
        val future = (total - distance) /
            max(1e-3f, config.maxSpeedWorld * (toAt - at).toFloat() / 1000f)
        return max(past, future)
    }

    /** Lowest path index whose cumulative distance lies in [lower, upper], closest to [target]. */
    private fun nearestCumulative(cumulative: FloatArray, lower: Float, upper: Float, target: Float): Int {
        if (lower > upper + 1e-5f) return -1
        var low = 0
        var high = cumulative.size - 1
        var first = cumulative.size
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (cumulative[middle] >= lower - 1e-5f) {
                first = middle
                high = middle - 1
            } else {
                low = middle + 1
            }
        }
        var best = -1
        var bestDelta = Float.POSITIVE_INFINITY
        var index = first
        while (index < cumulative.size && cumulative[index] <= upper + 1e-5f) {
            val delta = abs(cumulative[index] - target)
            if (delta < bestDelta - 1e-6f) {
                bestDelta = delta
                best = index
            }
            index++
        }
        return best
    }

    /** Clamp a time-proportional distance into the speed window, tolerating float asymmetry. */
    private fun continuousDistance(target: Float, lower: Float, upper: Float): Float = when {
        lower >= upper -> lower
        target <= lower -> lower
        target >= upper -> upper
        else -> target
    }

    /**
     * Fractional position along a witness edge. The walk graph already validates edges with a
     * supercover test, but each emitted point is still checked with [MiniMapGeometry.insideWalkable]
     * because a straight interpolation must not step onto a wall; failing that, the nearest node
     * centre (a guaranteed walk cell) is used instead.
     */
    /**
     * Fractional position along a witness edge. The walk graph already validates edges with a
     * supercover test, but each emitted point is still checked with [MiniMapGeometry.insideWalkable]
     * because a straight interpolation must not step onto a wall; failing that, the lattice witness
     * node's centre (a guaranteed walk cell) is used instead.
     */
    private fun positionAlong(
        path: IntArray,
        cumulative: FloatArray,
        distance: Float,
        witnessNode: Int
    ): PathPosition {
        val clamped = distance.coerceIn(0f, cumulative[cumulative.lastIndex])
        var low = 0
        var high = cumulative.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (cumulative[middle] <= clamped) low = middle else high = middle - 1
        }
        val start = low
        if (start >= path.size - 1) {
            val node = path[path.lastIndex]
            return PathPosition(graph.referenceX[node], graph.referenceY[node])
        }
        val segment = cumulative[start + 1] - cumulative[start]
        val fraction = if (segment <= 1e-6f) 0f else ((clamped - cumulative[start]) / segment).coerceIn(0f, 1f)
        val fromNode = path[start]
        val toNode = path[start + 1]
        val x = graph.referenceX[fromNode] + (graph.referenceX[toNode] - graph.referenceX[fromNode]) * fraction
        val y = graph.referenceY[fromNode] + (graph.referenceY[toNode] - graph.referenceY[fromNode]) * fraction
        if (geometry.insideWalkable(x, y)) return PathPosition(x, y)
        // Never assume an edge is wall-free in the reference image: fall back to the node centre.
        return PathPosition(graph.referenceX[witnessNode], graph.referenceY[witnessNode])
    }

    private fun closestToObserved(feasible: BitSet, frame: PoseFrame): Int {
        var best = feasible.nextSetBit(0)
        kotlin.check(best >= 0) { "Feasible set lost its witness" }
        var bestDistance = Float.POSITIVE_INFINITY
        var node = best
        while (node >= 0) {
            gate.tick()
            val distance = observedDistanceWorld(frame, node)
            if (distance < bestDistance - 1e-6f) {
                bestDistance = distance
                best = node
            }
            node = feasible.nextSetBit(node + 1)
        }
        return best
    }

    /** Shortest link to the already chosen successor, pulled towards the observed pose. */
    private fun choosePredecessor(
        feasible: BitSet,
        distances: WalkGraph.Distances,
        frame: PoseFrame,
        next: Int
    ): Int {
        var best = -1
        var bestScore = Float.POSITIVE_INFINITY
        var node = feasible.nextSetBit(0)
        while (node >= 0) {
            gate.tick()
            val distance = distances.distance[node]
            if (distance.isFinite()) {
                val score = distance + config.witnessPoseBias * observedDistanceWorld(frame, node)
                if (score < bestScore - 1e-5f) {
                    bestScore = score
                    best = node
                }
            }
            node = feasible.nextSetBit(node + 1)
        }
        if (best >= 0) return best
        // Unreachable with exact feasible sets; keep the route continuous if it ever happens.
        var fallback = feasible.nextSetBit(0)
        var bestDistance = Float.POSITIVE_INFINITY
        node = fallback
        while (node >= 0) {
            val distance = hypot(graph.x[node] - graph.x[next], graph.y[node] - graph.y[next])
            if (distance < bestDistance - 1e-6f) {
                bestDistance = distance
                fallback = node
            }
            node = feasible.nextSetBit(node + 1)
        }
        return fallback
    }

    private fun tracePath(distances: WalkGraph.Distances, from: Int, to: Int): IntArray {
        val path = ArrayList<Int>(16)
        var node = from
        path.add(node)
        while (node != to) {
            val parent = distances.parents!![node]
            kotlin.check(parent >= 0) { "Witness link lost its seed" }
            node = parent
            path.add(node)
        }
        return path.toIntArray()
    }

    private fun observedDistanceWorld(frame: PoseFrame, node: Int): Float {
        if (frame.candidates == null) return 0f
        val x = frame.worldX ?: return 0f
        val y = frame.worldY ?: return 0f
        return hypot(graph.x[node] - x, graph.y[node] - y)
    }

    /** Reference-pixel distance from a frame's measured pose to a candidate node. */
    private fun referenceDistancePixels(frame: PoseFrame, node: Int): Float {
        val hypothesis = frame.hypothesis ?: return Float.MAX_VALUE
        return hypot(
            (graph.referenceX[node] - hypothesis.referenceX) * geometry.referenceWidth,
            (graph.referenceY[node] - hypothesis.referenceY) * geometry.referenceHeight
        )
    }

    private fun intersect(candidates: BitSet, reachable: BitSet): BitSet {
        val feasible = BitSet(graph.size)
        var node = candidates.nextSetBit(0)
        while (node >= 0) {
            gate.tick()
            if (reachable.get(node)) feasible.set(node)
            node = candidates.nextSetBit(node + 1)
        }
        return feasible
    }

    private fun limit(deltaMs: Long): Float = config.maxSpeedWorld * deltaMs / 1000f
}
