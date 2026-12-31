package com.gooseassist.assist

import kotlin.math.abs

data class RouteSeatMarker(val id: String,val eventId: Long,val number: Int,val color: String?,val name: String?,
    val x: Float,val y: Float,val offsetMs: Long,val area: String,val positionDifferenceMs: Long,val geometryApproximate: Boolean=false,val mapId: String=GameMaps.SHIP) {
    val approximate: Boolean get()=geometryApproximate || positionDifferenceMs>75
}
data class RouteMarkerProjection(val markers: List<RouteSeatMarker>,val unplacedEvents: Int)

object RouteMarkers {
    private val colors=setOf("红","蓝","绿","黄","橙","紫","粉","白","黑","青","棕","灰","浅绿","浅蓝","玫红","米黄")
    fun project(events: List<RoundEvent>,positions: List<RoutePoint>,scale: ProjectionScale?=null): RouteMarkerProjection {
        val byRound=positions.groupBy {it.round}.mapValues {it.value.sortedBy {p->p.offsetMs}}
        val markers=mutableListOf<RouteSeatMarker>();var unplaced=0
        for(event in events.sortedBy {it.offsetMs}) {
            val note=EncounterNote.parse(event.note) ?: continue
            val sameRound=byRound[event.roundIndex].orEmpty()
            var low=0;var high=sameRound.size
            while(low<high) {val middle=(low+high)/2;if(sameRound[middle].offsetMs<event.offsetMs)low=middle+1 else high=middle}
            val closest=listOfNotNull(sameRound.getOrNull(low-1),sameRound.getOrNull(low)).minByOrNull {abs(it.offsetMs-event.offsetMs)}
            val evidence=SpatialEvidence.read(event.note)
            // Old records contain only the viewer's route. That is not the
            // observed player's location and must never become its marker.
            val point=evidence?.project(closest?.takeIf {abs(it.offsetMs-event.offsetMs)<=150},scale)
            if(point==null) {unplaced++;continue}
            val before=markers.size
            note.players.forEachIndexed {index,label ->
                val parts=label.split('·').map {it.trim()};val number=Regex("^(\\d{1,2})号$").matchEntire(parts.first())
                    ?.groupValues?.get(1)?.toIntOrNull()?.takeIf {it>0} ?: return@forEachIndexed
                markers+=RouteSeatMarker("${event.id}:$index",event.id,number,parts.firstOrNull {it in colors},
                    parts.drop(1).firstOrNull {it !in colors && it.isNotBlank()},point.x,point.y,event.offsetMs,point.displayArea,
                    closest?.let {abs(it.offsetMs-event.offsetMs)} ?: evidence.sourceAgeMs,point.approximate,point.mapId)
            }
            if(markers.size==before)unplaced++
        }
        return RouteMarkerProjection(markers,unplaced)
    }
}
