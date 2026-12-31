package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executors
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.RecallFrame
import kotlin.math.roundToInt

data class BadgeFrame(val atMs: Long,val sequence: Long,val bitmap: Bitmap,val scene: FloatArray)
data class FastBadgeResult(val frameAt: Long,val sequence: Long,val badges: List<FastBadge>,val processingMs: Double,val finishedAt: Long,
    val motion: SceneDisplacement?=null,val image: com.gooseassist.assist.EvidenceImage?=null,val identityBadges: List<FastBadge> = badges,
    val ventCaption:String?=null)

/** Independent from global map registration and Chinese OCR; pending input is always conflated. */
class FastBadgePipeline(context: Context,private val onResult: suspend (FastBadgeResult)->Unit,private val onError: (String)->Unit,
                        private val onRecall: (RecallFrame)->Unit) {
    private val executor=Executors.newSingleThreadExecutor {Thread(it,"goose-badge-vision")}.asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+executor)
    private val queue=Channel<BadgeFrame>(Channel.CONFLATED,onUndeliveredElement={it.bitmap.recycle()})
    private var lastImageAt=0L;private var previousSeats=emptySet<Int>()
    private data class Sample(val at:Long,val seq:Long,val pixels:IntArray,val plates:List<RecallPlate>,val detective:Boolean,
        val excluded:Set<Int>,val reviewCrowd:Boolean)
    private val samples=Channel<Sample>(Channel.CONFLATED)
    private val sampler=RecallSampler()
    private var inkAt=0L
    private val ventPixels=IntArray(VentCaptionReader.WIDTH*VentCaptionReader.HEIGHT)
    private var ventLabel:String?=null
    private var ventFirst=0L
    private var ventSaved=false

    init {
        scope.launch(Dispatchers.Default) {
            val reader=lazy {
                val icon=context.assets.open("vision/role_observations/detective_white_mark.png").use {
                    android.graphics.BitmapFactory.decodeStream(it)
                }
                try {
                    require(icon.width==22 && icon.height==24)
                    RecallVision(IntArray(22*24).also { icon.getPixels(it,0,22,0,0,22,24) })
                } finally { icon.recycle() }
            }
            val image=Bitmap.createBitmap(800,500,Bitmap.Config.ARGB_8888)
            val buffer=java.io.ByteArrayOutputStream(128*1024)
            try {
                for (sample in samples) try {
                    if (!AssistRuntime.realTimeRecordEnabled.value) continue
                    val marks=if (sample.detective) reader.value.detective(sample.pixels,sample.plates) else emptySet()
                    val seconds=if (sample.detective) RecallVision.seconds(sample.pixels) else null
                    image.setPixels(sample.pixels,0,800,0,0,800,500)
                    buffer.reset()
                    if (!image.compress(Bitmap.CompressFormat.JPEG,89,buffer)) continue
                    val extra=if(sample.reviewCrowd)CrowdInk.extra(sample.pixels,sample.plates,sample.excluded)
                        else emptySet()
                    val result=RecallFrame(sample.at,sample.seq,buffer.toByteArray(),
                        sample.plates.mapTo(sortedSetOf()) { it.seat },marks,seconds,extra)
                    withContext(Dispatchers.Main.immediate) { onRecall(result) }
                } catch (e:Exception) {
                    if(e is CancellationException) throw e
                    android.util.Log.e("GooseRecall","单帧回忆截图处理失败",e)
                }
            } finally { image.recycle() }
        }
    }
    init {scope.launch {
        try {
            check(org.opencv.android.OpenCVLoader.initLocal())
            val sceneModel=FastSceneModel(context)
            SceneMotion().use {motion->FastBadgeDetector(context).use {detector->for(frame in queue) {
                try {
                    val started=System.nanoTime();val scene=sceneModel.predict(frame.scene)
                    val policy=com.gooseassist.assist.AssistRuntime.visionPolicy.value
                    val allowed=AssistRuntime.realTimeRecordEnabled.value && policy.acceptsIdentities(frame.atMs) &&
                        AssistRuntime.primaryUiVisibility.value.accepts(frame.atMs) && !AssistRuntime.mapOpen.value &&
                        (scene.label=="GAME" || AssistRuntime.hasGameplayHud(frame.atMs))
                    val checkInk=allowed && frame.atMs-inkAt>=90
                    if(checkInk) inkAt=frame.atMs
                    val detected=if(policy.acceptsIdentities(frame.atMs) && (scene.label in setOf("GAME","LOADING") || scene.confidence<.9f ||
                        AssistRuntime.hasGameplayHud(frame.atMs)))detector.detect(frame.bitmap,checkPalette=false,
                            includeEncounterDigits=true,checkDoubleDigits=checkInk) else emptyList()
                    val identityBadges=detected.filterNot {it.encounterOnly}
                    val badges=detected.filter {it.paletteConfirmed}
                    val displacement=if(identityBadges.isNotEmpty())motion.update(frame.bitmap,frame.atMs,identityBadges) else null
                    val seats=badges.groupBy { it.number }.filterValues { it.size==1 }.keys
                    val self=com.gooseassist.assist.AssistRuntime.selfNumber.value?.toIntOrNull()
                    val peers=seats.filterTo(mutableSetOf()) { it!=self }
                    // Compare to the last saved frame, not a frame skipped by throttling.
                    if (allowed && frame.bitmap.width==800 && frame.bitmap.height==500 &&
                        sampler.accept(frame.atMs,peers)) {
                        val pixels=IntArray(800*500)
                        frame.bitmap.getPixels(pixels,0,800,0,0,800,500)
                        val plates=badges.filter { !it.redName && it.number in seats }.map {
                            RecallPlate(it.number,(it.x*800).roundToInt(),(it.y*500).roundToInt())
                        }
                        samples.trySend(Sample(frame.atMs,frame.sequence,pixels,plates,
                            AssistRuntime.currentRoleId.value=="detective",
                            badges.mapTo(mutableSetOf()) {it.number} + listOfNotNull(self),
                            policy.mode==com.gooseassist.roleintel.VisionMode.NORMAL && plates.count {it.seat!=self}>=2))
                    }
                    val vent=if(allowed && AssistRuntime.currentRoleId.value=="engineer" &&
                        policy.acceptsCombat(frame.atMs) && AssistRuntime.ocrEnabled.value &&
                        frame.bitmap.width==800 && frame.bitmap.height==500) {
                        frame.bitmap.getPixels(ventPixels,0,VentCaptionReader.WIDTH,VentCaptionReader.LEFT,
                            VentCaptionReader.TOP,VentCaptionReader.WIDTH,VentCaptionReader.HEIGHT)
                        VentCaptionReader.read(ventPixels)
                    } else null
                    if(vent!=null && (vent!=ventLabel || !ventSaved && frame.atMs-ventFirst>2500)) {
                        ventLabel=vent
                        ventFirst=frame.atMs
                        ventSaved=false
                    }
                    // Capture at confirmation, not on every frame with the same caption.
                    val ventProof=vent!=null && !ventSaved && frame.atMs-ventFirst in 100..2500
                    val image=if(ventProof || AssistRuntime.realTimeRecordEnabled.value && seats.any {it!=self} &&
                        (seats.any {it!=self && it !in previousSeats} || frame.atMs-lastImageAt>=1000)) {
                        com.gooseassist.assist.ServiceLocator.evidenceStore.capture(frame.bitmap,frame.atMs,frame.sequence).also {if(it!=null)lastImageAt=frame.atMs}
                    } else null
                    if(ventProof && image!=null)ventSaved=true
                    previousSeats=seats
                    onResult(FastBadgeResult(frame.atMs,frame.sequence,badges,(System.nanoTime()-started)/1e6,SystemClock.elapsedRealtime(),displacement,image,identityBadges,vent))
                } finally {frame.bitmap.recycle()}
            }}}
        } catch(error: Exception) {if(error is CancellationException)throw error;onError(error.stackTraceToString())}
    }}
    fun offer(frame: BadgeFrame) {if(queue.trySend(frame).isFailure)frame.bitmap.recycle()}
    fun close() {queue.cancel();samples.cancel();scope.cancel();executor.close()}
}
