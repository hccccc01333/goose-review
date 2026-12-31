package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.roleintel.*
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgproc.Imgproc
import kotlin.math.*

data class LocalScanRead(val snapshot: LocalScanSnapshot?,val status: String,val proposalCount: Int,val processingMs: Double,
    val proposalMs: Double=0.0,val registrationMs: Double=0.0,val searchPixelFraction: Double=1.0,val numberProfile: ScanNumberProfile?=null)

/** Full-map scan candidates with independent registration and no self-position fallback.
 * Number pins use their own frame/digit reader and are never inferred from a red glow. */
class LocalScanReader(context: Context,private val cachedRegistration: Boolean=true,numberDecision: ((org.json.JSONObject)->Unit)?=null,nativeNumberGlyphs: Boolean=true,
    cropNumberComponents: Boolean=true,precomputeNumberGeometry: Boolean=true,
    private val glowDecision: ((org.json.JSONObject)->Unit)?=null): AutoCloseable {
    private data class Blob(val box: Rect,val area: Int,val center: Point,val score: Double)
    private val sift=SIFT.create(3500)
    private val matcher=DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE)
    private val reference=Mat();private val referenceKeys=MatOfKeyPoint();private val referenceDescriptors=Mat()
    private val fitMask=Mat();private val floorMask=Mat()
    private val rgba=Mat();private val gray=Mat();private val registrationGray=Mat();private val red=Mat();private val green=Mat();private val blue=Mat()
    private val maximum=Mat();private val chroma=Mat();private val mask=Mat();private val labels=Mat();private val stats=Mat();private val centroids=Mat();private val scores=Mat()
    private val templates: Map<Int,Mat>
    private val referenceArray: Array<KeyPoint>
    private val patchCache=ScanMapPatchCache()
    private val numberReader=lazy {ScanNumberReader(context,numberDecision,nativeNumberGlyphs,cropNumberComponents,precomputeNumberGeometry)}
    init {
        fun load(name: String)=context.assets.open(name).use {BitmapFactory.decodeStream(it)}
        val map=load("vision/mother_goose_reference_v2.png");Utils.bitmapToMat(map,rgba);map.recycle()
        Imgproc.cvtColor(rgba,reference,Imgproc.COLOR_RGBA2GRAY)
        val sourceMask=load("vision/mother_goose_mask_v2.png");Utils.bitmapToMat(sourceMask,rgba);sourceMask.recycle()
        Imgproc.cvtColor(rgba,fitMask,Imgproc.COLOR_RGBA2GRAY)
        // Existing feature mask excludes task/label circles. Those holes are NOT empty floor.
        floorMask.create(fitMask.size(),CvType.CV_8UC1);floorMask.setTo(Scalar(0.0))
        val contours=ArrayList<MatOfPoint>();val hierarchy=Mat();val copy=fitMask.clone()
        try {Imgproc.findContours(copy,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            Imgproc.drawContours(floorMask,contours,-1,Scalar(255.0),Imgproc.FILLED)
        }finally {copy.release();hierarchy.release();contours.forEach {it.release()}}
        sift.detectAndCompute(reference,fitMask,referenceKeys,referenceDescriptors);referenceArray=referenceKeys.toArray()
        val sprite=load("vision/scan/scan_dot.png")
        val pixels=IntArray(sprite.width*sprite.height);sprite.getPixels(pixels,0,sprite.width,0,0,sprite.width,sprite.height)
        val values=FloatArray(pixels.size) {i->val p=pixels[i];val alpha=(p ushr 24)/255f
            max(0f,((p shr 16 and 255)-max(p shr 8 and 255,p and 255))*alpha)}
        val original=Mat(sprite.height,sprite.width,CvType.CV_32FC1);original.put(0,0,values);sprite.recycle()
        templates=(16..52 step 2).associateWith {size->Mat().also {Imgproc.resize(original,it,Size(size.toDouble(),size.toDouble()),0.0,0.0,Imgproc.INTER_AREA)}}
        original.release()
    }

    fun read(bitmap: Bitmap,roleId: String?): LocalScanRead {
        val start=System.nanoTime()
        var proposalMs=0.0;var registrationMs=0.0;var searchPixelFraction=1.0
        var numberProfile: ScanNumberProfile?=null
        fun result(snapshot: LocalScanSnapshot?,status: String,n: Int)=LocalScanRead(snapshot,status,n,(System.nanoTime()-start)/1e6,proposalMs,registrationMs,searchPixelFraction,numberProfile)
        if(!supports(roleId))return result(null,"role_not_supported",0)
        if(bitmap.width !in 400..1600 || bitmap.height !in 250..1600)return result(null,"unsupported_source_size",0)
        Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
        val verificationStarted=System.nanoTime()
        val verifiedFit=if(cachedRegistration)patchCache.locate(gray) else null
        registrationMs=(System.nanoTime()-verificationStarted)/1e6
        val bounds=verifiedFit?.searchBounds(bitmap.width,bitmap.height,if(roleId=="awaken_detector")46 else 30) ?: ScanSearchBounds(0,0,bitmap.width,bitmap.height)
        searchPixelFraction=bounds.width.toDouble()*bounds.height/(bitmap.width.toDouble()*bitmap.height)
        if(roleId=="awaken_detector") {
            val pins=numberReader.value.read(rgba,gray,bounds)
            numberProfile=numberReader.value.lastProfile
            proposalMs=(System.nanoTime()-start)/1e6-registrationMs
            if(pins.isNotEmpty()) {
                val registrationStarted=System.nanoTime();val fit=verifiedFit ?: register()
                registrationMs+=(System.nanoTime()-registrationStarted)/1e6
                if(fit==null)return result(null,"number_pin_map_registration_rejected",pins.size)
                val valid=pins.filter {p->fit.project(p.x,p.y)?.let {(x,y)->
                    floorMask.get((y*floorMask.rows()).roundToInt().coerceIn(0,floorMask.rows()-1),
                        (x*floorMask.cols()).roundToInt().coerceIn(0,floorMask.cols()-1))[0]>100
                }==true}
                if(valid.isNotEmpty() && valid.size<=15)return result(LocalScanSnapshot(bitmap.width,bitmap.height,valid,emptyList(),fit,ScanMarkerStyle.NUMBER_PIN),"number_pin_candidate",pins.size)
            }
            // Before awakening, the same selected role may still expose anonymous red glows.
            // Never invent an identity when the digit or marker could not be read.
        }
        val field=rgba.submat(Rect(bounds.left,bounds.top,bounds.width,bounds.height))
        try {Core.extractChannel(field,red,0);Core.extractChannel(field,green,1);Core.extractChannel(field,blue,2)}finally {field.release()}
        Core.max(green,blue,maximum);Core.subtract(red,maximum,chroma);chroma.convertTo(chroma,CvType.CV_32FC1)
        Imgproc.threshold(chroma,mask,100.0,255.0,Imgproc.THRESH_BINARY);mask.convertTo(mask,CvType.CV_8UC1)
        val count=Imgproc.connectedComponentsWithStats(mask,labels,stats,centroids)
        val boxes=IntArray(count*5);stats.get(0,0,boxes);val centers=DoubleArray(count*2);centroids.get(0,0,centers)
        val blobs=mutableListOf<Blob>()
        val diagnostic=if(glowDecision==null)null else org.json.JSONArray()
        for(i in 1 until count) {
            val j=i*5;val w=boxes[j+2];val h=boxes[j+3];val area=boxes[j+4]
            if(w !in 6..48 || h !in 6..48 || area !in 20..1000 || w.toDouble()/h !in .6..1.65)continue
            val center=Point(centers[i*2],centers[i*2+1]);var best=0.0
            for((size,template) in templates) {
                val x=(center.x-size/2.0).roundToInt()-3;val y=(center.y-size/2.0).roundToInt()-3
                if(x<0 || y<0 || x+size+6>chroma.cols() || y+size+6>chroma.rows())continue
                val view=chroma.submat(Rect(x,y,size+6,size+6))
                try {Imgproc.matchTemplate(view,template,scores,Imgproc.TM_CCOEFF_NORMED)}finally {view.release()}
                val score=Core.minMaxLoc(scores).maxVal;if(score.isFinite())best=max(best,score)
            }
            diagnostic?.put(org.json.JSONObject().put("x",center.x+bounds.left).put("y",center.y+bounds.top)
                .put("width",w).put("height",h).put("area",area).put("fill",area.toDouble()/(w*h)).put("score",best))
            if(best>=.60)blobs+=Blob(Rect(boxes[j]+bounds.left,boxes[j+1]+bounds.top,w,h),area,
                Point(center.x+bounds.left,center.y+bounds.top),best)
        }
        if(diagnostic!=null)glowDecision?.invoke(org.json.JSONObject().put("components",diagnostic))
        proposalMs=(System.nanoTime()-start)/1e6-registrationMs
        if(blobs.none {it.score>=.88})return result(null,"no_scan_pattern",blobs.size)
        val registrationStarted=System.nanoTime();val registered=verifiedFit ?: register();registrationMs+=(System.nanoTime()-registrationStarted)/1e6
        val fit=registered ?: return result(null,"map_registration_rejected",blobs.size)
        fun onFloor(b: Blob): Boolean {
            val p=fit.project(b.center.x.toFloat(),b.center.y.toFloat()) ?: return false
            val x=(p.first*floorMask.cols()).roundToInt().coerceIn(0,floorMask.cols()-1)
            val y=(p.second*floorMask.rows()).roundToInt().coerceIn(0,floorMask.rows()-1)
            return floorMask.get(y,x)[0]>100
        }
        val valid=blobs.filter {onFloor(it)}
        val normalSizes=valid.filter {it.score>=.88 && it.area.toDouble()/(it.box.width*it.box.height)>=.68}
            .map {max(it.box.width,it.box.height)}.sorted()
        val normalSize=normalSizes.getOrNull(normalSizes.size/2)
        val clear=valid.filter {ScanGlowShape.clear(it.score,it.box.width,it.box.height,it.area,normalSize)}
        if(clear.isEmpty() || clear.size>15)return result(null,"no_clear_registered_markers",blobs.size)
        val median=clear.map {max(it.box.width,it.box.height)}.sorted()[clear.size/2]
        val overlaps=valid.filter {b->b !in clear && b.score>=.65 && b.area.toDouble()/(b.box.width*b.box.height) in .42.. .70 &&
            max(b.box.width,b.box.height)>median*1.4 && max(b.box.width,b.box.height)<median*4}
        if(clear.size+overlaps.size>15)return result(null,"too_many_marker_groups",blobs.size)
        val snapshot=LocalScanSnapshot(bitmap.width,bitmap.height,clear.map {ScanSpot(it.center.x.toFloat(),it.center.y.toFloat(),it.score.toFloat().coerceIn(0f,1f))},
            overlaps.map {ScanOverlap(it.box.x,it.box.y,it.box.width,it.box.height)},fit)
        return result(snapshot,"candidate",blobs.size)
    }

    private fun register(): ScanMapFit? {
        val keys=MatOfKeyPoint();val desc=Mat();val empty=Mat();val from=MatOfPoint2f();val to=MatOfPoint2f();val inliers=Mat()
        val matches=ArrayList<MatOfDMatch>()
        try {
            // Keep marker extraction at evidence resolution. Only descriptors use a smaller image;
            // keypoints are lifted back to the original source before fitting the affine map.
            val sourceScale=min(1.0,800.0/gray.cols())
            val query=if(sourceScale<1) {
                Imgproc.resize(gray,registrationGray,Size(800.0,(gray.rows()*sourceScale).roundToInt().toDouble()),0.0,0.0,Imgproc.INTER_AREA)
                registrationGray
            } else gray
            sift.detectAndCompute(query,empty,keys,desc);if(desc.empty())return null
            matcher.knnMatch(desc,referenceDescriptors,matches,2)
            val good=matches.map {it.toArray()}.filter {it.size==2 && it[0].distance<it[1].distance*.60}
                .map {it[0]}.sortedBy {it.distance}.distinctBy {it.trainIdx}
            if(good.size<18)return null
            val source=keys.toArray();val q=good.map {source[it.queryIdx].pt.let {p->
                Point(p.x*gray.cols()/query.cols(),p.y*gray.rows()/query.rows())
            }};val r=good.map {referenceArray[it.trainIdx].pt}
            from.fromArray(*q.toTypedArray());to.fromArray(*r.toTypedArray())
            val affine=Calib3d.estimateAffinePartial2D(from,to,inliers,Calib3d.RANSAC,4.0)
            try {
                if(affine.empty())return null
                val bits=ByteArray(good.size);inliers.get(0,0,bits)
                val indices=bits.indices.filter {bits[it].toInt()!=0};val ratio=indices.size.toDouble()/good.size
                if(indices.size<18 || ratio<.5)return null
                val a=affine.get(0,0)[0];val b=affine.get(0,1)[0];val tx=affine.get(0,2)[0]
                val c=affine.get(1,0)[0];val d=affine.get(1,1)[0];val ty=affine.get(1,2)[0]
                if(hypot(a,c) !in .1..10.0 || abs(atan2(c,a))>.06 || a*d-b*c<=0)return null
                val rx=indices.map {r[it].x};val ry=indices.map {r[it].y}
                if(rx.max()-rx.min()<reference.cols()*.55 || ry.max()-ry.min()<reference.rows()*.45)return null
                val errors=indices.map {i->hypot(a*q[i].x+b*q[i].y+tx-r[i].x,c*q[i].x+d*q[i].y+ty-r[i].y)}.sorted()
                val error=errors[errors.size/2];if(error>3)return null
                val fit=ScanMapFit(a,b,tx,c,d,ty,reference.cols(),reference.rows(),indices.size,ratio,error)
                if(cachedRegistration)patchCache.remember(gray,fit,indices.map {q[it]},indices.map {r[it]})
                return fit
            }finally {affine.release()}
        }finally {keys.release();desc.release();empty.release();from.release();to.release();inliers.release();matches.forEach {it.release()}}
    }
    /** Independent map-only registration for other map overlays. No scan identity or observer position input. */
    fun locateMap(bitmap: Bitmap): ScanMapFit? {
        if(bitmap.width !in 400..1600 || bitmap.height !in 250..1600)return null
        Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
        return (if(cachedRegistration)patchCache.locate(gray) else null) ?: register()
    }
    override fun close() {
        listOf(reference,referenceKeys,referenceDescriptors,fitMask,floorMask,rgba,gray,registrationGray,red,green,blue,maximum,chroma,mask,labels,stats,centroids,scores).forEach {it.release()}
        templates.values.forEach {it.release()};sift.clear();matcher.clear()
        patchCache.close()
        if(numberReader.isInitialized())numberReader.value.close()
    }
    companion object {fun supports(roleId: String?)=roleId in setOf("detector","awaken_detector")}
}
