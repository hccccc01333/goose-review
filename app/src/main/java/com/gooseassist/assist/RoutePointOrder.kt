package com.gooseassist.assist

/** Capture order, not arrival order, determines replay segments. Legacy explicit segments remain barriers. */
object RoutePointOrder {
    private fun sourceBarrier(before: RoutePoint,after: RoutePoint): Boolean =
        before.round!=after.round || before.mapId!=after.mapId || after.breakBefore==true && after.interruptedAfter==null ||
            (before.breakBefore==null || after.breakBefore==null) && before.segment!=after.segment ||
            after.interruptedAfter?.let {before.capturedAt<=it && it<after.capturedAt}==true

    fun breaks(before: RoutePoint,after: RoutePoint,geometry: RouteGeometry?=MapAreaMasks.geometry(before.mapId)): Boolean {
        if(sourceBarrier(before,after))return true
        if(geometry!=null)return !geometry.canLink(before.x,before.y,after.x,after.y,after.capturedAt-before.capturedAt,
            RouteImageMotion.supports(before,after,geometry))
        return before.motionEpoch!=after.motionEpoch || after.capturedAt-before.capturedAt !in 1..300 ||
            kotlin.math.hypot((after.x-before.x).toDouble(),(after.y-before.y).toDouble())>
                maxOf(.025,(after.capturedAt-before.capturedAt)*.0002)
    }

    /** A unique local re-registration can reconnect recent anchored flow once the next
     * actual image confirms its new chain. No forward observation means no such recovery. */
    private fun anchoredRegistration(points: List<RoutePoint>,index: Int,map: RouteGeometry,
        boundaries: java.util.TreeSet<Long>): Boolean {
        if(index<2 || index>=points.lastIndex)return false
        val before=points[index-1];val point=points[index];val next=points[index+1]
        // Two high-score dim registrations may straddle a flow reset. Require
        // actual measured motion along the same line on BOTH sides of the gap.
        if(RouteImageMotion.kind(before.source)=="direct_dim" && RouteImageMotion.kind(point.source)=="direct_dim" &&
            before.motionEpoch!=point.motionEpoch && before.confidence>=.95f && point.confidence>=.95f &&
            point.capturedAt-before.capturedAt in 1..160 && !sourceBarrier(before,point)) {
            val prior=points[index-2]
            val barrier=boundaries.ceiling(prior.capturedAt)
            val dx=(point.x-before.x)*map.width
            val dy=(point.y-before.y)*map.height
            val distance=kotlin.math.hypot(dx,dy)
            fun agrees(a:RoutePoint,b:RoutePoint):Boolean {
                val x=(b.x-a.x)*map.width
                val y=(b.y-a.y)*map.height
                val length=kotlin.math.hypot(x,y)
                return length>=1f && x*dx+y*dy>=.95f*length*distance &&
                    !sourceBarrier(a,b) && a.motionEpoch==b.motionEpoch && b.capturedAt-a.capturedAt in 1..200 &&
                    RouteImageMotion.supports(a,b,map) && map.clear(a.x,a.y,b.x,b.y)
            }
            return (barrier==null || barrier>=next.capturedAt) && distance<=24f &&
                agrees(prior,before) && agrees(point,next)
        }
        // A current-frame registration can also start a new motion epoch.
        // Require high confidence, an anchored incoming chain, follow-up pixels
        // and a small correction. Larger jumps (including vents) remain gaps.
        val current=RouteImageMotion.kind(point.source)=="registered_current" && point.confidence>=.85f &&
            point.capturedAt-before.capturedAt in 1..350 &&
            kotlin.math.hypot((point.x-before.x)*map.width,(point.y-before.y)*map.height)<=20f
        if(RouteImageMotion.kind(before.source) !in setOf("flow","wall_flow","recovered_flow_async") ||
            (!current && RouteImageMotion.kind(point.source)!="direct") ||
            before.motionEpoch==point.motionEpoch || sourceBarrier(before,point) || sourceBarrier(point,next))return false
        if(point.capturedAt-before.capturedAt !in 1..750 ||
            kotlin.math.abs((point.x-before.x)*map.width)>24 || kotlin.math.abs((point.y-before.y)*map.height)>24)return false
        if(!RouteImageMotion.supports(point,next,map) || !map.clear(point.x,point.y,next.x,next.y))return false
        for(anchorIndex in index-2 downTo 0) {
            val anchor=points[anchorIndex]
            if(before.capturedAt-anchor.capturedAt>750 || anchor.round!=before.round || anchor.mapId!=before.mapId ||
                anchor.motionEpoch!=before.motionEpoch)return false
            val after=points[anchorIndex+1]
            if(sourceBarrier(anchor,after) || !RouteImageMotion.supports(anchor,after,map) ||
                !map.clear(anchor.x,anchor.y,after.x,after.y))return false
            if(RouteImageMotion.kind(anchor.source) in setOf("registered","registered_async","recovered_async","registered_current","direct")) {
                val boundary=boundaries.ceiling(anchor.capturedAt)
                return boundary==null || boundary>=next.capturedAt
            }
        }
        return false
    }

    fun canonical(points: List<RoutePoint>,geometry: (String)->RouteGeometry?=MapAreaMasks::geometry): List<RoutePoint> {
        val ordered=points.sortedWith(compareBy<RoutePoint> {it.round}.thenBy {it.capturedAt})
            .distinctBy {it.round to it.capturedAt}.toMutableList()
        val boundaries=java.util.TreeSet(ordered.mapNotNull {it.interruptedAfter})
        val measurements=ordered.toList()
        // Resolve only sub-pixel/edge inconsistencies backed by actual positions on both
        // sides. Keep raw file records intact; canonical views/reloads are deterministic.
        for(index in 1 until ordered.lastIndex) {
            val before=ordered[index-1];val point=ordered[index];val after=ordered[index+1]
            if(sourceBarrier(before,point) || sourceBarrier(point,after) ||
                point.capturedAt-before.capturedAt !in 1..750 || after.capturedAt-point.capturedAt !in 1..750)continue
            val boundary=boundaries.ceiling(before.capturedAt)
            if(boundary!=null && boundary<after.capturedAt)continue
            val map=geometry(point.mapId) ?: continue
            if(map.clear(before.x,before.y,point.x,point.y) && map.clear(point.x,point.y,after.x,after.y))continue
            val fitted=map.refineCorner(before.x,before.y,point.x,point.y,after.x,after.y) ?: continue
            val candidate=point.copy(x=fitted.x,y=fitted.y)
            if(!breaks(before,candidate,map) && !breaks(candidate,after,map))ordered[index]=candidate
        }
        for(index in 1 until ordered.lastIndex) {
            val before=ordered[index-1];val point=ordered[index]
            val map=geometry(point.mapId) ?: continue
            if(map.clear(before.x,before.y,point.x,point.y))continue
            RouteCornerRefinement.reconcile(ordered,measurements,index,map,
                allowed={a,b-> !sourceBarrier(a,b) && b.capturedAt-a.capturedAt in 1..1500 &&
                    boundaries.ceiling(a.capturedAt)?.let {it>=b.capturedAt}!=false},
                follows={a,b-> !breaks(a,b,map)})
        }
        var segment=0
        return ordered.mapIndexed {index,point->
            if(index>0) {
                val before=ordered[index-1]
                val boundary=boundaries.ceiling(before.capturedAt)
                val map=geometry(before.mapId)
                val broken=if(map!=null && !sourceBarrier(before,point) && anchoredRegistration(ordered,index,map,boundaries))
                    !map.canLink(before.x,before.y,point.x,point.y,point.capturedAt-before.capturedAt,true)
                    else breaks(before,point,map)
                if(broken || boundary!=null && boundary<point.capturedAt)segment++
            }
            point.copy(segment=segment)
        }
    }
}
