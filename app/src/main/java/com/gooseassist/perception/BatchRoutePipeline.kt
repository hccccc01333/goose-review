package com.gooseassist.perception

import android.content.Context
import android.graphics.BitmapFactory
import java.io.File
import kotlin.math.abs
import org.json.JSONObject

/**
 * Post-meeting batch solve for one action round.
 *
 * The round only buffered mini-map crops; nothing was localized while playing. After the bell
 * this pipeline decodes the buffered JPEGs, runs the one generic per-frame locator on each of
 * them, and then fits the whole round as one continuous trajectory on the map's walk cells.
 * Weak frames stay in the input: the trajectory moves them, they are not dropped.
 *
 * Everything runs on a private background thread. A failure here must never affect live
 * tracking or recording.
 */
class BatchRoutePipeline(private val context: Context) : AutoCloseable {
    data class Metrics(
        val round: Int,
        val mapId: String,
        /** "confirmed" when the live tracker had named the map, "identified" when the batch found it. */
        val mapSource: String,
        /** Frames drained from the round buffer. */
        val bufferedFrames: Int,
        /** Frames actually chosen for localization (see [maxLocalizeFrames]). */
        val sampledFrames: Int,
        val localized: Int,
        val weak: Int,
        val unlocalized: Int,
        val decodeFailures: Int,
        val points: Int,
        val inferred: Int,
        val corrected: Int,
        val conflicting: Int,
        val unknownSpans: List<UnknownSpan>,
        val maxGapMs: Long,
        val localizeMs: Long,
        val solveMs: Long,
        val totalMs: Long
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("round", round).put("mapId", mapId).put("mapSource", mapSource)
            .put("bufferedFrames", bufferedFrames).put("sampledFrames", sampledFrames)
            .put("localized", localized).put("weak", weak).put("unlocalized", unlocalized)
            .put("decodeFailures", decodeFailures).put("points", points)
            .put("inferred", inferred).put("corrected", corrected).put("conflicting", conflicting)
            .put("maxGapMs", maxGapMs).put("localizeMs", localizeMs).put("solveMs", solveMs)
            .put("totalMs", totalMs)
            .put("unknownSpans", org.json.JSONArray().apply {
                unknownSpans.forEach { put(JSONObject().put("fromAt", it.fromAt).put("toAt", it.toAt).put("reason", it.reason)) }
            })

        fun summary(): String = "第${round}轮 $mapId 帧${bufferedFrames}→采样${sampledFrames}" +
            "·定位${localized}·弱${weak}·失败${unlocalized}" +
            " → 点${points}·推断${inferred}·修正${corrected}·冲突${conflicting}" +
            "·未知段${unknownSpans.size}·${totalMs}ms"
    }

    data class Outcome(val track: SolvedTrack, val metrics: Metrics, val pointFile: File?, val metricsFile: File?)

    private var localizer: MapFrameLocalizer? = null
    private var localizerMapId: String? = null
    private val work = SerialRouteWorkQueue(MAX_QUEUED_BYTES, MAX_QUEUED_ROUNDS,
        onThreadStart = { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) },
        onFailure = { android.util.Log.e("GooseBatch", "Batch queue job failed", it) },
        onClosed = {
            localizer?.close()
            localizer = null
            localizerMapId = null
            MiniMapGeometryLoader.clear()
        })

    fun busy() = work.state().jobs > 0
    internal fun queueState() = work.state()

    /**
     * Schedules one round. [frames] are drained by the caller and owned by this pipeline.
     * [onDone] runs on the pipeline thread with null when the round could not be solved.
     */
    @Synchronized fun submit(round: Int, anchor: Long, gameId: Long?, frames: List<BufferedMinimapFrame>, outputDir: File,
                             onDone: (Outcome?) -> Unit): Boolean {
        if (frames.isEmpty()) return false
        val copy = frames.toList()
        return work.offer(copy.sumOf { it.jpeg.size.toLong() }) { cancelled ->
            val outcome = runCatching { solve(round, anchor, gameId, copy, outputDir, cancelled) }
                .onFailure { android.util.Log.w("GooseBatch", "Batch route solve failed", it) }
                .getOrNull()
            if (!cancelled()) runCatching { onDone(outcome) }
        }
    }

    fun cancel() = work.cancel()

    private fun solve(round: Int, anchor: Long, gameId: Long?, frames: List<BufferedMinimapFrame>, outputDir: File,
                      cancelled: () -> Boolean): Outcome? {
        val started = android.os.SystemClock.elapsedRealtime()
        val sorted = frames.sortedBy { it.at }.distinctBy { it.at }
        // The live tracker may not have named the map before the first points of the round.
        // Those frames are kept, and the batch identifies the map from the round itself.
        val dominant = sorted.mapNotNull { it.mapId }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val mapId = dominant ?: identifyMap(sampleFrames(sorted, IDENTIFY_FRAMES), cancelled) ?: return null
        val mapSource = if (dominant != null) "confirmed" else "identified"
        val candidates = if (dominant == null) sorted else sorted.filter { it.mapId == null || it.mapId == mapId }
        val sampled = sampleFrames(candidates, maxLocalizeFrames)
        val geometry = MiniMapGeometryLoader.load(context, mapId) ?: run {
            val empty = SolvedTrack(mapId, emptyList(), emptyList(), SolvedTrack.STATUS_NO_GEOMETRY)
            val metrics = Metrics(round, mapId, mapSource, frames.size, sampled.size, 0, 0, sampled.size, 0, 0, 0, 0, 0,
                emptyList(), 0, 0, 0, android.os.SystemClock.elapsedRealtime() - started)
            return Outcome(empty, metrics, null, null)
        }
        // Frames are localized independently (global match, no prior chain). Two workers were
        // measured on device at 1.51x wall-clock, but the same run located 100 frames instead of
        // the deterministic 102, so the pipeline keeps one worker: the density study showed more
        // observations do not buy accuracy (3Hz -> 1.5Hz changed p95 by 0.02px).
        val localizeStarted = android.os.SystemClock.elapsedRealtime()
        val activeLocalizer = localizerFor(mapId)
        val slots = arrayOfNulls<MinimapObservation>(sampled.size)
        val decodedSlots = IntArray(sampled.size)
        for (index in sampled.indices) {
            if (cancelled()) return null
            val frame = sampled[index]
            val bitmap = runCatching {
                BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size)
            }.getOrNull()
            if (bitmap == null) {
                decodedSlots[index] = DECODE_FAILED
                continue
            }
            val result = try {
                activeLocalizer.localize(bitmap, null, 0f)
            } catch (error: Throwable) {
                if (error is InterruptedException) throw error
                null
            } finally {
                bitmap.recycle()
            }
            val best = result?.hypotheses?.firstOrNull()
            slots[index] = MinimapObservation(
                at = frame.at,
                best = best,
                alternatives = result?.hypotheses?.drop(1).orEmpty(),
                room = frame.room,
                markerFound = result?.markerFound ?: frame.markerFound,
                source = MinimapObservation.SOURCE_REPLAY
            )
        }
        val observations = ArrayList<MinimapObservation>(sampled.size)
        var localized = 0
        var weak = 0
        var unlocalized = 0
        var decodeFailures = 0
        for (index in sampled.indices) {
            if (decodedSlots[index] == DECODE_FAILED) decodeFailures++
            val observation = slots[index]
            if (observation == null) {
                unlocalized++
                continue
            }
            val best = observation.best
            if (best == null) unlocalized++ else {
                localized++
                if (best.support < WEAK_SUPPORT) weak++
            }
            observations += observation
        }
        val localizeMs = android.os.SystemClock.elapsedRealtime() - localizeStarted
        if (observations.isEmpty()) return null
        val solveStarted = android.os.SystemClock.elapsedRealtime()
        val track = BatchTrajectorySolver.solve(geometry, observations, BatchSolveConfig()) {
            if (cancelled()) throw InterruptedException("cancelled")
        }
        val solveMs = android.os.SystemClock.elapsedRealtime() - solveStarted
        val totalMs = android.os.SystemClock.elapsedRealtime() - started
        // "No point outside the walkable map" is checked here, not assumed: every solved point
        // must fall inside a free walk cell, whether it sits on a node centre or inside a cell.
        var offWalk = 0
        for (point in track.points) {
            if (!geometry.insideWalkable(point.referenceX, point.referenceY)) offWalk++
        }
        val maxGap = track.points.zipWithNext().maxOfOrNull { (a, b) -> b.at - a.at } ?: 0L
        val metrics = Metrics(round, mapId, mapSource, frames.size, sampled.size, localized, weak, unlocalized, decodeFailures,
            track.points.size, track.inferredCount, track.correctedCount, track.conflictingFrames,
            track.unknownSpans, maxGap, localizeMs, solveMs, totalMs)
        val pointFile = writePoints(outputDir, round, anchor, gameId, track, mapId)
        val metricsFile = runCatching {
            File(outputDir, "batch_${gameId ?: "nogame"}_r$round.json").also { file ->
                file.parentFile?.mkdirs()
                file.writeText(metrics.toJson().put("offWalk", offWalk).put("status", track.status).toString())
            }
        }.getOrNull()
        if (offWalk != 0) android.util.Log.w("GooseBatch", "Batch route has $offWalk points off walk cells")
        return Outcome(track, metrics, pointFile, metricsFile)
    }

    /**
     * One generic localizer per map, kept between rounds so the packaged reference features
     * (~0.9s on device) are not reloaded after every bell.
     */
    private fun localizerFor(mapId: String): MapFrameLocalizer {
        val existing = localizer
        if (existing != null && localizerMapId == mapId) return existing
        existing?.close()
        localizer = null
        localizerMapId = null
        val created = MapFrameLocalizer(context, mapId)
        localizer = created
        localizerMapId = mapId
        return created
    }

    /**
     * Identifies the map from the round's own frames when the live tracker never confirmed one.
     * Two independent strong votes are required; a single ambiguous frame is not a map decision.
     */
    private fun identifyMap(frames: List<BufferedMinimapFrame>, cancelled: () -> Boolean): String? {
        if (frames.isEmpty()) return null
        return runCatching {
            MapIdentityReader(context).use { reader ->
                val votes = HashMap<String, Int>()
                val step = maxOf(1, frames.size / IDENTIFY_FRAMES)
                for (index in frames.indices step step) {
                    if (cancelled()) return null
                    val bitmap = runCatching {
                        BitmapFactory.decodeByteArray(frames[index].jpeg, 0, frames[index].jpeg.size)
                    }.getOrNull() ?: continue
                    val candidate = try {
                        reader.read(bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                    if (candidate != null && candidate.strong) votes.merge(candidate.map.id, 1, Int::plus)
                    if (votes.size == 1 && votes.values.first() >= 2) break
                }
                votes.entries.maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key
            }
        }.getOrNull()
    }

    /**
     * Localizing every captured frame is not affordable on a phone: the on-device probe
     * measured ~56ms/frame for marker frames, so a 10 minute round at 2.5 Hz (~1500 frames)
     * would take over a minute. Long rounds are sampled proportionally down to [limit] frames
     * (both ends kept, spacing reported), never silently dropped by an integer stride.
     */
    private fun sampleFrames(frames: List<BufferedMinimapFrame>, limit: Int): List<BufferedMinimapFrame> {
        if (frames.size <= limit) return frames
        require(limit >= 2)
        val last = frames.lastIndex
        return List(limit) { index -> frames[(index.toLong() * last / (limit - 1)).toInt()] }
    }

    /** Writes the solved points in the same JSON shape the route archive already decodes. */
    private fun writePoints(dir: File, round: Int, anchor: Long, gameId: Long?, track: SolvedTrack, mapId: String): File? =
        runCatching {
            dir.mkdirs()
            val file = File(dir, "batch_${gameId ?: "nogame"}_r$round.jsonl")
            var segment = 0
            var spanIndex = 0
            val spans = track.unknownSpans
            file.bufferedWriter().use { writer ->
                track.points.forEach { point ->
                    // A declared unknown span starts a new segment, so the reader/viewer breaks
                    // the line instead of drawing through evidence that does not exist.
                    while (spanIndex < spans.size && spans[spanIndex].toAt <= point.at) {
                        segment++
                        spanIndex++
                    }
                    val wall = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - point.at)
                    val row = JSONObject()
                        .put("round", round)
                        .put("capturedElapsedMs", point.at)
                        .put("offsetMs", (point.at - anchor).coerceAtLeast(0))
                        .put("wallClock", wall)
                        .put("x", point.referenceX.toDouble())
                        .put("y", point.referenceY.toDouble())
                        .put("confidence", point.support.toDouble())
                        .put("source", "batch_" + point.kind.name.lowercase())
                        .put("segment", segment)
                        .put("relativeX", 0.0)
                        .put("relativeY", 0.0)
                        .put("motionEpoch", 0)
                        .put("mapId", mapId)
                    writer.write(row.toString())
                    writer.newLine()
                }
            }
            file
        }.onFailure { android.util.Log.w("GooseBatch", "Batch route write failed", it) }.getOrNull()

    override fun close() = work.close()

    companion object {
        /** Includes the running round. A busy worker alone never rejects the next meeting. */
        const val MAX_QUEUED_ROUNDS = 8
        const val MAX_QUEUED_BYTES = 36L * 1024 * 1024
        /**
         * Maps a solved track onto the route model the meeting screen already renders.
         * Contiguous runs get one segment; an unknown span starts a new one, so the viewer
         * draws a break instead of a fabricated connector.
         */
        fun toRoutePoints(track: SolvedTrack, round: Int, anchorElapsed: Long,
                          wallNow: Long = System.currentTimeMillis(),
                          elapsedNow: Long = android.os.SystemClock.elapsedRealtime()): List<com.gooseassist.assist.RoutePoint> {
            var segment = 0
            var spanIndex = 0
            val spans = track.unknownSpans
            return track.points.map { point ->
                // Every unknown span the track has already passed starts a new segment, so the
                // viewer breaks the line there instead of drawing across missing evidence.
                while (spanIndex < spans.size && spans[spanIndex].toAt <= point.at) {
                    segment++
                    spanIndex++
                }
                com.gooseassist.assist.RoutePoint(
                    round = round,
                    capturedAt = point.at,
                    offsetMs = (point.at - anchorElapsed).coerceAtLeast(0),
                    wallClock = wallNow - (elapsedNow - point.at),
                    x = point.referenceX,
                    y = point.referenceY,
                    confidence = point.support,
                    source = "batch_" + point.kind.name.lowercase(),
                    segment = segment,
                    relativeX = 0f,
                    relativeY = 0f,
                    motionEpoch = 0,
                    mapId = track.mapId
                )
            }
        }

        /** Frames below this geometric support are weak evidence, not rejected evidence. */
        const val WEAK_SUPPORT = 0.6f

        /**
         * Bounded per-round localization work. The on-device probe measured 55.6-58.5ms per
         * marker frame; only marker frames reach this buffer, so 420 frames is ~24s of matching
         * inside a 35s median meeting. Density beyond this does not buy accuracy: halving the
         * observations (3Hz -> 1.5Hz) changed the synthetic p95 by 0.02px, and the error knee is
         * at 0.75Hz. Longer rounds are proportionally resampled.
         */
        const val MAX_LOCALIZE_FRAMES = 420

        /** Frames tried for a post-meeting map identity when the live tracker never confirmed one. */
        const val IDENTIFY_FRAMES = 6

        /** Marker for "this slot never produced a decodable bitmap". */
        private const val DECODE_FAILED = -1

        /** Reference points within this radius of the previous pose are matched first (unused by default). */
        const val LOCAL_SEARCH_PIXELS = 48f

        private val maxLocalizeFrames get() = MAX_LOCALIZE_FRAMES
    }
}
