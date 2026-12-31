package com.gooseassist.perception

/** A few threshold pixels can change a small JPEG glow's bounding-box occupancy.
 * The narrow compressed-edge allowance requires a strong sprite match and independently supported normal size.
 */
object ScanGlowShape {
    fun clear(score: Double,width: Int,height: Int,area: Int,normalSize: Int?): Boolean {
        if(!score.isFinite() || width<=0 || height<=0 || area<=0)return false
        val fill=area.toDouble()/(width*height)
        return score>=.88 && fill>=.68 || score>=.94 && fill>=.65 && normalSize!=null &&
            maxOf(width,height)<=normalSize*1.35 && minOf(width,height)>=normalSize*.55
    }
}
