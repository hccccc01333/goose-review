package com.gooseassist.perception

/**
 * Ink counts in 4px cells of the two public captions at the detector scale.
 * The shared suffix must agree independently of the action. Calibrated with
 * one enter and one leave example. Other layouts fall through to normal OCR.
 */
internal object VentCaptionReader {
    const val LEFT=658
    const val TOP=460
    const val WIDTH=68
    const val HEIGHT=16
    private val enter=intArrayOf(
        3,6,7,7,0,1,6,0,
        6,8,12,11,0,1,11,0,
        8,11,7,10,0,10,10,3,
        9,8,4,4,5,5,0,8
    )
    private val leave=intArrayOf(
        3,6,7,3,2,7,6,7,
        6,6,6,6,0,9,4,4,
        6,14,13,9,4,13,10,10,
        13,9,5,7,3,5,4,4
    )
    private val suffix=intArrayOf(
        0,4,5,4,1,4,8,8,1,
        4,10,14,14,6,4,11,11,3,
        0,8,10,8,2,8,12,10,4,
        3,6,10,9,6,11,7,8,2
    )

    fun read(pixels:IntArray):String? {
        if(pixels.size!=WIDTH*HEIGHT)return null
        var outside=0
        var inside=0
        var tail=0
        for(row in 0..3)for(col in 0..16) {
            var count=0
            for(y in 0..3) {
                val start=(4*row+y)*WIDTH+4*col
                for(x in 0..3) {
                    val c=pixels[start+x]
                    if(minOf(c shr 16 and 255,c shr 8 and 255,c and 255)>155)count++
                }
            }
            if(col<8) {
                outside+=kotlin.math.abs(count-enter[row*8+col])
                inside+=kotlin.math.abs(count-leave[row*8+col])
            } else tail+=kotlin.math.abs(count-suffix[row*9+col-8])
            if(tail>32 || minOf(inside,outside)>32)return null
        }
        if(kotlin.math.abs(inside-outside)<45)return null
        return if(inside<outside)"离开地道" else "进入地道"
    }
}
