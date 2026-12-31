package com.gooseassist.perception

import kotlin.math.*

/** Shared, deterministic 24x24 digit-gradient features. No color-to-number lookup. */
object BadgeHog {
    const val FEATURES=324
    fun compute(gray: ByteArray): FloatArray {
        require(gray.size==576)
        val cells=FloatArray(144)
        for(y in 1..22)for(x in 1..22) {
            val gx=(gray[y*24+x+1].toInt() and 255)-(gray[y*24+x-1].toInt() and 255)
            val gy=(gray[(y+1)*24+x].toInt() and 255)-(gray[(y-1)*24+x].toInt() and 255)
            var angle=atan2(gy.toDouble(),gx.toDouble())%Math.PI;if(angle<0)angle+=Math.PI
            val at=angle*9/Math.PI;val index=at.toInt()%9;val part=(at-floor(at)).toFloat()
            val magnitude=hypot(gx.toDouble(),gy.toDouble()).toFloat();val cell=((y/6)*4+x/6)*9
            cells[cell+index]+=magnitude*(1-part);cells[cell+(index+1)%9]+=magnitude*part
        }
        val output=FloatArray(FEATURES);var out=0
        for(y in 0..2)for(x in 0..2) {
            val block=FloatArray(36);var k=0
            for(dy in 0..1)for(dx in 0..1)for(bin in 0..8)block[k++]=cells[((y+dy)*4+x+dx)*9+bin]
            var norm=sqrt(block.sumOf {it.toDouble()*it}+1e-6).toFloat()
            for(i in block.indices)block[i]=min(.2f,block[i]/norm)
            norm=sqrt(block.sumOf {it.toDouble()*it}+1e-6).toFloat()
            for(value in block)output[out++]=value/norm
        }
        return output
    }
}
