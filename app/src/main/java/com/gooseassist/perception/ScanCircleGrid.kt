package com.gooseassist.perception

import kotlin.math.*

internal data class ScanCircleFit(val x: Double,val y: Double,val scale: Double,val contrast: Double)

/** Reuse interpolation coordinates for the unchanged 7x7x13 search grid.
 * The half-pixel translations repeat the same coordinate calculations across axes.
 * Sampling, arithmetic order and candidate traversal match the scalar reference. */
internal class ScanCircleGrid {
    private val rays=(0 until 48).map {cos(it*Math.PI/24) to sin(it*Math.PI/24)}
    private val radii=doubleArrayOf(27.5,23.0,32.0)
    private val xIndices=IntArray(13*48*3*7)
    private val rowBases=IntArray(xIndices.size)
    private val xFractions=DoubleArray(xIndices.size)
    private val yFractions=DoubleArray(xIndices.size)

    fun fit(gray: ByteArray,width: Int,height: Int,x: Double,y: Double,scale: Double): ScanCircleFit {
        require(width>=2 && height>=2 && gray.size==width*height)
        require(x.isFinite() && y.isFinite() && scale.isFinite() && scale>0)
        for(step in 0 until 13) {
            val s=scale*(1+(step-6)*.02)
            for(angle in rays.indices) {
                val (cosine,sine)=rays[angle]
                for(radius in radii.indices) {
                    val dx=cosine*s*radii[radius];val dy=sine*s*radii[radius]
                    val base=((step*48+angle)*3+radius)*7
                    for(offset in 0 until 7) {
                        val px=((x+(offset-3)*.5)+dx).coerceIn(0.0,width-1.001)
                        val py=((y+(offset-3)*.5)+dy).coerceIn(0.0,height-1.001)
                        val ix=px.toInt();val iy=py.toInt()
                        xIndices[base+offset]=ix;rowBases[base+offset]=iy*width
                        xFractions[base+offset]=px-ix;yFractions[base+offset]=py-iy
                    }
                }
            }
        }
        fun value(kernel: Int,ox: Int,oy: Int): Double {
            val xi=kernel*7+ox;val yi=kernel*7+oy
            val at=rowBases[yi]+xIndices[xi];val dx=xFractions[xi];val dy=yFractions[yi]
            return (gray[at].toInt() and 255)*(1-dx)*(1-dy)+(gray[at+1].toInt() and 255)*dx*(1-dy)+
                (gray[at+width].toInt() and 255)*(1-dx)*dy+(gray[at+width+1].toInt() and 255)*dx*dy
        }
        var best=ScanCircleFit(x,y,scale,Double.NEGATIVE_INFINITY)
        for(oy in 0 until 7)for(ox in 0 until 7)for(step in 0 until 13) {
            var contrast=0.0
            for(angle in rays.indices) {
                val kernel=(step*48+angle)*3
                contrast+=value(kernel,ox,oy)-.5*value(kernel+1,ox,oy)-.5*value(kernel+2,ox,oy)
            }
            contrast/=rays.size
            if(contrast>best.contrast)best=ScanCircleFit(x+(ox-3)*.5,y+(oy-3)*.5,scale*(1+(step-6)*.02),contrast)
        }
        return best
    }
}
