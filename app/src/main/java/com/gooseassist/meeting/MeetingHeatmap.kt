package com.gooseassist.meeting

internal enum class MeetingHeatMetric { SPEAKING_MS, VOTES_RECEIVED, EXILED }

/**
 * A heatmap cell. `present=false` means this player was not resolved in that meeting; it is not the
 * same as an observed zero, which is `present=true, value=0`.
 */
internal data class MeetingHeatCell(
    val present: Boolean,
    val value: Long,
)

internal data class MeetingHeatRow(
    val profile: MeetingPlayerProfile,
    val cells: List<MeetingHeatCell>,
)

internal data class MeetingHeatmap(
    val columns: List<MeetingSessionRecord>,
    val rows: List<MeetingHeatRow>,
)

internal fun buildMeetingHeatmap(
    records: List<MeetingSessionRecord>,
    profiles: List<MeetingPlayerProfile>,
    metric: MeetingHeatMetric,
    maxRows: Int = 12,
    maxColumns: Int = 10,
): MeetingHeatmap {
    val columns = records
        .sortedWith(
            compareBy<MeetingSessionRecord> { it.scope.gameId ?: Long.MAX_VALUE }
                .thenBy { it.scope.meetingIndex },
        )
        .takeLast(maxColumns.coerceAtLeast(1))
    val rows = profiles.take(maxRows.coerceAtLeast(1)).map { profile ->
        val histories = buildMeetingPlayerHistories(columns, profile.normalizedName)
            .associateBy { it.record.scope.gameId to it.record.scope.meetingIndex }
        val cells = columns.map { record ->
            val history = histories[record.scope.gameId to record.scope.meetingIndex]
            if (history == null) {
                MeetingHeatCell(present = false, value = 0L)
            } else {
                val value = when (metric) {
                    MeetingHeatMetric.SPEAKING_MS -> history.turns
                        .filter { it.managed != true }
                        .sumOf { history.record.turnDurationMs(it) }
                    MeetingHeatMetric.VOTES_RECEIVED -> history.votesReceived.toLong()
                    MeetingHeatMetric.EXILED -> if (history.wasExiled) 1L else 0L
                }
                MeetingHeatCell(present = true, value = value)
            }
        }
        MeetingHeatRow(profile, cells)
    }
    return MeetingHeatmap(columns = columns, rows = rows)
}
