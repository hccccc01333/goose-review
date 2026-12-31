package com.gooseassist.assist

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.sqrt

/** Fixed-width design coordinates. Only anonymized, contrast-normalized patches of
 * the mode header, icon and printed job are in the feature bank. No player text. */
internal class IdentityGrid(input:InputStream) {
    private class Pattern(size:Int,stream:DataInputStream) {
        val values=ByteArray(size).also {stream.readFully(it)}
        val sum=values.sum()
        val norm=sqrt(values.sumOf {it*it}-sum.toDouble()*sum/size)
    }
    private class Window(val pixels:IntArray,val left:Int,val top:Int,val w:Int,val h:Int) {
        val values=IntArray(w*h)
        val sum:Int
        val norm:Double
        init {
            var s=0
            var ss=0
            for(r in 0 until h)for(c in 0 until w) {
                val x=left+2*c
                val v=if(x<2560)pixels[(top+2*r)*2560+x] else 0
                values[r*w+c]=v
                s+=v
                ss+=v*v
            }
            sum=s
            norm=sqrt(ss-s.toDouble()*s/values.size)
        }
        fun score(pattern:Pattern):Double {
            if(norm<5*sqrt(values.size.toDouble()) || pattern.norm==0.0)return -1.0
            if(left+2*w>2560) {
                // Compare only shared pixels when the results panel is still sliding.
                val visible=(2561-left)/2
                if(visible<w/2)return -1.0
                var a=0;var b=0;var aa=0;var bb=0;var ab=0
                for(r in 0 until h)for(c in 0 until visible) {
                    val i=r*w+c
                    val x=values[i];val y=pattern.values[i].toInt()
                    a+=x;b+=y;aa+=x*x;bb+=y*y;ab+=x*y
                }
                val n=visible*h.toDouble()
                val variance=aa-a.toDouble()*a/n
                val reference=bb-b.toDouble()*b/n
                if(variance<25*n || reference<=0)return -1.0
                return (ab-a.toDouble()*b/n)/sqrt(variance*reference)
            }
            var dot=0
            for(i in values.indices)dot+=values[i]*pattern.values[i]
            return (dot-sum.toDouble()*pattern.sum/values.size)/(norm*pattern.norm)
        }
    }
    private data class Reference(val id:String,val icon:Pattern,val text:Pattern)
    private val header:Pattern
    private val thirteen:Pattern
    private val library:List<Reference>
    init {
        val data=DataInputStream(input.buffered())
        header=Pattern(34*15,data)
        thirteen=Pattern(32*15,data)
        library=List(data.readInt()){ Reference(data.readUTF(),Pattern(21*19,data),Pattern(56*17,data)) }
    }
    data class Grid(val shift:Int,val count:Int,val roles:Map<Int,String>)
    /** A clear 13-player mode caption and blank last slots must agree.
     * Other match sizes are handled by the live grid reader. */
    fun read(gray:IntArray,allowPartial:Boolean=false):Grid? {
        if(gray.size<2560*940)return null
        val anchor=(910..1375).map {x-> x to Window(gray,x,113,34,15).score(header)}.maxBy {it.second}
        if(anchor.second<.78)return null
        val shift=anchor.first-937
        if(Window(gray,1005+shift,113,32,15).score(thirteen)<.86)return null
        val roles=mutableMapOf<Int,String>()
        for(j in 0..14) {
            val x=1062+491*(j%3)+shift
            val y=239+162*(j/3)
            if(x+98>=2560)return null
            val center=Window(gray,x+4,y+4,21,19)
            if(j==12 && center.norm<6*sqrt(399.0))return null
            if(j>=13) {
                if(center.norm>15*sqrt(399.0))return null
                continue
            }
            val best=mutableMapOf<String,Double>()
            for(dx in -2..2) {
                val icon=if(dx==0)center else Window(gray,x+4+dx,y+4,21,19)
                val text=Window(gray,x+48+dx,y+6,56,17)
                for(ref in library) {
                    val a=icon.score(ref.icon)
                    if(a<.51)continue
                    val b=text.score(ref.text)
                    if(b<.75)continue
                    val score=.45*a+.55*b
                    if(score>(best[ref.id] ?: .72))best[ref.id]=score
                }
            }
            val picks=best.entries.sortedByDescending {it.value}
            val top=picks.firstOrNull() ?: continue
            if(picks.size==1 || top.value-picks[1].value>.08)roles[j+1]=top.key
        }
        if(!allowPartial && roles.size<4)return null
        return Grid(shift,13,roles)
    }
}
