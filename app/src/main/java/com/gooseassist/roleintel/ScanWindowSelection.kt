package com.gooseassist.roleintel

import org.json.JSONObject
import kotlin.math.hypot

data class ScanWindowChoice(val windowId: String,val round: Int,val sampleCount: Int,val peakCount: Int,
    val candidate: ScanSample?,val status: String,val peakFirstMs: Long?,val peakLastMs: Long?,val closed: Boolean) {
    fun json()=JSONObject().put("windowId",windowId).put("round",round).put("sampleCount",sampleCount).put("peakClearCount",peakCount)
        .put("candidateSnapshotId",candidate?.snapshotId ?: JSONObject.NULL).put("status",status).put("peakFirstMs",peakFirstMs ?: JSONObject.NULL)
        .put("peakLastMs",peakLastMs ?: JSONObject.NULL).put("windowClosed",closed).put("allTargetsVisible",JSONObject.NULL)
        .put("limits","展开后候选来自同一段已保存原帧，不拼接不同时间的点；稳定图样不是身份对应，也不证明所有目标已显示。训练局固定7个点不作为通用人数规则。")
}

/** Keep raw sweep frames; review defaults to later, supported candidates instead of the first partial reveal.
 * The observation floor is a review guard, not a claimed game skill duration or a completeness certificate.
 */
object ScanWindowSelection {
    const val MIN_OBSERVATION_MS=2000L
    fun choose(samples: List<ScanSample>,entries: List<IntelEntry>): List<ScanWindowChoice> = samples
        .groupBy {listOf(it.event.gameId,it.event.round,it.intel.roleId,it.windowId,it.snapshot.markerStyle)}.map {(_,raw)->
            val rows=raw.sortedBy {it.event.offsetMs};val first=rows.first();val peak=rows.maxOf {it.snapshot.points.size}
            val end=entries.filter {e->e.event.gameId==first.event.gameId && e.event.round==first.event.round && e.intel.roleId==first.intel.roleId &&
                e.intel.scanCapture?.windowId==first.windowId && e.intel.scanCapture?.stage==ScanCaptureStage.WINDOW_CLOSED && e.event.offsetMs>=rows.last().event.offsetMs}
                .minByOrNull {it.event.offsetMs}
            val observedUntil=end?.event?.offsetMs ?: rows.last().event.offsetMs
            val base=ScanWindowChoice(first.windowId,first.event.round,rows.size,peak,null,"WAITING_FOR_EXPANSION",null,null,end!=null)
            if(first.capture==null)return@map base.copy(status="LEGACY_UNGROUPED")
            if(observedUntil-first.event.offsetMs<MIN_OBSERVATION_MS || peak==0)
                return@map base.copy(status=if(end==null)"WAITING_FOR_EXPANSION" else "INSUFFICIENT_EXPANSION_EVIDENCE")
            val peaks=rows.filter {it.snapshot.points.size==peak}
            val runs=mutableListOf<MutableList<ScanSample>>()
            for(s in peaks) {
                val run=runs.lastOrNull();val previous=run?.lastOrNull()
                if(previous!=null && s.event.offsetMs-previous.event.offsetMs<=1500 && similar(previous,s))run.add(s)
                else runs+=mutableListOf(s)
            }
            val stable=runs.filter {it.size>=2 && it.last().event.offsetMs-it.first().event.offsetMs>=500}
                .maxWithOrNull(compareBy<List<ScanSample>> {it.size}.thenBy {it.last().event.offsetMs-it.first().event.offsetMs})
            if(stable!=null) {
                val selected=stable[stable.size/2]
                base.copy(candidate=selected,status="STABLE_PEAK_CANDIDATE",peakFirstMs=stable.first().event.offsetMs,peakLastMs=stable.last().event.offsetMs)
            }else if(end!=null && end.intel.scanCapture?.boundary!=ScanBoundary.SOURCE_GAP) {
                val selected=peaks.maxBy {s->s.snapshot.points.map {it.score.toDouble()}.average()}
                base.copy(candidate=selected,status="SINGLE_PEAK_REQUIRES_REVIEW",peakFirstMs=selected.event.offsetMs,peakLastMs=selected.event.offsetMs)
            }else base.copy(status=if(end==null)"WAITING_FOR_STABLE_PEAK" else "INTERRUPTED_REQUIRES_REVIEW")
        }.sortedWith(compareBy<ScanWindowChoice> {it.round}.thenBy {it.peakFirstMs ?: Long.MAX_VALUE})

    /** Perfect spatial matching describes repeated pattern support; it never assigns player identities. */
    private fun similar(a: ScanSample,b: ScanSample): Boolean {
        if(a.snapshot.mapFit.width!=b.snapshot.mapFit.width || a.snapshot.mapFit.height!=b.snapshot.mapFit.height ||
            a.snapshot.points.size!=b.snapshot.points.size || a.snapshot.overlaps.isNotEmpty() || b.snapshot.overlaps.isNotEmpty())return false
        val pa=a.snapshot.points.map {p->a.snapshot.mapFit.project(p.x,p.y) ?: return false}
        val pb=b.snapshot.points.map {p->b.snapshot.mapFit.project(p.x,p.y) ?: return false}
        val matched=IntArray(pb.size) {-1}
        fun augment(i: Int,seen: BooleanArray): Boolean {
            for(j in pb.indices)if(!seen[j] && a.snapshot.points[i].number==b.snapshot.points[j].number &&
                hypot(pa[i].first-pb[j].first,pa[i].second-pb[j].second)<=.015f) {
                seen[j]=true
                if(matched[j]<0 || augment(matched[j],seen)) {matched[j]=i;return true}
            }
            return false
        }
        return pa.indices.all {augment(it,BooleanArray(pb.size))}
    }
}
