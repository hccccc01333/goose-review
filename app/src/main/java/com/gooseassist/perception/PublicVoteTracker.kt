package com.gooseassist.perception

/** A positive printed xN reading. Empty cards, vote buttons and personal voting messages supply no count. */
data class PublicVoteReading(val voteCounts: Map<Int, Int>, val abstainCount: Int?, val texts: List<String> = emptyList())

/** Two distinct current-meeting source frames confirm each field independently. Never a final-outcome inference. */
class PublicVoteTracker {
    private data class Candidate(val value: Int, val at: Long)
    private var scope: MeetingMarkScope? = null
    private var lastSequence = Long.MIN_VALUE
    private var lastAt = Long.MIN_VALUE
    private val pending = mutableMapOf<Int, Candidate>()
    private val confirmed = mutableMapOf<Int, Int>()

    fun reset() { scope = null; lastSequence = Long.MIN_VALUE; lastAt = Long.MIN_VALUE; pending.clear(); confirmed.clear() }

    /** Same per-field confirmed values used by the journal, including earlier deltas. */
    fun snapshot(current:MeetingMarkScope):PublicVoteReading? {
        if(scope!=current || confirmed.isEmpty())return null
        return PublicVoteReading(confirmed.filterKeys {it!=0},confirmed[0])
    }

    fun observe(source: MeetingMarkScope, current: MeetingMarkScope, sequence: Long, at: Long,
                allowed: Boolean, reading: PublicVoteReading?): PublicVoteReading? {
        if (source != current || source.gameId == null || source.gameId <= 0 || source.meeting <= 0 || sequence < 0 || at < 0) return null
        if (!allowed) { pending.clear(); return null }
        if (scope != source) { reset(); scope = source }
        if (sequence <= lastSequence || at <= lastAt) return null
        lastSequence = sequence; lastAt = at
        pending.entries.removeAll { at - it.value.at > 6500 }
        if (reading == null) return null
        val fields = reading.voteCounts.filter { (n, c) -> n in 1..15 && c in 0..99 }.toMutableMap()
        // The card crop can echo the large xN in the abstention header.
        // Keep the directly read header and suppress an impossible duplicate.
        reading.abstainCount?.takeIf { it>7 }?.let { header ->
            fields.entries.removeAll { it.value==header }
        }
        reading.abstainCount?.takeIf { it in 0..99 }?.let { fields[0] = it }
        val changes = mutableMapOf<Int, Int>()
        for ((key, value) in fields) {
            val before = pending[key]
            if (before?.value == value && at - before.at in 250..6500 && confirmed[key] != value) {
                confirmed[key] = value; changes[key] = value
            }
            pending[key] = Candidate(value, at)
        }
        if (changes.isEmpty()) return null
        return PublicVoteReading(changes.filterKeys { it != 0 }, changes[0], reading.texts)
    }
}
