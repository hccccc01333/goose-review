package com.gooseassist.roleintel

import org.json.JSONArray
import org.json.JSONObject

/** Coordinates are in this source screenshot, not the observer's world position. */
data class ScanSpot(val x: Float,val y: Float,val score: Float,val number: Int?=null) {
    init {require(x.isFinite() && y.isFinite() && score in 0f..1f && (number==null || number in 1..15))}
    fun json()=JSONObject().put("x",x).put("y",y).put("score",score).put("number",number)
}

enum class ScanMarkerStyle { ANONYMOUS_GLOW, NUMBER_PIN }

data class ScanOverlap(val left: Int,val top: Int,val width: Int,val height: Int) {
    init {require(left>=0 && top>=0 && width>0 && height>0)}
    fun json()=JSONObject().put("left",left).put("top",top).put("width",width).put("height",height)
}

/** Fresh evidence that the seed geometry still matches this screenshot. SIFT metrics remain seed metrics. */
data class ScanPatchVerification(val matched: Int,val available: Int,val worstCorrelation: Double,val disagreementPixels: Double,
    val referenceSpanX: Double,val referenceSpanY: Double,val shiftX: Double,val shiftY: Double) {
    init {
        require(available in 5..12 && matched in 5..available && matched>=kotlin.math.ceil(available*.6).toInt())
        require(listOf(worstCorrelation,disagreementPixels,referenceSpanX,referenceSpanY,shiftX,shiftY).all {it.isFinite()})
        require(worstCorrelation in .92..1.0 && disagreementPixels in 0.0..2.0 && referenceSpanX in .55..1.0 && referenceSpanY in .45..1.0)
        require(kotlin.math.abs(shiftX)<6 && kotlin.math.abs(shiftY)<6)
    }
    fun json()=JSONObject().put("matchedAnchors",matched).put("availableAnchors",available).put("worstCorrelation",worstCorrelation)
        .put("maxDisagreementReferencePixels",disagreementPixels).put("referenceSpanX",referenceSpanX).put("referenceSpanY",referenceSpanY)
        .put("sourceShiftX",shiftX).put("sourceShiftY",shiftY)
    companion object {
        fun read(j: JSONObject)=ScanPatchVerification(j.getInt("matchedAnchors"),j.getInt("availableAnchors"),j.getDouble("worstCorrelation"),
            j.getDouble("maxDisagreementReferencePixels"),j.getDouble("referenceSpanX"),j.getDouble("referenceSpanY"),j.getDouble("sourceShiftX"),j.getDouble("sourceShiftY"))
    }
}

/** Independently observed screen-to-reference affine fit; never synthesized from the self position. */
data class ScanMapFit(val a: Double,val b: Double,val tx: Double,val c: Double,val d: Double,val ty: Double,
    val width: Int,val height: Int,val inliers: Int,val ratio: Double,val errorPixels: Double,val verification: ScanPatchVerification?=null,
    val mapId:String=com.gooseassist.assist.GameMaps.SHIP) {
    init {
        require(listOf(a,b,tx,c,d,ty,ratio,errorPixels).all {it.isFinite()})
        require(width>0 && height>0 && inliers>=12 && ratio in .5..1.0 && errorPixels in 0.0..4.0)
        require(a*d-b*c>0 && kotlin.math.hypot(a,c) in .1..10.0)
    }
    fun project(x: Float,y: Float): Pair<Float,Float>? {
        val px=((a*x+b*y+tx)/width).toFloat();val py=((c*x+d*y+ty)/height).toFloat()
        return (px to py).takeIf {px in 0f..1f && py in 0f..1f}
    }
    fun json()=JSONObject().put("affine",JSONArray(listOf(a,b,tx,c,d,ty))).put("referenceWidth",width).put("referenceHeight",height)
        .put("reference",if(mapId==com.gooseassist.assist.GameMaps.SHIP)"mother_goose_reference_v2" else mapId).put("inliers",inliers).put("inlierRatio",ratio).put("medianErrorPixels",errorPixels)
        .put("fitMethod",if(verification==null)"source_sift" else "source_patch_consensus")
        .put("siftMetricsScope",if(verification==null)"current_source" else "seed_source").put("patchVerification",verification?.json())
    companion object {
        fun read(j: JSONObject): ScanMapFit {
            val mapId=j.getString("reference").let {if(it=="mother_goose_reference_v2")com.gooseassist.assist.GameMaps.SHIP else it}
            require(com.gooseassist.assist.GameMaps.find(mapId)!=null)
            val v=j.getJSONArray("affine");require(v.length()==6)
            return ScanMapFit(v.getDouble(0),v.getDouble(1),v.getDouble(2),v.getDouble(3),v.getDouble(4),v.getDouble(5),
                j.getInt("referenceWidth"),j.getInt("referenceHeight"),j.getInt("inliers"),j.getDouble("inlierRatio"),j.getDouble("medianErrorPixels"),
                j.optJSONObject("patchVerification")?.let {ScanPatchVerification.read(it)},mapId)
        }
    }
}

/** Local CV output remains a candidate until the real-client skill has been validated.
 * A glow cluster has unknown multiplicity; counts are detections, never an alive-player total. */
data class LocalScanSnapshot(val sourceWidth: Int,val sourceHeight: Int,val points: List<ScanSpot>,
    val overlaps: List<ScanOverlap>,val mapFit: ScanMapFit,val markerStyle: ScanMarkerStyle=ScanMarkerStyle.ANONYMOUS_GLOW) {
    init {
        require(sourceWidth in 1..4096 && sourceHeight in 1..4096 && points.size+overlaps.size in 1..15)
        require(points.all {it.x>=0 && it.x<sourceWidth && it.y>=0 && it.y<sourceHeight})
        require(overlaps.all {it.left.toLong()+it.width<=sourceWidth && it.top.toLong()+it.height<=sourceHeight})
        require(if(markerStyle==ScanMarkerStyle.NUMBER_PIN)points.all {it.number!=null} && points.map {it.number}.distinct().size==points.size && overlaps.isEmpty()
            else points.all {it.number==null})
    }
    fun json()=JSONObject().put("reader",if(markerStyle==ScanMarkerStyle.NUMBER_PIN)"local-numberpin-v1" else "local-redpoint-v1").put("space","source_image_pixels")
        .put("markerStyle",markerStyle.name)
        .put("sourceWidth",sourceWidth).put("sourceHeight",sourceHeight).put("clearMarkerCount",points.size)
        .put("overlapGroupCount",overlaps.size).put("exactPlayerCount",JSONObject.NULL)
        .put("points",JSONArray().apply {points.forEach {put(it.json())}})
        .put("overlaps",JSONArray().apply {overlaps.forEach {put(it.json())}}).put("mapFit",mapFit.json())
    fun intel(roleId: String,areaAt: (Float,Float)->String?): RoleIntel {
        require(roleId in setOf("detector","awaken_detector"))
        val counts=points.mapNotNull {p->mapFit.project(p.x,p.y)?.let {(x,y)->areaAt(x,y)}}.groupingBy {it}.eachCount()
        require(markerStyle!=ScanMarkerStyle.NUMBER_PIN || roleId=="awaken_detector")
        val result=if(markerStyle==ScanMarkerStyle.NUMBER_PIN)"本地号码扫描候选：${points.mapNotNull {it.number}.sorted().joinToString("、") {"${it}号"}}；需核对原图，不是全场人数或普通视野目击"
            else "本地扫描候选：${points.size}个清晰图样"+
                if(overlaps.isEmpty())"；不是总存活人数，号码未知" else "、${overlaps.size}组重叠（数量未知）；不推断号码或总存活人数"
        return RoleIntel(roleId,IntelKind.SCAN,result,
            counts=counts,origin=IntelOrigin.VISION_MODEL,localScan=this)
    }
    companion object {
        fun read(j: JSONObject?): LocalScanSnapshot?=runCatching {
            j ?: return null
            val reader=j.getString("reader")
            require(reader in setOf("local-redpoint-v1","local-numberpin-v1") && j.getString("space")=="source_image_pixels")
            val p=j.getJSONArray("points");val o=j.getJSONArray("overlaps")
            LocalScanSnapshot(j.getInt("sourceWidth"),j.getInt("sourceHeight"),(0 until p.length()).map {i->p.getJSONObject(i).let {ScanSpot(it.getDouble("x").toFloat(),it.getDouble("y").toFloat(),it.getDouble("score").toFloat(),if(it.isNull("number"))null else it.getInt("number"))}},
                (0 until o.length()).map {i->o.getJSONObject(i).let {ScanOverlap(it.getInt("left"),it.getInt("top"),it.getInt("width"),it.getInt("height"))}},ScanMapFit.read(j.getJSONObject("mapFit")),
                if(reader=="local-numberpin-v1")ScanMarkerStyle.NUMBER_PIN else ScanMarkerStyle.ANONYMOUS_GLOW)
        }.getOrNull()
    }
}
