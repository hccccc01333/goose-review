package com.gooseassist.perception

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import java.util.concurrent.Executors
import java.io.ByteArrayOutputStream

data class FastPerceptionResult(val frameAt: Long, val sequence: Long, val scene: ScenePrediction,
    val position: MinimapPosition?, val markerPresent: Boolean, val sceneMs: Double, val mapMs: Double,
    val frameAgeMs: Long, val mapBitmap: Bitmap?,val inputAgeMs: Long,val copyMs: Long,val queueMs: Long,
    val finishedAt: Long,val mapStatus: String,val mapId: String=com.gooseassist.assist.GameMaps.UNKNOWN,
    val recovered: List<RecoveredMapPosition> = emptyList(),val warmupMs: Long=0,val warmupFrames: Int=0,
    val gameEpoch: Long=Long.MIN_VALUE,val recoveryPendingFrames: Int=0,val recoveryDroppedFrames: Long=0,
    val phaseEvidence: Boolean=true,val recoveryBusy: Boolean=false,
    val mapDiagnostics: List<MapFrameDiagnostic> = emptyList(),val droppedDiagnostics: Long=0,
    val sourceCaptureDrops: Long=0)

@OptIn(ExperimentalCoroutinesApi::class)
class FastPerceptionPipeline(context: Context, private val onResult: suspend (FastPerceptionResult)->Unit,
    private val onError: (String)->Unit,
    private val newTracker: (Context)->MultiMapTracker = {MultiMapTracker(it)}) {
    private val executor=Executors.newSingleThreadExecutor { Thread(it,"goose-fast-vision") }.asCoroutineDispatcher()
    private val scope=CoroutineScope(SupervisorJob()+executor)
    private data class Pending(val frame: FastFrame,val gameEpoch: Long,val routeAllowed: Boolean)
    private val queue=Channel<Pending>(Channel.CONFLATED,onUndeliveredElement={it.frame.release()})
    private val sourceInbox=RouteCaptureInbox()
    private val sourceCadence=RouteSourceCadence()
    @Volatile private var confirmedMap: Pair<Long,String>?=null
    private var closed=false
    /**
     * In-action mini-map frames, sampled for the post-meeting batch solve. 2.5 Hz keeps a
     * ~12 minute round inside the byte budget; the default 3 Hz / 1200 frame pair only
     * covered ~6 minutes, which would fabricate a "no evidence" start to long rounds.
     */
    private val roundBuffer=MinimapRoundBuffer(capacityBytes=18*1024*1024,capacityFrames=1800,
        minIntervalMs=400L,encoder=BitmapFrameEncoder())
    @Volatile private var gameEpoch=Long.MIN_VALUE
    private val sourceWindows=com.gooseassist.assist.RouteRecordingWindow()
    @Volatile private var roomHint:String?=null
    @Synchronized fun resetGame(epoch: Long,anchor: Long?=null) {
        sourceWindows.beginGame(epoch)
        if(anchor!=null)sourceWindows.beginRound(1,anchor)
        roomHint=null;roundBuffer.clear();sourceInbox.clear();sourceCadence.reset();confirmedMap=null;gameEpoch=epoch
    }
    fun beginRound(round: Int,anchor: Long) {sourceWindows.beginRound(round,anchor)}
    fun endRound(boundary: Long) {sourceWindows.endRound(boundary)}
    fun setRoomHint(text:String?) { roomHint=text }
    /** Frames of the round that just ended. Empty when the buffer was disabled or had no frames. */
    fun drainBufferedFrames(): List<BufferedMinimapFrame> = roundBuffer.drain()
    fun drainBufferedFrames(anchor: Long,endExclusive: Long): List<BufferedMinimapFrame> = roundBuffer.drainWindow(anchor,endExclusive)
    fun bufferedFrameStats(): String = roundBuffer.stats()
    private fun deliverSources(tracker: MultiMapTracker,epoch: Long) {
        for(source in sourceInbox.drain()) {
            if(source.epoch!=epoch || sourceWindows.locate(epoch,source.at)==null)continue
            tracker.offerSource(source.jpeg,source.at,source.anchor,source.hint)
        }
    }
    init {
        scope.launch {
            var tracker: MultiMapTracker?=null
            var appliedGameEpoch=Long.MIN_VALUE
            var lastResult: FastPerceptionResult?=null
            try {
                val sceneModel=FastSceneModel(context)
                tracker=newTracker(context)
                while(isActive) {
                    if(appliedGameEpoch!=gameEpoch) {
                        tracker.resetGame();appliedGameEpoch=gameEpoch;lastResult=null
                    }
                    val received=select<kotlinx.coroutines.channels.ChannelResult<Pending>?> {
                        queue.onReceiveCatching {it}
                        onTimeout(50) {null}
                    }
                    if(received?.isClosed==true)break
                    val pending=received?.getOrNull()
                    if(pending==null) {
                        if(appliedGameEpoch!=gameEpoch)continue
                        deliverSources(tracker,appliedGameEpoch)
                        val beforeBusy=tracker.recoveryBusy
                        if(sourceWindows.locate(appliedGameEpoch,SystemClock.elapsedRealtime())==null)tracker.resetPose()
                        else tracker.pollRecovery()
                        val recovered=tracker.drainRecovered()
                        if(tracker.mapId!=com.gooseassist.assist.GameMaps.UNKNOWN)confirmedMap=appliedGameEpoch to tracker.mapId
                        val reads=tracker.drainDiagnostics().filter {sourceWindows.locate(appliedGameEpoch,it.at)!=null}
                        val previous=lastResult
                        if(previous!=null && (recovered.isNotEmpty() || reads.isNotEmpty() || beforeBusy && !tracker.recoveryBusy)) {
                            val finished=SystemClock.elapsedRealtime()
                            onResult(previous.copy(position=null,recovered=recovered,phaseEvidence=false,
                                finishedAt=finished,frameAgeMs=finished-previous.frameAt,mapMs=0.0,
                                mapBitmap=tracker.mapBitmap,mapId=tracker.mapId,mapStatus=tracker.lastStatus,
                                warmupMs=tracker.warmupMs,warmupFrames=tracker.warmupFrames,
                                recoveryPendingFrames=tracker.pendingFrames,recoveryDroppedFrames=tracker.droppedFrames,
                                recoveryBusy=tracker.recoveryBusy,mapDiagnostics=reads,droppedDiagnostics=tracker.droppedDiagnostics,
                                sourceCaptureDrops=sourceInbox.dropped))
                        }
                        continue
                    }
                    val frame=pending.frame
                    try {
                        if(pending.gameEpoch!=gameEpoch)continue
                        if(appliedGameEpoch!=pending.gameEpoch) {
                            tracker.resetGame(); appliedGameEpoch=pending.gameEpoch;lastResult=null
                        }
                        val workAt=SystemClock.elapsedRealtime()
                        deliverSources(tracker,pending.gameEpoch)
                        val start=System.nanoTime()
                        val scene=sceneModel.predict(frame.scene)
                        val sceneFinished=System.nanoTime()
                        tracker.scene(scene)
                        tracker.setRoomHint(roomHint)
                        val source=sourceWindows.locate(pending.gameEpoch,frame.capturedAt)
                        val point=tracker.update(frame.minimap,frame.capturedAt,
                            collect=source!=null && pending.routeAllowed,roundAnchor=source?.anchor,sourceAlreadyBuffered=true)
                        // Collect only while the action round is visibly on screen. The map may
                        // still be unidentified in the first seconds of a round; those frames are
                        // kept too, so the post-meeting solve can identify the map from the whole
                        // round instead of losing the start to a live-only decision.
                        val mapFinished=System.nanoTime()
                        val finishedAt=SystemClock.elapsedRealtime()
                        if(tracker.mapId!=com.gooseassist.assist.GameMaps.UNKNOWN)confirmedMap=pending.gameEpoch to tracker.mapId
                        val result=FastPerceptionResult(frame.capturedAt,frame.sequence,scene,point,tracker.markerPresent,
                            (sceneFinished-start)/1e6,(mapFinished-sceneFinished)/1e6,finishedAt-frame.capturedAt,tracker.mapBitmap,
                            frame.copyStartedAt-frame.capturedAt,frame.copyFinishedAt-frame.copyStartedAt,
                            workAt-frame.copyFinishedAt,finishedAt,tracker.lastStatus,tracker.mapId,tracker.drainRecovered(),
                            tracker.warmupMs,tracker.warmupFrames,pending.gameEpoch,tracker.pendingFrames,tracker.droppedFrames,
                            recoveryBusy=tracker.recoveryBusy,
                            mapDiagnostics=tracker.drainDiagnostics().filter {sourceWindows.locate(pending.gameEpoch,it.at)!=null},
                            droppedDiagnostics=tracker.droppedDiagnostics,sourceCaptureDrops=sourceInbox.dropped)
                        lastResult=result.copy(position=null,recovered=emptyList(),mapDiagnostics=emptyList())
                        onResult(result)
                    } catch (error: Exception) { if(error is CancellationException)throw error;onError(error.javaClass.simpleName+": "+error.message) }
                    finally { frame.release() }
                }
            } catch (error: Exception) { if(error is CancellationException)throw error;onError(error.stackTraceToString()) }
            finally { tracker?.close() }
        }
    }
    @Synchronized fun offer(frame: FastFrame,sourceGameEpoch: Long,routeAllowed: Boolean) {
        if(closed) {frame.release();return}
        // Retain pixels before the conflated scene mailbox can replace this preview.
        // The consumer rechecks source windows after meeting boundaries have been accepted.
        val source=if(routeAllowed)sourceWindows.locate(sourceGameEpoch,frame.capturedAt) else null
        if(source!=null && sourceCadence.accept(frame.capturedAt)) {
            runCatching {
                val bytes=ByteArrayOutputStream()
                check(frame.minimap.compress(Bitmap.CompressFormat.JPEG,95,bytes))
                val jpeg=bytes.toByteArray()
                sourceInbox.offer(RouteCapture(sourceGameEpoch,source.anchor,frame.capturedAt,jpeg,roomHint))
                // Keep the existing q60/2.5Hz batch budget, also before preview conflation.
                roundBuffer.offer(frame.minimap,frame.capturedAt,roomHint,
                    confirmedMap?.takeIf {it.first==sourceGameEpoch}?.second,false)
            }.onFailure {onError("Source image retention failed: "+it.message)}
        }
        if (queue.trySend(Pending(frame,sourceGameEpoch,routeAllowed)).isFailure) frame.release()
    }
    @Synchronized fun close() { closed=true;queue.cancel();sourceInbox.clear();scope.cancel();executor.close() }
}
