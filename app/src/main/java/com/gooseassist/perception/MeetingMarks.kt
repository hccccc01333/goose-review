package com.gooseassist.perception

/** A read card contains either a confirmed label or a positively recognized empty-mark button. */
data class MeetingCardMark(val number: Int, val label: String?)
data class MeetingMark(val number: Int, val label: String, val meeting: Int, val observedAt: Long)
data class MeetingMarkChange(val number: Int, val before: String?, val after: String?)
data class MeetingMarkScope(val epoch: Long, val gameId: Long?, val meeting: Int)

/** Missing/covered cards are unknown, never cancellation. Two distinct source frames confirm a change. */
class MeetingMarks {
    private data class Candidate(val label: String?, val at: Long)
    private val pending = mutableMapOf<Int, Candidate>()
    private val marks = mutableMapOf<Int, MeetingMark>()
    private var scope: MeetingMarkScope? = null
    private var lastSequence = Long.MIN_VALUE
    private var lastAt = Long.MIN_VALUE

    fun reset() { pending.clear(); marks.clear(); scope = null; lastSequence = Long.MIN_VALUE; lastAt = Long.MIN_VALUE }
    fun snapshot(): Map<Int, MeetingMark> = marks.toMap()
    fun observe(source: MeetingMarkScope, current: MeetingMarkScope, sequence: Long, at: Long,
                allowed: Boolean, cards: List<MeetingCardMark>): List<MeetingMarkChange> {
        if (!allowed || source != current || source.gameId == null) return emptyList()
        if (scope?.epoch != source.epoch || scope?.gameId != source.gameId) { reset(); scope = source }
        if (sequence <= lastSequence || at <= lastAt) return emptyList()
        if (scope != source) { pending.clear(); scope = source }
        lastSequence = sequence; lastAt = at
        val unique = cards.groupBy { it.number }.filter { (n, rows) -> n in 1..15 && rows.size == 1 }.mapValues { it.value.single() }
        // Opening a menu or a briefly unreadable card supplies no update; preserve a fresh
        // earlier candidate so two real board frames can straddle that interruption.
        pending.entries.removeAll { at - it.value.at > 6500 }
        val changes = mutableListOf<MeetingMarkChange>()
        unique.forEach { (n, card) ->
            val previous = pending[n]
            if (previous?.label == card.label && previous != null && at - previous.at in 250..6500) {
                val old = marks[n]?.label
                if (old != card.label) {
                    if (card.label == null) marks.remove(n) else marks[n] = MeetingMark(n, card.label, source.meeting, at)
                    changes += MeetingMarkChange(n, old, card.label)
                }
            }
            pending[n] = Candidate(card.label, at)
        }
        return changes
    }
}
