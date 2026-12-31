package com.gooseassist.assist

data class RouteVisit(val area: String, val offsetMs: Long, val wallClock: Long)
data class RoundRoute(val round: Int, val visits: List<RouteVisit>, val encounters: List<RoundEvent>,val combat: List<RoundEvent> = emptyList())

/** Routes are the local player's observed rooms, never another player's inferred movement. */
object RoundRoutes {
    const val PREFIX = "【途经】"
    fun build(events: List<RoundEvent>): List<RoundRoute> = events.groupBy { it.roundIndex }
        .toSortedMap().map { (round, list) ->
            val observed=list.sortedWith(compareBy<RoundEvent> {it.offsetMs}.thenBy {it.id})
            RoundRoute(round, observed.filter { it.note.startsWith(PREFIX) }.map {
                RouteVisit(it.note.removePrefix(PREFIX), it.offsetMs, it.wallClock)
            }, observed.filter { EncounterNote.parse(it.note) != null },observed.filter {CombatNote.parse(it.note)!=null})
        }
}

/** Independent from encounters: walking alone also creates route visits. */
class RoomVisitTracker {
    private var last: String? = null
    private var candidate: String? = null
    private var streak = 0
    @Synchronized fun update(area: String?): String? {
        if (area.isNullOrBlank() || area == "未知区域") return null
        if (area == last) { candidate = null; streak = 0; return null }
        if (candidate == area) streak++ else { candidate = area; streak = 1 }
        if (streak < 2) return null
        last = area; candidate = null; streak = 0
        return area
    }
    @Synchronized fun reset() { last = null; candidate = null; streak = 0 }
}
