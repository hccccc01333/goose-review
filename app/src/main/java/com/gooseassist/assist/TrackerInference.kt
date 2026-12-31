package com.gooseassist.assist

import android.content.Context
import com.gooseassist.roleintel.*
import kotlin.math.*

/** Immutable result scoped to one mark, round, map and playback cutoff. */
data class TrackerInference(val target: Int,val round: Int,val throughMs: Long,val graph: WalkGraph,
    val result: TrackerRouteResult,val gapCount: Int,val markMs: Long) {
    val caption: String get()=when(result.status) {
        "CONDITIONAL_WALKING_CANDIDATES" -> when {
            !result.stationaryFocus.isEmpty -> "${target}号 · 最近方位持续汇聚，目标可能静止"
            !result.displayPathSupported -> "${target}号 · 方位不足，暂不能判断移动路线"
            else -> "${target}号 · 蓝色为可能路线，淡紫色为当前可能范围"
        }
        "NO_ORDINARY_PATH" -> "${target}号证据与普通步行假设不相容；请核对识别、速度及特殊移动"
        "BUDGET_EXCEEDED" -> "跟踪证据过多，请缩短查询时段；未丢弃证据生成路线"
        else -> "尚无可用于推断的同目标方位与定位"
    }
}

class NavigationMaps(context: Context) {
    private val assets=context.applicationContext.assets
    private val cache=linkedMapOf<String,WalkGraph>()
    @Synchronized fun graph(mapId: String): WalkGraph? {
        if(!com.gooseassist.BuildConfig.HAS_VISION)return null
        if(GameMaps.find(mapId)==null)return null
        cache[mapId]?.let {return it}
        val graph=assets.open("vision/navigation/$mapId.walk").use {WalkGraph(WalkGrid.read(mapId,it.readBytes()))}
        if(cache.size>=2)cache.remove(cache.keys.first())
        cache[mapId]=graph;return graph
    }
}

object TrackerInferenceBuilder {
    const val DEFAULT_SPEED=8f // Explicit assumption in client world units/s, NOT a verified room setting.
    fun build(graph: WalkGraph,round: Int,events: List<RoundEvent>,points: List<RoutePoint>,
        sightings: List<SeatSighting> = emptyList(),scale: ProjectionScale?=null,throughMs: Long=Long.MAX_VALUE,
        target: Int?=null,maxSpeed: Float=DEFAULT_SPEED,fromMs: Long=0,check: ()->Unit={},includeHistoryCorridor:Boolean=true): TrackerInference? {
        require(round>0 && throughMs>=0 && fromMs>=0 && (target==null || target in 1..15))
        val rows=events.filter {it.roundIndex==round && it.offsetMs<=throughMs}.sortedBy {it.offsetMs}
        val marks=rows.mapNotNull {e->RoleIntel.read(e.note)?.takeIf {
            it.roleId=="tracker" && it.kind==IntelKind.ACTION && it.effect?.key=="mark" && it.origin==IntelOrigin.SCREEN && it.target!=null
        }?.let {e to it}}
        val mark=marks.lastOrNull {target==null || it.second.target==target} ?: return null
        val number=mark.second.target!!
        val end=minOf(throughMs,marks.firstOrNull {it.first.offsetMs>mark.first.offsetMs}?.first?.offsetMs?.minus(1) ?: throughMs)
        val start=maxOf(fromMs,mark.first.offsetMs)
        val anchorStart=maxOf(fromMs,mark.first.offsetMs-2000,
            marks.lastOrNull {it.first.offsetMs<mark.first.offsetMs}?.first?.offsetMs?.plus(1) ?: 0)
        if(start>end)return null
        val constraints=mutableListOf<TrackerConstraint>()
        val recoveredRays=TrackerMapRecords.recoveredRays(rows,points,scale)
        var gaps=0
        for(e in rows) {
            if(e.offsetMs !in start..end)continue
            val intel=RoleIntel.read(e.note)?.takeIf {it.roleId=="tracker" && it.target==number} ?: continue
            if(intel.trackerGap!=null)gaps++
            val bearing=intel.bearing ?: continue
            val ray=bearing.ray ?: recoveredRays[e.id] ?: continue
            // Legacy magenta-only records remain visible as rays, but are not
            // promoted into numbered path evidence after the colour correction.
            if(bearing.observedOffsetMs==e.offsetMs && bearing.arrow.colourCheckedFor==number && ray.mapId==graph.grid.mapId)
                constraints+=TrackerConstraint.Bearing(e.offsetMs,"event:${e.id}",ray)
        }
        if(constraints.isEmpty())return null
        val route=points.filter {it.round==round && it.mapId==graph.grid.mapId && it.offsetMs<=end}
        fun anchor(at: Long,id: String,spatial: SpatialEvidence) {
            if(at !in anchorStart..end || spatial.perceptionMode!="NORMAL")return
            val pose=route.minByOrNull {abs(it.offsetMs-at)}?.takeIf {abs(it.offsetMs-at)<=150}
            val p=spatial.project(pose,scale) ?: return
            if(p.mapId!=graph.grid.mapId)return
            val a=graph.grid.world(p.x,p.y)
            val b=graph.grid.world(p.x+p.errorPixels/1540,p.y)
            val c=graph.grid.world(p.x,p.y+p.errorPixels/1090)
            val radius=hypot(b.x-a.x,b.y-a.y)+hypot(c.x-a.x,c.y-a.y)
            constraints+=TrackerConstraint.Sighting(at,id,p.x,p.y,maxOf(.3f,radius))
        }
        for(s in sightings)if(s.round==round && s.number==number)anchor(s.spatial.offsetMs ?: s.offsetMs,"sighting:${s.offsetMs}:$number",s.spatial)
        for(e in rows) {
            val encounter=EncounterNote.parse(e.note) ?: continue
            if(encounter.kind==EncounterEventKind.LEFT || encounter.players.size!=1)continue
            val n=Regex("(?<!\\d)(\\d{1,2})号").find(encounter.players.single())?.groupValues?.get(1)?.toIntOrNull()
            if(n!=number)continue // A group encounter has no per-number geometry.
            val spatial=SpatialEvidence.read(e.note) ?: continue
            anchor(spatial.offsetMs ?: e.offsetMs,"event:${e.id}",spatial)
        }
        val result=TrackerRouteSolver.solve(graph,constraints,maxSpeed,end,check,preferLowMotion=true,includeHistoryCorridor=includeHistoryCorridor)
        return TrackerInference(number,round,end,graph,result,gaps,mark.first.offsetMs)
    }
}
