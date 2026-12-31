package com.gooseassist.perception

/** A red proposal alone cannot establish a corpse. Require a small pale bone inside the red cut face.
 * HSV uses OpenCV byte ranges. No visible bone means no positive body event, including blood animations. */
object CorpseStructure {
    fun hasVisibleBone(hsv: ByteArray, width: Int = 48, height: Int = 48): Boolean {
        require(width == 48 && height == 48 && hsv.size == width * height * 3)
        val size=width*height
        fun value(i: Int)=hsv[i*3+2].toInt() and 255
        val white=BooleanArray(size) { i -> (hsv[i*3+1].toInt() and 255)<=95 && value(i)>=130 }
        val red=BooleanArray(size) { i -> val h=hsv[i*3].toInt() and 255
            (h<=12 || h>=170) && (hsv[i*3+1].toInt() and 255)>=150 && value(i)>=75 }
        val seen=BooleanArray(size)
        for(i in 0 until size)if(white[i] && !seen[i]) {
            val queue=IntArray(size);var head=0;var tail=1;queue[0]=i;seen[i]=true
            var x0=width;var y0=height;var x1=0;var y1=0;var sumX=0;var sumY=0
            while(head<tail) {
                val p=queue[head++];val x=p%width;val y=p/width
                x0=minOf(x0,x);x1=maxOf(x1,x);y0=minOf(y0,y);y1=maxOf(y1,y);sumX+=x;sumY+=y
                for(dy in -1..1)for(dx in -1..1)if(x+dx in 0 until width && y+dy in 0 until height) {
                    val n=(y+dy)*width+x+dx
                    if(white[n] && !seen[n]) {seen[n]=true;queue[tail++]=n}
                }
            }
            val w=x1-x0+1;val h=y1-y0+1
            if(tail !in 2..40 || w>9 || h>9 || w.toFloat()/h !in .35f..2.8f ||
                sumX.toFloat()/tail !in 10f..38f || sumY.toFloat()/tail !in 10f..39f)continue
            val component=BooleanArray(size);val near=BooleanArray(size);val far=BooleanArray(size)
            for(j in 0 until tail) {
                val p=queue[j];val x=p%width;val y=p/width;component[p]=true
                for(dy in -3..3)for(dx in -3..3)if(x+dx in 0 until width && y+dy in 0 until height) {
                    val n=(y+dy)*width+x+dx;far[n]=true
                    if(dx in -1..1 && dy in -1..1)near[n]=true
                }
            }
            var ring=0;var redRing=0;var outline=0;var dark=0
            for(p in 0 until size) {
                if(far[p] && !near[p]) {ring++;if(red[p])redRing++}
                if(near[p] && !component[p]) {outline++;if(value(p)<100)dark++}
            }
            val redFraction=redRing.toFloat()/ring.coerceAtLeast(1)
            val darkFraction=dark.toFloat()/outline.coerceAtLeast(1)
            if(redFraction>=.60f && (darkFraction>=.04f || redFraction>=.80f))return true
        }
        return false
    }
}
