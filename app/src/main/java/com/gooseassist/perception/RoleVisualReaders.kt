package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.roleintel.DetectiveMark
import com.gooseassist.roleintel.DetectiveMarkAssociations
import com.gooseassist.roleintel.TrackingArrow
import com.gooseassist.roleintel.ArrowHeading
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** The target number selects the colour gate; colour never invents a target identity. */
class TrackingArrowReader(context: Context): AutoCloseable {
    private val template: MatOfPoint
    init {
        val b=context.assets.open("vision/role_observations/tracker_arrow.png").use {BitmapFactory.decodeStream(it)}
        val rgba=Mat();val alpha=Mat();Utils.bitmapToMat(b,rgba);b.recycle();Core.extractChannel(rgba,alpha,3);rgba.release()
        Imgproc.threshold(alpha,alpha,100.0,255.0,Imgproc.THRESH_BINARY)
        val contours=mutableListOf<MatOfPoint>();val hierarchy=Mat();Imgproc.findContours(alpha,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
        template=contours.maxBy {Imgproc.contourArea(it)};contours.filter {it!==template}.forEach {it.release()};hierarchy.release();alpha.release()
    }
    fun read(bitmap: Bitmap,targetNumber: Int?=null): TrackingArrow? {
        if(bitmap.width!=800 || bitmap.height!=500 || targetNumber !in 1..15)return null
        // Public task arrows have almost the same silhouette and neutral fill.
        // A white/grey seat cannot disambiguate them from pixels alone.
        if(targetNumber in setOf(1,14))return null
        val rgba=Mat();val rgb=Mat();val hsv=Mat();val mask=Mat();val hierarchy=Mat();val gray=Mat();val edges=Mat()
        val contours=mutableListOf<MatOfPoint>()
        try {
            Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
            val pixels=ByteArray(800*500*3);hsv.get(0,0,pixels)
            val accepted=ByteArray(800*500) {i->
                val h=(pixels[i*3].toInt() and 255)*2f
                val s=(pixels[i*3+1].toInt() and 255)/255f;val v=(pixels[i*3+2].toInt() and 255)/255f
                val agrees=if(targetNumber==15)h in 20f..55f && s in .12f.. .45f && v>.45f
                    else if(targetNumber==9)s<.25f && v<.40f
                    else FixedBadgePalette.agrees(targetNumber!!,h,s,v)
                if(agrees)255.toByte() else 0
            }
            mask.create(500,800,CvType.CV_8UC1);mask.put(0,0,accepted)
            mask.copyTo(edges)
            Imgproc.findContours(edges,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            // Dim scene pixels can share a coloured arrow's hue and attach to
            // its contour. Add bright-core proposals, retaining the original
            // mask as the independent fill check (and for dark seat arrows).
            if(targetNumber!=9) {
                val bright=Mat();val proposals=mutableListOf<MatOfPoint>()
                try {
                    Core.inRange(hsv,Scalar(0.0,0.0,90.0),Scalar(180.0,255.0,255.0),bright)
                    Core.bitwise_and(mask,bright,edges)
                    Imgproc.findContours(edges,proposals,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
                    contours+=proposals
                } finally {bright.release()}
            }
            // Green/dark arrows can share the scene background's family.
            // Independent edge proposals still need the same shape and fill gates.
            val outlineContours=mutableListOf<MatOfPoint>()
            Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY);Imgproc.Canny(gray,edges,8.0,24.0)
            Imgproc.findContours(edges,outlineContours,hierarchy,Imgproc.RETR_LIST,Imgproc.CHAIN_APPROX_SIMPLE)
            contours+=outlineContours
            val candidates=contours.mapNotNull { contour->
                val box=Imgproc.boundingRect(contour);val cx=(box.x+box.width/2f)/800;val cy=(box.y+box.height/2f)/500
                if(box.width !in 8..140 || box.height !in 8..140)return@mapNotNull null
                val edge=box.x==0 || box.y==0 || box.x+box.width==800 || box.y+box.height==500
                val area=Imgproc.contourArea(contour)
                if(area<45 || area/(box.width*box.height) !in .20.. .85)return@mapNotNull null
                val error=Imgproc.matchShapes(template,contour,Imgproc.CONTOURS_MATCH_I1,0.0)
                // Real off-screen bearings touch the viewport. A lightly clipped
                // silhouette still needs the colour, unique hull and nose gates.
                if(!error.isFinite() || error>(if(edge).12 else .09))return@mapNotNull null
                val fill=Mat.zeros(500,800,CvType.CV_8UC1);val supported=Mat()
                val fraction=try {
                    Imgproc.drawContours(fill,listOf(contour),0,Scalar(255.0),-1)
                    Core.bitwise_and(fill,mask,supported)
                    Core.countNonZero(supported).toDouble()/Core.countNonZero(fill).coerceAtLeast(1)
                }finally {fill.release();supported.release()}
                if(fraction<.70)return@mapNotNull null
                val heading=heading(contour) ?: return@mapNotNull null
                TrackingArrow(cx,cy,max(box.width,box.height).toFloat(),(1-error).toFloat(),targetNumber,heading)
            }
            val unique=mutableListOf<TrackingArrow>()
            for(candidate in candidates.sortedByDescending {it.score})if(unique.none {
                hypot((it.x-candidate.x)*800,(it.y-candidate.y)*500)<=2 && abs(it.size-candidate.size)<=3
            })unique+=candidate
            return unique.singleOrNull()
        } finally {contours.forEach {it.release()};listOf(rgba,rgb,hsv,mask,hierarchy,gray,edges).forEach {it.release()}}
    }
    private fun heading(contour: MatOfPoint): ArrowHeading? {
        val indices=MatOfInt();val hull=MatOfPoint2f();val polygon=MatOfPoint2f()
        return try {
            Imgproc.convexHull(contour,indices)
            val points=contour.toArray();hull.fromArray(*indices.toArray().map {points[it]}.toTypedArray())
            Imgproc.approxPolyDP(hull,polygon,Imgproc.arcLength(hull,true)*.025,true)
            ArrowHeading.fromTriangle(polygon.toArray().map {it.x.toFloat() to it.y.toFloat()})
        } finally {indices.release();hull.release();polygon.release()}
    }
    override fun close() {template.release()}
}

/** Actual retained icon crop. Its visible appearance is recorded without inventing a knife result. */
class DetectiveMarkReader(context: Context): AutoCloseable {
    private val template=Mat()
    init {
        val b=context.assets.open("vision/role_observations/detective_white_mark.png").use {BitmapFactory.decodeStream(it)}
        val rgba=Mat();Utils.bitmapToMat(b,rgba);b.recycle();Imgproc.cvtColor(rgba,template,Imgproc.COLOR_RGBA2GRAY);rgba.release()
    }
    fun read(bitmap: Bitmap, badges: List<FastBadge>): List<DetectiveMark> {
        if(bitmap.width!=800 || bitmap.height!=500)return emptyList()
        val rgba=Mat();val gray=Mat()
        try {
            Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
            val candidates=badges.groupBy {it.number}.values.mapNotNull {it.singleOrNull()}.filter {it.confidence>=.95f}.mapNotNull { b->
                val x=b.x*800;val y=b.y*500;val width=b.width*800
                val left=floor(x-width*1.55f).toInt().coerceAtLeast(0);val top=floor(y-width*.65f).toInt().coerceAtLeast(0)
                val right=ceil(x-width*.50f).toInt().coerceAtMost(800);val bottom=ceil(y+width*.65f).toInt().coerceAtMost(500)
                if(right<=left || bottom<=top)return@mapNotNull null
                val roi=gray.submat(Rect(left,top,right-left,bottom-top));var best=0.0;var matchX=0f;var matchY=0f;var matchSize=0f
                try {for(ratio in listOf(.72,.78,.84,.90)) {
                    val w=(width*ratio).roundToInt().coerceAtLeast(8);val h=(w*template.rows().toDouble()/template.cols()).roundToInt()
                    if(w>roi.cols() || h>roi.rows())continue
                    val resized=Mat();val result=Mat()
                    try {Imgproc.resize(template,resized,Size(w.toDouble(),h.toDouble()),0.0,0.0,Imgproc.INTER_AREA)
                        Imgproc.matchTemplate(roi,resized,result,Imgproc.TM_CCOEFF_NORMED)
                        val found=Core.minMaxLoc(result)
                        if(found.maxVal>best) {best=found.maxVal;matchX=((left+found.maxLoc.x+w/2.0)/800).toFloat();matchY=((top+found.maxLoc.y+h/2.0)/500).toFloat();matchSize=max(w,h).toFloat()}
                    } finally {resized.release();result.release()}
                }}finally {roi.release()}
                if(best>=.88 && best.isFinite())DetectiveMark(b.number,"WHITE_GOOSE_MARK",best.toFloat(),matchX,matchY,matchSize) else null
            }
            return DetectiveMarkAssociations.unique(candidates)
        } finally {rgba.release();gray.release()}
    }
    override fun close() {template.release()}
}
