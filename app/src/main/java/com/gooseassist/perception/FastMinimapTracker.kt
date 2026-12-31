package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.assist.GameMap
import com.gooseassist.assist.GameMaps
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.*

data class MinimapPosition(val x: Float, val y: Float, val confidence: Float, val source: String,
    val relativeX: Float?=null,val relativeY: Float?=null,val motionEpoch: Long=0,val mapId: String=GameMaps.SHIP)

/** Absolute map registration + independent sparse optical flow. Owned by one worker thread. */
class FastMinimapTracker(context: Context,private val localSearchEnabled: Boolean=false,
    private val asyncRegistrationEnabled: Boolean=true,private val continuityFixEnabled: Boolean=true,
    private val structuralFixEnabled: Boolean=true,private val registrationDelayMs: Long=0,
    val mapProfile: GameMap=GameMaps.find(GameMaps.SHIP)!!) : AutoCloseable {
    private val ready = OpenCVLoader.initLocal().also { check(it) { "OpenCV initialization failed" } }
    // The ship has bright white walls. Dark purple/brown maps do not: their
    // few white UI pixels must never override a well-supported texture flow.
    private val wallEvidenceEnabled=structuralFixEnabled && mapProfile.id==GameMaps.SHIP
    private val independentFlow=mapProfile.id!=GameMaps.SHIP
    private val routeGeometry=com.gooseassist.assist.MapAreaMasks.geometry(mapProfile.id)
    private val motionChain=MapMotionChain()
    val mapBitmap: Bitmap = context.assets.open(mapProfile.referenceAsset).use { BitmapFactory.decodeStream(it) }
    private val sift: SIFT
    private val matcher: DescriptorMatcher
    private val registrationExecutor=java.util.concurrent.Executors.newSingleThreadExecutor {job->Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);job.run()
    },"goose-map-registration")}
    private var pendingRegistration: java.util.concurrent.Future<Registration>?=null
    private val registrationStatus=ThreadLocal.withInitial {"registration_pending"}
    private lateinit var backgroundSift: SIFT
    private lateinit var backgroundMatcher: DescriptorMatcher
    private var generation=0L
    private data class Registration(val at: Long,val generation: Long,val expected: Point?,val result: Pair<Point,Double>?,val status: String)
    private val reference = Mat()
    private var directMatcher: LocalMapMatcher?=null
    private var wallMatcher: LocalMapMatcher?=null
    private var referenceColors=ByteArray(0)
    private var referenceMask=ByteArray(0)
    private val referenceDescriptors = Mat()
    private val referenceKeys = MatOfKeyPoint()
    private val circle = Mat.zeros(310, 300, CvType.CV_8UC1)
    private val rgba = Mat()
    private var previousGray: Mat? = null
    private var previousPoints: MatOfPoint2f? = null
    private val previousWalls=Mat()
    private var previousWallPoints: MatOfPoint2f?=null
    private var position: Point? = null
    private var previousMarker: Point? = null
    private var lastAbsolute = 0L
    private var lastStrongAnchorAt = 0L
    private var lastRegistrationAttempt = 0L
    private var lastDirectAttempt = 0L
    private var lastCurrentRecovery=Long.MIN_VALUE/2
    private val edgeRetry=EdgeFrameRetry()
    private var lastAt = 0L
    private var lastClearMean=0.0
    private var relativeX=0f;private var relativeY=0f;private var motionEpoch=0L
    private val referenceArray: Array<KeyPoint>
    private val referenceValues: FloatArray
    var markerPresent = false
        private set
    var lastStatus="idle"
        private set
    var lastLightingGain=1.0
        private set

    init {
        OpenCvRuntime.ensureReady()
        sift = SIFT.create(3000)
        matcher = DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE)
        backgroundSift=SIFT.create(3000);backgroundMatcher=DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE)
        Utils.bitmapToMat(mapBitmap, rgba)
        Imgproc.cvtColor(rgba, reference, Imgproc.COLOR_RGBA2GRAY)
        if(continuityFixEnabled)directMatcher=LocalMapMatcher(reference)
        if(continuityFixEnabled && wallEvidenceEnabled) {
            val referenceRgb=Mat();val referenceHsv=Mat()
            try {
                Imgproc.cvtColor(rgba,referenceRgb,Imgproc.COLOR_RGBA2RGB)
                Imgproc.cvtColor(referenceRgb,referenceHsv,Imgproc.COLOR_RGB2HSV)
                referenceColors=ByteArray((referenceHsv.total()*3).toInt()).also {referenceHsv.get(0,0,it)}
                val walls=MapWallEvidence.extract(referenceHsv)
                try {wallMatcher=LocalMapMatcher(walls,listOf(140,180,220),40,true)}finally {walls.release()}
            }finally {referenceRgb.release();referenceHsv.release()}
        }
        val maskRgba = Mat(); val mask = Mat()
        val maskBitmap=mapProfile.maskAsset?.let {asset->context.assets.open(asset).use {BitmapFactory.decodeStream(it)}}
        if(maskBitmap!=null) {Utils.bitmapToMat(maskBitmap,maskRgba);Imgproc.cvtColor(maskRgba,mask,Imgproc.COLOR_RGBA2GRAY)}
        else {mask.create(mapBitmap.height,mapBitmap.width,CvType.CV_8UC1);mask.setTo(Scalar(255.0))}
        if(structuralFixEnabled)referenceMask=ByteArray(mask.total().toInt()).also {mask.get(0,0,it)}
        // Packaged features avoid a full-reference SIFT computation during live gameplay.
        run {
            val prepared=MapReferenceFeatures.load(context,mapProfile)
            try {
                require(prepared.width==mapBitmap.width && prepared.height==mapBitmap.height)
                referenceKeys.fromArray(*prepared.keys);prepared.descriptors.copyTo(referenceDescriptors)
            }finally {prepared.descriptors.release()}
        }
        referenceArray = referenceKeys.toArray()
        referenceValues=if(localSearchEnabled)FloatArray(referenceDescriptors.total().toInt()).also {referenceDescriptors.get(0,0,it)} else FloatArray(0)
        Imgproc.circle(circle, Point(150.0,155.0),120,Scalar(255.0),-1)
        mask.release(); maskRgba.release(); maskBitmap?.recycle()
    }

    fun reset() {
        generation++
        motionChain.clear()
        motionEpoch++;relativeX=0f;relativeY=0f
        previousGray?.release(); previousGray = null
        previousPoints?.release(); previousPoints = null
        previousWalls.release();previousWallPoints?.release();previousWallPoints=null
        position = null; previousMarker = null; lastAbsolute = 0L; lastStrongAnchorAt=0L; lastRegistrationAttempt=0L;lastDirectAttempt=0L;lastAt = 0L
        lastCurrentRecovery=Long.MIN_VALUE/2
        edgeRetry.reset()
        lastClearMean=0.0
        markerPresent = false
        lastStatus="idle"
    }

    fun update(bitmap: Bitmap, atMs: Long,bootstrap: Boolean=false): MinimapPosition? {
        lastLightingGain=1.0
        val asynchronous=asyncRegistrationEnabled && !bootstrap
        val raw = Mat(); val gray = Mat(); val rgb = Mat(); val hsv = Mat(); val green = Mat()
        Utils.bitmapToMat(bitmap, raw)
        Imgproc.resize(raw, rgba, Size(300.0,310.0))
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB); Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
        // Preserve the original stage gate's sensor. Route fitting and dim-screen
        // recovery must not change the already validated game/meeting clock anchors.
        val stageMask=Mat();Core.inRange(hsv,Scalar(35.0,190.0,170.0),Scalar(90.0,255.0,255.0),stageMask)
        Core.bitwise_and(stageMask,circle,stageMask)
        val stageContours=ArrayList<MatOfPoint>();val stageHierarchy=Mat()
        Imgproc.findContours(stageMask,stageContours,stageHierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
        val stagePresent=stageContours.any {Imgproc.contourArea(it) in 12.0..2500.0}
        stageContours.forEach {it.release()};stageMask.release();stageHierarchy.release()
        Core.inRange(hsv, Scalar(35.0,190.0,if(continuityFixEnabled)70.0 else 170.0), Scalar(90.0,255.0,255.0), green)
        Core.bitwise_and(green, circle, green)
        val contours = ArrayList<MatOfPoint>(); val hierarchy = Mat()
        Imgproc.findContours(green, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        val contour = contours.filter { Imgproc.contourArea(it) in 12.0..2500.0 }.maxByOrNull { Imgproc.contourArea(it) }
        val centroid=contour?.let { Imgproc.moments(it) }?.takeIf { it.m00 > 0 }?.let { Point(it.m10/it.m00,it.m01/it.m00) }
        val fitted=if(continuityFixEnabled)MarkerRingFit.fit(contours.filter {Imgproc.contourArea(it) in 3.0..2500.0}
            .flatMap {it.toArray().map {p->RingPoint(p.x,p.y)}}) else null
        val compact=contour?.let {val b=Imgproc.boundingRect(it);maxOf(b.width,b.height)<34 && Imgproc.contourArea(it)/(b.width*b.height)>.65} ?: false
        var marker=if(!continuityFixEnabled)centroid else fitted?.let {Point(it.x,it.y)} ?: centroid.takeIf {compact}
        val mapMean=Core.mean(gray,circle).`val`[0]
        val lowLightFrame=continuityFixEnabled && MarkerVisibility.allowDimRecovery(mapMean,lastClearMean,atMs-lastAt)
        var dimMarker=marker!=null && lowLightFrame
        if(marker!=null && !lowLightFrame)lastClearMean=mapMean
        if(marker==null && continuityFixEnabled && position!=null &&
            MarkerVisibility.allowDimRecovery(mapMean,lastClearMean,atMs-lastAt)) {
            // The game can dim the entire mini-map while leaving an observed ring
            // and walls. This is route-only recovery: never feed the lower light
            // threshold into the validated start/meeting sensor above.
            contours.forEach {it.release()};contours.clear()
            Core.inRange(hsv,Scalar(35.0,190.0,12.0),Scalar(90.0,255.0,255.0),green)
            Core.bitwise_and(green,circle,green)
            Imgproc.findContours(green,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            val ring=MarkerRingFit.fit(contours.filter {Imgproc.contourArea(it) in 3.0..2500.0}
                .flatMap {it.toArray().map {p->RingPoint(p.x,p.y)}})
            val previous=previousMarker
            if(ring!=null && previous!=null && hypot(ring.x-previous.x,ring.y-previous.y)<35) {
                marker=Point(ring.x,ring.y);dimMarker=true
            }
        }
        markerPresent = stagePresent
        // Recover the wall mask and the room-colour check from the same
        // illumination as the grayscale tracker. Keep hue, saturation and the
        // independent meeting/start sensor above unchanged.
        if(dimMarker && wallEvidenceEnabled) {
            val gain=MarkerVisibility.wallGain(Core.minMaxLoc(gray,circle).maxVal)
            if(gain>1.0)Core.multiply(hsv,Scalar(1.0,1.0,gain),hsv)
        }
        val walls=if(marker!=null && wallEvidenceEnabled && continuityFixEnabled)MapWallEvidence.extract(hsv) else null
        contours.forEach { it.release() }; hierarchy.release(); raw.release(); rgb.release(); green.release()
        if (marker == null) { walls?.release();hsv.release();gray.release();if(!continuityFixEnabled || atMs-lastAt>1500)reset();markerPresent=stagePresent;lastStatus="marker_absent"; return null }
        try {
        // Restore observed contrast for image matching, not coordinates. Otherwise a valid
        // ring on a half-bright map still loses all its flow/descriptor evidence at the transition.
        if(dimMarker) {
            lastLightingGain=MarkerVisibility.normalizationGain(mapMean,lastClearMean,atMs-lastAt)
            gray.convertTo(gray,gray.type(),lastLightingGain)
        }
        var source = "flow"
        var confidence = 0.0
        var measuredDelta: Point?=null
        lastStatus="flow_unavailable"
        val prior = position
        val prevGray = previousGray
        val prevPoints = previousPoints
        if ((prior!=null || independentFlow) && prevGray != null && atMs-lastAt in 1 until if(continuityFixEnabled)750 else 250) {
            val measured=if(walls!=null && !previousWalls.empty())motion(previousWalls,walls,previousWallPoints,atMs-lastAt) else null
            val grayMotion=if(measured==null)motion(prevGray,gray,prevPoints,atMs-lastAt) else null
            (measured ?: grayMotion)?.let {(delta,score)->
                val oldMarker=previousMarker ?: marker
                measuredDelta=Point(-delta.x+marker.x-oldMarker.x,-delta.y+marker.y-oldMarker.y)
                if(independentFlow)motionChain.add(MapMotion(lastAt,atMs,measuredDelta!!.x,measuredDelta!!.y,score))
                if(prior!=null) {
                    position=Point(prior.x-delta.x+marker.x-oldMarker.x,prior.y-delta.y+marker.y-oldMarker.y)
                    confidence=score;source=if(measured!=null)"wall_flow" else "flow";lastStatus=source
                }
            }
        }
        if(independentFlow && measuredDelta==null)motionChain.clear()
        pendingRegistration?.takeIf {it.isDone}?.let {future->
            val registered=runCatching {future.get()}.getOrNull();pendingRegistration=null
            if(registered?.generation==generation && registered.result!=null && atMs-registered.at in 0..1500) {
                val absolute=registered.result;val expected=registered.expected
                if(expected!=null && confidence>0 && RouteAnchorPolicy.canStart("registered_async",absolute.second.toFloat(),
                        routeGeometry?.let {it.fit((absolute.first.x/mapBitmap.width).toFloat(),(absolute.first.y/mapBitmap.height).toFloat())!=null}) &&
                    hypot(absolute.first.x-expected.x,absolute.first.y-expected.y)<=8) {
                    val current=position!!
                    position=Point(current.x+absolute.first.x-expected.x,current.y+absolute.first.y-expected.y)
                    confidence=minOf(confidence,absolute.second)
                    lastAbsolute=registered.at;source="registered_async";lastStatus=source
                } else if(expected==null) {
                    // A recovery result belongs to an older source frame. Verify
                    // today's image around it instead of relabelling that old pose.
                    val radius=minOf(100,24+((atMs-registered.at)*.12).toInt())
                    val current=localPosition(gray,walls,hsv,marker,absolute.first,radius)
                    if(current!=null && (confidence==0.0 || hypot(current.point.x-position!!.x,current.point.y-position!!.y)<=8)) {
                        position=current.point;confidence=current.score;lastAbsolute=atMs
                        source="recovered_async";lastStatus=source
                    } else if(independentFlow && confidence==0.0) {
                        motionChain.since(registered.at,atMs)?.let {movement->
                            position=Point(absolute.first.x+movement.dx,absolute.first.y+movement.dy)
                            confidence=minOf(absolute.second,movement.confidence);lastAbsolute=registered.at
                            source="recovered_flow_async";lastStatus=source
                        }
                    }
                }
            }
        }
        if(continuityFixEnabled && prior!=null && atMs-lastAt<2500 && (confidence==0.0 || atMs-lastDirectAttempt>=500)) {
            lastDirectAttempt=atMs
            val radius=if(confidence>0)24 else minOf(100,25+((atMs-lastAt)*.12).toInt())
            localPosition(gray,walls,hsv,marker,if(confidence>0)position!! else prior,radius)?.let {direct->
                position=direct.point;confidence=direct.score;lastAbsolute=atMs
                source=if(dimMarker)"direct_dim" else "direct"
                lastStatus=if(dimMarker)"registered_direct_dim" else "registered_direct"
            }
        }
        // A lost pose previously never entered the asynchronous recovery branch.
        // Probe between synchronous attempts and verify the old fit against current pixels.
        val lostProbe=independentFlow && confidence==0.0 && prior==null && previousMarker!=null &&
            atMs-lastCurrentRecovery in 65..280
        if(asynchronous && (lostProbe || confidence>0.0 && atMs-lastAbsolute>=1500) &&
            pendingRegistration==null && atMs-lastRegistrationAttempt>=300) {
            val snapshot=gray.clone();val expected=if(confidence>0)Point(position!!.x,position!!.y) else null
            val markerSnapshot=Point(marker.x,marker.y);val epoch=generation
            lastRegistrationAttempt=atMs
            pendingRegistration=registrationExecutor.submit<Registration> {
                try {
                    if(registrationDelayMs>0)Thread.sleep(registrationDelayMs)
                    val result=localize(snapshot,markerSnapshot,expected,backgroundSift,backgroundMatcher)
                    Registration(atMs,epoch,expected,result,registrationStatus.get() ?: "unknown")}
                finally {snapshot.release()}
            }
        }
        if (!asynchronous && (confidence == 0.0 || atMs-lastAbsolute >= 1500) && atMs-lastRegistrationAttempt>=100) {
            lastRegistrationAttempt=atMs
            // Global matching is also constrained by the current track. A confident
            // but aliased global match previously replaced good flow by 613 pixels.
            val expected=position.takeIf {confidence>0 || (prior!=null && atMs-lastAt<250)}
            val absolute = localize(gray, marker,expected)
            lastStatus=registrationStatus.get() ?: "unknown"
            if (absolute != null) {
                position = absolute.first; confidence = absolute.second; source="registered"
                lastAbsolute = atMs
            } else if (confidence == 0.0 || atMs-lastAbsolute>4000) {
                position = null; confidence = 0.0
            }
        }
        if(confidence>0 && asynchronous && atMs-lastAbsolute>5500) {
            position=null;confidence=0.0;lastStatus="registration_expired"
        }
        // Rare discontinuity: local/flow could not support this image. A bounded
        // current-frame registration avoids dropping a recoverable point while
        // the independent background result is still in flight. Ordinary frames
        // retain the fast flow path. A failed fit still produces no point.
        // A rejected edge ends the flow chain. While SIFT cools down, match the new
        // pixels around the last accepted location. Never emit the search origin.
        // When the marker reappears after an occlusion there is no pose for
        // flow to follow. Retry absolute registration sooner on the map worker.
        val lostFlow = prior != null && continuityFixEnabled && atMs - lastAt in 750..1500
        val retryMs = if (pendingRegistration == null &&
            (prior == null && previousMarker != null || lostFlow)) 150L else 300L
        if(asynchronous && confidence==0.0 && atMs-lastCurrentRecovery<retryMs) {
            edgeRetry.next(atMs)?.let {origin->
                val expected=Point(origin.first,origin.second)
                localPosition(gray,walls,hsv,marker,expected,48)?.let {direct->
                    val p=direct.point
                    if(MapRegistrationGate.agrees(expected.x,expected.y,p.x,p.y) &&
                        routeGeometry?.fit((p.x/mapBitmap.width).toFloat(),(p.y/mapBitmap.height).toFloat())!=null) {
                        position=p;confidence=direct.score;lastAbsolute=atMs
                        source=if(dimMarker)"direct_dim" else "direct"
                        lastStatus="registered_"+source
                    }
                }
            }
        }
        if(asynchronous && confidence==0.0 && atMs-lastCurrentRecovery>=retryMs) {
            lastCurrentRecovery=atMs
            localize(gray,marker,null)?.let {absolute->
                position=absolute.first;confidence=absolute.second;lastAbsolute=atMs
                source="registered_current";lastStatus=source
            }
        }
        if(confidence==0.0) {
            if(dimMarker)lastStatus="dim_map_unverified"
            else if(asynchronous && pendingRegistration!=null)lastStatus="registration_pending"
            if(independentFlow) {
                // A missed flow match loses the pose just like a rejected edge. Reuse
                // only its search centre for the bounded, walkability-checked pixel retry.
                if(asynchronous && prior!=null && routeGeometry!=null && atMs-lastAt in 1..250)
                    edgeRetry.start(lastAt,prior.x,prior.y)
                position=null;motionEpoch++;relativeX=0f;relativeY=0f
                advancePixels(gray,walls,marker,atMs)
            } else {
                position=prior.takeIf {continuityFixEnabled && atMs-lastAt<1500}
                gray.release()
            }
            return null
        }
        var candidate=position!!
        var fitted=routeGeometry?.fit((candidate.x/mapBitmap.width).toFloat(),(candidate.y/mapBitmap.height).toFloat())
        // An accumulated flow error outside the walk cells used to erase the pose before
        // trying this very image. Retry a bounded current-frame registration, not an old
        // asynchronous pose, before declaring that a visible source frame is unlocalized.
        if(routeGeometry!=null && fitted==null && asynchronous && atMs-lastCurrentRecovery>=300) {
            lastCurrentRecovery=atMs
            localize(gray,marker,candidate)?.let {absolute->
                val verified=routeGeometry.fit((absolute.first.x/mapBitmap.width).toFloat(),(absolute.first.y/mapBitmap.height).toFloat())
                if(verified!=null) {
                    candidate=absolute.first;position=candidate;fitted=verified;confidence=absolute.second
                    lastAbsolute=atMs;source="registered_current";lastStatus=source
                }
            }
        }
        if(routeGeometry!=null && fitted==null) {
            if(asynchronous && (independentFlow || wallEvidenceEnabled) && prior!=null && atMs-lastAt in 1..250)
                edgeRetry.start(lastAt,prior.x,prior.y)
            position=null;lastStrongAnchorAt=0L;motionEpoch++;relativeX=0f;relativeY=0f
            lastStatus="outside_walk";advancePixels(gray,walls,marker,atMs);return null
        }
        fitted?.let {position=Point(it.x*mapBitmap.width.toDouble(),it.y*mapBitmap.height.toDouble())}
        // A low registration score may still be the correct walkable pose. It may seed
        // provisional tracking; the round warm-up checks temporal/geometric agreement.
        if(lastStrongAnchorAt==0L && !RouteAnchorPolicy.canStart(source,confidence.toFloat(),fitted?.let {true})) {
            position=null;motionEpoch++;relativeX=0f;relativeY=0f
            lastStatus="weak_initial_anchor";advancePixels(gray,walls,marker,atMs);return null
        }
        if(RouteAnchorPolicy.canStart(source,confidence.toFloat(),fitted?.let {true}))
            lastStrongAnchorAt=atMs
        // Flow may bridge between verified absolute anchors, but never replace one.
        // A geometrically valid low-score absolute reading refreshes the anchor too.
        if(!RouteAnchorPolicy.canPublishFlow(source,confidence.toFloat(),lastStrongAnchorAt,atMs)) {
            position=null;motionEpoch++;relativeX=0f;relativeY=0f
            lastStatus="flow_without_anchor";gray.release();return null
        }
        val p=position!!
        if(p.x !in 0.0..mapBitmap.width.toDouble() || p.y !in 0.0..mapBitmap.height.toDouble()) {
            position=prior;gray.release();lastStatus="outside_map";return null
        }
        edgeRetry.reset()
        advancePixels(gray,walls,marker,atMs)
        val movement=measuredDelta
        if(movement==null) {motionEpoch++;relativeX=0f;relativeY=0f}
        else {relativeX+=(movement.x/mapBitmap.width).toFloat();relativeY+=(movement.y/mapBitmap.height).toFloat()}
        return MinimapPosition((p.x/mapBitmap.width).toFloat(),(p.y/mapBitmap.height).toFloat(),confidence.toFloat(),source,relativeX,relativeY,motionEpoch,mapProfile.id)
        } finally {walls?.release();hsv.release()}
    }

    /** Keep measured frame motion alive while an absolute registration is pending. */
    private fun advancePixels(gray: Mat,walls: Mat?,marker: Point,atMs: Long) {
        previousGray?.release(); previousGray=gray
        previousPoints?.release()
        val featureMask = circle.clone()
        Imgproc.circle(featureMask,marker,if(continuityFixEnabled)35 else 25,Scalar(0.0),-1)
        val corners = MatOfPoint()
        Imgproc.goodFeaturesToTrack(gray,corners,60,.015,6.0,featureMask,3,false,.04)
        previousPoints = MatOfPoint2f(*corners.toArray())
        if(walls!=null) {
            walls.copyTo(previousWalls);previousWallPoints?.release()
            Imgproc.circle(featureMask,marker,40,Scalar(0.0),-1)
            Imgproc.goodFeaturesToTrack(walls,corners,60,.015,6.0,featureMask,3,false,.04)
            previousWallPoints=MatOfPoint2f(*corners.toArray())
        }
        corners.release(); featureMask.release(); previousMarker = marker; lastAt = atMs
    }

    private fun localPosition(gray: Mat,walls: Mat?,hsv: Mat,marker: Point,expected: Point,radius: Int): DirectMapPosition? {
        val structural=if(walls!=null)wallMatcher?.locate(walls,marker,expected,radius) else null
        if(structural!=null && MapWallEvidence.colorAgrees(hsv,referenceColors,referenceMask,mapBitmap.width,mapBitmap.height,marker,structural.point))return structural
        return directMatcher?.locate(gray,marker,expected,radius)
    }

    private fun motion(beforeGray: Mat,gray: Mat,points: MatOfPoint2f?,interval: Long): Pair<Point,Double>? {
        if(points==null || points.total()<8)return null
        val next=MatOfPoint2f();val status=MatOfByte();val error=MatOfFloat()
        try {
            val wide=continuityFixEnabled && (interval>100 || points.total()<20)
            Video.calcOpticalFlowPyrLK(beforeGray,gray,points,next,status,error,if(wide)Size(21.0,21.0) else Size(15.0,15.0),if(wide)3 else 2,
                TermCriteria(TermCriteria.COUNT+TermCriteria.EPS,12,.03))
            val from=points.toArray();val to=next.toArray();val good=status.toArray();val errors=error.toArray()
            val deltas=from.indices.filter {good[it].toInt()!=0 && errors[it]<25}.map {Point(to[it].x-from[it].x,to[it].y-from[it].y)}
            if(deltas.size<8)return null
            val dx=deltas.map {it.x}.sorted()[deltas.size/2];val dy=deltas.map {it.y}.sorted()[deltas.size/2]
            val consistent=deltas.count {hypot(it.x-dx,it.y-dy)<2.5};val ratio=consistent.toDouble()/deltas.size
            return if(consistent>=8 && ratio>.65 && hypot(dx,dy)<65)Point(dx,dy) to ratio else null
        }finally {next.release();status.release();error.release()}
    }

    private fun localize(gray: Mat, marker: Point,expected: Point?,engine: SIFT=sift,
        matching: DescriptorMatcher=matcher): Pair<Point,Double>? {
        val keys = MatOfKeyPoint(); val descriptors = Mat()
        try {
            engine.detectAndCompute(gray,circle,keys,descriptors)
            if (descriptors.empty()) {registrationStatus.set("no_map_features");return null}
            val queryKeys=keys.toArray()
            if(expected!=null && localSearchEnabled) {
                // An accepted flow estimate already tells us where this viewport should be.
                // Keep the same geometric tests; restrict descriptor candidates, not evidence quality.
                val left=expected.x-marker.x-48;val top=expected.y-marker.y-48
                val indices=referenceArray.indices.filter {
                    val p=referenceArray[it].pt;p.x in left..(left+396) && p.y in top..(top+406)
                }
                if(indices.size>=24) {
                    val columns=referenceDescriptors.cols()
                    val values=FloatArray(indices.size*columns)
                    indices.forEachIndexed { row,index -> System.arraycopy(referenceValues,index*columns,values,row*columns,columns) }
                    val localDescriptors=Mat(indices.size,columns,CvType.CV_32F)
                    try {
                        localDescriptors.put(0,0,values)
                        estimate(queryKeys,descriptors,indices.map {referenceArray[it]}.toTypedArray(),localDescriptors,marker,expected,matching)
                            ?.let {registrationStatus.set("registered_local");return it}
                    } finally {localDescriptors.release()}
                }
            }
            return estimate(queryKeys,descriptors,referenceArray,referenceDescriptors,marker,expected,matching)
                ?.also {registrationStatus.set("registered_global")}
        } finally {keys.release();descriptors.release()}
    }

    private fun estimate(queryKeys: Array<KeyPoint>,descriptors: Mat,targetKeys: Array<KeyPoint>,targetDescriptors: Mat,
        marker: Point,expected: Point?,matching: DescriptorMatcher=matcher): Pair<Point,Double>? {
        val matches=ArrayList<MatOfDMatch>()
        val from = MatOfPoint2f(); val to=MatOfPoint2f(); val inliers=Mat()
        try {
            matching.knnMatch(descriptors,targetDescriptors,matches,2)
            // Repeated symbols must not vote multiple times for the same reference point:
            // those duplicate matches can otherwise make RANSAC prefer a collapsed transform.
            val good = matches.map { it.toArray() }.filter { it.size==2 && it[0].distance<it[1].distance*.72 }
                .map { it[0] }.sortedBy { it.distance }.distinctBy { it.trainIdx }
            if (good.size<6) {registrationStatus.set("insufficient_matches");return null}
            from.fromArray(*good.map { queryKeys[it.queryIdx].pt }.toTypedArray())
            to.fromArray(*good.map { targetKeys[it.trainIdx].pt }.toTypedArray())
            val matrix = Calib3d.estimateAffinePartial2D(from,to,inliers,Calib3d.RANSAC,4.0)
            try {
                if (matrix.empty()) {registrationStatus.set("geometry_failed");return null}
                val count = Core.countNonZero(inliers); val ratio=count.toDouble()/good.size
                val a=matrix.get(0,0)[0];val b=matrix.get(1,0)[0]
                if (count<6 || routeGeometry==null && ratio<.45 || hypot(a,b) !in .8..1.2 || abs(atan2(b,a))>.06) {registrationStatus.set("geometry_rejected");return null}
                val x=a*marker.x+matrix.get(0,1)[0]*marker.y+matrix.get(0,2)[0]
                val y=b*marker.x+matrix.get(1,1)[0]*marker.y+matrix.get(1,2)[0]
                if(routeGeometry!=null && routeGeometry.fit((x/mapBitmap.width).toFloat(),(y/mapBitmap.height).toFloat())==null) {
                    registrationStatus.set("outside_walk");return null
                }
                if(expected!=null && !MapRegistrationGate.agrees(expected.x,expected.y,x,y)) {registrationStatus.set("registration_disagrees_with_track");return null}
                return Point(x,y) to ratio
            } finally { matrix.release() }
        } finally {
            matches.forEach { it.release() };from.release();to.release();inliers.release()
        }
    }

    override fun close() {
        reset();registrationExecutor.shutdown();runCatching {pendingRegistration?.get()};backgroundSift.clear();backgroundMatcher.clear()
        directMatcher?.close();wallMatcher?.close();reference.release();referenceDescriptors.release();referenceKeys.release();circle.release();rgba.release()
        sift.clear();matcher.clear()
    }
}
