package com.gooseassist.assist

import com.gooseassist.perception.ScreenGround
import org.json.JSONObject
import kotlin.math.*

data class ProjectionScale(val x: Float,val y: Float,val samplesX: Int,val samplesY: Int,val relativeError: Float,val mapId: String=GameMaps.SHIP,val estimated: Boolean=false) {
    val valid get()=x in .02f..8f/10 && y in .02f..8f/10 && samplesX>=3 && samplesY>=3 && relativeError<=.25f
    fun json()=JSONObject().put("x",x).put("y",y).put("samplesX",samplesX).put("samplesY",samplesY).put("relativeError",relativeError).put("mapId",mapId).put("estimated",estimated)
    companion object {fun read(row: JSONObject?): ProjectionScale?=runCatching {row ?: return null
        ProjectionScale(row.getDouble("x").toFloat(),row.getDouble("y").toFloat(),row.getInt("samplesX"),row.getInt("samplesY"),row.getDouble("relativeError").toFloat(),row.optString("mapId",GameMaps.SHIP),row.optBoolean("estimated",false)).takeIf {it.valid}
    }.getOrNull()}
}

/** Ratios come from observed map motion and camera-relative own-foot motion.
 * A vent jump, an uncertain foot or an inconsistent axis never calibrates it. */
class ProjectionCalibrator {
    private val xs=ArrayDeque<Float>();private val ys=ArrayDeque<Float>()
    private var mapId=GameMaps.SHIP
    fun observe(before: RoutePoint,after: RoutePoint,oldFoot: ScreenGround,newFoot: ScreenGround,dx: Float,dy: Float): ProjectionScale? {
        if(after.mapId!=mapId) {reset();mapId=after.mapId}
        if(before.mapId!=after.mapId || before.round!=after.round || before.segment!=after.segment || before.motionEpoch!=after.motionEpoch ||
            before.relativeX==null || before.relativeY==null || after.relativeX==null || after.relativeY==null || after.capturedAt-before.capturedAt !in 100..1000 ||
            !oldFoot.visibleFeet || !newFoot.visibleFeet)return current()
        val screenX=(newFoot.x-oldFoot.x)*800-dx;val screenY=(newFoot.y-oldFoot.y)*500-dy
        val dominant=hypot(screenX,screenY)*.6f
        fun add(values: ArrayDeque<Float>,screen: Float,map: Float) {
            // Small transverse motion amplifies foot/pose measurement noise.
            // Calibrate an axis only when that component has real support.
            if(abs(screen)<30 || abs(screen)<dominant || abs(map)<3)return
            val ratio=map/screen;if(ratio !in .02f..8f/10)return
            values.addLast(ratio);while(values.size>40)values.removeFirst()
        }
        add(xs,screenX,(after.relativeX-before.relativeX)*1540)
        add(ys,screenY,(after.relativeY-before.relativeY)*1090)
        return current()
    }
    private fun axis(values: Collection<Float>): Triple<Float,Int,Float>? {
        if(values.size<3)return null
        val sorted=values.sorted();val median=sorted[sorted.size/2]
        val inliers=sorted.filter {abs(it-median)<=median*.20f};if(inliers.size<3 || inliers.size<values.size*.65)return null
        val centre=inliers[inliers.size/2];val error=maxOf(.025f,inliers.map {abs(it-centre)/centre}.sorted()[(inliers.size*.8).toInt().coerceAtMost(inliers.lastIndex)])
        return Triple(centre,inliers.size,error)
    }
    fun current(): ProjectionScale? {val a=axis(xs) ?: return null;val b=axis(ys) ?: return null
        return ProjectionScale(a.first,b.first,a.second,b.second,maxOf(a.third,b.third),mapId).takeIf {it.valid}}
    fun reset() {xs.clear();ys.clear();mapId=GameMaps.SHIP}
}

data class MapEvidencePoint(val x: Float,val y: Float,val errorPixels: Float,val approximate: Boolean,val mapId: String=GameMaps.SHIP) {
    /** 严格已核定区域：用于投影可靠性、相遇区域推断与未知标记。 */
    val area: String get() {
        val areas=listOf(x to y,(x-errorPixels/1540) to y,(x+errorPixels/1540) to y,x to (y-errorPixels/1090),x to (y+errorPixels/1090))
            .mapNotNull {GameMaps.area(mapId,it.first,it.second)}.distinct()
        return if(areas.size<=1)areas.firstOrNull() ?: "区域未确认" else areas.take(2).joinToString(" / ")+"边界"
    }
    /** 面向玩家的具体地点名：公开区域中心可补全未核定地图，仍保留近似/边界说明。 */
    val displayArea: String get() {
        val areas=listOf(x to y,(x-errorPixels/1540) to y,(x+errorPixels/1540) to y,x to (y-errorPixels/1090),x to (y+errorPixels/1090))
            .mapNotNull {GameMaps.displayArea(mapId,it.first,it.second)}.distinct()
        return if(areas.size<=1)areas.firstOrNull() ?: "区域未确认" else areas.take(2).joinToString(" / ")+"边界"
    }
}

data class SpatialEvidence(val observer: ScreenGround?,val target: ScreenGround?,val observerX: Float?=null,val observerY: Float?=null,
    val sourceAgeMs: Long=0,val scale: ProjectionScale?=null,val relatedTarget: SpatialEvidence?=null,val offsetMs: Long?=null,
    val image: EvidenceImage?=null,val recovered: Boolean=false,val colorNumber: Int=0,val colorProbability: Float=0f,
    val colorHue: Float=0f,val colorSaturation: Float=0f,val colorValue: Float=0f,val colorPixels: Int=0,val colorRegion: Int=0,
    val perceptionMode: String="NORMAL",val mapId: String=GameMaps.SHIP) {
    fun project(observerPoint: RoutePoint?,fallbackScale: ProjectionScale?,self: Boolean=false): MapEvidencePoint? {
        if(perceptionMode!="NORMAL")return null
        val coordinateMap=if(mapId==GameMaps.UNKNOWN && observerX==null && observerY==null)observerPoint?.mapId ?: mapId else mapId
        if(GameMaps.find(coordinateMap)==null || observerPoint!=null && observerPoint.mapId!=coordinateMap)return null
        val ox=observerX ?: observerPoint?.x ?: return null;val oy=observerY ?: observerPoint?.y ?: return null
        val age=maxOf(sourceAgeMs,if(observerX==null && offsetMs!=null && observerPoint!=null)abs(offsetMs-observerPoint.offsetMs) else 0)
        if(ox !in 0f..1f || oy !in 0f..1f || age>150)return null
        if(self)return MapEvidencePoint(ox,oy,1.5f,age>75,coordinateMap)
        val s=scale ?: fallbackScale ?: return null;if(!s.valid || s.mapId!=coordinateMap)return null
        val a=observer ?: return null;val b=target ?: return null
        val dx=(b.x-a.x)*800;val dy=(b.y-a.y)*500
        val x=ox+dx*s.x/1540;val y=oy+dy*s.y/1090
        if(x !in 0f..1f || y !in 0f..1f)return null
        val error=1.5f+maxOf(a.errorPixels,b.errorPixels)*maxOf(s.x,s.y)+hypot(dx*s.x,dy*s.y)*s.relativeError
        return MapEvidencePoint(x,y,error,recovered || !a.visibleFeet || !b.visibleFeet || error>4 || age>75 || s.estimated,coordinateMap)
    }
    fun json(): JSONObject {
        fun ground(g: ScreenGround)=JSONObject().put("x",g.x).put("y",g.y).put("visibleFeet",g.visibleFeet).put("errorPixels",g.errorPixels)
        return JSONObject().put("observer",observer?.let(::ground)).put("target",target?.let(::ground)).put("observerX",observerX).put("observerY",observerY)
            .put("sourceAgeMs",sourceAgeMs).put("scale",scale?.json()).put("relatedTarget",relatedTarget?.json()).put("offsetMs",offsetMs).put("image",image?.json()).put("recovered",recovered)
            .put("colorNumber",colorNumber).put("colorProbability",colorProbability)
            .put("colorHue",colorHue).put("colorSaturation",colorSaturation).put("colorValue",colorValue).put("colorPixels",colorPixels).put("colorRegion",colorRegion)
            .put("perceptionMode",perceptionMode).put("mapId",mapId)
    }
    companion object {
        private const val PREFIX="\n@spatial:"
        fun attach(note: String,evidence: SpatialEvidence)=text(note)+PREFIX+evidence.json().toString()
        /** 保留原备注里的全部结构化后缀，只替换玩家可读的正文。 */
        fun withText(note: String,base: String):String {
            val suffix=note.substring(text(note).length)
            return base+suffix
        }
        fun text(note: String)=note.substringBefore(PREFIX).substringBefore("\n@meeting:").substringBefore("\n@life:")
            .substringBefore("\n@player-mark:")
            .substringBefore("\n@public-votes:")
            .substringBefore("\n@task-progress:")
            .substringBefore("\n@recall:")
        fun read(note: String): SpatialEvidence?=runCatching {if(!note.contains(PREFIX))return null;decode(JSONObject(note.substringAfter(PREFIX)))}.getOrNull()
        private fun decode(j: JSONObject): SpatialEvidence {
            fun ground(key: String): ScreenGround? {val g=j.optJSONObject(key) ?: return null
                val x=g.getDouble("x").toFloat();val y=g.getDouble("y").toFloat();val error=g.getDouble("errorPixels").toFloat()
                return if(x in 0f..1f && y in 0f..1.12f && error in 0f..30f)ScreenGround(x,y,g.getBoolean("visibleFeet"),error) else null}
            // Old 2.0.29 notes have no mapId. Only evidence that already stores
            // absolute ship coordinates may default to ship; otherwise inherit
            // the observer route's map instead of rejecting a non-ship record.
            val mapId=when {
                j.has("mapId")->j.optString("mapId")
                j.has("observerX")||j.has("observerY")->GameMaps.SHIP
                else->GameMaps.UNKNOWN
            }
            return SpatialEvidence(ground("observer"),ground("target"),if(j.has("observerX"))j.getDouble("observerX").toFloat() else null,
                if(j.has("observerY"))j.getDouble("observerY").toFloat() else null,j.optLong("sourceAgeMs"),ProjectionScale.read(j.optJSONObject("scale")),j.optJSONObject("relatedTarget")?.let(::decode),if(j.has("offsetMs"))j.getLong("offsetMs") else null,EvidenceImage.read(j.optJSONObject("image")),j.optBoolean("recovered"),j.optInt("colorNumber"),j.optDouble("colorProbability",0.0).toFloat(),j.optDouble("colorHue",0.0).toFloat(),j.optDouble("colorSaturation",0.0).toFloat(),j.optDouble("colorValue",0.0).toFloat(),j.optInt("colorPixels"),j.optInt("colorRegion"),j.optString("perceptionMode","NORMAL"),mapId)
        }
    }
}
