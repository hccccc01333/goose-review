package com.gooseassist.roleintel

import com.gooseassist.assist.ProjectionScale
import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.GameMaps
import org.json.JSONObject
import kotlin.math.*

data class TrackingArrow(val x: Float, val y: Float, val size: Float, val score: Float,val colourCheckedFor: Int?=null,
                         val heading: ArrowHeading?=null) {
    val valid get() = x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f && size in 8f..140f && score in .8f..1f && (colourCheckedFor==null || colourCheckedFor in 1..15) && (heading==null || heading.valid)
}

/** A direction ending at the map boundary, never a target position or a reconstructed path. */
data class TrackerRay(val x: Float, val y: Float, val endX: Float, val endY: Float,val mapId: String=GameMaps.SHIP) {
    fun json()=JSONObject().put("x",x).put("y",y).put("endX",endX).put("endY",endY).put("mapReference",if(mapId==GameMaps.SHIP)REFERENCE else mapId)
    companion object {
        const val REFERENCE="mother_goose_1540x1090"
        fun read(j: JSONObject?): TrackerRay?=runCatching {
            j ?: return null
            val id=j.getString("mapReference").let {if(it==REFERENCE)GameMaps.SHIP else it}
            if(GameMaps.find(id)==null)return null
            TrackerRay(j.getDouble("x").toFloat(),j.getDouble("y").toFloat(),j.getDouble("endX").toFloat(),j.getDouble("endY").toFloat(),id)
                .takeIf {listOf(it.x,it.y,it.endX,it.endY).all {v->v.isFinite() && v in 0f..1f} && hypot(it.endX-it.x,it.endY-it.y)>.001f}
        }.getOrNull()
        fun project(at: Long, arrow: TrackingArrow, bodyX: Float?, bodyY: Float?, pose: RoutePoint?, scale: ProjectionScale?): TrackerRay? {
            if(!arrow.valid ||
                pose==null || abs(pose.capturedAt-at)>150 || scale?.valid!=true || scale.mapId!=pose.mapId || GameMaps.find(pose.mapId)==null)return null
            if(pose.x !in 0f..1f || pose.y !in 0f..1f)return null
            // The icon's screen placement is not the bearing. Read its pointed nose.
            // Radial projection remains solely for older observations without a heading.
            val direction=arrow.heading ?: run {
                if(bodyX==null || bodyY==null || bodyX !in 0f..1f || bodyY !in 0f..1f)return null
                val sx=(arrow.x-bodyX)*800;val sy=(arrow.y-bodyY)*500
                val length=hypot(sx,sy);if(length<100)return null
                ArrowHeading(sx/length,sy/length)
            }
            val sx=direction.x;val sy=direction.y
            val dx=sx*scale.x/1540;val dy=sy*scale.y/1090
            val times=listOfNotNull(if(dx>0)(1-pose.x)/dx else if(dx<0)-pose.x/dx else null,
                if(dy>0)(1-pose.y)/dy else if(dy<0)-pose.y/dy else null).filter {it>=0 && it.isFinite()}
            val t=times.minOrNull() ?: return null
            return TrackerRay(pose.x,pose.y,(pose.x+t*dx).coerceIn(0f,1f),(pose.y+t*dy).coerceIn(0f,1f),pose.mapId)
        }
    }
}

data class TrackerBearing(val sourceSequence: Long, val observedOffsetMs: Long, val arrow: TrackingArrow, val ray: TrackerRay?,val segment: Int=0) {
    fun json()=JSONObject().put("reader",if(arrow.heading==null)"track-arrow-v1" else "track-arrow-v2").put("sourceSequence",sourceSequence).put("observedOffsetMs",observedOffsetMs)
        .put("x",arrow.x).put("y",arrow.y).put("size",arrow.size).put("score",arrow.score).put("colourCheckedFor",arrow.colourCheckedFor)
        .put("heading",arrow.heading?.let {JSONObject().put("x",it.x).put("y",it.y)})
        .put("ray",ray?.json()).put("segment",segment).put("distanceKnown",false)
    companion object {
        fun read(j: JSONObject?): TrackerBearing?=runCatching {j ?: return null
            val version=j.getString("reader")
            if(version !in setOf("track-arrow-v1","track-arrow-v2") || j.optBoolean("distanceKnown"))return null
            val heading=if(version=="track-arrow-v2")j.getJSONObject("heading").let {ArrowHeading(it.getDouble("x").toFloat(),it.getDouble("y").toFloat())} else null
            TrackerBearing(j.getLong("sourceSequence"),j.getLong("observedOffsetMs"),
                TrackingArrow(j.getDouble("x").toFloat(),j.getDouble("y").toFloat(),j.getDouble("size").toFloat(),j.getDouble("score").toFloat(),
                    if(j.isNull("colourCheckedFor"))null else j.getInt("colourCheckedFor"),heading),TrackerRay.read(j.optJSONObject("ray")),j.optInt("segment",0))
                .takeIf {it.arrow.valid && it.sourceSequence>=0 && it.observedOffsetMs>=0 && it.segment>=0}
        }.getOrNull()
    }
}

/** First unconfirmed source, not a claim that the target stopped or an occluder was identified. */
data class TrackerGap(val sourceSequence: Long,val lastObservedOffsetMs: Long,val unconfirmedOffsetMs: Long,val reason: String) {
    init {require(sourceSequence>=0 && lastObservedOffsetMs>=0 && unconfirmedOffsetMs>lastObservedOffsetMs && reason in REASONS)}
    fun json()=JSONObject().put("sourceSequence",sourceSequence).put("lastObservedOffsetMs",lastObservedOffsetMs)
        .put("unconfirmedOffsetMs",unconfirmedOffsetMs).put("reason",reason)
    companion object {
        private val REASONS=setOf("ARROW_UNCONFIRMED","SOURCE_GAP")
        fun read(j: JSONObject?): TrackerGap?=runCatching {
            j ?: return null
            TrackerGap(j.getLong("sourceSequence"),j.getLong("lastObservedOffsetMs"),j.getLong("unconfirmedOffsetMs"),j.getString("reason"))
        }.getOrNull()
    }
}

data class DetectiveMark(val number: Int, val key: String, val score: Float,
                         val screenX: Float?=null,val screenY: Float?=null,val sizePixels: Float=0f)

object DetectiveMarkAssociations {
    /** One visible patch cannot prove results for two nearby seats. */
    fun unique(marks: List<DetectiveMark>): List<DetectiveMark> = marks.filter {a->
        a.screenX!=null && a.screenY!=null && a.screenX in 0f..1f && a.screenY in 0f..1f && a.sizePixels>0 &&
            marks.none {b->b!==a && b.screenX!=null && b.screenY!=null &&
                hypot((a.screenX-b.screenX)*800,(a.screenY-b.screenY)*500)<minOf(a.sizePixels,b.sizePixels)*.6f}
    }
}
