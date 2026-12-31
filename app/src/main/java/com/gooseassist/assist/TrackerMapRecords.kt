package com.gooseassist.assist

import com.gooseassist.roleintel.RoleIntel
import com.gooseassist.roleintel.IntelKind
import com.gooseassist.roleintel.TrackerRay
import kotlin.math.abs

data class TrackerRayMarker(val eventId: Long,val offsetMs: Long,val target: Int?,val ray: TrackerRay,
    val segment: Int=0,val highlighted: Boolean=true)

object TrackerMapRecords {
    /** Rebind a saved heading only to an actual same-time, same-round observed self pose.
     * Raw events are immutable. Missing/old poses never become extrapolated origins. */
    fun recoveredRays(events: List<RoundEvent>,points: List<RoutePoint>,scale: ProjectionScale?): Map<Long,TrackerRay> {
        if(scale?.valid!=true)return emptyMap()
        val indexed=points.filter {it.mapId==scale.mapId && !it.source.startsWith("batch_")}
            .groupBy {it.round}.mapValues {(_,rows)->java.util.TreeMap<Long,RoutePoint>().apply {
                rows.forEach {put(it.offsetMs,it)}
            }}
        return events.mapNotNull {event->
            val intel=RoleIntel.read(event.note)?.takeIf {it.roleId=="tracker"} ?: return@mapNotNull null
            val bearing=intel.bearing ?: return@mapNotNull null
            if(bearing.ray!=null || bearing.arrow.heading==null || bearing.observedOffsetMs!=event.offsetMs)return@mapNotNull null
            val source=indexed[event.roundIndex] ?: return@mapNotNull null
            val pose=listOfNotNull(source.floorEntry(event.offsetMs)?.value,source.ceilingEntry(event.offsetMs)?.value)
                .minByOrNull {abs(it.offsetMs-event.offsetMs)}?.takeIf {abs(it.offsetMs-event.offsetMs)<=150} ?: return@mapNotNull null
            if(MapAreaMasks.contains(pose.mapId,pose.x,pose.y)==false)return@mapNotNull null
            val at=pose.capturedAt+(event.offsetMs-pose.offsetMs)
            if(intel.image?.sourceAt?.let {abs(it-at)>150}==true)return@mapNotNull null
            TrackerRay.project(at,bearing.arrow,null,null,pose,scale)?.let {event.id to it}
        }.toMap()
    }
    fun rays(events: List<RoundEvent>,points: List<RoutePoint> = emptyList(),scale: ProjectionScale?=null): List<TrackerRayMarker> {
        val recovered=recoveredRays(events,points,scale)
        val result=mutableListOf<TrackerRayMarker>()
        var current: Int?=null
        var previousRound: Int?=null
        for(event in events.sortedWith(compareBy<RoundEvent> {it.roundIndex}.thenBy {it.offsetMs})) {
            if(previousRound!=event.roundIndex) {current=null;previousRound=event.roundIndex}
            val intel=RoleIntel.read(event.note)?.takeIf {it.roleId=="tracker"} ?: continue
            if(intel.kind==IntelKind.ACTION && intel.target!=null && intel.target!=result.lastOrNull()?.target) {current=null;continue}
            if(intel.kind!=IntelKind.TRACK)continue
            val gap=intel.trackerGap
            if(gap!=null && gap.unconfirmedOffsetMs==event.offsetMs) {current=null;continue}
            val bearing=intel.bearing ?: continue
            if(bearing.observedOffsetMs!=event.offsetMs)continue
            // A fresh arrow without a reliable pose also invalidates the old
            // highlighted map direction, while keeping its historical lines.
            current=null
            (bearing.ray ?: recovered[event.id])?.let {
                result+=TrackerRayMarker(event.id,event.offsetMs,intel.target,it,bearing.segment,highlighted=false)
                current=result.lastIndex
            }
        }
        return result.mapIndexed {index,marker->marker.copy(highlighted=index==current)}
    }
}
