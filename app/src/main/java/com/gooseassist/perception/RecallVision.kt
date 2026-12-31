package com.gooseassist.perception

import kotlin.math.abs
import kotlin.math.sqrt

/** Operates on the same 800 x 500 gameplay crop on Android and in the desktop replay. */
data class RecallPlate(val seat: Int, val x: Int, val y: Int)

object DoubleDigitInk {
    private const val W = 800
    private fun white(c: Int) = (c and 255) > 186 && (c shr 8 and 255) > 190 && (c shr 16 and 255) > 190
    private fun dark(c: Int) = (c shr 8 and 255) < 88 && (c shr 16 and 255) < 126

    /** Verify the narrow white 1, its outline, both digits and the fixed-colour disc.
     * No colour-only fallback. Ignore duplicate or partially clipped shapes. */
    fun find(p: IntArray): List<RecallPlate> = scan(p,review=false)

    // Only the screenshot review scans the upper strip. Never use it for self binding.
    internal fun review(p:IntArray):List<RecallPlate> = scan(p,review=true)

    private fun scan(p: IntArray, review:Boolean): List<RecallPlate> {
        if (p.size != W * 500) return emptyList()
        val found = mutableListOf<RecallPlate>()
        val firstRow=if(review)80 else 110
        // Scaled captions can leave a tinted bottom outline. The photo-only
        // path also requires a separate circular rim check in CrowdInk.
        fun outline(c:Int)=dark(c) || review && maxOf(c shr 16 and 255,c shr 8 and 255,c and 255)<=112
        for (y in firstRow..454 step 6) for (x in 76..748) {
            val i = y * W + x
            if (!white(p[i]) || !dark(p[i-1]) && !dark(p[i+1]) && !dark(p[i-2])) continue
            var top = i
            var bottom = i
            while (i-top < 11*W && white(p[top-W])) top -= W
            while (bottom-i < 11*W && white(p[bottom+W])) bottom += W
            val h = (bottom-top)/W + 1
            if (h !in 8..11 || !(outline(p[top-W]) || outline(p[top-2*W])) ||
                !(outline(p[bottom+W]) || outline(p[bottom+2*W]))) continue
            val mid = top + h/2*W
            val cy = mid/W
            if (x > 550 && cy > 330) continue
            var brown = 0
            var pink = 0
            var lime = 0
            var violet = 0
            for (dy in -9..9 step 3) for (dx in -9..9 step 3) {
                val c=p[mid+4+dy*W+dx]
                val r=c shr 16 and 255; val g=c shr 8 and 255; val b=c and 255
                if(r in 125..213 && r-g in 17..62 && g-b in 3..40 && r-b in 25..80)brown++
                if (r >= 140 && r-g >= 70 && b-g >= 45 && r-b in -16..48) pink++
                if (b >= 128 && b-r >= 42 && b-g >= 65 && r-g in 6..70) violet++
                if (g >= 160 && g-r >= 40 && g-b >= 65 && r-b in -5..85) lime++
            }
            val seat = when {
                // A brown 8 must have both dark counters and all three white crossbars.
                brown>=16 && h in 9..10 && (4..5).any { dx ->
                    (0 until h).count { white(p[top+it*W+dx]) } >= h-2 &&
                        listOf(top,mid,bottom).all { row -> (-1..1).any { shift ->
                            (0..dx).count { white(p[row+shift*W+it]) } >= dx
                        } } &&
                        listOf(top+2*W,bottom-2*W).all { row -> dark(p[row+1]) && dark(p[row+3]) }
                } -> 8
                // Purple 10: a narrow 1 and an outlined zero, including its dimmer left edge.
                // A 13 has an extra white centre bar. Colour alone cannot assign a seat.
                violet >= 14 && (9..11).any { dx ->
                    fun pale(index:Int):Boolean {
                        val c=p[index]
                        return minOf(c shr 16 and 255,c shr 8 and 255,c and 255)>=150
                    }
                    (0 until h).count { pale(top+it*W+dx) && pale(top+it*W+dx-4) } >= h-2 &&
                        listOf(top,bottom).all { row -> (dx-4..dx).count { pale(row+it) } >= 4 } &&
                        (2 until h-2).all { !pale(top+it*W+dx-2) } &&
                        (1 until h-1).count { (1..2).any { edge -> dark(p[top+it*W+dx-4-edge]) && dark(p[top+it*W+dx+edge]) } } >= h-3
                } -> 10
                lime >= 20 && (7..9).any { dx ->
                    (0 until h).count { white(p[top+it*W+dx]) } >= h-1 &&
                        (0 until h).count { dark(p[top+it*W+dx-1]) || dark(p[top+it*W+dx+1]) } >= h-2
                } -> 11
                pink >= 14 && (9..11).any { dx ->
                    (0 until h).count { white(p[top+it*W+dx]) } >= h-1 &&
                        listOf(top,mid,bottom).all { row -> (-1..1).any { shift ->
                            (dx-4 until dx).count { white(p[row+shift*W+it]) } >= 3
                        } } &&
                        listOf(top+2*W,bottom-2*W).all { row -> !white(p[row+dx-3]) }
                } -> 13
                else -> continue
            }
            if (found.none { abs(it.x-x-4)<6 && abs(it.y-cy)<6 }) found += RecallPlate(seat,x+(if(seat==8)2 else 4),cy)
        }
        return found.filter { a -> found.count { it.seat==a.seat } == 1 }
    }
}

/** Secondary, screenshot-only evidence. It never assigns a faction or starts a game timer. */
class RecallVision(template: IntArray) {
    private fun gray(c:Int) = ((c shr 16 and 255)*77+(c shr 8 and 255)*150+(c and 255)*29) shr 8
    private val ref = template.map(::gray).let { src ->
        require(src.size == 22*24)
        val mean = src.average()
        val norm = sqrt(src.sumOf { (it-mean)*(it-mean) })
        DoubleArray(src.size) { (src[it]-mean)/norm }
    }

    // A microphone between the mark and seat moves the icon about 19 pixels left.
    fun detective(p: IntArray, plates: List<RecallPlate>): Set<Int> {
        val hits = mutableListOf<RecallPlate>()
        for (b in plates) {
            if (b.x !in 63..760 || b.y !in 100..457 || plates.count { it.seat == b.seat } != 1) continue
            var best = .86
            var match: RecallPlate? = null
            for (dx in 22..48) {
                if (dx in 31..39) continue
                for (dy in -3..3) {
                    val start = (b.y+dy-12)*800 + b.x-dx-11
                    val beak = p[start+15*800+11]
                    if ((beak shr 16 and 255)-(beak and 255)<60) continue
                    var dot = 0.0; var sum = 0; var squares = 0
                    for (y in 0..23) for (x in 0..21) {
                        val g=gray(p[start+y*800+x])
                        sum+=g; squares+=g*g; dot+=ref[y*22+x]*g
                    }
                    val score=dot/sqrt(squares-sum.toDouble()*sum/ref.size)
                    if (score>best) {
                        best=score
                        match=RecallPlate(b.seat,b.x-dx,b.y+dy)
                    }
                }
            }
            match?.let(hits::add)
        }
        return hits.filter { a -> hits.none { b -> a!=b && abs(a.x-b.x)<15 && abs(a.y-b.y)<15 } }
            .mapTo(mutableSetOf()) { it.seat }
    }

    companion object {
        /** Only the printed whole seconds in the detective button. Decimal/ambiguous shapes abstain. */
        fun seconds(p: IntArray): Int? {
            fun lit(x:Int,y:Int):Boolean {
                val c=p[y*800+x]
                return (c and 255)>185 && (c shr 8 and 255)>185 && (c shr 16 and 255)>185
            }
            fun column(x:Int)=(384..402).count { lit(x,it) } >= 2
            var x=581
            var value=0
            var count=0
            while (x<625) {
                if (!column(x)) { x++; continue }
                val start=x
                while (x<625 && column(x)) x++
                val width=x-start
                if (++count>2 || width !in 3..13) return null
                val digit=if (width<=5) {
                    if ((385..401).count { lit(start+1,it) } < 13) return null
                    1
                } else {
                    if (width<9) return null
                    val middle=(start+x)/2
                    fun bar(cx:Int,cy:Int) = (cy-1..cy+1).count { y -> (cx-1..cx+1).count { lit(it,y) }>=2 }>=2
                    val mask=listOf(bar(middle,387),bar(x-2,390),bar(x-2,396),bar(middle,399),
                        bar(start+1,396),bar(start+1,390),bar(middle,393))
                        .foldIndexed(0) { i,v,on -> if (on) v or (1 shl i) else v }
                    when(mask) {
                        63->0; 91->2; 79->3; 102->4; 109->5; 125->6; 7->7; 127->8; 111->9
                        else->return null
                    }
                }
                value=value*10+digit
            }
            return value.takeIf { it in 1..60 }
        }
    }
}
