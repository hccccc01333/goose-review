package com.gooseassist.assist

import android.graphics.Bitmap
import com.gooseassist.roleintel.*

/** One target, one round and one map. Used by the passive HUD and the dedicated tracking map. */
data class TrackingFrame(val round: Int,val target: Int?,val mapId: String,val points: List<RoutePoint>,
    val events: List<RoundEvent>,val rays: List<TrackerRayMarker>,val throughMs: Long,val lastOffsetMs: Long?,val interrupted: Boolean) {
    companion object {
        fun build(round: Int,events: List<RoundEvent>,points: List<RoutePoint>,target: Int?=null,throughMs: Long=Long.MAX_VALUE,
                  scale: ProjectionScale?=null,knownMapId: String=GameMaps.UNKNOWN): TrackingFrame {
            val route=points.filter {it.round==round && it.offsetMs<=throughMs}
            val rows=events.filter {it.roundIndex==round && it.offsetMs<=throughMs}.sortedBy {it.offsetMs}
            val intel=rows.mapNotNull {e->RoleIntel.read(e.note)?.takeIf {it.roleId=="tracker"}?.let {e to it}}
            val selected=target ?: intel.lastOrNull {it.second.effect?.key=="mark" && it.second.origin==IntelOrigin.SCREEN}?.second?.target
                ?: intel.lastOrNull {it.second.bearing!=null}?.second?.target
            val map=GameMaps.forRound(route)?.id ?: intel.lastOrNull {it.second.bearing?.ray!=null}?.second?.bearing?.ray?.mapId
                ?: knownMapId.takeIf {GameMaps.find(it)!=null} ?: GameMaps.UNKNOWN
            val relevant=rows.filter {e->RoleIntel.read(e.note)?.let {it.roleId=="tracker" && it.target==selected}==true}
            val rays=TrackerMapRecords.rays(relevant,route,scale).filter {it.ray.mapId==map}
            val last=intel.lastOrNull {it.second.target==selected && (it.second.bearing!=null || it.second.trackerGap!=null)}
            val end=minOf(throughMs,RoutePlayback.duration(route,rows))
            return TrackingFrame(round,selected,map,route.filter {it.mapId==map},rows,rays,end,
                last?.first?.offsetMs,last?.second?.trackerGap!=null || rays.none {it.eventId==last?.first?.id})
        }
    }
}

data class TrackingPresentation(val gameId: Long,val frame: TrackingFrame,val map: Bitmap?,val inference: TrackerInference?)
