package com.gooseassist.perception

import android.graphics.Bitmap

/** Instant visual gate for this game's full-map close button at the 800x500 analysis size. */
object FullMapOcclusion {
    fun isOpen(bitmap: Bitmap): Boolean {
        if(bitmap.width!=800 || bitmap.height!=500)return false
        val left=588;val top=94;val size=40;val pixels=IntArray(size*size)
        bitmap.getPixels(pixels,0,size,left,top,size,size)
        fun at(x: Int,y: Int)=pixels[(y-top)*size+x-left]
        fun red(p: Int): Boolean {val r=p shr 16 and 255;val g=p shr 8 and 255;val b=p and 255;return r>90 && r>g*1.7 && r>b*1.7}
        fun white(p: Int)=(p shr 16 and 255)>200 && (p shr 8 and 255)>200 && (p and 255)>200
        for(dx in -2..2)for(dy in -2..2) {
            val x=608+dx;val y=113+dy
            val reds=listOf(-12 to -3,12 to -3,0 to -13,0 to 12).count {red(at(x+it.first,y+it.second))}
            if(reds<3)continue
            val whites=listOf(0 to 0,-6 to -7,6 to -7,-6 to 7,6 to 7).count {white(at(x+it.first,y+it.second))}
            if(whites>=4)return true
        }
        return false
    }
}
