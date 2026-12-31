package com.gooseassist.assist

import kotlin.math.abs

/** 把历史记录里的“位置未确认/目标位置待确认”重新落到地图上的具体区域名。 */
object EncounterPlaces {
    private val unknownMarkers=listOf("未确认","待确认","未知区域","未知地点","位置未知","区域未知")

    fun isUnknown(area:String?):Boolean {
        val value=area?.trim().orEmpty()
        return value.isEmpty() || unknownMarkers.any {it in value}
    }

    /** 路线点在事件当时所在的具体区域。优先同轮最近点，秒级缺口内回退到邻近定位。 */
    fun areaAt(points:List<RoutePoint>,round:Int,at:Long,maxDelta:Long=2500):String? {
        if(round<=0 || points.isEmpty())return null
        val same=points.filter {it.round==round && it.x in 0f..1f && it.y in 0f..1f}
        if(same.isEmpty())return null
        fun nearest(limit:Long)=same.filter {abs(it.offsetMs-at)<=limit}
            .minByOrNull {abs(it.offsetMs-at)}
            ?.let {GameMaps.displayArea(it.mapId,it.x,it.y)}
        return nearest(maxDelta) ?: nearest(8000)
    }

    fun areaFromSpatial(spatial:SpatialEvidence?,points:List<RoutePoint>,round:Int,at:Long):String? {
        if(spatial!=null) {
            val ox=spatial.observerX;val oy=spatial.observerY
            if(spatial.mapId!=GameMaps.UNKNOWN && ox!=null && oy!=null) {
                GameMaps.displayArea(spatial.mapId,ox,oy)?.let {return it}
            }
            val at2=spatial.offsetMs ?: at
            areaAt(points,round,at2)?.let {return it}
        }
        return areaAt(points,round,at)
    }

    fun resolveEvent(event:RoundEvent,points:List<RoutePoint>):String? {
        val spatial=SpatialEvidence.read(event.note)
        val at=spatial?.offsetMs ?: event.offsetMs
        return areaFromSpatial(spatial,points,event.roundIndex,at)
    }

    /** 只改写仍为未知的区域，并保留 @spatial/@meeting 等原始结构化后缀。 */
    fun enrich(events:List<RoundEvent>,points:List<RoutePoint>):List<RoundEvent> {
        return events.map {event->
            val encounter=EncounterNote.parse(event.note)
            if(encounter!=null && isUnknown(encounter.area)) {
                val area=resolveEvent(event,points)
                if(area!=null)return@map event.copy(note=SpatialEvidence.withText(event.note,
                    EncounterNote.format(encounter.kind,encounter.players,area)))
            }
            val combat=CombatNote.parse(event.note)
            if(combat!=null && isUnknown(combat.area)) {
                val area=resolveEvent(event,points)
                if(area!=null)return@map event.copy(note=SpatialEvidence.withText(event.note,
                    CombatNote(combat.kind,combat.subject,area,combat.evidence).format()))
            }
            event
        }
    }
}
