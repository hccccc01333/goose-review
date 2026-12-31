package com.gooseassist.ui

import com.gooseassist.data.UserDataFiles

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.gooseassist.assist.*
import com.gooseassist.meeting.MeetingSessionRecord
import com.gooseassist.meeting.MeetingSessionStore
import com.gooseassist.meeting.ResultKind
import com.gooseassist.roleintel.RoleIntel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

internal data class SunnyBallot(
    val gameId: Long, val round: Int, val counts: Map<Int, Int>, val abstain: Int?,
    val expelled: Boolean?, val seats: List<Int>,
) {
    val total get() = counts.values.sum() + (abstain ?: 0)
    val outcome get() = when {
        expelled == null -> "结果待确认"
        !expelled -> "无人出局"
        seats.isEmpty() -> "放逐座号未知"
        else -> seats.joinToString("、") + " 号被放逐"
    }
}

internal data class SunnyMoment(val round: Int, val offset: Long, val time: Long, val label: String)

internal data class SunnyGameFacts(
    val gameId: Long, val durationMs: Long, val encounterNumbers: List<Int>,
    val encounters: List<SunnyMoment>, val skills: List<SunnyMoment>,
    val ballots: List<SunnyBallot>, val death: SunnyMoment?, val unavailable: Boolean = false,
) {
    val voteResults get() = ballots.size
    val voteOut get() = ballots.count { it.expelled == true }
    val voteSafe get() = ballots.count { it.expelled == false }
    val voteCells get() = ballots.sumOf { it.total }
    val abstainVotes get() = ballots.sumOf { it.abstain ?: 0 }
    val voteOutcomeKnown get() = !unavailable && ballots.all { it.expelled != null }
}

private val seatPattern = Regex("""^(1[0-5]|[1-9])(?:号.*)?$""")

internal fun sunnyFacts(row: SingleGameRow, events: List<RoundEvent>, meetings: List<MeetingSessionRecord>): SunnyGameFacts {
    val game = row.game
    val duration = ((game.endedAt ?: game.startedAt) - game.startedAt).coerceAtLeast(0)
    val numbers = sortedSetOf<Int>()
    val encounters = mutableListOf<SunnyMoment>()
    val skills = mutableListOf<SunnyMoment>()
    val highlights = mutableMapOf<Pair<Int, String>, com.gooseassist.roleintel.CooldownHighlights>()
    val votes = mutableMapOf<Int, MutableList<PublicVoteRecord>>()
    val corrections = mutableMapOf<Int, MeetingRecord>()
    val life = SelfLifeResolver.resolveRoundEvents(events, row.seat)
    val death = life.sinceWallClock?.takeIf { life.isDead && it - game.startedAt in 0..duration }?.let {
        SunnyMoment(life.sinceRound ?: 0, life.sinceOffsetMs ?: 0, it, "本人出局")
    }
    for (event in events.sortedWith(compareBy<RoundEvent> { it.wallClock }.thenBy { it.id })) {
        val note = event.note
        val round = event.roundIndex
        fun moment(text: String) = SunnyMoment(round, event.offsetMs, event.wallClock, text)
        PublicVoteRecord.read(note)?.let { votes.getOrPut(round) { mutableListOf() }.add(it) }
        MeetingRecord.read(note)?.let { corrections[round] = it }
        if (life.isAfter(round, event.offsetMs, event.wallClock)) continue
        EncounterNote.parse(note)?.takeUnless { it.kind == EncounterEventKind.LEFT }?.let { seen ->
            val peers = seen.players.mapNotNull { seatPattern.matchEntire(it)?.groupValues?.get(1)?.toInt() }
                .distinct().filter { it != row.seat }
            numbers.addAll(peers)
            if (peers.isNotEmpty()) encounters += moment(peers.joinToString("、") + " 号 · " + seen.area)
        }
        CombatNote.parse(note)?.takeIf { it.kind == "出刀" }?.let { skills += moment("出刀 · " + it.subject) }
        RoleIntel.read(note)?.let { intel ->
            val cd = intel.cooldown
            if (cd == null || highlights.getOrPut(round to intel.roleId) {
                    com.gooseassist.roleintel.CooldownHighlights()
                }.accept(cd)) skills += moment(intel.kind.label + " · " + intel.result)
        }
        RecallCard.read(note)?.takeIf { it.kind in setOf(RecallKind.SKILL, RecallKind.COOLDOWN, RecallKind.MARK) }
            ?.let { skills += moment(it.title(row.seat)) }
    }
    val sessions = meetings.filter { it.scope.gameId == game.id }.associateBy { it.scope.meetingIndex }
    val ballots = (votes.keys + corrections.keys + sessions.keys).sorted().mapNotNull { round ->
        val manual = corrections[round]
        val archive = sessions[round]
        val counts = mutableMapOf<Int, Int>()
        var abstain: Int? = null
        // Each observation may contain just the fields that changed in this meeting.
        for (v in votes[round].orEmpty().sortedBy { it.sourceAt }) {
            counts.putAll(v.voteCounts)
            v.abstainCount?.let { abstain = it }
        }
        if (abstain != null && abstain > 7) counts.entries.removeAll { it.value == abstain }
        if (manual != null) counts.putAll(manual.voteCounts)
        abstain = manual?.abstainCount ?: abstain
        val outcome = archive?.outcome
        val expelled = if (manual != null) when (manual.outcome) {
            MeetingOutcome.ELIMINATED -> true
            MeetingOutcome.UNKNOWN -> null
            else -> false
        } else outcome?.kind?.let { it == ResultKind.EXILED }
        if (counts.isEmpty() && abstain == null && expelled == null) return@mapNotNull null
        SunnyBallot(game.id, round, counts.toSortedMap(), abstain, expelled,
            manual?.eliminated?.sorted() ?: outcome?.eliminatedSeats.orEmpty())
    }
    return SunnyGameFacts(game.id, duration, numbers.toList(), encounters, skills, ballots, death)
}

@Composable
internal fun rememberSunnyFacts(rows: List<SunnyRow>): Map<Long, SunnyGameFacts> {
    val directory = UserDataFiles(LocalContext.current.filesDir).meetings
    val facts by produceState<Map<Long, SunnyGameFacts>>(emptyMap(), rows) {
        value = emptyMap()
        value = withContext(Dispatchers.IO) {
            rows.filter { !it.row.game.training && !it.row.game.sample && it.row.game.endedAt != null }.associate { sr ->
                ensureActive()
                val game = sr.row.game
                game.id to try {
                    val events = ServiceLocator.gameRepository.eventsOf(game.id).first().map { e ->
                        RoundEvent(e.id, EventType.entries.firstOrNull { it.name == e.type } ?: EventType.OBSERVE,
                            e.roundIndex, e.offsetMs, e.wallClock, e.note, e.sourceEventId)
                    }
                    sunnyFacts(sr.row, events, MeetingSessionStore.load(directory, game.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    sunnyFacts(sr.row, emptyList(), emptyList()).copy(unavailable = true)
                }
            }
        }
    }
    return facts
}
