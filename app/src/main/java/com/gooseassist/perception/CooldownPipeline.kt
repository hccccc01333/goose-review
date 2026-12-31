package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.gooseassist.capture.OcrLine
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executors

data class CooldownFrame(val at: Long, val sequence: Long, val anchor: Long, val roleId: String,
    val scene: FloatArray, val bitmap: Bitmap, val mapOpen: Boolean=false)
data class CooldownFrameResult(val at: Long, val sequence: Long, val anchor: Long, val roleId: String,
    val width: Int, val acceptedScene: Boolean, val lines: List<OcrLine>, val readerMs: Double, val jpeg: ByteArray?,
    val ambiguousLabels: Set<String> = emptySet(),val mapOpen: Boolean=false,val verifiedMapScan: Boolean=false,
    val readingMethod: String="LOCAL_OR_OCR",val sceneLabel: String?=null,val sceneConfidence: Float?=null,
    val localMs:Double=0.0,val queueMs:Double=0.0,val textMs:Double=0.0)

/** Own OCR client and latest-only ROI input; no model requests and no full-frame OCR dependency. */
class CooldownPipeline(context: Context, private val onResult: suspend (CooldownFrameResult) -> Unit,
    private val onError: (String) -> Unit) {
    private val executor = Executors.newSingleThreadExecutor { job -> Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); job.run()
    }, "goose-cooldown") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + executor)
    private val queue = Channel<CooldownFrame>(Channel.CONFLATED, onUndeliveredElement = { it.bitmap.recycle() })
    private data class TextWork(val frame:CooldownFrame,val result:CooldownFrameResult,val started:Long)
    private val ocrQueue=Channel<TextWork>(Channel.CONFLATED,onUndeliveredElement={it.frame.bitmap.recycle()})
    @Volatile private var ocrBusy=false

    private suspend fun deliver(frame:CooldownFrame,result:CooldownFrameResult,started:Long) {
        val lines=result.lines
        val jpeg = if (lines.any { com.gooseassist.detect.CooldownReading.parse(it.text)!=null ||
            frame.roleId == "engineer" && com.gooseassist.roleintel.VentButtonMemory.caption(it.text) != null }) java.io.ByteArrayOutputStream().use {
            frame.bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it); it.toByteArray()
        } else null
        onResult(result.copy(readerMs=(System.nanoTime()-started)/1e6,jpeg=jpeg))
    }

    init { scope.launch(Dispatchers.IO) {
        val cadence=VentScanCadence()
        val text = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        try {
            for (work in ocrQueue) try {
                ocrBusy=true
                val textStart=System.nanoTime()
                val result=work.result
                val source=work.frame.bitmap
                val crop=cadence.take(result.roleId,result.anchor)
                // Action controls span x=.62..1, y=.50.. .98 of the game.
                // Include the vent caption with padding, restore ROI coordinates.
                val left=if(crop)source.width/3 else 0
                val top=if(crop)source.height/2 else 0
                val input=if(crop)Bitmap.createBitmap(source,left,top,source.width-left,source.height-top) else source
                val ocr=try {
                    Tasks.await(text.process(InputImage.fromBitmap(input,0))).textBlocks.flatMap { block ->
                        block.lines.mapNotNull { line -> line.boundingBox?.let { box ->
                            OcrLine(line.text.trim(),box.left+left,box.top+top,box.right+left,box.bottom+top)
                        } }
                    }
                } finally { if(input!==source)input.recycle() }
                cadence.measured(result.roleId,crop,(System.nanoTime()-textStart)/1e6)
                val extra=ocr.filter { line -> line.text !in result.ambiguousLabels && result.lines.none { known ->
                    known.text==line.text || line.left<known.right && line.right>known.left &&
                        line.top<known.bottom && line.bottom>known.top
                } }
                deliver(work.frame,result.copy(lines=extra+result.lines,
                    readingMethod=if(crop)"VENT_CAPTION" else result.readingMethod,
                    queueMs=((textStart-work.started)/1e6-result.localMs).coerceAtLeast(0.0),
                    textMs=(System.nanoTime()-textStart)/1e6),work.started)
            } catch(e:Exception) {
                if(e is CancellationException) throw e
                onError(e.stackTraceToString())
            } finally {
                ocrBusy=false
                work.frame.bitmap.recycle()
            }
        } finally { text.close() }
    }
    scope.launch {
        val dispatch=CooldownDispatch()
        var ui: CooldownUiReader? = null
        try {
            check(org.opencv.android.OpenCVLoader.initLocal())
            val reader = CooldownUiReader(context)
            ui = reader
            val scene = FastSceneModel(context)
            for (frame in queue) {
              var handedOff=false
              try {
                val started = System.nanoTime()
                val prediction = scene.predict(frame.scene)
                val confidentScene=prediction.label=="GAME" && prediction.confidence>=.9f
                val hudConfirmed=!frame.mapOpen && frame.roleId==com.gooseassist.assist.AssistRuntime.currentRoleId.value &&
                    com.gooseassist.assist.AssistRuntime.hasGameplayHud(frame.at)
                val mapMode=frame.mapOpen && frame.roleId=="detector"
                val mapRead=if(mapMode && prediction.label=="GAME" && prediction.confidence>=.6f)reader.readScanMap(frame.bitmap) else null
                val local = mapRead?.first ?: if (!frame.mapOpen && (prediction.label=="GAME" && prediction.confidence>=.6f || hudConfirmed || prediction.label=="GAME" && frame.roleId!="detector")) {
                    if(frame.roleId=="detector")reader.readScanNormal(frame.bitmap) else reader.read(frame.bitmap,frame.roleId)
                } else CooldownUiRead(emptyList(), 0)
                // The actual detector HUD can lower the scene score. A verified local scan caption
                // supplies the extra image evidence; other roles retain their original scene gate.
                val verifiedScanCaption=frame.roleId=="detector" && "扫描" !in local.ambiguousLabels && local.lines.any {it.text=="扫描"}
                val verifiedMapScan=mapMode && local.digitsRead==1 && verifiedScanCaption
                val anchored = !frame.mapOpen && frame.roleId!="detector" && prediction.label=="GAME" && local.digitsRead>0
                val accepted=if(frame.mapOpen)verifiedMapScan else confidentScene || hudConfirmed || anchored ||
                    prediction.label=="GAME" && prediction.confidence>=.6f && verifiedScanCaption
                // Avoid starving subsequent frames on devices where text recognition takes >1s.
                val localOnly = anchored && (local.lines.any { it.text in setOf("标记","隐藏","出梦") } ||
                    frame.roleId in setOf("duck","sheriff","vigilante","hitman","falcon","soldier","assassin") || !confidentScene && !hudConfirmed)
                val localScanOnly=!frame.mapOpen && frame.roleId=="detector" &&
                    ScanCooldownConsensus.select(listOf(local),frame.bitmap.width,frame.bitmap.height,1)!=null
                val fast=accepted && !frame.mapOpen && dispatch.preferLocal(frame.roleId,frame.anchor,frame.at,local)
                val useText=accepted && !frame.mapOpen && !localScanOnly && !localOnly && !fast &&
                    dispatch.needsText(frame.roleId,frame.anchor,frame.at,local.digitsRead)
                val method=mapRead?.second ?: when {
                    localScanOnly -> "LOCAL_SCAN_TEMPLATE"
                    useText -> "LOCAL_OR_OCR"
                    accepted && local.digitsRead>0 -> "BUTTON_DIGITS"
                    else -> "LOCAL_ONLY"
                }
                val result=CooldownFrameResult(frame.at,frame.sequence,frame.anchor,frame.roleId,frame.bitmap.width,
                    accepted,if(accepted)local.lines else emptyList(),0.0,null,local.ambiguousLabels,
                    frame.mapOpen,verifiedMapScan,method,prediction.label,prediction.confidence,localMs=(System.nanoTime()-started)/1e6)
                if(useText) {
                    handedOff=ocrQueue.trySend(TextWork(frame,result,started)).isSuccess
                } else if(!ocrBusy || accepted && local.digitsRead>0) {
                    deliver(frame,result,started)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                onError(e.stackTraceToString())
              } finally { if(!handedOff) frame.bitmap.recycle() }
            }
        } finally { ui?.close() }
    } }
    /** Ownership transfers even when the channel has closed. */
    fun offer(frame: CooldownFrame) { if (queue.trySend(frame).isFailure) frame.bitmap.recycle() }
    fun close() { queue.cancel(); ocrQueue.cancel(); scope.cancel(); executor.close() }
}
