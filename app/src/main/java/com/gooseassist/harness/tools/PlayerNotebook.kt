package com.gooseassist.harness.tools

import com.gooseassist.assist.MeetingRecord
import com.gooseassist.assist.MeetingMarkRecord
import com.gooseassist.assist.PublicVoteRecord
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.review.CorrectionIndex

/** One number's whole-game notebook projection. Nothing here promotes a claim into an observation. */
data class NotebookPlayer(
    val number: Int,
    val evidenceCount: Int,
    val sightingCount: Int,
    val lastSightingRound: Int?,
    val lastSightingOffsetMs: Long?,
    val lastSightingArea: String?,
    val roleClaims: List<String>,
    val eliminatedRounds: List<Int>,
    val publicVoteCount: Int?,
    val publicVoteRound: Int?,
    val meetingLabel: String?,
    val meetingLabelRound: Int? = null,
    val publicVoteSource: String? = null,
)

object PlayerNotebook {
    fun build(
        events: List<GameEvent>,
        roles: Map<String, String>,
        corrections: CorrectionIndex? = null,
        meetingRecords: List<Pair<Int, MeetingRecord>>? = null,
        meetingLabels: Map<Int, String> = emptyMap(),
        check: () -> Unit = {},
    ): List<NotebookPlayer> {
        check()
        val ordered = events.sortedWith(compareBy<GameEvent> { it.round }.thenBy { it.offsetMs }
            .thenBy { it.wallClock }.thenBy { it.id })
        val currentMeetings = (meetingRecords ?: MeetingRecord.history(events).map { it.event.round to it.record })
            .groupBy { it.first }.values.map { it.last() }.sortedBy { it.first }
        val gameId = events.mapNotNull { it.gameId }.distinct().singleOrNull()
        val storedMarks = gameId?.let { MeetingMarkRecord.latest(events, it) }.orEmpty()
        // A player's revised public-result record controls that round; automatic observations stay in history.
        val manualRounds = currentMeetings.map { it.first }.toSet()
        val screenVotes = PublicVoteRecord.latestCounts(PublicVoteRecord.history(ordered)
            .filter { it.event.gameId == gameId && it.event.round !in manualRounds })
        val evidence = PlayerEvidenceQuery.index(ordered, roles, corrections, check)
        return (1..15).map { number ->
            val rows = evidence[number].orEmpty()
            val sightings = rows.filter { row ->
                row.optString("source") == "OBSERVED" &&
                    row.optJSONObject("review")?.optBoolean("suppressed") != true &&
                    row.optString("kind") in SIGHTING_KINDS
            }
            val last = sightings.lastOrNull()
            val claims = rows.filter { it.optString("kind") == "STATEMENT" && it.optInt("speaker") == number }
                .flatMap { row ->
                    val array = row.optJSONArray("claims") ?: return@flatMap emptyList()
                    (0 until array.length()).mapNotNull { index ->
                        array.optJSONObject(index)?.takeIf { it.optString("kind") == "ROLE" }
                            ?.optString("value")?.takeIf { it.isNotBlank() }
                    }
                }.distinct()
            val latestVote = currentMeetings
                .lastOrNull { number in it.second.voteCounts }
            val screenVote = screenVotes[number]?.takeIf { it.event.round > (latestVote?.first ?: 0) }
            val mark = storedMarks[number]
            val label = meetingLabels[number]?.takeIf { it.isNotBlank() } ?: mark?.record?.label
            NotebookPlayer(
                number = number,
                evidenceCount = rows.size,
                sightingCount = sightings.size,
                lastSightingRound = last?.optInt("round"),
                lastSightingOffsetMs = last?.optLong("offsetMs"),
                lastSightingArea = last?.optString("reportedArea")?.takeIf { it.isNotBlank() },
                roleClaims = claims,
                eliminatedRounds = currentMeetings.filter { number in it.second.eliminated }
                    .map { it.first }.distinct().sorted(),
                publicVoteCount = screenVote?.record?.voteCounts?.get(number) ?: latestVote?.second?.voteCounts?.get(number),
                publicVoteRound = screenVote?.event?.round ?: latestVote?.first,
                meetingLabel = label,
                meetingLabelRound = mark?.event?.round?.takeIf { mark.record.label == label && label != null },
                publicVoteSource = if (screenVote != null) PublicVoteRecord.SOURCE else latestVote?.let { MeetingRecord.SOURCE },
            )
        }
    }

    private val SIGHTING_KINDS = setOf("SIGHTING", "SPECIAL_SIGHTING", "SIGHTING_MODE_UNKNOWN")
}
