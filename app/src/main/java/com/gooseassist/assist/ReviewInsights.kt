package com.gooseassist.assist

import com.gooseassist.util.TimeFmt

data class ReviewFilter(val encounters: Boolean=true,val kills: Boolean=true,val bodies: Boolean=true,val number: Int?=null) {
    fun accepts(event: RoundEvent,combat: List<RouteCombatMarker>): Boolean {
        val encounter=EncounterNote.parse(event.note)
        if(encounter!=null)return encounters && (number==null || encounter.players.any {ReviewInsights.number(it)==number})
        val c=CombatNote.parse(event.note) ?: return false
        if(c.kind=="出刀" && !kills || c.kind=="尸体" && !bodies)return false
        return number==null || (combat.firstOrNull {it.eventId==event.id}?.number ?: ReviewInsights.number(c.subject))==number
    }
}
data class SeenPlayer(val number: Int,val round: Int,val offsetMs: Long,val area: String,val spatial: SpatialEvidence?,val eventId: Long?)
data class ObservedDeath(val number: Int?,val round: Int,val offsetMs: Long,val lastAlive: SeenPlayer?,val source: String,val conflict: Boolean=false,val confirmed: Boolean=true) {
    val text get()="${number?.let {"${it}号"} ?: "编号未知尸体"}："+when {
        !confirmed->"${ReviewInsights.moment(round,offsetMs)}首次记录疑似倒地；死亡时间未确认"
        conflict->"存活与死亡证据冲突，待核对"
        lastAlive==null->"不晚于${ReviewInsights.moment(round,offsetMs)}；最后存活时间未知"
        else->"${ReviewInsights.moment(lastAlive.round,lastAlive.offsetMs)}～${ReviewInsights.moment(round,offsetMs)}"
    }+"（$source）"
}

/** Facts only: no death is inferred from disappearing, a room change, or a gap. */
object ReviewInsights {
    fun number(label: String)=Regex("^(\\d{1,2})号").find(label)?.groupValues?.get(1)?.toIntOrNull()?.takeIf {it in 1..15}
    fun moment(round: Int,at: Long)="第${round}轮 ${TimeFmt.mmss(at)}"
    fun through(round: Int,at: Long,r: Int,t: Long)=r<round || r==round && t<=at
    fun enrich(events: List<RoundEvent>,recovered: Map<Long,SpatialEvidence>,eligible: Set<RoundEvent>?=null)=events.map {e->
        // A temporary runtime ID can equal a database row ID. Require the frozen source when merging both.
        if(eligible!=null && e !in eligible)return@map e
        recovered[e.id]?.takeIf {SpatialEvidence.read(e.note)==null}?.let {e.copy(note=SpatialEvidence.attach(e.note,it))} ?: e}
    /** A recovered picture's point belongs to its own capture time, never to a
     * nearby old event timestamp. Text keeps the original event time. */
    fun markerEvents(events: List<RoundEvent>)=events.map {e->
        SpatialEvidence.read(e.note)?.offsetMs?.let {e.copy(offsetMs=it)} ?: e}
    /** Numbers actually observed in this round: sightings, encounter notes and confirmed combat markers. */
    fun roundNumbers(events: List<RoundEvent>,sightings: List<SeatSighting>,positions: List<RoutePoint>,scale: ProjectionScale?,round: Int): List<Int> {
        val numbers=mutableSetOf<Int>()
        sightings.filter {it.round==round}.forEach {numbers+=it.number}
        val roundEvents=events.filter {it.roundIndex==round}
        for(e in roundEvents)EncounterNote.parse(e.note)?.players?.forEach {label->number(label)?.let {numbers+=it}}
        CombatMarkers.project(markerEvents(roundEvents),positions,scale).filter {it.confirmed}.mapNotNull {it.number}.forEach {numbers+=it}
        return numbers.filter {it in 1..15}.sorted()
    }
    fun lastSeen(events: List<RoundEvent>,sightings: List<SeatSighting>,positions: List<RoutePoint>,scale: ProjectionScale?,round: Int,at: Long): List<SeenPlayer> {
        val all=mutableListOf<SeenPlayer>()
        for(s in sightings)if(through(round,at,s.round,s.offsetMs)) {
            val q=CombatMarkers.point(s.spatial,RoundEvent(0,EventType.OBSERVE,s.round,s.offsetMs,0,""),positions,scale)
            val fallback=EncounterPlaces.areaFromSpatial(s.spatial,positions,s.round,s.offsetMs)
            all+=SeenPlayer(s.number,s.round,s.offsetMs,q?.displayArea ?: fallback ?: "目标位置未确认",s.spatial,null)
        }
        for(e in events) {
            val n=EncounterNote.parse(e.note) ?: continue
            // A departure record is not a new visible observation.
            if(n.kind==EncounterEventKind.LEFT)continue
            val spatial=SpatialEvidence.read(e.note);val time=spatial?.offsetMs ?: e.offsetMs
            if(!through(round,at,e.roundIndex,time))continue
            val q=spatial?.let {CombatMarkers.point(it,e,positions,scale)}
            val resolved=if(EncounterPlaces.isUnknown(n.area)) null else n.area
            val fallback=EncounterPlaces.areaFromSpatial(spatial,positions,e.roundIndex,time) ?: resolved
            for(label in n.players)number(label)?.let {seat->all+=SeenPlayer(seat,e.roundIndex,time,q?.displayArea ?: fallback ?: "目标位置未确认",spatial,e.id)}
        }
        return all.groupBy {it.number}.map {(_,rows)->rows.maxWith(compareBy<SeenPlayer> {it.round}.thenBy {it.offsetMs}.thenBy {it.spatial?.image!=null})}.sortedBy {it.number}
    }
    fun deaths(events: List<RoundEvent>,sightings: List<SeatSighting>,positions: List<RoutePoint>,scale: ProjectionScale?,round: Int,at: Long): List<ObservedDeath> {
        val clipped=events.filter {through(round,at,it.roundIndex,it.offsetMs)}
        val markers=CombatMarkers.project(markerEvents(clipped).filter {through(round,at,it.roundIndex,it.offsetMs)},positions,scale)
        val deaths=mutableListOf<ObservedDeath>()
        for(e in clipped.sortedWith(compareBy<RoundEvent> {it.roundIndex}.thenBy {it.offsetMs})) {
            val c=CombatNote.parse(e.note) ?: continue
            val mark=markers.firstOrNull {it.eventId==e.id}
            val seat=if(c.kind=="出刀")number(c.subject) else mark?.takeIf {it.confirmed}?.number
            if(seat!=null && deaths.any {it.number==seat})continue
            val alive=seat?.let {n->lastSeen(events,sightings,positions,scale,e.roundIndex,e.offsetMs).firstOrNull {it.number==n}}
            val after=seat?.let {n->lastSeen(events,sightings,positions,scale,round,at).firstOrNull {it.number==n}}?.let {it.round>e.roundIndex || it.round==e.roundIndex && it.offsetMs>e.offsetMs} ?: false
            deaths+=ObservedDeath(seat,e.roundIndex,e.offsetMs,alive,if(c.kind=="出刀")"本人击倒提示" else if(mark?.confirmed==true)"尸体与出刀匹配" else "疑似倒地外观，未确认死亡",after,c.kind=="出刀" || mark?.confirmed==true)
        }
        return deaths
    }
    fun summary(round: Int,at: Long,points: List<RoutePoint>,events: List<RoundEvent>,scale: ProjectionScale?): String {
        val route=points.filter {it.round==round && it.offsetMs<=at}.sortedBy {it.offsetMs}
        val areas=mutableListOf<String>();for(p in route)GameMaps.displayArea(p.mapId,p.x,p.y)?.let {if(areas.lastOrNull()!=it)areas+=it}
        val shown=events.filter {it.roundIndex==round && it.offsetMs<=at}
        val seats=shown.flatMap {EncounterNote.parse(it.note)?.players.orEmpty()}.mapNotNull(::number).distinct().sorted()
        val kills=shown.mapNotNull {CombatNote.parse(it.note)}.filter {it.kind=="出刀"}.mapNotNull {number(it.subject)}
        val bodies=shown.count {CombatNote.parse(it.note)?.kind=="尸体"}
        val gaps=route.zipWithNext().count {(a,b)->a.segment!=b.segment || b.offsetMs-a.offsetMs>300}
        val routeText=when {
            areas.isNotEmpty()->"路线："+areas.distinct().joinToString(" → ")+"（首次记录顺序，完整往返见地图）"
            route.isNotEmpty()->"路线：已记录 ${route.size} 个定位点；房间名未确认"
            else->"路线：暂无可靠定位"
        }
        return listOf("截至${TimeFmt.mmss(at)} · 第${round}轮",
            routeText,
            "见过："+seats.joinToString("、") {"${it}号"}.ifBlank {"暂无号码记录"},
            "本人出刀："+kills.joinToString("、") {"${it}号"}.ifBlank {"无已确认提示"},
            "倒地记录：${bodies}条（候选与确认以原记录为准）",
            "轨迹分段：${gaps}处（含地道或定位缺口）；未观测到的行动与死亡原因未知").joinToString("\n")
    }
}
