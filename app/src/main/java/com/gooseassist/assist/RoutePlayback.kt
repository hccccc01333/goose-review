package com.gooseassist.assist

data class RoutePlaybackFrame(val points: List<RoutePoint>,val events: List<RoundEvent>,val position: RoutePoint?,val hasPositionGap: Boolean)

object RoutePlayback {
    fun duration(points: List<RoutePoint>,events: List<RoundEvent>): Long=maxOf(points.maxOfOrNull {it.offsetMs} ?: 0,
        events.filter {it.type==EventType.MEETING_START || EncounterNote.parse(it.note)!=null || CombatNote.parse(it.note)!=null || it.note.startsWith(RoundRoutes.PREFIX) ||
            com.gooseassist.roleintel.RoleIntel.read(it.note)!=null}.maxOfOrNull {it.offsetMs} ?: 0)
    fun at(points: List<RoutePoint>,events: List<RoundEvent>,atMs: Long): RoutePlaybackFrame {
        val shown=points.filter {it.offsetMs<=atMs};val last=shown.lastOrNull()
        return RoutePlaybackFrame(shown,events.filter {it.offsetMs<=atMs},last,last==null || atMs-last.offsetMs>300)
    }
}
