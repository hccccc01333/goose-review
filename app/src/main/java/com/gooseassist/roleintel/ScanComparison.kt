package com.gooseassist.roleintel

import com.gooseassist.assist.ShipRooms
import com.gooseassist.harness.events.GameEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

data class ScanSample(val event: GameEvent,val intel: RoleIntel) {
    val snapshot get()=intel.localScan!!
    val capture get()=intel.scanCapture
    val snapshotId: String get() {
        val source=capture?.let {c->c.windowId?.let {w->c.sourceSequence?.let {s->"$w-s$s"}}}
            ?: java.security.MessageDigest.getInstance("SHA-256").digest(event.note.toByteArray(Charsets.UTF_8)).take(12).joinToString("") {"%02x".format(it.toInt() and 255)}
        return "scan:${event.gameId}:${event.round}:${intel.roleId}:${event.offsetMs}:$source"
    }
    val windowId get()=capture?.windowId ?: "legacy-$snapshotId"
}
data class ScanPairPoint(val index: Int,val x: Float,val y: Float,val area: String?,val number: Int?) {
    fun json()=JSONObject().put("index",index).put("x",x).put("y",y).put("area",area).put("number",number)
}
data class ScanPairComparison(val before: ScanSample,val after: ScanSample,val beforePoints: List<ScanPairPoint>,val afterPoints: List<ScanPairPoint>) {
    val numbered get()=before.snapshot.markerStyle==ScanMarkerStyle.NUMBER_PIN && after.snapshot.markerStyle==ScanMarkerStyle.NUMBER_PIN
    fun candidates(index: Int): List<ScanPairPoint> {
        val point=beforePoints.firstOrNull {it.index==index} ?: return emptyList()
        return afterPoints.filter { !numbered || it.number==point.number }
            .sortedBy {hypot((it.x-point.x)*before.snapshot.mapFit.width,(it.y-point.y)*before.snapshot.mapFit.height)}
    }
    fun json(): JSONObject {
        fun counts(p: List<ScanPairPoint>)=p.mapNotNull {it.area}.groupingBy {it}.eachCount()
        val a=counts(beforePoints);val b=counts(afterPoints)
        return JSONObject().put("beforeEventId",before.event.id).put("afterEventId",after.event.id)
            .put("beforeSnapshotId",before.snapshotId).put("afterSnapshotId",after.snapshotId)
            .put("fromMs",before.event.offsetMs).put("toMs",after.event.offsetMs).put("elapsedMs",after.event.offsetMs-before.event.offsetMs)
            .put("mapId","mother_goose_reference_v2").put("coordinateSpace","reference_normalized")
            .put("before",JSONArray(beforePoints.map {it.json()})).put("after",JSONArray(afterPoints.map {it.json()}))
            .put("beforeOverlapGroups",before.snapshot.overlaps.size).put("afterOverlapGroups",after.snapshot.overlaps.size)
            .put("beforeUnprojectedPointCount",before.snapshot.points.size-beforePoints.size).put("afterUnprojectedPointCount",after.snapshot.points.size-afterPoints.size)
            .put("regionalDetections",JSONArray((a.keys+b.keys).sorted().map {area->JSONObject().put("area",area)
                .put("beforeDetected",a[area] ?: 0).put("afterDetected",b[area] ?: 0).put("deltaDetected",(b[area] ?: 0)-(a[area] ?: 0))}))
            .put("association",if(numbered)"SAME_DISPLAYED_NUMBER_CANDIDATE" else "UNIDENTIFIED_MANY_TO_MANY")
            .put("beforeObservedNumbers",JSONArray(before.snapshot.points.mapNotNull {it.number})).put("afterObservedNumbers",JSONArray(after.snapshot.points.mapNotNull {it.number}))
            .put("pointCandidates",JSONArray(beforePoints.map {point->JSONObject().put("beforeIndex",point.index)
                .put("afterIndices",JSONArray(candidates(point.index).map {it.index})).put("nearestIsIdentity",false)}))
            .put("onlyBeforeNumbers",JSONArray(if(numbered)before.snapshot.points.mapNotNull {it.number}-after.snapshot.points.mapNotNull {it.number}.toSet() else emptyList<Int>()))
            .put("onlyAfterNumbers",JSONArray(if(numbered)after.snapshot.points.mapNotNull {it.number}-before.snapshot.points.mapNotNull {it.number}.toSet() else emptyList<Int>()))
            .put("limits","区域数字是读到的清晰图样数，未读到不是0人；重叠组数量未知。点序号只在一帧内有效，最近位置不等于同一个人。候选位移是两次端点差，不是已走路线、速度上限或死亡证据。号码仅表示两次画面出现相同标签，仍需核对候选原图；匿名到号码图样不能反向补认身份。")
    }
}

object ScanComparison {
    fun samples(events: List<GameEvent>,round: Int?=null,throughMs: Long=Long.MAX_VALUE): List<ScanSample> =
        RoleIntelAnalysis.entries(events).filter {it.intel.kind==IntelKind.SCAN && it.intel.roleId in setOf("detector","awaken_detector") &&
            it.intel.localScan!=null && (it.intel.scanCapture==null || it.intel.scanCapture.stage==ScanCaptureStage.SNAPSHOT) &&
            it.event.round>0 && it.event.offsetMs>=0 && (round==null || it.event.round==round) && it.event.offsetMs<=throughMs}.map {ScanSample(it.event,it.intel)}.distinctBy {it.snapshotId}

    fun compare(samples: List<ScanSample>): List<ScanPairComparison> {
        require(samples.size in 2..6 && samples.map {it.snapshotId}.distinct().size==samples.size) {"请选择2—6张不同扫描快照"}
        require(samples.first().event.gameId!=null && samples.map {it.event.gameId}.distinct().size==1 && samples.first().event.round>0 &&
            samples.map {it.event.round}.distinct().size==1 && samples.all {it.event.offsetMs>=0}) {"只能比较已确认的同一局同一轮，会议后的重置不作为移动"}
        require(samples.map {it.snapshot.mapFit.width to it.snapshot.mapFit.height}.distinct().size==1) {"地图参考不同，不能比较位移"}
        val ordered=samples.sortedBy {it.event.offsetMs}
        require(ordered.zipWithNext().all {(a,b)->b.event.offsetMs>a.event.offsetMs}) {"相同时刻的快照不能推断时间变化"}
        fun points(s: ScanSample)=s.snapshot.points.mapIndexedNotNull {i,p->s.snapshot.mapFit.project(p.x,p.y)?.let {(x,y)->ScanPairPoint(i,x,y,ShipRooms.area(x,y),p.number)}}
        return ordered.zipWithNext().map {(a,b)->ScanPairComparison(a,b,points(a),points(b))}
    }

    /** Metadata is associated only with an existing, earlier player declaration in the same game/round/role. */
    fun declaredUse(sample: ScanSample,entries: List<IntelEntry>,throughMs: Long=Long.MAX_VALUE): String? {
        val use=sample.capture?.useId ?: return null
        return use.takeIf {entries.any {row->row.event.gameId==sample.event.gameId && row.event.round==sample.event.round &&
            row.event.offsetMs<=minOf(throughMs,sample.event.offsetMs) && row.intel.roleId==sample.intel.roleId && row.intel.origin==IntelOrigin.MANUAL &&
            row.intel.scanCapture?.stage==ScanCaptureStage.USE_DECLARED && row.intel.scanCapture.useId==use}}
    }
}
