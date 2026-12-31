package com.gooseassist.detect

import kotlin.math.hypot

data class ScreenPoint(val x: Float, val y: Float, val atMs: Long)
data class RoomVisit(val room: String, val atMs: Long)

data class PlayerObservation(
    val number: String? = null,
    val color: String? = null,
    val name: String? = null,
    val x: Float,
    val y: Float,
    val area: String? = null,
    val atMs: Long,
    val confidence: Float = 0.5f,
    val isSelf: Boolean = false,
)

data class PlayerTrack(
    val id: String,
    val number: String?,
    val color: String?,
    val name: String?,
    val isSelf: Boolean,
    val points: List<ScreenPoint>,
    val roomPath: List<RoomVisit>,
    val lastSeenMs: Long,
)

/** 多目标玩家追踪：编号/颜色优先，名字和位置兜底；轨迹按房间压缩。 */
class PlayerTrackTracker(
    private val maxTracks: Int = 8,
    private val maxPoints: Int = 48,
    private val maxRooms: Int = 16,
    private val expireMs: Long = 15_000L,
) {

    private data class MutableTrack(
        val id: String,
        var number: String?,
        var color: String?,
        var name: String?,
        var isSelf: Boolean,
        val points: MutableList<ScreenPoint>,
        val roomPath: MutableList<RoomVisit>,
        var lastSeenMs: Long,
    )

    private val tracks = mutableListOf<MutableTrack>()
    private var nextId = 1
    private var selfId: String? = null

    fun update(
        observations: List<PlayerObservation>,
        nowMs: Long = observations.maxOfOrNull { it.atMs } ?: tracks.maxOfOrNull { it.lastSeenMs } ?: 0L,
    ): List<PlayerTrack> {
        val used = mutableSetOf<String>()
        val now = nowMs
        observations.sortedByDescending { it.confidence }.forEach { observation ->
            val match = tracks.asSequence()
                .filter { it.id !in used }
                .mapNotNull { track -> score(track, observation)?.let { track to it } }
                .maxByOrNull { it.second }?.first
            val track = match ?: MutableTrack(
                id = identityKey(observation) ?: "T${nextId++}",
                number = observation.number,
                color = observation.color,
                name = observation.name,
                isSelf = false,
                points = mutableListOf(),
                roomPath = mutableListOf(),
                lastSeenMs = observation.atMs,
            ).also { tracks += it }
            used += track.id
            observation.number?.let { track.number = it }
            observation.color?.let { track.color = it }
            observation.name?.let { track.name = it }
            track.lastSeenMs = maxOf(track.lastSeenMs, observation.atMs)
            if (observation.isSelf) {
                track.isSelf = true
                selfId = track.id
                tracks.filter { it.id != track.id }.forEach { it.isSelf = false }
            }
            val last = track.points.lastOrNull()
            if (last == null || hypot((last.x - observation.x).toDouble(), (last.y - observation.y).toDouble()) > 0.008f) {
                track.points += ScreenPoint(observation.x, observation.y, observation.atMs)
                if (track.points.size > maxPoints) track.points.removeAt(0)
            }
            observation.area?.takeIf { it.isNotBlank() }?.let { area ->
                if (track.roomPath.lastOrNull()?.room != area) {
                    track.roomPath += RoomVisit(area, observation.atMs)
                    if (track.roomPath.size > maxRooms) track.roomPath.removeAt(0)
                }
            }
        }
        tracks.removeAll { now - it.lastSeenMs > expireMs }
        if (tracks.size > maxTracks) {
            tracks.sortedWith(
                compareByDescending<MutableTrack> { if (it.number != null || it.name != null) 1 else 0 }
                    .thenByDescending { it.lastSeenMs },
            ).takeLast(tracks.size - maxTracks).forEach { tracks.remove(it) }
        }
        return snapshot()
    }

    fun snapshot(excludeSelf: Boolean = false): List<PlayerTrack> = tracks
        .filter { !excludeSelf || it.id != selfId }
        .sortedByDescending { it.lastSeenMs }
        .map { track ->
            PlayerTrack(
                track.id, track.number, track.color, track.name,
                track.isSelf || track.id == selfId,
                track.points.toList(), track.roomPath.toList(), track.lastSeenMs,
            )
        }

    fun reset() {
        tracks.clear()
        selfId = null
        nextId = 1
    }

    private fun identityKey(observation: PlayerObservation): String? {
        val number = observation.number?.trim()?.removeSuffix("号")
        return when {
            number != null && observation.color != null -> "$number:${observation.color}"
            number != null -> "number:$number"
            observation.color != null -> "color:${observation.color}"
            observation.name != null -> "name:${observation.name}"
            else -> null
        }
    }

    private fun score(track: MutableTrack, observation: PlayerObservation): Float? {
        val number = observation.number?.trim()?.removeSuffix("号")
        val trackNumber = track.number?.trim()?.removeSuffix("号")
        if (number != null && trackNumber != null && number != trackNumber) return null
        if (observation.color != null && track.color != null && observation.color != track.color) return null
        if (number != null && trackNumber != null && number == trackNumber) {
            return if (observation.color != null && track.color == observation.color) 1.0f else 0.92f
        }
        if (observation.color != null && track.color == observation.color) return 0.86f
        if (observation.name != null && track.name == observation.name) return 0.80f
        if (number == null && observation.color == null && observation.name != null &&
            track.name != null && observation.name != track.name
        ) return null
        val last = track.points.lastOrNull() ?: return null
        val distance = hypot((last.x - observation.x).toDouble(), (last.y - observation.y).toDouble()).toFloat()
        return if (distance <= 0.22f) 0.70f - distance else null
    }
}
