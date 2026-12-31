package com.gooseassist.harness.tools

import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.GameMaps
import kotlin.math.abs
import kotlin.math.hypot

data class RouteSegment(
    val room: String,
    val startMs: Long,
    val endMs: Long,
    val points: Int,
    val round: Int=0,
    val continuityGroup: Int=0,
    val breakBefore: Set<String> = emptySet(),
) {
    /** Only the span between supporting samples; never an inferred dwell or entry/exit time. */
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

data class RouteSampleBreak(val fromRound: Int,val toRound: Int,val fromMs: Long,val toMs: Long,val reasons: Set<String>)
data class RouteSampleSummary(val segments: List<RouteSegment>,val breaks: List<RouteSampleBreak>,
    val rawPointCount: Int,val usablePointCount: Int,val rejectedPointCount: Int,val duplicatePointCount: Int)

/** Shared conservative sampling rules. Invalid evidence is a barrier, not a point to bridge over. */
object RouteSummarizer {
    const val MAX_SAMPLE_GAP_MS=300L
    fun summarize(points: List<RoutePoint>,maxSegments: Int=Int.MAX_VALUE): List<RouteSegment> =
        summarize(points,maxSegments,false)
    fun summarize(points: List<RoutePoint>,maxSegments: Int,displayAreas:Boolean): List<RouteSegment> {
        require(maxSegments>0)
        return analyze(points,displayAreas).segments.take(maxSegments)
    }
    fun analyze(points: List<RoutePoint>): RouteSampleSummary = analyze(points,false)
    /** displayAreas=true 仅供玩家展示；默认保持严格已核定房间语义，供查询和证据工具使用。 */
    fun analyze(points: List<RoutePoint>,displayAreas:Boolean): RouteSampleSummary {
        val unique=points.distinct()
        val sorted=unique.sortedWith(compareBy<RoutePoint> {it.round}.thenBy {it.offsetMs}.thenBy {it.capturedAt})
        val segments = ArrayList<RouteSegment>()
        val breaks=ArrayList<RouteSampleBreak>()
        var previous: RoutePoint?=null;var lastValid: RoutePoint?=null
        var chain=0;var accepted=0;var rejected=0
        val pending=linkedSetOf<String>()
        for(group in sorted.groupBy {it.round to it.offsetMs}.values) {
            val point=group.singleOrNull()
            if(point==null || point.round<=0 || point.offsetMs<0 || point.capturedAt<0 || !point.confidence.isFinite() ||
                point.confidence<.45f || point.x !in 0f..1f || point.y !in 0f..1f || GameMaps.find(point.mapId)==null) {
                rejected+=group.size;previous=null;pending+=if(point==null)"AMBIGUOUS_TIMESTAMP" else "INVALID_SAMPLE";continue
            }
            val reasons=pending.toMutableSet();val old=lastValid;val prev=previous
            if(prev!=null) {
                if(prev.mapId!=point.mapId)reasons+="MAP_CHANGE"
                if(prev.round!=point.round)reasons+="ROUND_CHANGE"
                else {
                    val dt=point.offsetMs-prev.offsetMs;val captureDt=point.capturedAt-prev.capturedAt
                    if(prev.segment!=point.segment)reasons+="SEGMENT_CHANGE"
                    if(prev.motionEpoch!=point.motionEpoch)reasons+="MOTION_EPOCH_CHANGE"
                    if(dt>MAX_SAMPLE_GAP_MS)reasons+="SAMPLE_GAP"
                    if(captureDt>MAX_SAMPLE_GAP_MS)reasons+="CAPTURE_GAP"
                    if(dt<=0 || captureDt<=0 || (dt in 1..MAX_SAMPLE_GAP_MS && captureDt in 1..MAX_SAMPLE_GAP_MS && abs(dt-captureDt)>5))reasons+="CLOCK_DISCONTINUITY"
                    if(hypot((point.x-prev.x).toDouble(),(point.y-prev.y).toDouble())>maxOf(.025,captureDt.coerceAtLeast(0)*.0002))reasons+="POSITION_JUMP"
                }
            }
            if(old==null)reasons.clear()
            else if(old.round!=point.round)reasons+="ROUND_CHANGE"
            if(old!=null && reasons.isNotEmpty()) {
                chain++;breaks+=RouteSampleBreak(old.round,point.round,old.offsetMs,point.offsetMs,reasons.toSet())
            }
            val room=(if(displayAreas)GameMaps.displayArea(point.mapId,point.x,point.y) else GameMaps.area(point.mapId,point.x,point.y)) ?: "区域未确认";val last=segments.lastOrNull()
            if(last!=null && reasons.isEmpty() && last.round==point.round && last.room==room)
                segments[segments.lastIndex]=last.copy(endMs=point.offsetMs,points=last.points+1)
            else segments+=RouteSegment(room,point.offsetMs,point.offsetMs,1,point.round,chain,reasons.toSet())
            accepted++;previous=point;lastValid=point;pending.clear()
        }
        return RouteSampleSummary(segments,breaks,points.size,accepted,rejected,points.size-unique.size)
    }
}
