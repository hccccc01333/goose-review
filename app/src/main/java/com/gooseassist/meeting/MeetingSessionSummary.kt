package com.gooseassist.meeting

import java.io.File

/**
 * Pure helpers used by the single-game meeting review UI. Labels never invent values that were not
 * observed: unknown seats/counts stay "未确认"/"未读到" instead of being shown as zero.
 */
internal fun MeetingSessionRecord.allTurns(): List<Turn> =
    (turns + listOfNotNull(activeTurn)).sortedBy { it.startMs }

internal fun MeetingSessionRecord.turnDurationMs(turn: Turn, fallbackEndMs: Long? = lastAtMs): Long {
    val end = turn.endMs ?: fallbackEndMs ?: turn.startMs
    return (end - turn.startMs).coerceAtLeast(0L)
}

internal fun MeetingSessionRecord.outcomeLabel(): String {
    val outcome = outcome ?: return "结果未记录"
    return when (outcome.kind) {
        ResultKind.EXILED -> {
            val seats = outcome.eliminatedSeats.distinct().sorted()
            val name = outcome.eliminatedName?.trim()?.takeIf { it.isNotEmpty() }
            when {
                seats.isNotEmpty() -> "放逐 ${seats.joinToString("、") { "${it}号" }}"
                name != null -> "放逐 $name（座位未确认）"
                else -> "放逐（座位未确认）"
            }
        }
        ResultKind.NO_ELIMINATION -> when (outcome.noEliminationReason) {
            NoEliminationReason.TIE -> "平票 · 无人出局"
            NoEliminationReason.MAJORITY_ABSTAIN -> "多数弃票 · 无人出局"
            NoEliminationReason.UNKNOWN, null -> "无人出局 · 原因未确认"
        }
    }
}

internal fun MeetingSessionRecord.triggerLabel(): String = when (trigger) {
    TriggerType.BODY_REPORT -> "报告尸体"
    TriggerType.EMERGENCY_BELL -> "拉铃"
    TriggerType.UNKNOWN -> "触发未确认"
}

internal fun MeetingSessionRecord.callerLabel(): String {
    val opening = opening ?: return "发起人未识别"
    val seat = opening.callerSeat
    val name = opening.callerName?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        seat != null && name != null -> "发起 ${seat}号 $name"
        seat != null -> "发起 ${seat}号"
        name != null -> "发起 $name"
        else -> "发起人未识别"
    }
}

internal fun MeetingSessionRecord.newDeadLabel(): String {
    val opening = opening ?: return "本轮阵亡未确认"
    val seats = opening.deadSeats.map { it.seat }.distinct().sorted()
    if (seats.isNotEmpty()) return "本轮新阵亡 ${seats.joinToString("、") { "${it}号" }}"
    if (opening.hostDeadCount == 0) return "本轮无人出局"
    if (opening.deadCoverage == Coverage.FULL) return "本轮新阵亡 0 人"
    return "本轮阵亡未确认"
}

internal fun MeetingSessionRecord.cumulativeDeadLabel(): String {
    val seats = currentDeadSeats.map { it.seat }.distinct().sorted()
    return when {
        seats.isNotEmpty() -> "累计阵亡 ${seats.joinToString("、") { "${it}号" }}"
        currentDeadCoverage == Coverage.FULL -> "累计阵亡 无"
        else -> "累计阵亡未确认"
    }
}

internal fun coverageLabel(coverage: Coverage): String = when (coverage) {
    Coverage.FULL -> "完整"
    Coverage.PARTIAL -> "部分"
    Coverage.UNKNOWN -> "未知"
}

internal data class MeetingStage(val label: String, val observed: Boolean)

/**
 * Which stages have positive screen evidence. It is deliberately not a timestamped playhead:
 * the persisted record does not currently store the time at which each phase started, so a
 * missing stage is shown as "no evidence", never as a fabricated time.
 */
internal fun MeetingSessionRecord.stageStates(): List<MeetingStage> {
    val rank = when (phase) {
        MeetingPhase.OPENING -> 0
        MeetingPhase.ROLL_CALL -> 1
        MeetingPhase.OPEN_MIC_VOTE -> 2
        MeetingPhase.BALLOT_REVEAL -> 3
        MeetingPhase.RESULT -> 4
        MeetingPhase.UNKNOWN -> -1
    }
    return listOf(
        MeetingStage("报告", opening != null),
        MeetingStage("轮麦", coverage.rollCall != Coverage.UNKNOWN),
        MeetingStage("投票", rank >= 2 || vote != null),
        MeetingStage("公布", rank >= 3 || vote != null || outcome != null),
        MeetingStage("结果", outcome != null),
    )
}

internal fun MeetingSessionRecord.voteRows(): List<Pair<Int, Int>> =
    vote?.seatVotes.orEmpty().entries
        .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
        .map { it.key to it.value }

internal fun MeetingSessionRecord.voteSummaryLabel(): String {
    val vote = vote ?: return "票数未读到"
    val entries = vote.seatVotes.filterValues { it > 0 }.entries
        .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
    val parts = mutableListOf<String>()
    entries.take(4).forEach { (seat, count) -> parts += "${seat}号 ${count}票" }
    if (entries.size > 4) parts += "另${entries.size - 4}座"
    vote.abstainCount?.let { parts += "弃票 $it" }
    return parts.joinToString(" · ").ifEmpty { "票数未读到" }
}

internal data class MeetingReviewStats(
    val sessions: Int,
    val orderKnown: Int,
    val voteKnown: Int,
    val outcomeKnown: Int,
)

internal fun meetingReviewStats(records: List<MeetingSessionRecord>): MeetingReviewStats =
    MeetingReviewStats(
        sessions = records.size,
        orderKnown = records.count { it.expectedOrder != null },
        voteKnown = records.count { it.vote != null && (it.vote.seatVotes.isNotEmpty() || it.vote.abstainCount != null) },
        outcomeKnown = records.count { it.outcome != null },
    )

/**
 * Read the auto meeting sidecar files for one game. Bad/unknown records are skipped so one
 * corrupt file can never take down the analysis screen.
 */
object MeetingSessionStore {
    fun load(directory: File, gameId: Long): List<MeetingSessionRecord> {
        if (gameId <= 0L) return emptyList()
        return runCatching {
            MeetingArchiveStore(directory).load(gameId).mapNotNull { json ->
                runCatching { MeetingSessionRecord.fromJson(json) }.getOrNull()
            }.sortedBy { it.scope.meetingIndex }
        }.getOrDefault(emptyList())
    }

    /** Every readable meeting record under the archive directory, ordered by game then meeting. */
    fun loadAll(directory: File): List<MeetingSessionRecord> {
        return runCatching {
            val store = MeetingArchiveStore(directory)
            store.gameIds().flatMap { gameId ->
                store.load(gameId).mapNotNull { json ->
                    runCatching { MeetingSessionRecord.fromJson(json) }.getOrNull()
                }
            }.sortedWith(
                compareBy<MeetingSessionRecord>(
                    { it.scope.gameId ?: Long.MAX_VALUE },
                    { it.scope.meetingIndex },
                ),
            )
        }.getOrDefault(emptyList())
    }
}
