package com.gooseassist.roleintel

import java.util.BitSet
import kotlin.math.*

/** Tolerances are explicit model assumptions, not calibrated probability intervals. */
sealed interface TrackerConstraint {
    val offsetMs: Long
    val sourceId: String
    fun evaluator(graph: WalkGraph): (Int)->Boolean
    fun accepts(graph: WalkGraph,node: Int)=evaluator(graph)(node)
    data class Bearing(override val offsetMs: Long,override val sourceId: String,val ray: TrackerRay,
        val halfAngleDegrees: Float=15f,val originErrorWorld: Float=.5f): TrackerConstraint {
        init {require(offsetMs>=0 && halfAngleDegrees in .1f..45f && originErrorWorld>=0 && originErrorWorld.isFinite())}
        override fun evaluator(graph: WalkGraph): (Int)->Boolean {
            if(ray.mapId!=graph.grid.mapId)return {false}
            val origin=graph.grid.world(ray.x,ray.y);val end=graph.grid.world(ray.endX,ray.endY)
            val vx=end.x-origin.x;val vy=end.y-origin.y;val length=hypot(vx,vy)
            if(length<1e-6)return {false}
            val radius=originErrorWorld+graph.cellRadius
            val angle=halfAngleDegrees*PI/180
            val cosine=cos(angle).toFloat();val sine=sin(angle).toFloat()
            val slope=sine/cosine
            return {node->
                val dx=graph.x[node]-origin.x;val dy=graph.y[node]-origin.y
                val along=(vx*dx+vy*dy)/length
                val across=abs(vx*dy-vy*dx)/length
                // Euclidean distance to the forward cone (including its tip),
                // expanded by origin error and the node's cell radius.
                if(along>=0 && across<=slope*along)true
                else if(along*cosine+across*sine>=0)across*cosine-along*sine<=radius
                else hypot(along,across)<=radius
            }
        }
    }
    data class Sighting(override val offsetMs: Long,override val sourceId: String,val referenceX: Float,val referenceY: Float,
        val radiusWorld: Float): TrackerConstraint {
        init {require(offsetMs>=0 && referenceX in 0f..1f && referenceY in 0f..1f && radiusWorld>=0 && radiusWorld.isFinite())}
        override fun evaluator(graph: WalkGraph): (Int)->Boolean {
            val p=graph.grid.world(referenceX,referenceY)
            return {node->hypot(graph.x[node]-p.x,graph.y[node]-p.y)<=radiusWorld+graph.cellRadius}
        }
    }
}

data class TrackerCandidateFrame(val offsetMs: Long,val possible: BitSet,val sourceIds: List<String>,val hasSighting: Boolean)
data class TrackerPathSample(val offsetMs: Long,val node: Int)
data class TrackerRouteResult(val status: String,val frames: List<TrackerCandidateFrame> = emptyList(),
    val example: List<TrackerPathSample> = emptyList(),val links: List<IntArray> = emptyList(),val corridor: BitSet = BitSet(),
    val maxSpeedWorld: Float,val conflictAtMs: Long?=null,val inputCount: Int=0,val truncated: Boolean=false,
    val stationaryFocus: BitSet=BitSet(),val displayFromMs: Long=0,val displayPathSupported: Boolean=true) {
    val uniqueSampleCount get()=frames.count {it.possible.cardinality()==1}
    /** Display priority is conditional, never a replacement for the feasible moving sets. */
    val displayCandidates get()=if(!stationaryFocus.isEmpty)stationaryFocus else frames.lastOrNull()?.possible ?: BitSet()
    // A feasible witness before the first direction is not an observed target route.
    val displayExample get()=if(displayPathSupported)example.filter {it.offsetMs>=displayFromMs} else emptyList()
    val displayLinks get()=if(displayPathSupported)links.filterIndexed {i,_->
        example[i].offsetMs>=displayFromMs && example[i+1].offsetMs>=displayFromMs
    } else emptyList()
}

/** Exact forward/backward feasible sets on the supplied discrete graph and bounds.
 * The returned example is one feasible shortest-link witness, never an asserted real trajectory.
 */
object TrackerRouteSolver {
    fun solve(graph: WalkGraph,input: List<TrackerConstraint>,maxSpeedWorld: Float,
              throughMs: Long=Long.MAX_VALUE,check: ()->Unit={},preferLowMotion: Boolean=false,includeHistoryCorridor:Boolean=true): TrackerRouteResult {
        require(maxSpeedWorld.isFinite() && maxSpeedWorld>0 && maxSpeedWorld<=100)
        require(throughMs>=0)
        val observations=input.filter {it.offsetMs<=throughMs}.sortedBy {it.offsetMs}
        if(observations.isEmpty())return TrackerRouteResult("NO_OBSERVATIONS",maxSpeedWorld=maxSpeedWorld)
        if(observations.size>1600)return TrackerRouteResult("BUDGET_EXCEEDED",maxSpeedWorld=maxSpeedWorld,inputCount=observations.size,truncated=true)
        val grouped=observations.groupBy {it.offsetMs}.entries.toList()
        val forward=mutableListOf<BitSet>()
        fun budget(a: Int,b: Int)=((grouped[b].key-grouped[a].key)/1000.0*maxSpeedWorld).toFloat()
        for((i,entry) in grouped.withIndex()) {
            check()
            val predicates=entry.value.map {it.evaluator(graph)}
            val candidates=if(i==0)graph.all() else graph.reachable(forward.last(),budget(i-1,i),check)
            var node=candidates.nextSetBit(0)
            while(node>=0) {
                if(node%1024==0)check()
                if(predicates.any {!it(node)})candidates.clear(node)
                node=candidates.nextSetBit(node+1)
            }
            if(candidates.isEmpty)return TrackerRouteResult("NO_ORDINARY_PATH",maxSpeedWorld=maxSpeedWorld,
                conflictAtMs=entry.key,inputCount=observations.size)
            forward+=candidates
        }
        val smooth=forward.map {it.clone() as BitSet}.toMutableList()
        for(i in smooth.lastIndex-1 downTo 0) {
            check()
            smooth[i].and(graph.reachable(smooth[i+1],budget(i,i+1),check))
        }
        val frames=grouped.mapIndexed {i,e->TrackerCandidateFrame(e.key,smooth[i],e.value.map {it.sourceId},e.value.any {it is TrackerConstraint.Sighting})}
        val bearings=observations.filterIsInstance<TrackerConstraint.Bearing>()
        val displayFrom=if(preferLowMotion)bearings.firstOrNull()?.offsetMs ?: Long.MAX_VALUE else 0
        val directionalBaseline=!preferLowMotion || hasParallax(graph,observations)
        val stationary=BitSet(graph.size)
        var stationaryFrom=frames.size
        if(preferLowMotion && directionalBaseline) {
            // Earlier sightings may establish reachability, but cannot force movement
            // during a later set of converging directions. Keep the longest feasible
            // stationary suffix, including any sightings inside that suffix.
            val common=graph.all()
            for(i in smooth.lastIndex downTo 0) {
                if(frames[i].offsetMs<displayFrom)break
                check()
                common.and(smooth[i])
                if(common.isEmpty)break
                stationary.clear();stationary.or(common);stationaryFrom=i
            }
            if(stationaryFrom==frames.size || !hasParallax(graph,observations.filter {it.offsetMs>=frames[stationaryFrom].offsetMs})) {
                stationary.clear();stationaryFrom=frames.size
            }
        }
        // Select a deterministic witness backwards. Every chosen node remains
        // forward-reachable and has a valid suffix, so no beam pruning is needed.
        val chosen=IntArray(frames.size)
        chosen[chosen.lastIndex]=if(stationary.isEmpty)smooth.last().nextSetBit(0) else
            bestStationary(graph,observations.filter {it.offsetMs>=frames[stationaryFrom].offsetMs},stationary,check)
        val links=MutableList(max(0,frames.size-1)) {IntArray(0)}
        for(i in chosen.lastIndex-1 downTo 0) {
            check()
            if(!stationary.isEmpty && i>=stationaryFrom) {chosen[i]=chosen[i+1];links[i]=intArrayOf(chosen[i]);continue}
            val seed=BitSet(graph.size).apply {set(chosen[i+1])}
            val distances=graph.expand(seed,budget(i,i+1),parents=true,check=check)
            var node=smooth[i].nextSetBit(0);var best=-1;var bestDistance=Float.POSITIVE_INFINITY
            while(node>=0) {
                if(distances.distance[node]<bestDistance) {best=node;bestDistance=distances.distance[node]}
                node=smooth[i].nextSetBit(node+1)
            }
            kotlin.check(best>=0) {"Feasible-set witness lost its predecessor"}
            chosen[i]=best
            val link=mutableListOf(best);var at=best
            while(at!=chosen[i+1]) {at=distances.parents!![at];kotlin.check(at>=0);link+=at}
            links[i]=link.toIntArray()
        }
        // Union of all cells reachable between some feasible endpoints within
        // each interval. This retains detours/branches the witness does not use.
        val corridor=BitSet(graph.size)
        if(includeHistoryCorridor)smooth.forEach {corridor.or(it)}
        for(i in 0 until (if(includeHistoryCorridor)frames.lastIndex else 0)) {
            check()
            val limit=budget(i,i+1)
            val a=graph.expand(smooth[i],limit,check=check).distance
            val b=graph.expand(smooth[i+1],limit,check=check).distance
            for(node in 0 until graph.size)if(a[node]+b[node]<=limit+1e-5f)corridor.set(node)
        }
        return TrackerRouteResult("CONDITIONAL_WALKING_CANDIDATES",frames,
            chosen.mapIndexed {i,node->TrackerPathSample(frames[i].offsetMs,node)},links,corridor,maxSpeedWorld,
            inputCount=observations.size,stationaryFocus=stationary,displayFromMs=displayFrom,displayPathSupported=directionalBaseline)
    }
    private fun hasParallax(g:WalkGraph,input:List<TrackerConstraint>):Boolean {
        val rays=input.filterIsInstance<TrackerConstraint.Bearing>()
        if(rays.size<3 || rays.last().offsetMs-rays.first().offsetMs<1000)return false
        val first=rays.first();val a=g.grid.world(first.ray.x,first.ray.y);val ae=g.grid.world(first.ray.endX,first.ray.endY)
        val ax=ae.x-a.x;val ay=ae.y-a.y;val al=hypot(ax,ay)
        return rays.any {r->
            val b=g.grid.world(r.ray.x,r.ray.y);val be=g.grid.world(r.ray.endX,r.ray.endY)
            val bx=be.x-b.x;val by=be.y-b.y;val bl=hypot(bx,by)
            hypot(a.x-b.x,a.y-b.y)>=1f && al>0 && bl>0 && abs(ax*by-ay*bx)/(al*bl)>.139f
        }
    }
    private fun bestStationary(g:WalkGraph,input:List<TrackerConstraint>,cells:BitSet,check:()->Unit):Int {
        val rays=input.filterIsInstance<TrackerConstraint.Bearing>().map {r->
            val a=g.grid.world(r.ray.x,r.ray.y);val b=g.grid.world(r.ray.endX,r.ray.endY)
            val length=hypot(b.x-a.x,b.y-a.y)
            floatArrayOf(a.x,a.y,(b.x-a.x)/length,(b.y-a.y)/length)
        }
        var best=cells.nextSetBit(0);var score=Double.POSITIVE_INFINITY;var n=best
        while(n>=0) {
            if(n%256==0)check()
            val value=rays.sumOf {r->
                val x=g.x[n]-r[0];val y=g.y[n]-r[1];val cross=r[2]*y-r[3]*x
                (cross*cross/max(1e-6f,x*x+y*y)).toDouble()
            }
            if(value<score) {score=value;best=n}
            n=cells.nextSetBit(n+1)
        }
        return best
    }
}
