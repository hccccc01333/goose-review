package com.gooseassist.assist

data class RoutePoint(val round: Int, val capturedAt: Long, val offsetMs: Long, val wallClock: Long,
    val x: Float, val y: Float, val confidence: Float, val source: String, val segment: Int,
    val relativeX: Float?=null,val relativeY: Float?=null,val motionEpoch: Long=0,val mapId: String=GameMaps.SHIP,
    val breakBefore: Boolean?=null,val interruptedAfter: Long?=null)

/** Preserve sampled turns and low-score positions; geometry and explicit source boundaries govern links. */
class ContinuousRoute(private val maxPoints: Int=300000,
    private val geometry: (String)->RouteGeometry?=MapAreaMasks::geometry) {
    private val points=java.util.TreeMap<Long,RoutePoint>()
    private var segment=0
    private var endedAt=Long.MAX_VALUE
    private var interruptAfter: Long?=null
    private var cached: List<RoutePoint>?=null
    private val roundCache=mutableMapOf<Int,List<RoutePoint>>()
    private fun invalidate() {cached=null;roundCache.clear()}
    @Synchronized fun append(round: Int, atMs: Long, offsetMs: Long, wallClock: Long,
        x: Float,y: Float,confidence: Float,source: String,relativeX: Float?=null,relativeY: Float?=null,motionEpoch: Long=0,mapId: String=GameMaps.SHIP): RoutePoint? {
        if (atMs>=endedAt || x !in 0f..1f || y !in 0f..1f || GameMaps.find(mapId)==null) return null
        if(points.containsKey(atMs))return null
        val map=geometry(mapId)
        val fitted=map?.fit(x,y)
        if(map!=null && fitted==null)return null
        val previous=points.lowerEntry(atMs)?.value
        val boundary=interruptAfter?.takeIf {atMs>it}
        val explicit=boundary!=null
        if(explicit)interruptAfter=null
        val candidate=RoutePoint(round,atMs,offsetMs,wallClock,fitted?.x ?: x,fitted?.y ?: y,
            confidence.takeIf {it.isFinite()}?.coerceIn(0f,1f) ?: 0f,source,previous?.segment ?: segment,
            relativeX,relativeY,motionEpoch,mapId,explicit,boundary)
        val point=if(previous!=null && (explicit || RoutePointOrder.breaks(previous,candidate,map)))candidate.copy(segment=previous.segment+1) else candidate
        segment=maxOf(segment,point.segment)
        points[atMs]=point
        invalidate()
        while(points.size>maxPoints)points.pollFirstEntry()
        return point
    }
    @Synchronized fun snapshot(round: Int): List<RoutePoint> = roundCache.getOrPut(round) {
        RoutePointOrder.canonical(points.values.filter {it.round==round},geometry)
    }
    @Synchronized fun allPoints(): List<RoutePoint> = cached ?: RoutePointOrder.canonical(points.values.toList(),geometry).also {cached=it}
    @Synchronized fun rounds(): List<Int> = points.values.map {it.round}.distinct().sorted()
    /** OCR may complete after newer vision results. Remove those from the live route and
     * reject later arrivals at/after the source death instant; raw disk archives stay intact. */
    @Synchronized fun stopAt(atMs: Long) {
        endedAt=minOf(endedAt,atMs)
        points.tailMap(endedAt,true).clear()
        interrupt()
    }
    /** An explicit alive correction reopens future recording; the unobserved interval stays a gap. */
    @Synchronized fun resumeRecording() {endedAt=Long.MAX_VALUE;interrupt()}
    @Synchronized fun clear() { points.clear();segment=0;endedAt=Long.MAX_VALUE;interruptAfter=null;invalidate() }
    @Synchronized fun interrupt() {segment++;interruptAfter=points.lastEntry()?.key ?: Long.MIN_VALUE;invalidate()}
}
