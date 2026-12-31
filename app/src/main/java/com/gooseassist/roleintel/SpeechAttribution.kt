package com.gooseassist.roleintel

/** A speaker switch anywhere during an utterance invalidates automatic seat attribution. */
class SpeechAttribution {
    private var seat: Int? = null
    private var generation = 0L
    private var readAt = 0L
    private var began: Pair<Int, Long>? = null
    @Synchronized fun update(number: Int?, at: Long) {
        if (number != seat) generation++
        seat = number; readAt = at
    }
    @Synchronized fun begin(at: Long) {
        began = seat?.takeIf { at - readAt in 0..3_000L }?.let { it to generation }
    }
    @Synchronized fun finish(at: Long): Int? {
        val start = began; began = null
        return start?.first?.takeIf { start.second == generation && it == seat && at - readAt in 0..3_000L }
    }
}
