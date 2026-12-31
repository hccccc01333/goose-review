package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.gooseassist.assist.GameMap
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.RoomMapHints
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgproc.Imgproc
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.io.ByteArrayOutputStream
import kotlin.math.*

data class MapCandidate(val map: GameMap,val inliers: Int,val ratio: Double,val spanX: Double,val spanY: Double) {
    val strong get()=inliers>=24 && ratio>=.8 && spanX>=80 && spanY>=80
}
data class RecoveredMapPosition(val at: Long,val position: MinimapPosition)
data class MapFrameDiagnostic(val at: Long,val mapId: String,val status: String,val position: MinimapPosition?,val lightingGain: Double=1.0)

/** Per-round recovery continues during meetings; only confirmed map identity crosses rounds. */
class MultiMapTracker(private val context: Context,private val beforeFirstWork: (() -> Unit)?=null): AutoCloseable {
    private val diagnostics=java.util.concurrent.ArrayBlockingQueue<MapFrameDiagnostic>(512)
    private val diagnosticDrops=java.util.concurrent.atomic.AtomicLong()
    private val executor=Executors.newSingleThreadExecutor {job->Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);job.run()
    },"goose-map-recovery")}
    private data class Native(val round: Long,val tracker: FastMinimapTracker)
    private var selector: MapIdentityReader?=null
    private var firstWork=true
    private val worker=object: RecoveryWorker {
        override fun <R> submit(work: ()->R): Future<R> = executor.submit(java.util.concurrent.Callable {
            if(firstWork) {firstWork=false;beforeFirstWork?.invoke()}
            work()
        })
    }
    private val recovery=RoundMapRecovery(worker,object: RecoveryAdapter<ByteArray,Native,MinimapPosition> {
        override fun identify(frame: ByteArray,hint: String?): RecoveryMapMatch? {
            val reader=selector ?: MapIdentityReader(context).also {selector=it}
            val candidates=hint?.let {RoomMapHints.candidates(it)}?.takeIf {it.isNotEmpty()}
            val bitmap=checkNotNull(BitmapFactory.decodeByteArray(frame,0,frame.size))
            return try {reader.read(bitmap,candidates)?.let {RecoveryMapMatch(it.map.id,it.strong)}}
                finally {bitmap.recycle()}
        }
        override fun create(mapId: String,sourceRound: Long)=
            Native(sourceRound,FastMinimapTracker(context,mapProfile=GameMaps.find(mapId)!!))
        override fun track(tracker: Native,frame: ByteArray,at: Long,bootstrap: Boolean): MinimapPosition? {
            val bitmap=checkNotNull(BitmapFactory.decodeByteArray(frame,0,frame.size))
            val position=try {tracker.tracker.update(bitmap,at,bootstrap)?.let {
                it.copy(motionEpoch=(tracker.round shl 32) or (it.motionEpoch and 0xffffffffL))
            }}finally {bitmap.recycle()}
            if(com.gooseassist.BuildConfig.DEBUG && com.gooseassist.assist.AssistRuntime.debugStreaming.value &&
                !diagnostics.offer(MapFrameDiagnostic(at,tracker.tracker.mapProfile.id,tracker.tracker.lastStatus,position,tracker.tracker.lastLightingGain)))diagnosticDrops.incrementAndGet()
            return position
        }
        override fun accepted(history: List<RecoverySample<MinimapPosition>>)=
            MapWarmupPolicy.accepted(history.map {RecoveredMapPosition(it.at,it.position)},
                history.firstOrNull()?.position?.mapId?.let {com.gooseassist.assist.MapAreaMasks.geometry(it)})
        override fun finish(history: List<RecoverySample<MinimapPosition>>)=
            history.filter {sample->val p=sample.position
                RouteAnchorPolicy.canStart(p.source,p.confidence,
                    com.gooseassist.assist.MapAreaMasks.geometry(p.mapId)?.inside(p.x,p.y))}
        override fun release(frame: ByteArray) { /* JPEG payload is released with its last owner. */ }
        override fun close(tracker: Native) {tracker.tracker.close()}
    },android.os.SystemClock::elapsedRealtime,perRoundLimit=6000,totalLimit=12000,
        payloadBytes={it.size.toLong()},maxPayloadBytes=32L*1024*1024)
    private val scenes=MapTrackingEpoch()
    @Volatile private var roomHint: String?=null
    private var displayedMapId: String?=null
    private var displayedBitmap: Bitmap?=null
    private var sourceRoundAnchor: Long?=null
    var markerPresent=false;private set
    val warmupMs get()=recovery.lastBatchMs
    val warmupFrames get()=recovery.processedFrames.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val lastStatus get()=recovery.status
    val pendingFrames get()=recovery.pendingFrames
    val droppedFrames get()=recovery.droppedFrames
    val recoveryBusy get()=recovery.busy
    val droppedDiagnostics get()=diagnosticDrops.get()
    val mapId get()=recovery.mapId ?: GameMaps.UNKNOWN
    val mapBitmap: Bitmap? get() {
        val id=recovery.mapId ?: return null
        if(displayedMapId!=id) {
            displayedBitmap=context.assets.open(GameMaps.find(id)!!.referenceAsset).use {BitmapFactory.decodeStream(it)}
            displayedMapId=id
        }
        return displayedBitmap
    }
    fun setRoomHint(text: String?) {roomHint=text}
    fun scene(scene: ScenePrediction) {
        // Classifier outliers must not close source rounds; production supplies accepted
        // state-machine windows. The scene sensor still drives the independent game timer.
        scenes.scene(scene.label,scene.confidence)
    }
    fun resetGame() {
        diagnostics.clear();diagnosticDrops.set(0)
        scenes.invalidate();recovery.resetGame();roomHint=null;markerPresent=false
        displayedMapId=null;displayedBitmap=null;sourceRoundAnchor=null
    }
    fun resetPose() {
        if(scenes.pause())recovery.pause()
        recovery.tick();markerPresent=false
    }
    fun offerSource(jpeg: ByteArray,at: Long,roundAnchor: Long,hint: String?) {
        if(roundAnchor!=sourceRoundAnchor) {recovery.pause();sourceRoundAnchor=roundAnchor}
        recovery.offer(jpeg,at,hint)
    }
    fun update(bitmap: Bitmap,at: Long,collect: Boolean=true,roundAnchor: Long?=null,
               sourceAlreadyBuffered: Boolean=false): MinimapPosition? {
        scenes.resume()
        markerPresent=MinimapStageMarker.present(bitmap)
        if(collect) {
            if(roundAnchor!=null && roundAnchor!=sourceRoundAnchor) {
                recovery.pause();sourceRoundAnchor=roundAnchor
            }
            if(!sourceAlreadyBuffered) {
                val bytes=ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.JPEG,95,bytes))
                recovery.offer(bytes.toByteArray(),at,roomHint)
            }
        }else recovery.pause()
        recovery.tick()
        // Native work is asynchronous. Every result carries its own original source timestamp.
        return null
    }
    fun drainRecovered(): List<RecoveredMapPosition> = recovery.drain().map {RecoveredMapPosition(it.at,it.position)}
    fun drainDiagnostics(): List<MapFrameDiagnostic> = mutableListOf<MapFrameDiagnostic>().also {diagnostics.drainTo(it)}
    fun pollRecovery() {recovery.tick()}
    override fun close() {
        recovery.close()
        val cleanup=executor.submit {selector?.close();selector=null}
        executor.shutdown()
        cleanup.get()
    }
}

/** This sensor is also used before map selection; it never relaxes game timing. */
object MinimapStageMarker {
    fun present(bitmap: Bitmap): Boolean {
        check(OpenCVLoader.initLocal())
        val rgba=Mat();val rgb=Mat();val hsv=Mat();val mask=Mat();val circle=Mat.zeros(310,300,CvType.CV_8UC1)
        val hierarchy=Mat();val contours=ArrayList<MatOfPoint>()
        return try {
            Utils.bitmapToMat(bitmap,rgba);Imgproc.resize(rgba,rgba,Size(300.0,310.0))
            Imgproc.cvtColor(rgba,rgb,Imgproc.COLOR_RGBA2RGB);Imgproc.cvtColor(rgb,hsv,Imgproc.COLOR_RGB2HSV)
            Core.inRange(hsv,Scalar(35.0,190.0,170.0),Scalar(90.0,255.0,255.0),mask)
            Imgproc.circle(circle,Point(150.0,155.0),120,Scalar(255.0),-1);Core.bitwise_and(mask,circle,mask)
            Imgproc.findContours(mask,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            contours.any {Imgproc.contourArea(it) in 12.0..2500.0}
        }finally {contours.forEach {it.release()};listOf(rgba,rgb,hsv,mask,circle,hierarchy).forEach {it.release()}}
    }
}

/** Public map texture matching, with independent geometric and uniqueness checks. */
class MapIdentityReader(context: Context): AutoCloseable {
    private data class Reference(val profile: GameMap,val keys: Array<KeyPoint>,val descriptors: Mat)
    private val sift: SIFT
    private val matching: DescriptorMatcher
    private val references: List<Reference>
    private val circle: Mat
    init {
        OpenCvRuntime.ensureReady()
        sift=SIFT.create(3000);matching=DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE)
        circle=Mat.zeros(310,300,CvType.CV_8UC1);Imgproc.circle(circle,Point(150.0,155.0),120,Scalar(255.0),-1)
        references=GameMaps.all.map {profile->
            val prepared=MapReferenceFeatures.load(context,profile)
            Reference(profile,prepared.keys,prepared.descriptors)
        }
    }
    fun read(bitmap: Bitmap,candidateIds: Set<String>?=null): MapCandidate? {
        val rgba=Mat();val gray=Mat();val keys=MatOfKeyPoint();val descriptors=Mat()
        try {
            Utils.bitmapToMat(bitmap,rgba);Imgproc.resize(rgba,rgba,Size(300.0,310.0));Imgproc.cvtColor(rgba,gray,Imgproc.COLOR_RGBA2GRAY)
            sift.detectAndCompute(gray,circle,keys,descriptors)
            if(descriptors.empty())return null
            val query=keys.toArray()
            val pool=candidateIds?.takeIf {ids->references.any {it.profile.id in ids}}
                ?.let {ids->references.filter {it.profile.id in ids}} ?: references
            val candidates=pool.mapNotNull {ref->
                val pairs=ArrayList<MatOfDMatch>();val from=MatOfPoint2f();val to=MatOfPoint2f();val inliers=Mat()
                try {
                    matching.knnMatch(descriptors,ref.descriptors,pairs,2)
                    val good=pairs.map {it.toArray()}.filter {it.size==2 && it[0].distance<it[1].distance*.72}
                        .map {it[0]}.sortedBy {it.distance}.distinctBy {it.trainIdx}
                    if(good.size<10)return@mapNotNull null
                    from.fromArray(*good.map {query[it.queryIdx].pt}.toTypedArray());to.fromArray(*good.map {ref.keys[it.trainIdx].pt}.toTypedArray())
                    val matrix=Calib3d.estimateAffinePartial2D(from,to,inliers,Calib3d.RANSAC,3.0)
                    try {
                        if(matrix.empty())return@mapNotNull null
                        val count=Core.countNonZero(inliers);val ratio=count.toDouble()/good.size
                        val a=matrix.get(0,0)[0];val b=matrix.get(1,0)[0]
                        if(count<10 || ratio<.6 || hypot(a,b) !in .97..1.03 || abs(atan2(b,a))>.03)return@mapNotNull null
                        val accepted=inliers.let {ByteArray(it.total().toInt()).also {bytes->it.get(0,0,bytes)}}
                        val spread=good.indices.filter {accepted[it].toInt()!=0}.map {query[good[it].queryIdx].pt}
                        val spanX=spread.maxOf {it.x}-spread.minOf {it.x};val spanY=spread.maxOf {it.y}-spread.minOf {it.y}
                        if(spanX<40 || spanY<40)return@mapNotNull null
                        MapCandidate(ref.profile,count,ratio,spanX,spanY)
                    }finally {matrix.release()}
                }finally {pairs.forEach {it.release()};from.release();to.release();inliers.release()}
            }.sortedByDescending {it.inliers}
            val best=candidates.firstOrNull() ?: return null
            return best.takeIf {candidates.size==1 || candidates[1].inliers<best.inliers*.6}
        }finally {rgba.release();gray.release();keys.release();descriptors.release()}
    }
    override fun close() {references.forEach {it.descriptors.release()};sift.clear();matching.clear();circle.release()}
}
