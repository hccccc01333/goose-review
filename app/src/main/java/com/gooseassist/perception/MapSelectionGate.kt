package com.gooseassist.perception

/** Map identity from several fresh frames: a strong geometric match may start immediately,
 * otherwise the latest window must have a clear 3-vote leader. */
class MapSelectionGate {
    private data class Vote(val at: Long, val mapId: String)
    private val votes = ArrayDeque<Vote>()
    private var lastAt = Long.MIN_VALUE

    fun observe(at: Long, mapId: String?, strong: Boolean = false): String? {
        if (at <= lastAt) return null
        lastAt = at
        votes.removeAll { at - it.at > 1_500 }
        if (mapId == null) return null
        if (strong) { votes.clear(); votes.addLast(Vote(at, mapId)); return mapId }
        votes.addLast(Vote(at, mapId))
        while (votes.size > 5) votes.removeFirst()
        val recent = votes.filter { at - it.at in 0..1_500 }
        val counts = recent.groupingBy { it.mapId }.eachCount()
        val leader = counts.maxByOrNull { it.value } ?: return null
        val runnerUp = counts.filterKeys { it != leader.key }.values.maxOrNull() ?: 0
        return leader.key.takeIf { leader.value >= 3 && leader.value > runnerUp }
    }

    fun reset() { votes.clear(); lastAt = Long.MIN_VALUE }
}
