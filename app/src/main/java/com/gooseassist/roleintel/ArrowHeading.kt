package com.gooseassist.roleintel

import kotlin.math.hypot

/** Pixel-space direction, from the broad tail towards the pointed nose. */
data class ArrowHeading(val x: Float,val y: Float) {
    val valid get()=x.isFinite() && y.isFinite() && hypot(x,y) in .99f..1.01f
    companion object {
        /** The accepted arrow silhouette has a triangular hull with a uniquely short base.
         * Ambiguous/occluded hulls do not supply a direction. Coordinates must be pixels,
         * not independently normalized screen axes (800x500 is not square). */
        fun fromTriangle(vertices: List<Pair<Float,Float>>): ArrowHeading? {
            if(vertices.size!=3 || vertices.any {!it.first.isFinite() || !it.second.isFinite()})return null
            val edges=vertices.indices.map {i->
                val a=vertices[(i+1)%3];val b=vertices[(i+2)%3]
                i to hypot(a.first-b.first,a.second-b.second)
            }.sortedBy {it.second}
            if(edges[0].second<4 || edges[1].second<edges[0].second*1.15f)return null
            val i=edges[0].first;val tip=vertices[i];val a=vertices[(i+1)%3];val b=vertices[(i+2)%3]
            val dx=tip.first-(a.first+b.first)/2;val dy=tip.second-(a.second+b.second)/2
            val length=hypot(dx,dy)
            if(length<edges[0].second)return null
            return ArrowHeading(dx/length,dy/length).takeIf {it.valid}
        }
    }
}
