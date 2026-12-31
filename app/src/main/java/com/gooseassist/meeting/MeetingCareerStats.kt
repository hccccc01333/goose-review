package com.gooseassist.meeting

/**
 * Cross-game meeting analytics derived only from the persisted auto meeting records.
 *
 * Player identity is deliberately conservative:
 * - within one meeting a seat→name pair comes only from observed names (card headers / confirmed
 *   nameplates) or an opening caller with both seat and name; conflicting sources are not merged;
 * - a normalized name that appears at more than one seat in the same meeting is ambiguous and its
 *   turns/votes are not attributed;
 * - across games names are grouped by the exact normalized nickname (NFKC, trim, whitespace
 *   removed, lowercase). There is no fuzzy matching and no guessing of renamed players.
 */
internal data class MeetingRosterInfo(
    val bySeat: Map<Int, String>,
    val seatsByName: Map<String, Set<Int>>,
) {
    fun uniqueNameForSeat(seat: Int): String? {
        val name = normalizeSeatName(bySeat[seat] ?: return null) ?: return null
        return name.takeIf { seatsByName[it]?.size == 1 }
    }
}

internal fun meetingRosterInfo(record: MeetingSessionRecord): MeetingRosterInfo {
    val bySeat = linkedMapOf<Int, String>()
    record.observedSeatNames.toSortedMap().forEach { (seat, rawName) ->
        if (seat !in 1..15) return@forEach
        val name = rawName.trim()
        if (name.isNotEmpty()) bySeat[seat] = name
    }
    val opening = record.opening
    if (opening?.callerSeat != null && opening.callerSeat in 1..15) {
        val name = opening.callerName?.trim().orEmpty()
        if (name.isNotEmpty() && opening.callerSeat !in bySeat) bySeat[opening.callerSeat] = name
    }
    val seatsByName = linkedMapOf<String, MutableSet<Int>>()
    bySeat.forEach { (seat, rawName) ->
        normalizeSeatName(rawName)?.let { normalized ->
            seatsByName.getOrPut(normalized) { linkedSetOf() }.add(seat)
        }
    }
    return MeetingRosterInfo(bySeat.toSortedMap(), seatsByName.mapValues { it.value.toSet() })
}

/**
 * One player's cross-game meeting profile. Counts describe only what the screen recorded; they are
 * not estimates of voice activity or true identity.
 */
internal data class MeetingPlayerProfile(
    val normalizedName: String,
    val displayName: String,
    val games: Int,
    val meetings: Int,
    val turns: Int,
    val managedTurns: Int,
    /** Screen-evidenced roll-call duration, excluding managed turns; not voice/audio time. */
    val speakingMs: Long,
    val votesReceived: Int,
    val timesVoted: Int,
    val timesExiled: Int,
    val timesCaller: Int,
)

internal data class MeetingOutcomeCounts(
    val exiled: Int,
    val tie: Int,
    val majorityAbstain: Int,
    val noEliminationUnknown: Int,
    val unknown: Int,
)

internal data class MeetingTriggerCounts(
    val bodyReport: Int,
    val bell: Int,
    val unknown: Int,
)

internal data class MeetingCareerStats(
    val sessions: Int,
    val finalSessions: Int,
    val games: Int,
    val orderKnown: Int,
    val voteKnown: Int,
    val outcomeKnown: Int,
    val turnCount: Int,
    val managedTurnCount: Int,
    val speakingMs: Long,
    val totalVotes: Int,
    val totalAbstains: Int,
    val outcomeCounts: MeetingOutcomeCounts,
    val triggerCounts: MeetingTriggerCounts,
    val recent: List<MeetingSessionRecord>,
)

private class ProfileAccumulator {
    val displayCounts = linkedMapOf<String, Int>()
    val gameIds = linkedSetOf<Long>()
    var meetings = 0
    var turns = 0
    var managedTurns = 0
    var speakingMs = 0L
    var votesReceived = 0
    var timesVoted = 0
    var timesExiled = 0
    var timesCaller = 0
}

internal fun buildMeetingPlayerProfiles(records: List<MeetingSessionRecord>): List<MeetingPlayerProfile> {
    val accumulators = linkedMapOf<String, ProfileAccumulator>()

    records.forEach { record ->
        val roster = meetingRosterInfo(record)
        val uniqueNames = roster.seatsByName.filter { it.value.size == 1 }.keys
        uniqueNames.forEach { normalized ->
            val seat = roster.seatsByName.getValue(normalized).single()
            val accumulator = accumulators.getOrPut(normalized) { ProfileAccumulator() }
            accumulator.meetings++
            record.scope.gameId?.let { accumulator.gameIds.add(it) }
            val raw = roster.bySeat[seat]?.trim().orEmpty()
            if (raw.isNotEmpty()) accumulator.displayCounts[raw] = (accumulator.displayCounts[raw] ?: 0) + 1
        }

        // Caller: seat is authoritative when available; name-only caller is used only when the
        // normalized name maps to exactly one seat in this meeting.
        val opening = record.opening
        val callerName = when {
            opening?.callerSeat != null -> roster.uniqueNameForSeat(opening.callerSeat)
            opening?.callerName != null -> normalizeSeatName(opening.callerName)
                ?.takeIf { roster.seatsByName[it]?.size == 1 }
            else -> null
        }
        callerName?.let { normalized ->
            accumulators.getOrPut(normalized) { ProfileAccumulator() }.timesCaller++
        }

        record.allTurns().forEach { turn ->
            val normalized = roster.uniqueNameForSeat(turn.seat) ?: return@forEach
            val accumulator = accumulators.getOrPut(normalized) { ProfileAccumulator() }
            accumulator.turns++
            if (turn.managed == true) {
                accumulator.managedTurns++
            } else {
                accumulator.speakingMs += record.turnDurationMs(turn)
            }
        }

        val positiveVotes = record.vote?.seatVotes.orEmpty().filterValues { it > 0 }
        val votedNames = linkedSetOf<String>()
        positiveVotes.forEach { (seat, count) ->
            val normalized = roster.uniqueNameForSeat(seat) ?: return@forEach
            val accumulator = accumulators.getOrPut(normalized) { ProfileAccumulator() }
            accumulator.votesReceived += count
            votedNames += normalized
        }
        votedNames.forEach { normalized ->
            accumulators.getOrPut(normalized) { ProfileAccumulator() }.timesVoted++
        }

        val outcome = record.outcome
        if (outcome?.kind == ResultKind.EXILED) {
            val exiledNames = linkedSetOf<String>()
            outcome.eliminatedSeats.forEach { seat ->
                roster.uniqueNameForSeat(seat)?.let { exiledNames += it }
            }
            outcome.eliminatedName?.let { normalizeSeatName(it) }?.let { normalized ->
                if (roster.seatsByName[normalized]?.size == 1) exiledNames += normalized
            }
            exiledNames.forEach { normalized ->
                accumulators.getOrPut(normalized) { ProfileAccumulator() }.timesExiled++
            }
        }
    }

    return accumulators.map { (normalized, accumulator) ->
        MeetingPlayerProfile(
            normalizedName = normalized,
            displayName = accumulator.displayCounts.maxByOrNull { it.value }?.key?.takeIf { it.isNotBlank() } ?: normalized,
            games = accumulator.gameIds.size,
            meetings = accumulator.meetings,
            turns = accumulator.turns,
            managedTurns = accumulator.managedTurns,
            speakingMs = accumulator.speakingMs,
            votesReceived = accumulator.votesReceived,
            timesVoted = accumulator.timesVoted,
            timesExiled = accumulator.timesExiled,
            timesCaller = accumulator.timesCaller,
        )
    }.filter { profile ->
        // Names seen only once with no recorded participation are too weak to present as a
        // cross-game profile; names in multiple meetings or with any event stay.
        profile.meetings >= 2 || profile.turns > 0 || profile.votesReceived > 0 ||
            profile.timesExiled > 0 || profile.timesCaller > 0
    }.sortedWith(
        compareByDescending<MeetingPlayerProfile> { it.meetings }
            .thenByDescending { it.speakingMs }
            .thenByDescending { it.votesReceived }
            .thenBy { it.displayName },
    )
}

internal data class MeetingPlayerHistory(
    val record: MeetingSessionRecord,
    val turns: List<Turn>,
    val votesReceived: Int,
    val wasExiled: Boolean,
    val wasCaller: Boolean,
)

/**
 * One player's per-meeting participation history. A meeting is included only when the normalized
 * name maps to exactly one seat in that meeting's observed roster.
 */
internal fun buildMeetingPlayerHistories(
    records: List<MeetingSessionRecord>,
    normalizedName: String,
): List<MeetingPlayerHistory> {
    if (normalizedName.isBlank()) return emptyList()
    return records.mapNotNull { record ->
        val roster = meetingRosterInfo(record)
        val seats = roster.seatsByName[normalizedName] ?: return@mapNotNull null
        if (seats.size != 1) return@mapNotNull null
        val seat = seats.single()
        if (roster.uniqueNameForSeat(seat) != normalizedName) return@mapNotNull null
        val opening = record.opening
        val wasCaller = when {
            opening?.callerSeat != null -> roster.uniqueNameForSeat(opening.callerSeat) == normalizedName
            opening?.callerName != null -> normalizeSeatName(opening.callerName) == normalizedName
            else -> false
        }
        val outcome = record.outcome
        val wasExiled = outcome?.kind == ResultKind.EXILED && (
            outcome.eliminatedSeats.contains(seat) ||
                outcome.eliminatedName?.let { normalizeSeatName(it) } == normalizedName
            )
        MeetingPlayerHistory(
            record = record,
            turns = record.allTurns().filter { it.seat == seat },
            votesReceived = record.vote?.seatVotes?.get(seat) ?: 0,
            wasExiled = wasExiled,
            wasCaller = wasCaller,
        )
    }.sortedWith(
        compareByDescending<MeetingPlayerHistory> { it.record.scope.gameId ?: Long.MIN_VALUE }
            .thenByDescending { it.record.scope.meetingIndex },
    )
}

internal fun isMeetingVoteKnown(record: MeetingSessionRecord): Boolean {
    val vote = record.vote
    return vote != null && (vote.seatVotes.isNotEmpty() || vote.abstainCount != null)
}

internal fun meetingOutcomeCounts(records: List<MeetingSessionRecord>): MeetingOutcomeCounts =
    MeetingOutcomeCounts(
        exiled = records.count { it.outcome?.kind == ResultKind.EXILED },
        tie = records.count {
            it.outcome?.kind == ResultKind.NO_ELIMINATION &&
                it.outcome.noEliminationReason == NoEliminationReason.TIE
        },
        majorityAbstain = records.count {
            it.outcome?.kind == ResultKind.NO_ELIMINATION &&
                it.outcome.noEliminationReason == NoEliminationReason.MAJORITY_ABSTAIN
        },
        noEliminationUnknown = records.count {
            it.outcome?.kind == ResultKind.NO_ELIMINATION &&
                (it.outcome.noEliminationReason == null ||
                    it.outcome.noEliminationReason == NoEliminationReason.UNKNOWN)
        },
        unknown = records.count { it.outcome == null },
    )

/** The current player's own meeting participation, anchored on the recorded self seat. */
internal data class MyMeetingStats(
    val attributedSessions: Int = 0,
    val caller: Int = 0,
    val turns: Int = 0,
    val managedTurns: Int = 0,
    val speakingMs: Long = 0L,
    val votesReceived: Int = 0,
    val timesVoted: Int = 0,
    val timesExiled: Int = 0,
)

internal fun buildMyMeetingStats(records: List<MeetingSessionRecord>): MyMeetingStats {
    var result = MyMeetingStats()
    records.forEach { record ->
        val opening = record.opening ?: return@forEach
        val selfSeat = opening.selfSeat ?: return@forEach
        val selfName = opening.selfName?.let { normalizeSeatName(it) }
        val turns = record.allTurns().filter { it.seat == selfSeat }
        val voteCount = record.vote?.seatVotes?.get(selfSeat) ?: 0
        val outcome = record.outcome
        val exiled = outcome?.kind == ResultKind.EXILED && (
            outcome.eliminatedSeats.contains(selfSeat) ||
                (selfName != null && outcome.eliminatedName?.let { normalizeSeatName(it) } == selfName)
            )
        result = result.copy(
            attributedSessions = result.attributedSessions + 1,
            caller = result.caller + if (opening.callerSeat == selfSeat) 1 else 0,
            turns = result.turns + turns.size,
            managedTurns = result.managedTurns + turns.count { it.managed == true },
            speakingMs = result.speakingMs +
                turns.filter { it.managed != true }.sumOf { record.turnDurationMs(it) },
            votesReceived = result.votesReceived + voteCount,
            timesVoted = result.timesVoted + if (voteCount > 0) 1 else 0,
            timesExiled = result.timesExiled + if (exiled) 1 else 0,
        )
    }
    return result
}

internal fun buildMeetingCareerStats(records: List<MeetingSessionRecord>): MeetingCareerStats {
    val outcomeCounts = meetingOutcomeCounts(records)
    val triggerCounts = MeetingTriggerCounts(
        bodyReport = records.count { it.trigger == TriggerType.BODY_REPORT },
        bell = records.count { it.trigger == TriggerType.EMERGENCY_BELL },
        unknown = records.count { it.trigger == TriggerType.UNKNOWN },
    )
    val turns = records.flatMap { record -> record.allTurns().map { record to it } }
    return MeetingCareerStats(
        sessions = records.size,
        finalSessions = records.count { it.kind == RecordKind.FINAL },
        games = records.mapNotNull { it.scope.gameId }.distinct().size,
        orderKnown = records.count { it.expectedOrder != null },
        voteKnown = records.count { isMeetingVoteKnown(it) },
        outcomeKnown = records.count { it.outcome != null },
        turnCount = turns.size,
        managedTurnCount = turns.count { (_, turn) -> turn.managed == true },
        speakingMs = turns.sumOf { (record, turn) ->
            if (turn.managed == true) 0L else record.turnDurationMs(turn)
        },
        totalVotes = records.sumOf { record -> record.vote?.seatVotes.orEmpty().values.sum() },
        totalAbstains = records.sumOf { record -> record.vote?.abstainCount ?: 0 },
        outcomeCounts = outcomeCounts,
        triggerCounts = triggerCounts,
        recent = records.sortedWith(
            compareByDescending<MeetingSessionRecord> { it.scope.gameId ?: Long.MIN_VALUE }
                .thenByDescending { it.scope.meetingIndex },
        ),
    )
}
