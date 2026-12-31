package com.gooseassist.perception

import kotlin.math.abs

/** Retrospective plate candidates for the original 800x500 photo only.
 * Never feed these into identity, red-name inference, positions or skill targets. */
internal object CrowdInk {
    private const val W=800
    private fun light(c:Int)=minOf(c shr 16 and 255,c shr 8 and 255,c and 255)>=183
    private fun black(c:Int)=maxOf(c shr 16 and 255,c shr 8 and 255,c and 255)<55

    // The right stem of 9 is continuous. Three crossbars can be one or two
    // rows thick on a scaled capture. The lower-left opening rules out an 8.
    private fun nine(p:IntArray,i:Int):Boolean {
        for(dy in -4..4)if(!light(p[i+dy*W]))return false
        for(dy in -4..4 step 4) {
            var lit=0
            for(dx in -5..0)if(light(p[i+dy*W+dx]))lit++
            if(lit<5)return false
        }
        for(dy in -2..2 step 4) {
            val row=i+dy*W
            if(!black(p[row-3]) || !black(p[row-2]))return false
            if((light(p[row-5]) || light(p[row-4]))!=(dy<0))return false
        }
        val center=i-2
        var neutral=0
        for(dy in -9..9 step 3)for(dx in -9..9 step 3) {
            if(abs(dx)<6 && abs(dy)<6 || dx*dx+dy*dy>122)continue
            val c=p[center+dy*W+dx]
            val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
            if(r in 58..108 && maxOf(r,g,b)-minOf(r,g,b)<=23)neutral++
        }
        return neutral>=23 && rim(p,center)
    }

    private fun rim(p:IntArray,center:Int):Boolean {
        var edges=0
        for(step in intArrayOf(-W,W,-1,1))
            if((12..16).any {black(p[center+step*it])})edges++
        return edges>=3
    }

    fun extra(p:IntArray,known:List<RecallPlate>,excluded:Set<Int> = emptySet()):Set<Int> {
        if(p.size!=W*500 || known.size<2)return emptySet()
        val blocked=known.mapTo(mutableSetOf()) {it.seat}+excluded
        val found=DoubleDigitInk.review(p).filterTo(mutableListOf()) { it.seat !in blocked && rim(p,it.y*W+it.x) }
        if(9 !in blocked) {
            var dark:RecallPlate?=null
            var conflict=false
            for(y in 80..454 step 5)for(x in 78..748) {
                if(x>550 && y>330)break
                val i=y*W+x
                if(!light(p[i]) || light(p[i+1]))continue
                var top=i
                while(i-top<10*W && light(p[top-W]))top-=W
                if(i-top>9*W || !nine(p,top+4*W))continue
                val plate=RecallPlate(9,x-2,top/W+4)
                if(dark!=null && (abs(dark.x-plate.x)>4 || abs(dark.y-plate.y)>4))conflict=true
                dark=plate
            }
            if(!conflict && dark!=null)found+=dark
        }
        return found.filter { c ->
            known.none { abs(it.x-c.x)<16 && abs(it.y-c.y)<16 } &&
                found.none { it!==c && abs(it.x-c.x)<16 && abs(it.y-c.y)<16 } &&
                !redName(p,c)
        }.mapTo(sortedSetOf()) {it.seat}
    }

    private fun redName(p:IntArray,c:RecallPlate):Boolean {
        val width=minOf(110,W-c.x-16)
        return width<=0 || NameInk.isRed(IntArray(width*26){j->p[(c.y-13+j/width)*W+c.x+16+j%width]})
    }
}
