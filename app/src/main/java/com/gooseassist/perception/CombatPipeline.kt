package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.gooseassist.assist.OwnKillToast
import com.gooseassist.roleintel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executors

data class CombatFrame(val at: Long,val sequence: Long,val bitmap: Bitmap,val scene: FloatArray,val roleId: String?=null)
data class CombatVisualResult(val at: Long,val sequence: Long,val target: Int?,val corpses: List<CorpseCandidate>,val text: List<String>,val processingMs: Double,val evidenceJpeg: ByteArray?=null,
    val viewTransition: ViewModeTransition?=null,val viewPending: Boolean=false,val viewRoleId: String?=null,
    val viewIcon: String?=null,val viewScore: Double?=null,val viewLabels: List<String> = emptyList(),val viewMs: Double=0.0,
    val trackingArrow: TrackingArrow?=null,val detectiveMarks: List<DetectiveMark> = emptyList(),
    val viewReader: String?=null,val viewReason: String?=null,val viewCaptionScore: Double?=null,val viewRedSupport: Double?=null,
    val gameplayConfirmed: Boolean=false,val hudSourceAt: Long?=null,
    val observedSelf: Int?=null,val ownBodyX: Float?=null,val ownBodyY: Float?=null,
    val mediumAttempted:Boolean=false,val mediumFraction:MediumFraction?=null,val mediumUseToken:Long=0)

/** Bounded, lower-rate evidence worker; badge recognition never waits for its OCR. */
class CombatPipeline(context: Context,private val onResult: suspend (CombatVisualResult)->Unit,private val onError: (String)->Unit) {
    private val executor=Executors.newSingleThreadExecutor {job->Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);job.run()
    },"goose-combat-evidence")}.asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+executor)
    private val queue=Channel<CombatFrame>(Channel.CONFLATED,onUndeliveredElement={it.bitmap.recycle()})
    private var lastOffered=0L
    private var lastTextAt=0L
    private var lastViewAt=0L
    private val viewTracker=ViewControlTracker()
    @Volatile private var savedTarget: Triple<Long,Long,Int>?=null
    @Volatile private var mediumUse:Triple<Long,Long,Long>?=null
    fun markMediumUse(anchor:Long,sourceAt:Long,cycle:Long) {mediumUse=Triple(anchor,sourceAt,cycle)}
    /** Both OCR paths can confirm the same game toast. Never borrow a later toast for an older frame. */
    fun markTarget(number: Int,at: Long,roundAnchor: Long) {
        if(number in 1..15 && at>=roundAnchor)savedTarget=Triple(roundAnchor,at,number)
    }
    init {scope.launch {
        val text=TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        var viewIcons: ViewIconDetector?=null
        var arrows: TrackingArrowReader?=null
        var detective: DetectiveMarkReader?=null
        var roleBadges: FastBadgeDetector?=null
        var birdwatch: BirdwatchControlReader?=null
        var medium:MediumPanelReader?=null;var lastMediumAt=Long.MIN_VALUE/2
        var retryViewAfter=0L
        var trackedNumber: Int?=null
        var trackedAt=Long.MIN_VALUE
        var trackedAnchor=Long.MIN_VALUE
        var hudConfirmedAt=Long.MIN_VALUE
        var hudReadAt=Long.MIN_VALUE
        var hudRole: String?=null
        try {
            check(org.opencv.android.OpenCVLoader.initLocal());val sceneModel=FastSceneModel(context)
            CorpseDetector(context).use {detector->for(frame in queue) {
                try {
                    val start=System.nanoTime();val scene=sceneModel.predict(frame.scene)
                    val policy=com.gooseassist.assist.AssistRuntime.visionPolicy.value
                    val special=ViewControlReader.supports(frame.roleId)
                    val runtime=com.gooseassist.assist.AssistRuntime
                    val timer=runtime.timer.value
                    val anchor=timer.roundAnchorElapsed
                    if(trackedAnchor!=anchor || hudRole!=frame.roleId) {
                        trackedNumber=null;trackedAt=Long.MIN_VALUE;trackedAnchor=anchor;hudRole=frame.roleId
                        hudConfirmedAt=Long.MIN_VALUE;hudReadAt=Long.MIN_VALUE
                    }
                    val eligible=timer.phase==com.gooseassist.detect.Phase.ROUND && frame.at>=anchor &&
                        frame.roleId==runtime.currentRoleId.value && !runtime.mapOpen.value &&
                        runtime.primaryUiVisibility.value.accepts(frame.at) && policy.acceptsCombat(frame.at)
                    val sceneGame=scene.label=="GAME" && scene.confidence>=.9f
                    if(eligible && !sceneGame && frame.roleId in setOf("tracker","detective","medium","mortician") &&
                        (hudReadAt==Long.MIN_VALUE || frame.at-hudReadAt>=700)) {
                        hudReadAt=frame.at
                        val crop=Bitmap.createBitmap(frame.bitmap,30,30,290,65)
                        val enlarged=Bitmap.createScaledBitmap(crop,870,195,true)
                        try {
                            val boxes=Tasks.await(text.process(InputImage.fromBitmap(enlarged,0))).textBlocks.flatMap {it.lines}.mapNotNull {
                                val box=it.boundingBox ?: return@mapNotNull null
                                com.gooseassist.capture.OcrLine(it.text,30+box.left/3,30+box.top/3,30+box.right/3,30+box.bottom/3)
                            }
                            hudConfirmedAt=if(GameplayHudEvidence.matches(boxes,800,500,
                                    com.gooseassist.assist.ServiceLocator.rolesRepository.byId(frame.roleId)?.name)) frame.at else Long.MIN_VALUE
                        } finally {crop.recycle();enlarged.recycle()}
                    }
                    if(!eligible)hudConfirmedAt=Long.MIN_VALUE
                    val hudGame=eligible && hudConfirmedAt!=Long.MIN_VALUE && frame.at-hudConfirmedAt in 0..1200
                    val ordinary=(sceneGame || hudGame || runtime.hasGameplayHud(frame.at)) && eligible
                    if(!ordinary && !(special && (scene.label=="GAME" || scene.confidence<.9f))) {
                        // Still report the source gap: silently dropping it would keep the old map ray highlighted.
                        if(frame.roleId in setOf("tracker","detective"))onResult(CombatVisualResult(frame.at,frame.sequence,
                            null,emptyList(),emptyList(),(System.nanoTime()-start)/1e6,viewRoleId=frame.roleId))
                        continue
                    }
                    var transition: ViewModeTransition?=null
                    var pending=false
                    var icon: ViewIconMatch?=null
                    var viewScore: Double?=null
                    var captions=emptyList<String>()
                    var viewMs=0.0
                    var viewKey: String?=null
                    var viewReader: String?=null
                    var viewReason: String?=null
                    var captionScore: Double?=null
                    var redSupport: Double?=null
                    if(special && frame.at-lastViewAt>=(if(frame.roleId=="birdwatcher")125 else 250) && !com.gooseassist.assist.AssistRuntime.mapOpen.value) {
                        lastViewAt=frame.at
                        val viewStarted=System.nanoTime()
                        try {
                            if(frame.at>=retryViewAfter) {
                                val candidate=if(frame.roleId=="birdwatcher") {
                                    val reader=birdwatch ?: BirdwatchControlReader(context).also {birdwatch=it}
                                    val reading=reader.read(frame.bitmap,frame.at)
                                    viewReader="birdwatch-caption-control-v2";viewReason=reader.lastStatus
                                    viewScore=reading?.iconScore ?: reader.lastIconScore;captionScore=reading?.captionScore ?: reader.lastCaptionScore
                                    redSupport=reading?.redSupport
                                    captions=reading?.let {listOf(it.word)}.orEmpty()
                                    viewKey=reading?.let {if(it.mode==VisionMode.BIRDWATCH)"birdwatch_off" else "birdwatch_on"}
                                    reading?.mode
                                } else {
                                val finder=viewIcons ?: ViewIconDetector(context).also {viewIcons=it}
                                icon=finder.find(frame.bitmap,frame.roleId)
                                viewScore=icon?.score ?: finder.peakScore
                                val matched=icon
                                if(matched!=null) {
                                    val enlarged=ViewIconDetector.captionBitmap(frame.bitmap,matched)
                                    try {captions=Tasks.await(text.process(InputImage.fromBitmap(enlarged,0))).textBlocks.flatMap {it.lines}.map {it.text}}
                                    finally {enlarged.recycle()}
                                }
                                ViewControlReader.read(frame.roleId,matched,captions)
                                }
                                pending=candidate in setOf(VisionMode.ASTRAL,VisionMode.BIRDWATCH) && policy.mode==VisionMode.NORMAL
                                transition=viewTracker.observe(frame.roleId,frame.sequence,frame.at,candidate,policy)
                            }
                        } catch(e: Exception) {
                            retryViewAfter=frame.at+2000L
                            onError("Special-view reader unavailable: ${e.javaClass.simpleName}")
                        }
                        viewMs=(System.nanoTime()-viewStarted)/1e6
                    }
                    var lines=emptyList<String>()
                    if(ordinary && frame.at-lastTextAt>=250 && hasToast(frame.bitmap)) {
                        lastTextAt=frame.at
                        // Longer skill success templates include both seat and nickname.
                        // Keep their prefix inside the crop instead of using the shorter kill-toast box.
                        val roleToast=com.gooseassist.roleintel.RoleToastReader.supports(frame.roleId)
                        val crop=if(roleToast)Bitmap.createBitmap(frame.bitmap,175,25,500,80) else Bitmap.createBitmap(frame.bitmap,300,35,230,60)
                        val enlarged=Bitmap.createScaledBitmap(crop,if(roleToast)1250 else 690,if(roleToast)200 else 180,true)
                        try {lines=Tasks.await(text.process(InputImage.fromBitmap(enlarged,0))).textBlocks.flatMap {it.lines}.map {it.text}}
                        finally {crop.recycle();enlarged.recycle()}
                    }
                    val corpses=if(ordinary)detector.detect(frame.bitmap) else emptyList()
                    val mediumAttempted=ordinary && frame.roleId=="medium" && frame.at-lastMediumAt>=250
                    val fraction=if(mediumAttempted) {
                        lastMediumAt=frame.at
                        val reader=medium ?: MediumPanelReader(context).also {medium=it}
                        reader.locate(frame.bitmap)?.let {box->
                            reader.readFraction(frame.bitmap,box)
                        }
                    } else null
                    val skillToasts=com.gooseassist.roleintel.RoleToastReader.read(frame.roleId,lines)
                    if(frame.roleId=="tracker" && frame.at>=trackedAnchor) {
                        savedTarget?.takeIf {it.first==anchor && it.second<=frame.at && it.second>=trackedAt}?.let {
                            trackedNumber=it.third;trackedAt=it.second
                        }
                        skillToasts.lastOrNull {it.target!=null}?.let {trackedNumber=it.target;trackedAt=frame.at}
                    }
                    val arrow=if(ordinary && frame.roleId=="tracker" && frame.at>=trackedAnchor)
                        (arrows ?: TrackingArrowReader(context).also {arrows=it}).read(frame.bitmap,trackedNumber) else null
                    val observedSelf=runtime.selfNumber.value?.toIntOrNull()
                    val ownBadge=if(arrow!=null && observedSelf!=null) {
                        val plates=roleBadges ?: FastBadgeDetector(context).also {roleBadges=it}
                        plates.detect(frame.bitmap,checkPalette=false).singleOrNull {it.number==observedSelf && it.ground?.visibleFeet==true}
                    } else null
                    val ownCenter=ownBadge?.let {badge -> badge.ground?.let {foot -> foot.x to (foot.y+badge.y)/2}}
                    val marks=if(ordinary && frame.roleId=="detective") {
                        val reader=detective ?: DetectiveMarkReader(context).also {detective=it}
                        val plates=roleBadges ?: FastBadgeDetector(context).also {roleBadges=it}
                        reader.read(frame.bitmap,plates.detect(frame.bitmap))
                    } else emptyList()
                    val target=OwnKillToast.target(lines)
                    val jpeg=if(target!=null || corpses.isNotEmpty() || skillToasts.isNotEmpty() || transition!=null || arrow!=null || marks.isNotEmpty() || fraction!=null)java.io.ByteArrayOutputStream().use {
                        frame.bitmap.compress(Bitmap.CompressFormat.JPEG,90,it);it.toByteArray()
                    } else null
                    val token=mediumUse?.takeIf {it.first==anchor && it.second<=frame.at}?.third ?: 0L
                    onResult(CombatVisualResult(frame.at,frame.sequence,target,corpses,lines,(System.nanoTime()-start)/1e6,jpeg,transition,pending,frame.roleId,viewKey ?: icon?.key,viewScore,captions,viewMs,arrow,marks,viewReader,viewReason,captionScore,redSupport,ordinary,hudConfirmedAt.takeIf {hudGame},observedSelf,ownCenter?.first,ownCenter?.second,mediumAttempted,fraction,token))
                } finally {frame.bitmap.recycle()}
            }}
        }catch(e: Exception) {if(e is CancellationException)throw e;onError(e.stackTraceToString())}
        finally {viewIcons?.close();arrows?.close();detective?.close();roleBadges?.close();birdwatch?.close();medium?.close();text.close()}
    }}
    fun offer(bitmap: Bitmap,at: Long,sequence: Long,scene: FloatArray,roleId: String?=com.gooseassist.assist.AssistRuntime.currentRoleId.value) {
        if(at-lastOffered<125)return;lastOffered=at
        val copy=bitmap.copy(Bitmap.Config.ARGB_8888,false)
        if(queue.trySend(CombatFrame(at,sequence,copy,scene,roleId)).isFailure)copy.recycle()
    }
    fun close() {queue.cancel();scope.cancel();executor.close()}
    companion object {
        fun hasToast(bitmap: Bitmap): Boolean {
            val pixels=IntArray(230*60);bitmap.getPixels(pixels,0,230,300,35,230,60)
            return pixels.count {val r=it shr 16 and 255;val g=it shr 8 and 255;val b=it and 255
                b>75 && r>40 && b>g*1.35 && r>g*1.15}>900
        }
    }
}
