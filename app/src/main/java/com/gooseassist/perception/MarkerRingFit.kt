package com.gooseassist.perception

import kotlin.math.*
import java.util.Random

data class RingPoint(val x: Double,val y: Double)
data class MarkerRing(val x: Double,val y: Double,val radius: Double,val support: Int)

/** Fit the outer self ring; an arrow or a meeting icon must not move its center. */
object MarkerRingFit {
    fun fit(points: List<RingPoint>): MarkerRing? {
        if(points.size<14)return null
        val rng=Random(42);var best: MarkerRing?=null;var bestScore=Double.NEGATIVE_INFINITY
        repeat(120) {
            val a=points[rng.nextInt(points.size)];val b=points[rng.nextInt(points.size)];val c=points[rng.nextInt(points.size)]
            val ux=2*(b.x-a.x);val uy=2*(b.y-a.y);val vx=2*(c.x-a.x);val vy=2*(c.y-a.y)
            val det=ux*vy-uy*vx;if(abs(det)<8)return@repeat
            val ub=b.x*b.x+b.y*b.y-a.x*a.x-a.y*a.y;val vb=c.x*c.x+c.y*c.y-a.x*a.x-a.y*a.y
            val x=(ub*vy-uy*vb)/det;val y=(ux*vb-ub*vx)/det;val radius=hypot(x-a.x,y-a.y)
            if(radius !in 19.0..24.5)return@repeat
            var count=0;var bins=0
            for(p in points)if(abs(hypot(p.x-x,p.y-y)-radius)<1.15) {
                count++;val bin=(((atan2(p.y-y,p.x-x)+Math.PI)*8/Math.PI).toInt()).coerceIn(0,15)
                bins=bins or (1 shl bin)
            }
            val coverage=Integer.bitCount(bins);if(count<14 || coverage<6)return@repeat
            val score=count+coverage*2-abs(radius-21.8)*2
            if(score>bestScore) {bestScore=score;best=MarkerRing(x,y,radius,count)}
        }
        val fitted=best ?: return null
        val inliers=points.filter {abs(hypot(it.x-fitted.x,it.y-fitted.y)-fitted.radius)<1.15}
        val mx=inliers.sumOf {it.x}/inliers.size;val my=inliers.sumOf {it.y}/inliers.size
        var xx=0.0;var xy=0.0;var yy=0.0;var bx=0.0;var by=0.0
        for(p in inliers) {val x=p.x-mx;val y=p.y-my;val r=x*x+y*y
            xx+=x*x;xy+=x*y;yy+=y*y;bx+=x*r*.5;by+=y*r*.5}
        val det=xx*yy-xy*xy
        if(abs(det)<1e-6)return fitted
        val x=mx+(bx*yy-by*xy)/det;val y=my+(xx*by-xy*bx)/det
        return if(hypot(x-fitted.x,y-fitted.y)<2)fitted.copy(x=x,y=y) else fitted
    }
}
