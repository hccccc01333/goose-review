package com.gooseassist.assist

/** Reconcile adjacent measurements together, inside the existing 3px registration error.
 * Translate a short run coherently: measured motion within the run is unchanged. Both
 * outside neighbours stay fixed. No new observations or paths around unseen walls. */
internal object RouteCornerRefinement {
    private val offsets=buildList {
        for(dx in -6..6)for(dy in -6..6)if(dx*dx+dy*dy<=36)add(dx*.5f to dy*.5f)
    }.sortedBy {(x,y)->x*x+y*y}

    fun reconcile(points: MutableList<RoutePoint>,measurements: List<RoutePoint>,index: Int,
        geometry: RouteGeometry,allowed: (RoutePoint,RoutePoint)->Boolean,
        follows: (RoutePoint,RoutePoint)->Boolean): Boolean {
        if(index<1 || index>=points.lastIndex || !allowed(points[index-1],points[index]))return false
        val start=maxOf(1,index-3);val end=minOf(points.lastIndex-1,index+3)
        val runs=buildList {
            for(first in start..index)for(last in maxOf(first,index-1)..end) {
                if((first-1..last).all {allowed(points[it],points[it+1])})add(first..last)
            }
        }.sortedBy {it.count()}
        var bestScore=Float.POSITIVE_INFINITY
        var bestRun: IntRange?=null;var bestPoints: List<RoutePoint>?=null
        fun search(proposals: List<Pair<Float,Float>>) {for((dx,dy) in proposals) {
            val error=dx*dx+dy*dy
            if(error*1.5f>=bestScore)break
            val candidates=(start..end).map {i->measurements[i].let {p->
                p.copy(x=p.x+dx/geometry.width,y=p.y+dy/geometry.height).takeIf {geometry.inside(it.x,it.y)}
            }}
            val a=candidates.getOrNull(index-1-start);val b=candidates.getOrNull(index-start)
            if(!(a!=null && follows(a,points[index]) || b!=null && follows(points[index-1],b) ||
                    a!=null && b!=null && follows(a,b)))continue
            for(run in runs) {
                val score=error*(run.count()+.5f)
                if(score>=bestScore)continue
                fun at(i: Int)=if(i in run)candidates[i-start] else points[i]
                if((run.first-1..run.last).all {i->
                        val a=at(i);val b=at(i+1);a!=null && b!=null && follows(a,b)}) {
                    bestScore=score;bestRun=run;bestPoints=run.map {checkNotNull(at(it))}
                }
            }
        }}
        search(offsets)
        if(bestRun==null)search(geometry.edgeTranslations(points[index-1].x,points[index-1].y,points[index].x,points[index].y))
        val run=bestRun ?: return adjustPair(points,measurements,index,geometry,allowed,follows)
        for((i,point) in run.zip(checkNotNull(bestPoints)))points[i]=point
        return true
    }

    // A common translation can fail at the inside of a corner. Allow separate
    // subpixel corrections only on a short uninterrupted, measured flow chain.
    private fun adjustPair(points:MutableList<RoutePoint>,raw:List<RoutePoint>,i:Int,g:RouteGeometry,
        allowed:(RoutePoint,RoutePoint)->Boolean,follows:(RoutePoint,RoutePoint)->Boolean):Boolean {
        if(i<2 || i>=points.lastIndex)return false
        val epoch=raw[i].motionEpoch
        if(epoch==0L || (i-2..i).any { j ->
            val a=raw[j];val b=raw[j+1]
            a.motionEpoch!=epoch || b.motionEpoch!=epoch || !allowed(a,b) ||
                b.capturedAt-a.capturedAt !in 1..250 || !RouteImageMotion.supports(a,b,g)
        })return false
        val a=raw[i-1];val b=raw[i]
        if(kotlin.math.hypot((a.x-b.x)*g.width,(a.y-b.y)*g.height)>16f)return false
        fun nearby(p:RoutePoint)=offsets.mapNotNull { (x,y) ->
            p.copy(x=p.x+x/g.width,y=p.y+y/g.height).takeIf {g.inside(it.x,it.y)}
        }
        val left=nearby(a).filter {follows(points[i-2],it) && RouteImageMotion.supports(points[i-2],it,g)}
        val right=nearby(b).filter {follows(it,points[i+1]) && RouteImageMotion.supports(it,points[i+1],g)}
        fun cost(p:RoutePoint,q:RoutePoint):Float {
            val x=(p.x-q.x)*g.width;val y=(p.y-q.y)*g.height
            return x*x+y*y
        }
        var best=Float.POSITIVE_INFINITY
        for(u in left)for(v in right) {
            val score=cost(a,u)+cost(b,v)
            if(score<best && RouteImageMotion.supports(u,v,g) && follows(u,v)) {
                best=score
                points[i-1]=u
                points[i]=v
            }
        }
        return best.isFinite()
    }
}
