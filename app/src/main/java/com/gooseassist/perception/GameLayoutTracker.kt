package com.gooseassist.perception

import java.nio.ByteBuffer
import kotlin.math.*

data class PixelBox(val x:Int,val y:Int,val w:Int,val h:Int) {
    val right get()=x+w
    val bottom get()=y+h
}

data class GameLayout(val content:PixelBox,val minimap:PixelBox,val rimFound:Boolean=false) {
    companion object {
        fun baseline(box:PixelBox):GameLayout {
            val scale=min(box.w/2560.0,box.h/1600.0)
            val w=(300*scale).roundToInt().coerceIn(1,box.w)
            val h=(310*scale).roundToInt().coerceIn(1,box.h)
            val left=(box.right-(460*scale).roundToInt()).coerceIn(box.x,box.right-w)
            return GameLayout(box,PixelBox(left,box.y,w,h))
        }
    }
}

/** Owned by the capture thread. Probe sparse pixels, never retain the Image buffer. */
class GameLayoutTracker {
    private var last:GameLayout?=null
    private var width=0
    private var height=0
    private var next=0L
    private var misses=0
    private var search=0
    private var cursor=0

    fun update(w:Int,h:Int,row:Int,rgba:ByteBuffer,at:Long):GameLayout {
        val same=w==width && h==height
        if(same && at<next)return checkNotNull(last)
        val pixels=Pixels(rgba.duplicate().order(java.nio.ByteOrder.BIG_ENDIAN),row)
        val full=PixelBox(0,0,w,h)
        val box=if(w>=480 && h>=360)pixels.content(full) else full
        val old=last?.takeIf {same && it.content==box}
        if(old==null) {search=0;cursor=0;misses=0}
        width=w;height=h
        val base=GameLayout.baseline(box)
        val result=when {
            box.w<480 || box.h<360 || box.w<=box.h -> base
            old!=null && old.rimFound && pixels.score(old.minimap)>=18 -> {
                misses=0;search=0;cursor=0;old
            }
            else -> {
                val detected=pixels.locate(box,base.minimap,search,cursor)
                if(detected!=null) {search=0;cursor=0}
                else {search=pixels.scaleIndex;cursor=pixels.resume}
                when {
                    detected!=null -> base.copy(minimap=detected,rimFound=true)
                    old!=null && old.rimFound && misses++<3 -> old
                    else -> base
                }
            }
        }
        if(result!==old || !same)misses=0
        next=at+when {
            cursor!=0 -> 30
            search!=0 -> 60
            result.rimFound -> 500
            else -> 350
        }
        last=result
        return result
    }

    private class Pixels(val data:ByteBuffer,val stride:Int) {
        fun light(x:Int,y:Int):Int {
            val i=y*stride+x*4
            val pixel=data.getInt(i)
            return ((pixel ushr 24)+((pixel ushr 16) and 255)+((pixel ushr 8) and 255))/3
        }
        // Require matching bars on opposite sides and a visible transition on many scan lines.
        // An all-black loading frame or a single dark HUD panel cannot define a crop.
        fun content(full:PixelBox):PixelBox {
            fun inset(horizontal:Boolean):Int {
                val span=if(horizontal)full.w else full.h
                val across=if(horizontal)full.h else full.w
                fun count(p:Int):Int {
                    var lit=0
                    for(i in 1..15) {
                        val q=i*across/16
                        if((if(horizontal)light(p,q) else light(q,p))>6)lit++
                    }
                    return lit
                }
                fun edge(reverse:Boolean):Int {
                    var p=0
                    while(p<span*38/100) {
                        if(count(if(reverse)span-1-p else p)>=6) {
                            if(p<8)return 0
                            for(k in max(0,p-15)..p)if(count(if(reverse)span-1-k else k)>=6)return k
                        }
                        p+=16
                    }
                    return 0
                }
                val a=edge(false)
                if(a<8)return 0
                val b=edge(true)
                if(abs(a-b)>3 || b<8)return 0
                for(k in listOf(a/4,a/2,a-3))if(count(k)>1 || count(span-1-k)>1)return 0
                return min(a,b)
            }
            val x=inset(true);val y=inset(false)
            return PixelBox(x,y,full.w-2*x,full.h-2*y)
        }

        // The observed bezel has a bright band at radius 133 between two dark rings.
        // Check support around the entire circle, independent of the player's colour.
        fun score(box:PixelBox):Int = support(box.x+box.w*.5,box.y+box.h*160.0/310,box.w/300.0,32)
        fun support(cx:Double,cy:Double,s:Double,n:Int):Int {
            var votes=0
            for(j in 0 until n) {
                val k=j*32/n
                val dx=xs[k]*s;val dy=ys[k]*s
                val mid=light((cx+133*dx).roundToInt(),(cy+133*dy).roundToInt())
                if(mid>=30 && mid-light((cx+127*dx).roundToInt(),(cy+127*dy).roundToInt())>=20 &&
                    mid-light((cx+140*dx).roundToInt(),(cy+140*dy).roundToInt())>=20)votes++
                if(n==8 && j-votes>=2)return 0
            }
            return votes
        }
        var scaleIndex=0
        var resume=0
        fun locate(b:PixelBox,initial:PixelBox,search:Int,cursor:Int):PixelBox? {
            val deadline=System.nanoTime()+1_500_000L
            if(score(initial)>=23)return initial
            val unit=min(b.w/2560.0,b.h/1600.0)
            var best=19
            var found:PixelBox?=null
            val step=max(1,(unit*3).roundToInt())
            // Two scales per probe. Start with native HUD size, then alternate smaller/larger.
            for(index in search..min(28,search+1)) {
                val i=if(index>20)index-10 else if(index%2==0)index/2 else -(index+1)/2
                val s=unit*(1+i*.02)
                val w=(300*s).roundToInt();val h=(310*s).roundToInt()
                val topLimit=min(b.bottom-h,b.y+(b.h*.045).toInt())
                val start=max(b.x,b.right-(unit*650).toInt())
                val columns=(b.right-w-start)/step+1
                val count=columns*((topLimit-b.y)/step+1)
                val first=if(index==search)cursor else 0
                for(k in first until count) {
                    // Carry only the scan index across frames. Never hold or reuse image pixels.
                    if(k>first && (k-first)%32==0 && System.nanoTime()>=deadline) {
                        scaleIndex=index;resume=k
                        return found
                    }
                    val left=b.right-w-(k%columns)*step
                    val top=b.y+(k/columns)*step
                    val cx=left+150*s;val cy=top+160*s
                    val y=cy.roundToInt()
                    val outer=light((cx+140*s).roundToInt(),y)
                    if(light((cx+133*s).roundToInt(),y)-outer<20)continue
                    if(support(cx,cy,s,8)<6)continue
                    val candidate=PixelBox(left,top,w,h)
                    val votes=score(candidate)
                    if(votes>best) {best=votes;found=candidate}
                    if(best>=28)return found
                }
            }
            scaleIndex=if(search>=27)0 else search+2
            return found
        }
        companion object {
            val xs=DoubleArray(32){cos(it*PI/16)}
            val ys=DoubleArray(32){sin(it*PI/16)}
        }
    }
}
