package com.gooseassist.perception

/** White squared digit on the dark disc at the 800 x 500 detector scale.
 * Require all three bars, a closed upper loop and an open lower-left side. */
internal object DarkBadgeDigit {
    fun nine(pixels: IntArray): Boolean {
        require(pixels.size == 225)
        fun white(x:Int,y:Int):Boolean {
            val c=pixels[y*15+x]
            return minOf(c shr 16 and 255,c shr 8 and 255,c and 255)>150
        }
        val bars=(0..14).filter { y -> (0..14).count {white(it,y)}>=5 }
        if(bars.size!=3 || bars.first() !in 2..4 || bars.last() !in 10..12 ||
            bars.zipWithNext().any { (a,b) -> b-a !in 3..5 }) return false
        val left=(0..14).first {white(it,bars[1])}
        val right=(14 downTo 0).first {white(it,bars[1])}
        if(left !in 3..5 || right-left !in 4..6 || right !in 8..11)return false
        if(bars.any { y -> (left..right).count {white(it,y)} < right-left })return false
        for(y in bars.first()+1 until bars.last()) {
            if(y==bars[1])continue
            if(!white(right,y) && !white(right-1,y))return false
            if(white((left+right)/2,y))return false
            if((white(left,y) || white(left+1,y)) != (y<bars[1]))return false
        }
        return true
    }
}
