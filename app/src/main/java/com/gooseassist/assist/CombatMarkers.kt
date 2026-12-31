package com.gooseassist.assist

import kotlin.math.*

data class RouteCombatMarker(val id: String,val eventId: Long,val kind: String,val number: Int?,val confirmed: Boolean,
    val x: Float,val y: Float,val offsetMs: Long,val area: String,val approximate: Boolean,val colorMismatch: Boolean=false,val mapId: String=GameMaps.SHIP) {
    val label get()=if(kind=="出刀")"出刀${number?.let {" · ${it}号"} ?: ""}" else if(confirmed)"${number?.let {"${it}号"} ?: ""}尸体（已确认）" else "疑似尸体"
}

object CombatMarkers {
    private fun bodyColourAgrees(number: Int,evidence: SpatialEvidence?): Boolean {
        val region=evidence?.colorRegion ?: 0
        val hue=evidence?.colorHue ?: 0f
        val saturation=evidence?.colorSaturation ?: 0f
        val value=evidence?.colorValue ?: 0f
        return when(region) {
            1->com.gooseassist.perception.FixedBadgePalette.agreesCorpse(number,hue,saturation,value)
            2->com.gooseassist.perception.FixedBadgePalette.agreesCorpseFamily(number,hue,saturation,value)
            else->false
        }
    }
    fun point(evidence: SpatialEvidence,event: RoundEvent,positions: List<RoutePoint>,scale: ProjectionScale?,self: Boolean=false): MapEvidencePoint? {
        val at=evidence.offsetMs ?: event.offsetMs
        val near=positions.filter {it.round==event.roundIndex && abs(it.offsetMs-at)<=150}.minByOrNull {abs(it.offsetMs-at)}
        return evidence.copy(offsetMs=at).project(near,scale,self)
    }
    fun project(events: List<RoundEvent>,positions: List<RoutePoint>,scale: ProjectionScale?): List<RouteCombatMarker> {
        val output=mutableListOf<RouteCombatMarker>()
        val kills=events.filter {CombatNote.parse(it.note)?.kind=="出刀"}
        for(event in events.sortedBy {it.offsetMs}) {
            val note=CombatNote.parse(event.note) ?: continue
            val evidence=SpatialEvidence.read(event.note)
            val location=if(evidence!=null)point(evidence,event,positions,scale,note.kind=="出刀") else if(note.kind=="出刀")
                positions.filter {it.round==event.roundIndex && abs(it.offsetMs-event.offsetMs)<=150}.minByOrNull {abs(it.offsetMs-event.offsetMs)}?.let {MapEvidencePoint(it.x,it.y,1.5f,true,it.mapId)} else null
            if(location==null)continue
            var number=if(note.kind=="出刀")Regex("^(\\d{1,2})号").find(note.subject)?.groupValues?.get(1)?.toIntOrNull() else null
            var confirmed=note.kind=="出刀"
            var colorMismatch=false
            if(note.kind=="尸体") {
                val matches=kills.filter {it.roundIndex==event.roundIndex && event.offsetMs-it.offsetMs in 0..5000}.mapNotNull {kill->
                    val target=SpatialEvidence.read(kill.note)?.relatedTarget ?: return@mapNotNull null
                    val q=point(target,kill,positions,scale) ?: return@mapNotNull null
                    if(q.mapId!=location.mapId)return@mapNotNull null
                    val number=CombatNote.parse(kill.note)?.subject?.let {Regex("^(\\d{1,2})号").find(it)?.groupValues?.get(1)?.toIntOrNull()} ?: return@mapNotNull null
                    val distance=hypot((q.x-location.x)*1540,(q.y-location.y)*1090)
                    val normalLimit=maxOf(4f,minOf(8f,q.errorPixels+location.errorPixels))
                    // A corpse's ground anchor is less certain when its feet are hidden. Between 8 and
                    // 12 map pixels a match is accepted only when the outer feather agrees with the kill number.
                    if(distance>normalLimit && (distance>12f || !bodyColourAgrees(number,evidence)))return@mapNotNull null
                    number
                }.distinct()
                if(matches.size==1) {
                    val matched=matches.single()
                    val region=evidence?.colorRegion ?: 0
                    val hue=evidence?.colorHue ?: 0f
                    val saturation=evidence?.colorSaturation ?: 0f
                    val value=evidence?.colorValue ?: 0f
                    number=matched
                    val colorOk=when(region) {
                        1->com.gooseassist.perception.FixedBadgePalette.agreesCorpse(matched,hue,saturation,value)
                        2->com.gooseassist.perception.FixedBadgePalette.agreesCorpseFamily(matched,hue,saturation,value)
                        else->true
                    }
                    if(colorOk)confirmed=true else colorMismatch=true
                }
            }
            output+=RouteCombatMarker("combat:${event.id}",event.id,note.kind,number,confirmed,location.x,location.y,event.offsetMs,location.displayArea,location.approximate,colorMismatch,location.mapId)
        }
        return output
    }
}
