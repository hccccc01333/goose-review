package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executors

data class LocalScanResult(val at: Long,val sequence: Long,val roleId: String,val read: LocalScanRead,val totalMs: Double,val jpeg: ByteArray?,val anchor: Long=0,val mapOpen: Boolean=false)

/** Low-rate full-map reader; never enters badge/map tracking or the full-screen OCR queue. */
class LocalScanPipeline(context: Context,private val onResult: suspend (LocalScanResult)->Unit,private val onError: (String)->Unit) {
    private data class Frame(val at: Long,val sequence: Long,val roleId: String,val bitmap: Bitmap,val anchor: Long,val mapOpen: Boolean)
    private val executor=Executors.newSingleThreadExecutor {job->Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);job.run()
    },"goose-local-scan")}.asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+executor)
    private val queue=Channel<Frame>(Channel.CONFLATED,onUndeliveredElement={it.bitmap.recycle()})
    private var lastAt=0L
    init {scope.launch {
        var reader: LocalScanReader?=null
        try {for(frame in queue)try {
            val start=System.nanoTime()
            val active=reader ?: run {check(org.opencv.android.OpenCVLoader.initLocal());LocalScanReader(context).also {reader=it}}
            val read=active.read(frame.bitmap,frame.roleId)
            val jpeg=if(read.snapshot!=null)java.io.ByteArrayOutputStream().use {out->
                frame.bitmap.compress(Bitmap.CompressFormat.JPEG,90,out);out.toByteArray()
            } else null
            onResult(LocalScanResult(frame.at,frame.sequence,frame.roleId,read,(System.nanoTime()-start)/1e6,jpeg,frame.anchor,frame.mapOpen))
        }catch(e: Exception) {if(e is CancellationException)throw e;onError("Local scan: ${e.javaClass.simpleName}")}
        finally {frame.bitmap.recycle()}}
        finally {reader?.close()}
    }}
    fun offer(bitmap: Bitmap,at: Long,sequence: Long,roleId: String?,anchor: Long=0,mapOpen: Boolean=false): Boolean {
        if(!LocalScanReader.supports(roleId) || at-lastAt<250)return false
        lastAt=at
        val copy=if(bitmap.width>1280)Bitmap.createScaledBitmap(bitmap,1280,(bitmap.height*1280.0/bitmap.width).toInt(),true)
            else bitmap.copy(Bitmap.Config.ARGB_8888,false)
        val accepted=queue.trySend(Frame(at,sequence,roleId!!,copy,anchor,mapOpen)).isSuccess
        if(!accepted)copy.recycle()
        return accepted
    }
    fun close() {queue.cancel();scope.cancel();executor.close()}
}
