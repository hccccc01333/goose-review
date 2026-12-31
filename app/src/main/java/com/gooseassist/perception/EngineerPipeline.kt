package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.gooseassist.roleintel.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executors

data class EngineerFrame(val at: Long,val sequence: Long,val anchor: Long,val roleId: String,val mapOpen: Boolean,val scene: FloatArray,val bitmap: Bitmap)
data class EngineerResult(val at: Long,val sequence: Long,val anchor: Long,val roleId: String,val alert: Boolean?,val range: EngineerRange?,
    val status: String,val ms: Double,val jpeg: ByteArray?,val mapVisible:Boolean=false)

/** Runs only on existing user-enabled screen capture; no projection, microphone or network startup here. */
class EngineerPipeline(context: Context,private val onResult: suspend (EngineerResult)->Unit,private val onError: (String)->Unit) {
    private val executor=Executors.newSingleThreadExecutor {job->Thread({android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);job.run()},"goose-engineer")}.asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+executor)
    private val queue=Channel<EngineerFrame>(Channel.CONFLATED,onUndeliveredElement={it.bitmap.recycle()})
    private var lastAt=0L
    init {scope.launch {
        var ocr: com.google.mlkit.vision.text.TextRecognizer?=null
        var circles: EngineerRangeReader?=null;var maps: EngineerMapReader?=null
        var lastTitleAt=Long.MIN_VALUE/2
        try {
            check(org.opencv.android.OpenCVLoader.initLocal());val scenes=FastSceneModel(context)
            for(frame in queue) try {
                val start=System.nanoTime();val scene=scenes.predict(frame.scene)
                var alert: Boolean?=null;var range: EngineerRange?=null;var status="scene_rejected"
                val small=if(frame.bitmap.width==800)frame.bitmap else Bitmap.createScaledBitmap(frame.bitmap,800,(frame.bitmap.height*800.0/frame.bitmap.width).toInt(),true)
                val mapVisible=frame.mapOpen || FullMapOcclusion.isOpen(small)
                val icon=if(mapVisible)false else EmergencyIconReader.visible(small)
                if(small!==frame.bitmap)small.recycle()
                if(mapVisible) {
                    val reader=circles ?: EngineerRangeReader(context).also {circles=it}
                    val candidates=reader.read(frame.bitmap)
                    if(candidates.isNotEmpty()) {
                        val matcher=maps ?: EngineerMapReader(context).also {maps=it}
                        val fit=matcher.locate(frame.bitmap)
                        val onMap=if(fit==null)candidates else candidates.filter {fit.project(it.x,it.y)!=null}
                        if(onMap.isNotEmpty())range=EngineerRange(frame.bitmap.width,frame.bitmap.height,onMap,fit)
                        // Without a fresh map fit, preserve only source-image geometry and the original
                        // screenshot; never turn an unregistered circle into a world location.
                        status=if(fit==null)"range_map_unverified" else if(onMap.isEmpty())"range_outside_map" else "range_registered_candidate"
                    } else status="map_no_range_pattern"
                } else if((scene.label=="GAME" && scene.confidence>=.9f || com.gooseassist.assist.AssistRuntime.hasGameplayHud(frame.at)) && (icon || frame.at-lastTitleAt>=350)) {
                    lastTitleAt=frame.at
                    // Event titles animate around screen centre. Whole-line equality rejects task/menu prose.
                    val image=Bitmap.createBitmap(frame.bitmap,frame.bitmap.width/8,0,frame.bitmap.width*3/4,frame.bitmap.height*3/4)
                    try {
                        val reader=ocr ?: TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()).also {ocr=it}
                        val lines=Tasks.await(reader.process(InputImage.fromBitmap(image,0))).textBlocks.flatMap {it.lines}.map {it.text}
                        alert=EngineerAlertReader.read(lines);status=if(alert==true)"urgent_title" else if(icon)"urgent_icon_candidate" else "no_urgent_title"
                    }finally {image.recycle()}
                }
                val jpeg=if(alert==true || range!=null)java.io.ByteArrayOutputStream().use {out->frame.bitmap.compress(Bitmap.CompressFormat.JPEG,90,out);out.toByteArray()} else null
                onResult(EngineerResult(frame.at,frame.sequence,frame.anchor,frame.roleId,alert,range,status,(System.nanoTime()-start)/1e6,jpeg,mapVisible))
            }catch(e: Exception) {if(e is CancellationException)throw e;onError("Engineer reader: ${e.javaClass.simpleName}")}
            finally {frame.bitmap.recycle()}
        }catch(e: Exception) {if(e is CancellationException)throw e;onError("Engineer startup: ${e.javaClass.simpleName}")}
        finally {circles?.close();maps?.close();ocr?.close()}
    }}
    fun offer(bitmap: Bitmap,at: Long,sequence: Long,anchor: Long,roleId: String?,mapOpen: Boolean,scene: FloatArray) {
        if(roleId!="engineer" || at-lastAt<80)return
        lastAt=at
        val copy=if(bitmap.width>1280)Bitmap.createScaledBitmap(bitmap,1280,(bitmap.height*1280.0/bitmap.width).toInt(),true) else bitmap.copy(Bitmap.Config.ARGB_8888,false)
        if(queue.trySend(EngineerFrame(at,sequence,anchor,roleId,mapOpen,scene,copy)).isFailure)copy.recycle()
    }
    fun close() {queue.cancel();scope.cancel();executor.close()}
}
