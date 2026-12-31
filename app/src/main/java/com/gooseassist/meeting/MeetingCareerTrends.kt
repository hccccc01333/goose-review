package com.gooseassist.meeting

import java.time.LocalDate

/** Game-level metadata used by the cross-game meeting filters. Missing values stay null. */
internal data class MeetingGameMeta(
    val gameId: Long,
    val date: LocalDate? = null,
    val mapId: String? = null,
    val mapName: String? = null,
    val roleId: String? = null,
    val roleName: String? = null,
)

internal data class MeetingCareerFilter(
    val since: LocalDate? = null,
    val until: LocalDate? = null,
    val mapId: String? = null,
    val roleId: String? = null,
)

/**
 * Filter meeting records by the game's date, map and "my role". With any active condition, records
 * whose game metadata is missing are excluded because they cannot be proven to match.
 */
internal fun filterMeetingRecords(
    records: List<MeetingSessionRecord>,
    meta: Map<Long, MeetingGameMeta>,
    filter: MeetingCareerFilter,
): List<MeetingSessionRecord> {
    if (filter == MeetingCareerFilter()) return records
    return records.filter { record ->
        val gameId = record.scope.gameId ?: return@filter false
        val info = meta[gameId] ?: return@filter false
        val dateOk = if (filter.since == null && filter.until == null) {
            true
        } else {
            val date = info.date ?: return@filter false
            (filter.since == null || !date.isBefore(filter.since)) &&
                (filter.until == null || !date.isAfter(filter.until))
        }
        val mapOk = filter.mapId == null || info.mapId == filter.mapId
        val roleOk = filter.roleId == null || info.roleId == filter.roleId
        dateOk && mapOk && roleOk
    }
}

internal data class MeetingTrendPoint(
    val gameId: Long,
    val sessions: Int,
    val avgMeetingDurationMs: Long?,
    val avgRollCallMs: Long?,
    val voteCoverage: Float,
    val outcomes: MeetingOutcomeCounts,
)

/**
 * Per-game trend points ordered by game date then game id, limited to the latest [limit] games.
 * Averages use only meetings where the corresponding value was actually observed.
 */
internal fun buildMeetingTrendPoints(
    records: List<MeetingSessionRecord>,
    meta: Map<Long, MeetingGameMeta> = emptyMap(),
    limit: Int = 8,
): List<MeetingTrendPoint> {
    if (records.isEmpty()) return emptyList()
    val points = records.groupBy { it.scope.gameId ?: -1L }
        .filterKeys { it > 0L }
        .map { (gameId, rows) ->
            val durations = rows.mapNotNull { it.lastAtMs }
            val rollCallDurations = rows.mapNotNull { row ->
                val turns = row.allTurns()
                if (turns.isEmpty()) null
                else turns.filter { it.managed != true }.sumOf { row.turnDurationMs(it) }
            }
            MeetingTrendPoint(
                gameId = gameId,
                sessions = rows.size,
                avgMeetingDurationMs = durations.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                avgRollCallMs = rollCallDurations.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                voteCoverage = if (rows.isEmpty()) 0f
                else rows.count { isMeetingVoteKnown(it) }.toFloat() / rows.size,
                outcomes = meetingOutcomeCounts(rows),
            )
        }
    return points.sortedWith(
        compareBy<MeetingTrendPoint> { meta[it.gameId]?.date ?: LocalDate.MAX }
            .thenBy { it.gameId },
    ).takeLast(limit.coerceAtLeast(1))
}
