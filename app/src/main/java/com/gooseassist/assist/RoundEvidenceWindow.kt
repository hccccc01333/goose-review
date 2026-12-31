package com.gooseassist.assist

import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind

/** Explicit throughMs is an action-time replay. A reset meeting clock cannot backdate later evidence. */
class RoundEvidenceWindow(events: List<GameEvent>, gameId: Long?, round: Int) {
    val scoped: List<GameEvent> = events.filter { it.gameId == gameId && it.round == round && it.offsetMs >= 0 }
    val meeting: GameEvent? = scoped.filter { it.kind == GameEventKind.MEETING_START }
        .minByOrNull { if (it.wallClock > 0) it.wallClock else Long.MAX_VALUE }
    private val order = scoped.withIndex().associate { it.value.id to it.index }

    fun postMeeting(event: GameEvent): Boolean {
        // These records are explicitly meeting-only, even if the meeting-start row was not saved.
        if (MeetingMarkRecord.read(event.note) != null || MeetingRecord.read(event.note) != null ||
            PublicVoteRecord.read(event.note) != null) return true
        val start = meeting ?: return false
        return event.id != start.id && start.wallClock > 0 &&
            (event.wallClock > start.wallClock || event.wallClock == start.wallClock &&
                (order[event.id] ?: -1) > (order[start.id] ?: -1))
    }

    fun through(throughMs: Long): List<GameEvent> {
        require(throughMs >= 0)
        return scoped.filter { it.offsetMs <= throughMs && (throughMs == Long.MAX_VALUE || !postMeeting(it)) }
    }
}
