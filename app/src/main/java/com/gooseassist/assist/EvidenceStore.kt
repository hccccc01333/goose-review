package com.gooseassist.assist

import com.gooseassist.data.UserDataFiles

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject
import java.io.File

data class EvidenceImage(val path: String,val round: Int,val offsetMs: Long,val sourceAt: Long) {
    fun json()=JSONObject().put("path",path).put("round",round).put("offsetMs",offsetMs).put("sourceAt",sourceAt)
    companion object {
        fun safePath(path: String)=path.length<240 && !path.contains("..") && !path.contains('\\') &&
            path.matches(Regex("(?:evidence|debug_sessions)/[a-zA-Z0-9_./-]+\\.(?:jpg|png)"))
        fun read(j: JSONObject?): EvidenceImage?=runCatching {j ?: return null
            EvidenceImage(j.getString("path"),j.getInt("round"),j.getLong("offsetMs"),j.getLong("sourceAt"))
                .takeIf {safePath(it.path) && it.round>0 && it.offsetMs>=0}
        }.getOrNull()
    }
}

/** Independent bounded encoder. Recognition never waits for JPEG/disk I/O.
 * Only referenced local evidence is kept; quota exhaustion retains text records. */
class EvidenceStore(private val context: Context) {
    private data class Pending(val image: EvidenceImage,val bitmap: Bitmap?,val bytes: ByteArray?)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val queue=Channel<Pending>(12,onUndeliveredElement={it.bitmap?.recycle()})
    @Volatile private var session: String?=null
    private var reserved=0
    private val recallImages=mutableMapOf<Pair<Long,Long>,EvidenceImage>()
    private var recallBytes=0
    // Compressed recall frames have a separate, byte-budgeted writer. They cannot block
    // ballot/role images or exhaust the bitmap queue at a meeting boundary.
    private val recallQueue=Channel<Pending>(160)
    init { for(channel in listOf(queue,recallQueue))scope.launch {for(p in channel)try {
        val file=UserDataFiles(context.filesDir).image(p.image.path, writing=true) ?: continue;file.parentFile?.mkdirs()
        val target=android.util.AtomicFile(file)
        val out=target.startWrite()
        try {
            if(p.bytes!=null) {require(p.bytes.isNotEmpty());out.write(p.bytes)}
            else check(p.bitmap?.compress(Bitmap.CompressFormat.JPEG,93,out)==true)
            target.finishWrite(out)
        } catch(e:Exception) {
            target.failWrite(out)
            throw e
        }
    }catch(e: Exception) {android.util.Log.e("GooseEvidence","画面写入失败",e)}finally {p.bitmap?.recycle()}}}
    @Synchronized fun begin(id: String) {
        require(id.matches(Regex("[a-fA-F0-9-]+")))
        session=id;reserved=0;recallBytes=0;recallImages.clear()
    }
    @Synchronized fun end() {session=null;recallImages.clear()}

    /** Original round timestamps survive a delayed save. Never spend the main evidence quota. */
    @Synchronized fun recall(frame:RecallFrame,round:Int,anchor:Long):EvidenceImage? {
        val id=session ?: return null
        val key=frame.at to frame.sequence
        if (frame.at<anchor || round<1 || frame.jpeg.isEmpty()) return null
        recallImages[key]?.let { return it.takeIf { it.round==round } }
        if (recallImages.size>=160 || recallBytes+frame.jpeg.size>20*1024*1024) return null
        val image=EvidenceImage("evidence/$id/recall/${frame.at}_${frame.sequence}.jpg",round,frame.at-anchor,frame.at)
        if (recallQueue.trySend(Pending(image,null,frame.jpeg)).isFailure) return null
        recallBytes+=frame.jpeg.size
        recallImages[key]=image
        return image
    }
    @Synchronized private fun reserve(at: Long,sequence: Long): EvidenceImage? {
        val id=session ?: return null;val timer=AssistRuntime.timer.value
        if(timer.phase!=com.gooseassist.detect.Phase.ROUND || at<timer.roundAnchorElapsed || reserved>=600)return null
        reserved++
        return EvidenceImage("evidence/$id/${at}_$sequence.jpg",timer.meetingCount+1,at-timer.roundAnchorElapsed,at)
    }
    @Synchronized private fun reserveMeeting(at: Long, sequence: Long, round: Int, offsetMs: Long): EvidenceImage? {
        val id = session ?: return null; val timer = AssistRuntime.timer.value
        if (!timer.serviceRunning || timer.phase != com.gooseassist.detect.Phase.MEETING || round != timer.meetingCount ||
            round <= 0 || offsetMs < 0 || at < timer.roundAnchorElapsed || reserved >= 600) return null
        reserved++
        return EvidenceImage("evidence/$id/${at}_$sequence.jpg", round, offsetMs, at)
    }
    fun capture(bitmap: Bitmap,at: Long,sequence: Long): EvidenceImage? {
        val image=reserve(at,sequence) ?: return null
        return enqueue(bitmap, image)
    }
    fun captureMeeting(bitmap: Bitmap, at: Long, sequence: Long, round: Int, offsetMs: Long): EvidenceImage? =
        reserveMeeting(at, sequence, round, offsetMs)?.let { enqueue(bitmap, it) }

    private fun enqueue(bitmap: Bitmap, image: EvidenceImage): EvidenceImage? {
        val copy=bitmap.copy(Bitmap.Config.ARGB_8888,false) ?: return null
        if(queue.trySend(Pending(image,copy,null)).isFailure) {
            copy.recycle()
            android.util.Log.w("GooseEvidence","画面队列已满")
            return null
        }
        return image
    }
    fun capture(bytes: ByteArray?,at: Long,sequence: Long): EvidenceImage? {
        if(bytes==null)return null;val image=reserve(at,sequence) ?: return null
        return image.takeIf {queue.trySend(Pending(image,null,bytes)).isSuccess}
    }
    fun resolve(image: EvidenceImage): File? {
        if(!EvidenceImage.safePath(image.path))return null
        return UserDataFiles(context.filesDir).image(image.path)
    }
    fun load(image: EvidenceImage, maxEdge:Int=1600): Bitmap?=runCatching {
        val file=resolve(image)?.takeIf {it.isFile && it.length() in 1..10_000_000} ?: return null
        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeFile(file.path,bounds)
        if(bounds.outWidth<=0 || bounds.outHeight<=0)return null
        val options=BitmapFactory.Options().apply {inSampleSize=1};while(maxOf(bounds.outWidth,bounds.outHeight)/options.inSampleSize>maxEdge.coerceIn(128,1600))options.inSampleSize*=2
        BitmapFactory.decodeFile(file.path,options)
    }.getOrNull()
}
