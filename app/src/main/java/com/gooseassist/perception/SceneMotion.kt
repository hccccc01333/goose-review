package com.gooseassist.perception

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.*

data class SceneDisplacement(val fromAt: Long,val dx: Float,val dy: Float,val previousGrounds: Map<Int,ScreenGround>)

/** Calibrate the map/screen scale from observed camera motion, excluding HUD and
 * character regions. A bidirectional check rejects moving/ambiguous features. */
class SceneMotion: AutoCloseable {
    private var previous: Mat?=null;private var at=0L
    private var grounds=emptyMap<Int,ScreenGround>();private var previousBadges=emptyList<FastBadge>()
    fun update(bitmap: Bitmap,now: Long,badges: List<FastBadge>): SceneDisplacement? {
        if(now-at<250)return null
        val rgba=Mat();val small=Mat();val gray=Mat()
        Utils.bitmapToMat(bitmap,rgba);Imgproc.resize(rgba,small,Size(400.0,250.0));Imgproc.cvtColor(small,gray,Imgproc.COLOR_RGBA2GRAY);rgba.release();small.release()
        val old=previous;val oldAt=at;val oldGrounds=grounds
        val result=if(old!=null && now-oldAt in 100..900)measure(old,gray,previousBadges)?.let {SceneDisplacement(oldAt,it.x.toFloat()*2,it.y.toFloat()*2,oldGrounds)} else null
        old?.release();previous=gray;at=now;grounds=badges.mapNotNull {b->b.ground?.let {b.number to it}}.toMap();previousBadges=badges
        return result
    }
    private fun measure(before: Mat,after: Mat,badges: List<FastBadge>): Point? {
        val mask=Mat.zeros(250,400,CvType.CV_8UC1)
        Imgproc.rectangle(mask,Point(115.0,55.0),Point(325.0,200.0),Scalar(255.0),-1)
        Imgproc.rectangle(mask,Point(280.0,160.0),Point(399.0,249.0),Scalar(0.0),-1)
        for(b in badges)b.ground?.let {g->
            val x=g.x.toDouble()*400;val y=g.y.toDouble()*250
            Imgproc.rectangle(mask,Point((x-30).coerceAtLeast(0.0),(y-65).coerceAtLeast(0.0)),
                Point((x+30).coerceAtMost(399.0),(y+15).coerceAtMost(249.0)),Scalar(0.0),-1)
        }
        val corners=MatOfPoint();val from=MatOfPoint2f();val to=MatOfPoint2f();val back=MatOfPoint2f();val status=MatOfByte();val backStatus=MatOfByte();val error=MatOfFloat();val backError=MatOfFloat()
        try {
            Imgproc.goodFeaturesToTrack(before,corners,100,.02,5.0,mask);if(corners.total()<15)return null
            from.fromArray(*corners.toArray());Video.calcOpticalFlowPyrLK(before,after,from,to,status,error,Size(21.0,21.0),4)
            Video.calcOpticalFlowPyrLK(after,before,to,back,backStatus,backError,Size(21.0,21.0),4)
            val a=from.toArray();val b=to.toArray();val c=back.toArray();val ok=status.toArray();val bo=backStatus.toArray();val e=error.toArray()
            val deltas=a.indices.filter {ok[it].toInt()!=0 && bo[it].toInt()!=0 && e[it]<25 && hypot(c[it].x-a[it].x,c[it].y-a[it].y)<1.5}
                .map {Point(b[it].x-a[it].x,b[it].y-a[it].y)}
            if(deltas.size<15)return null
            val dx=deltas.map {it.x}.sorted()[deltas.size/2];val dy=deltas.map {it.y}.sorted()[deltas.size/2]
            val count=deltas.count {hypot(it.x-dx,it.y-dy)<1.5}
            return if(count>=15 && count.toDouble()/deltas.size>=.65)Point(dx,dy) else null
        }finally {listOf(mask,corners,from,to,back,status,backStatus,error,backError).forEach {it.release()}}
    }
    override fun close() {previous?.release();previous=null;grounds=emptyMap();previousBadges=emptyList();at=0}
}
