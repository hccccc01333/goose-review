package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import com.gooseassist.assist.GameMaps
import com.gooseassist.roleintel.ScanMapFit
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.calib3d.Calib3d
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** One source descriptor pass shared by four independent full-map registrations. */
class EngineerMapReader(context:Context):AutoCloseable {
    private val references=listOf(GameMaps.SHIP,"basement_v1","goosechapel_v1","jungle_v1").associateWith {
        MapReferenceFeatures.load(context,GameMaps.find(it)!!,"$it.engineer.sift")
    }
    private val sift=SIFT.create(2500)
    private val matcher=DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE)
    fun locate(bitmap:Bitmap):ScanMapFit? {
        val rgba=Mat();val gray=Mat();val keys=MatOfKeyPoint();val desc=Mat();val empty=Mat()
        try {
            Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
            val scale=min(1.0,800.0/bitmap.width)
            if(scale<1)Imgproc.resize(gray,gray,Size(800.0,bitmap.height*scale))
            sift.detectAndCompute(gray,empty,keys,desc);if(desc.empty())return null
            val source=keys.toArray()
            val fits=references.mapNotNull {(id,ref)->
                val matches=mutableListOf<MatOfDMatch>();val from=MatOfPoint2f();val to=MatOfPoint2f();val mask=Mat()
                try {
                    matcher.knnMatch(desc,ref.descriptors,matches,2)
                    val good=matches.map {it.toArray()}.filter {it.size==2 && it[0].distance<it[1].distance*.60}
                        .map {it[0]}.sortedBy {it.distance}.distinctBy {it.trainIdx}
                    if(good.size<18)return@mapNotNull null
                    val q=good.map {source[it.queryIdx].pt.let {p->Point(p.x/scale,p.y/scale)}}
                    val r=good.map {ref.keys[it.trainIdx].pt}
                    from.fromArray(*q.toTypedArray());to.fromArray(*r.toTypedArray())
                    val matrix=Calib3d.estimateAffinePartial2D(from,to,mask,Calib3d.RANSAC,4.0)
                    try {
                        if(matrix.empty())return@mapNotNull null
                        val flags=ByteArray(good.size);mask.get(0,0,flags)
                        val accepted=flags.indices.filter {flags[it].toInt()!=0};val ratio=accepted.size.toDouble()/good.size
                        if(accepted.size<18 || ratio<.65)return@mapNotNull null
                        val a=matrix.get(0,0)[0];val b=matrix.get(0,1)[0];val tx=matrix.get(0,2)[0]
                        val c=matrix.get(1,0)[0];val d=matrix.get(1,1)[0];val ty=matrix.get(1,2)[0]
                        if(a*d-b*c<=0 || hypot(a,c) !in .1..10.0 || abs(atan2(c,a))>.06)return@mapNotNull null
                        // A tall map can occupy less screen width. Reject minimaps by fitted full-map
                        // dimensions, then independently require broad reference coverage below.
                        val fittedScale=hypot(a,c)
                        if(ref.width/fittedScale<bitmap.width*.28 || ref.height/fittedScale<bitmap.height*.4)return@mapNotNull null
                        val rx=accepted.map {r[it].x};val ry=accepted.map {r[it].y}
                        if(rx.max()-rx.min()<ref.width*.5 || ry.max()-ry.min()<ref.height*.4)return@mapNotNull null
                        val error=accepted.map {i->hypot(a*q[i].x+b*q[i].y+tx-r[i].x,c*q[i].x+d*q[i].y+ty-r[i].y)}.sorted().let {it[it.size/2]}
                        if(error>3)return@mapNotNull null
                        ScanMapFit(a,b,tx,c,d,ty,ref.width,ref.height,accepted.size,ratio,error,mapId=id)
                    } finally {matrix.release()}
                } finally {matches.forEach {it.release()};from.release();to.release();mask.release()}
            }.sortedByDescending {it.inliers}
            return fits.firstOrNull()?.takeIf {fits.size==1 || fits[1].inliers<it.inliers*.6}
        } finally {rgba.release();gray.release();keys.release();desc.release();empty.release()}
    }
    override fun close() {references.values.forEach {it.descriptors.release()};sift.clear();matcher.clear()}
}
