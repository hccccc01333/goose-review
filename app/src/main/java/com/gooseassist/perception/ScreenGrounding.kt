package com.gooseassist.perception

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

data class ScreenGround(val x: Float,val y: Float,val visibleFeet: Boolean,val errorPixels: Float)

/** Ground anchors belong to the character, not the number circle or the viewer.
 * The full nameplate locates the body horizontally. Visible outlined feet refine
 * its base; covered feet retain an explicitly approximate nameplate estimate. */
class ScreenGrounding: AutoCloseable {
    private val rgba=Mat();private val rgb=Mat();private val hsv=Mat()
    private val mask=Mat();private val labels=Mat();private val stats=Mat();private val centers=Mat()
    fun locate(bitmap: Bitmap,badges: List<FastBadge>): List<FastBadge> {
        Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
        return badges.map {badge->badge.copy(ground=ground(badge,badges))}
    }
    private fun ground(badge: FastBadge,badges: List<FastBadge>): ScreenGround? {
        val cx=badge.x*800;val cy=badge.y*500;val d=badge.width*800
        if(d !in 14f..42f)return null
        val left=(cx+d/2+1).toInt().coerceIn(0,799)
        var right=minOf(795,left+180)
        badges.filter {it.x>badge.x+.03 && abs(it.y-badge.y)<.03}.forEach {right=minOf(right,(it.x*800-d/2-2).toInt())}
        val top=(cy-d*.40).toInt().coerceAtLeast(0);val bottom=(cy+d*.42).toInt().coerceAtMost(500)
        if(right<=left || bottom<=top)return null
        val crop=hsv.submat(Rect(left,top,right-left,bottom-top));val colors=ByteArray((crop.total()*3).toInt());crop.get(0,0,colors);crop.release()
        val ink=ByteArray((right-left)*(bottom-top))
        for(i in ink.indices) {
            val h=colors[i*3].toInt() and 255;val s=colors[i*3+1].toInt() and 255;val v=colors[i*3+2].toInt() and 255
            if(s<90 && v>175 || (h<12 || h>170) && s>140 && v>90)ink[i]=255.toByte()
        }
        mask.create(bottom-top,right-left,CvType.CV_8UC1);mask.put(0,0,ink)
        val count=Imgproc.connectedComponentsWithStats(mask,labels,stats,centers)
        val boxes=IntArray(count*5);stats.get(0,0,boxes)
        val letters=(1 until count).mapNotNull {i->val j=i*5;val w=boxes[j+2];val h=boxes[j+3]
            if(w in 2..(d*.95).toInt() && h in 3..(d*.8).toInt() && boxes[j+4]>=3)boxes[j]+left to w else null}.sortedBy {it.first}
        var end: Int?=null
        for((x,w) in letters) {
            if(end==null) {if(x-left>d*1.3)break;end=x+w}
            else if(x-end<=maxOf(8f,d*.48f))end=maxOf(end,x+w) else break
        }
        val nameEnd=end ?: return null
        var gx=(cx-d/2+nameEnd+1)/2;var gy=cy+d*3.5f
        val x0=(gx-d*.7).toInt().coerceAtLeast(0);val x1=(gx+d*.7).toInt().coerceAtMost(800)
        val y0=(cy+d*2.6).toInt().coerceAtLeast(0);val y1=(cy+d*4.25).toInt().coerceAtMost(500)
        data class Foot(val score: Double,val x: Float,val y: Float)
        val feet=mutableListOf<Foot>()
        if(x1>x0 && y1>y0) {
            val footCrop=hsv.submat(Rect(x0,y0,x1-x0,y1-y0))
            try {Core.inRange(footCrop,Scalar(5.0,140.0,75.0),Scalar(30.0,255.0,255.0),mask)}finally {footCrop.release()}
            val n=Imgproc.connectedComponentsWithStats(mask,labels,stats,centers);val b=IntArray(n*5);stats.get(0,0,b)
            val c=DoubleArray(n*2);centers.get(0,0,c)
            for(i in 1 until n) {val j=i*5;val w=b[j+2];val h=b[j+3];val area=b[j+4]
                val px=(c[i*2]+x0).toFloat();val py=(b[j+1]+y0+h-1).toFloat()
                if(w in 2..(d*1.05).toInt() && h in 2..(d*.65).toInt() && area in 3..180 && abs(px-gx)<d*.65 &&
                    !(px>565 && py>330) && !(px<220 && py>360) && py<488)
                    feet+=Foot(abs(py-(cy+d*3.5)).toDouble()+abs(px-gx)*.3,px,py)
            }
        }
        val best=feet.minByOrNull {it.score}
        if(best!=null) {val pair=feet.filter {abs(it.y-best.y)<6 && abs(it.x-best.x)<d*.8};gx=pair.map {it.x}.average().toFloat();gy=pair.maxOf {it.y}}
        // A hidden target may extend just outside the screen; its estimate is
        // retained with uncertainty, rather than moved onto the observer.
        if(gx !in 0f..800f || gy !in 0f..560f)return null
        return ScreenGround(gx/800,gy/500,best!=null,if(best!=null)4f else d*.55f)
    }
    override fun close() {listOf(rgba,rgb,hsv,mask,labels,stats,centers).forEach {it.release()}}
}
