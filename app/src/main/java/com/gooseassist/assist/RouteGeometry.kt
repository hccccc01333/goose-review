package com.gooseassist.assist

import com.gooseassist.roleintel.WalkGrid
import com.gooseassist.roleintel.WorldPoint
import kotlin.math.*

/** Geometry, rather than a registration score, decides whether a route point is usable.
 * The small pixel tolerance corrects registration noise at a cell edge; it cannot pull a
 * pose out of the void or across a room. Static walk cells do not establish special movement. */
class RouteGeometry(val grid: WalkGrid,val width: Int,val height: Int) {
    init {require(width>0 && height>0)}
    // The matcher uses a 4px RANSAC residual. Two readings carry two error radii;
    // treating their difference as exact velocity fragmented ordinary 30-100ms steps.
    private val linkErrorWorld: Float by lazy {
        val origin=grid.world(0f,0f)
        val x=grid.world(4f/width,0f);val y=grid.world(0f,4f/height)
        max(grid.cellSize,2f*max(hypot(x.x-origin.x,x.y-origin.y),hypot(y.x-origin.x,y.y-origin.y)))
    }
    fun inside(x: Float,y: Float): Boolean {
        if(x !in 0f..1f || y !in 0f..1f)return false
        val p=grid.world(x,y)
        return grid.free(floor(p.x/grid.cellSize).toInt()-grid.originX,
            floor(p.y/grid.cellSize).toInt()-grid.originY)
    }

    /** Keep exact sub-cell positions. Only project an edge reading by at most [tolerancePixels]. */
    fun fit(x: Float,y: Float,tolerancePixels: Float=3f): WorldPoint? {
        if(x !in 0f..1f || y !in 0f..1f)return null
        if(inside(x,y))return WorldPoint(x,y)
        val p=grid.world(x,y)
        val corners=listOf(grid.world(x-tolerancePixels/width,y-tolerancePixels/height),
            grid.world(x+tolerancePixels/width,y-tolerancePixels/height),
            grid.world(x-tolerancePixels/width,y+tolerancePixels/height),
            grid.world(x+tolerancePixels/width,y+tolerancePixels/height))
        val left=(floor(corners.minOf {it.x}/grid.cellSize).toInt()-grid.originX).coerceAtLeast(0)
        val right=(floor(corners.maxOf {it.x}/grid.cellSize).toInt()-grid.originX).coerceAtMost(grid.columns-1)
        val top=(floor(corners.minOf {it.y}/grid.cellSize).toInt()-grid.originY).coerceAtLeast(0)
        val bottom=(floor(corners.maxOf {it.y}/grid.cellSize).toInt()-grid.originY).coerceAtMost(grid.rows-1)
        var best: WorldPoint?=null
        var distance=tolerancePixels+1e-4f
        val inset=grid.cellSize*.001f
        for(row in top..bottom)for(column in left..right)if(grid.free(column,row)) {
            val wx=p.x.coerceIn((grid.originX+column)*grid.cellSize+inset,(grid.originX+column+1)*grid.cellSize-inset)
            val wy=p.y.coerceIn((grid.originY+row)*grid.cellSize+inset,(grid.originY+row+1)*grid.cellSize-inset)
            val candidate=grid.reference(wx,wy)
            val d=hypot((candidate.x-x)*width,(candidate.y-y)*height)
            if(d<distance && inside(candidate.x,candidate.y)) {distance=d;best=candidate}
        }
        return best
    }

    /** Supercover in client walk cells: neither a thin wall nor a blocked diagonal is skipped. */
    fun clear(ax: Float,ay: Float,bx: Float,by: Float): Boolean {
        if(!inside(ax,ay) || !inside(bx,by))return false
        val a=grid.world(ax,ay);val b=grid.world(bx,by)
        val x0=a.x/grid.cellSize-grid.originX;val y0=a.y/grid.cellSize-grid.originY
        val x1=b.x/grid.cellSize-grid.originX;val y1=b.y/grid.cellSize-grid.originY
        var x=floor(x0).toInt();var y=floor(y0).toInt()
        val endX=floor(x1).toInt();val endY=floor(y1).toInt()
        val dx=x1-x0;val dy=y1-y0
        val sx=if(dx>0f)1 else if(dx<0f)-1 else 0
        val sy=if(dy>0f)1 else if(dy<0f)-1 else 0
        val stepX=if(sx==0)Float.POSITIVE_INFINITY else 1f/abs(dx)
        val stepY=if(sy==0)Float.POSITIVE_INFINITY else 1f/abs(dy)
        var tx=if(sx==0)Float.POSITIVE_INFINITY else (if(sx>0)x+1-x0 else x0-x)/abs(dx)
        var ty=if(sy==0)Float.POSITIVE_INFINITY else (if(sy>0)y+1-y0 else y0-y)/abs(dy)
        while(x!=endX || y!=endY) {
            if(abs(tx-ty)<1e-6f) {
                if(!grid.free(x+sx,y) || !grid.free(x,y+sy))return false
                x+=sx;y+=sy;tx+=stepX;ty+=stepY
            }else if(tx<ty) {x+=sx;tx+=stepX} else {y+=sy;ty+=stepY}
            if(!grid.free(x,y))return false
        }
        return true
    }

    /** A short, physically possible straight link may survive a score dip or flow reset.
     * Longer missing intervals and corners without observations still remain gaps. */
    fun canLink(ax: Float,ay: Float,bx: Float,by: Float,deltaMs: Long,imageSupported: Boolean=false): Boolean {
        if(deltaMs !in 1..1_500)return false
        val a=grid.world(ax,ay);val b=grid.world(bx,by)
        if(!imageSupported && hypot(b.x-a.x,b.y-a.y)>8f*deltaMs/1000f+linkErrorWorld)return false
        return clear(ax,ay,bx,by)
    }

    /** Reconcile a grazing cell corner using BOTH observed neighbours, within the existing
     * 3px registration tolerance. No new timestamps or paths around unobserved walls. */
    fun refineCorner(ax: Float,ay: Float,x: Float,y: Float,bx: Float,by: Float): WorldPoint? {
        var best: WorldPoint?=null
        var distance=3.0001f
        for(dx in -6..6)for(dy in -6..6) {
            val offset=hypot(dx*.5f,dy*.5f)
            if(offset<=0f || offset>=distance)continue
            val candidate=WorldPoint(x+dx*.5f/width,y+dy*.5f/height)
            if(clear(ax,ay,candidate.x,candidate.y) && clear(candidate.x,candidate.y,bx,by)) {
                best=candidate;distance=offset
            }
        }
        return best
    }

    /** Exact normal offsets at grazing cell edges. A half-pixel search can miss a valid
     * 2.96px correction between its samples; this keeps the SAME 3px bound. Offsets are
     * proposals only: the caller must validate the whole observed run and both anchors. */
    internal fun edgeTranslations(ax: Float,ay: Float,bx: Float,by: Float): List<Pair<Float,Float>> {
        val dx=(bx-ax)*width;val dy=(by-ay)*height;val length=hypot(dx,dy)
        if(!length.isFinite() || length<.01f)return emptyList()
        val nx=-dy/length;val ny=dx/length
        val bounds=listOf(grid.world(minOf(ax,bx)-3f/width,minOf(ay,by)-3f/height),
            grid.world(maxOf(ax,bx)+3f/width,minOf(ay,by)-3f/height),
            grid.world(minOf(ax,bx)-3f/width,maxOf(ay,by)+3f/height),
            grid.world(maxOf(ax,bx)+3f/width,maxOf(ay,by)+3f/height))
        val left=(floor(bounds.minOf {it.x}/grid.cellSize).toInt()-grid.originX).coerceAtLeast(0)
        val right=(floor(bounds.maxOf {it.x}/grid.cellSize).toInt()-grid.originX).coerceAtMost(grid.columns-1)
        val top=(floor(bounds.minOf {it.y}/grid.cellSize).toInt()-grid.originY).coerceAtLeast(0)
        val bottom=(floor(bounds.maxOf {it.y}/grid.cellSize).toInt()-grid.originY).coerceAtMost(grid.rows-1)
        return buildList {
            for(row in top..bottom)for(column in left..right)if(!grid.free(column,row)) {
                var low=Float.POSITIVE_INFINITY;var high=Float.NEGATIVE_INFINITY
                var first=Float.POSITIVE_INFINITY;var last=Float.NEGATIVE_INFINITY
                for(x in 0..1)for(y in 0..1) {
                    val p=grid.reference((grid.originX+column+x)*grid.cellSize,(grid.originY+row+y)*grid.cellSize)
                    val px=(p.x-ax)*width;val py=(p.y-ay)*height
                    val normal=px*nx+py*ny;val along=(px*dx+py*dy)/length
                    low=minOf(low,normal);high=maxOf(high,normal);first=minOf(first,along);last=maxOf(last,along)
                }
                if(first>length || last<0 || low>0 || high<0)continue
                for(offset in floatArrayOf(low-.01f,high+.01f))if(abs(offset)<=3f)add(nx*offset to ny*offset)
            }
        }.distinct().sortedBy {(x,y)->x*x+y*y}
    }
}
