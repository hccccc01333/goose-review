package com.gooseassist.roleintel

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.BitSet
import java.util.PriorityQueue
import java.util.zip.InflaterInputStream
import kotlin.math.*

data class WorldPoint(val x: Float,val y: Float)

/** Static client walk cells. Reference coordinates are registered, not artwork-derived. */
class WalkGrid(val mapId: String,val columns: Int,val rows: Int,val originX: Int,val originY: Int,
    val cellSize: Float,val affine: FloatArray,val walk: ByteArray) {
    init {
        require(columns in 1..4096 && rows in 1..4096 && columns.toLong()*rows<=4_000_000)
        require(walk.size==columns*rows && cellSize.isFinite() && cellSize>0)
        require(affine.size==6 && affine.all {it.isFinite()} && abs(affine[0]*affine[4]-affine[1]*affine[3])>1e-10)
    }
    fun reference(x: Float,y: Float)=WorldPoint(affine[0]*x+affine[1]*y+affine[2],affine[3]*x+affine[4]*y+affine[5])
    fun world(x: Float,y: Float): WorldPoint {
        val det=affine[0]*affine[4]-affine[1]*affine[3]
        val a=x-affine[2];val b=y-affine[5]
        return WorldPoint((affine[4]*a-affine[1]*b)/det,(-affine[3]*a+affine[0]*b)/det)
    }
    fun free(x: Int,y: Int)=x in 0 until columns && y in 0 until rows && walk[y*columns+x].toInt()==1
    companion object {
        fun read(mapId: String,compressed: ByteArray): WalkGrid {
            val data=InflaterInputStream(compressed.inputStream()).use {input->
                val output=java.io.ByteArrayOutputStream();val block=ByteArray(8192)
                while(true) {val count=input.read(block);if(count<0)break;require(output.size()+count<=4_000_056);output.write(block,0,count)}
                output.toByteArray()
            }
            val buffer=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val magic=ByteArray(4);buffer.get(magic);require(String(magic,Charsets.US_ASCII)=="GWK1")
            val cols=buffer.int;val rows=buffer.int;val ox=buffer.int;val oy=buffer.int;val count=buffer.int
            val size=buffer.float;val affine=FloatArray(6) {buffer.float}
            require(count.toLong()==cols.toLong()*rows && count>0 && count<=4_000_000 && buffer.remaining()==count)
            return WalkGrid(mapId,cols,rows,ox,oy,size,affine,ByteArray(count).also {buffer.get(it)})
        }
    }
}

/** Sparse lattice with no edges through an absent cell or diagonally across a blocked corner. */
class WalkGraph(val grid: WalkGrid,val stride: Int=2) {
    val cellSize=grid.cellSize*stride
    val cellRadius=cellSize*sqrt(2f)/2
    private val cells=ArrayList<Pair<Int,Int>>()
    private val lookup=IntArray(grid.columns*grid.rows) {-1}
    val size: Int
    val x: FloatArray
    val y: FloatArray
    val referenceX: FloatArray
    val referenceY: FloatArray
    private val adjacent: Array<IntArray>
    init {
        require(stride in 1..4)
        for(gy in 0 until grid.rows step stride)for(gx in 0 until grid.columns step stride)if(grid.free(gx,gy)) {
            lookup[gy*grid.columns+gx]=cells.size;cells+=gx to gy
        }
        size=cells.size;require(size in 1..150_000)
        x=FloatArray(size) {(grid.originX+cells[it].first+.5f)*grid.cellSize}
        y=FloatArray(size) {(grid.originY+cells[it].second+.5f)*grid.cellSize}
        referenceX=FloatArray(size) {grid.reference(x[it],y[it]).x}
        referenceY=FloatArray(size) {grid.reference(x[it],y[it]).y}
        adjacent=Array(size) {id->
            val (gx,gy)=cells[id]
            buildList {
                for(dy in -1..1)for(dx in -1..1) {
                    if(dx==0 && dy==0)continue
                    val nx=gx+dx*stride;val ny=gy+dy*stride
                    if(nx !in 0 until grid.columns || ny !in 0 until grid.rows)continue
                    val other=lookup[ny*grid.columns+nx];if(other<0)continue
                    // Supercover each underlying step, including both sides
                    // of a diagonal, so coarsening cannot tunnel through walls.
                    if((1..stride).all {s->grid.free(gx+dx*s,gy+dy*s) &&
                        (dx==0 || dy==0 || grid.free(gx+dx*s,gy+dy*(s-1)) && grid.free(gx+dx*(s-1),gy+dy*s))})add(other)
                }
            }.toIntArray()
        }
    }
    fun neighbours(node: Int)=adjacent[node]
    fun distance(a: Int,b: Int)=hypot(x[a]-x[b],y[a]-y[b])
    fun reference(node: Int)=WorldPoint(referenceX[node],referenceY[node])
    fun all()=BitSet(size).apply {set(0,size)}
    data class Distances(val distance: FloatArray,val parents: IntArray?)
    private data class QueueNode(val id: Int,val distance: Float): Comparable<QueueNode> {
        override fun compareTo(other: QueueNode)=distance.compareTo(other.distance)
    }
    fun expand(seeds: BitSet,limit: Float,parents: Boolean=false,check: ()->Unit={}): Distances {
        require(limit.isFinite() && limit>=0)
        val distance=FloatArray(size) {Float.POSITIVE_INFINITY}
        val previous=if(parents)IntArray(size) {-1} else null
        val queue=PriorityQueue<QueueNode>();var seed=seeds.nextSetBit(0)
        while(seed>=0) {require(seed<size);distance[seed]=0f;queue+=QueueNode(seed,0f);seed=seeds.nextSetBit(seed+1)}
        var iterations=0
        while(queue.isNotEmpty()) {
            if(++iterations%1024==0)check()
            val current=queue.remove()
            if(current.distance>distance[current.id])continue
            for(next in adjacent[current.id]) {
                val d=current.distance+distance(current.id,next)
                if(d<=limit+1e-5f && d<distance[next]) {
                    distance[next]=d;previous?.set(next,current.id);queue+=QueueNode(next,d)
                }
            }
        }
        return Distances(distance,previous)
    }
    fun reachable(seeds: BitSet,limit: Float,check: ()->Unit={}): BitSet {
        val distances=expand(seeds,limit,check=check).distance
        return BitSet(size).apply {for(i in distances.indices)if(distances[i].isFinite())set(i)}
    }
}
