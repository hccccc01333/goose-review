package com.gooseassist.perception

import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

internal data class RecoverySample<P>(val at: Long,val position: P)
internal data class RecoveryMapMatch(val mapId: String,val strong: Boolean)
internal interface RecoveryWorker {
    fun <R> submit(work: ()->R): Future<R>
}
internal interface RecoveryAdapter<F,T,P> {
    fun identify(frame: F,hint: String?): RecoveryMapMatch?
    fun create(mapId: String,sourceRound: Long): T
    fun track(tracker: T,frame: F,at: Long,bootstrap: Boolean): P?
    fun accepted(history: List<RecoverySample<P>>): Boolean
    /** A sealed, very short round may have absolute points but cannot establish a flow track. */
    fun finish(history: List<RecoverySample<P>>): List<RecoverySample<P>> = emptyList()
    fun release(frame: F)
    fun close(tracker: T)
}

/** Actual scheduling/ownership path for live and sealed minimap rounds.
 * A meeting seals input; it does not cancel scans, invalidate builds, or erase source images.
 * Each round has its own native pose. Only map identity is shared within the same game.
 * All public methods have one owner; native state is accessed only on [worker]. */
internal class RoundMapRecovery<F,T,P>(
    private val worker: RecoveryWorker,private val adapter: RecoveryAdapter<F,T,P>,
    private val clock: ()->Long,private val perRoundLimit: Int=96,private val totalLimit: Int=256,
    private val payloadBytes: (F)->Long={0L},private val maxPayloadBytes: Long=Long.MAX_VALUE,
) {
    private inner class Frame(val at: Long,val value: F) {
        val bytes=payloadBytes(value).also {require(it>=0)}
        private val users=AtomicInteger(1)
        fun retain(): Frame {check(users.incrementAndGet()>1);return this}
        fun release() {if(users.decrementAndGet()==0)adapter.release(value)}
    }
    private inner class Round(val game: Long,val id: Long) {
        val frames=ArrayDeque<Frame>()
        var probe: Frame?=null
        var lastAt=Long.MIN_VALUE
        var lastScanAt=Long.MIN_VALUE
        var hint: String?=null
        var sealed=false
        var finished=false
        val votes=MapSelectionGate()
        // Worker-owned fields. Cleanup is enqueued after any outstanding native call.
        var native: T?=null
        var confirmed=false
        val warmup=mutableListOf<RecoverySample<P>>()
    }
    private data class Result<P>(val samples: List<RecoverySample<P>> = emptyList(),
        val consumed: Int=0,val match: RecoveryMapMatch?=null,val scanAt: Long?=null,
        val elapsed: Long=0,val error: String?=null)
    private inner class Pending(val round: Round,val scan: Boolean,val future: Future<Result<P>>)

    private var game=0L
    private var nextRound=0L
    private val rounds=mutableListOf<Round>()
    private var current: Round?=null
    private var pending: Pending?=null
    private var cursor=0
    private val output=mutableListOf<RecoverySample<P>>()
    private var closed=false
    var mapId: String?=null;private set
    var droppedFrames=0L;private set
    var processedFrames=0L;private set
    var lastBatchMs=0L;private set
    var lastError: String?=null;private set
    var pendingBytes=0L;private set
    val pendingFrames get()=rounds.sumOf {it.frames.size}
    val busy get()=pending!=null
    val status: String get()=when {
        lastError!=null->"map_recovery_error"
        pending?.scan==true->"map_identifying"
        pending!=null->"map_initializing"
        mapId==null->"map_waiting_reference"
        pendingFrames>0->"map_catching_up"
        else->"map_ready"
    }

    /** Takes ownership, including duplicates/capacity rejects. Never evicts an old unprocessed frame. */
    fun offer(frame: F,at: Long,hint: String?) {
        check(!closed)
        val round=current ?: Round(game,++nextRound).also {rounds+=it;current=it}
        if(at<=round.lastAt) {adapter.release(frame);return}
        round.lastAt=at;round.hint=hint
        val source=Frame(at,frame)
        // A latest identity probe can unlock retained old frames even when their texture was ambiguous.
        if(mapId==null) {
            round.probe?.release();round.probe=source.retain()
        }
        if(round.frames.size>=perRoundLimit || pendingFrames>=totalLimit || source.bytes>maxPayloadBytes-pendingBytes) {
            droppedFrames++;source.release()
        }else {round.frames.addLast(source);pendingBytes+=source.bytes}
    }

    fun pause() {current?.sealed=true;current=null}

    /** Call during meetings too. Source freshness uses round timestamps, not meeting wall time. */
    fun tick() {
        if(closed)return
        pending?.let {job->
            if(!job.future.isDone)return
            pending=null
            val result=runCatching {job.future.get()}.getOrElse {
                lastError=it.cause?.toString() ?: it.toString();return
            }
            if(job.round.game==game) {
                result.error?.let {lastError=it}
                if(job.scan) {
                    result.scanAt?.let {at->
                        job.round.votes.observe(at,result.match?.mapId,result.match?.strong==true)?.let {selected->
                            if(mapId==null) {
                                mapId=selected
                                rounds.forEach {it.probe?.release();it.probe=null}
                            }
                        }
                    }
                }else {
                    repeat(result.consumed) {val source=job.round.frames.removeFirst();pendingBytes-=source.bytes;source.release()}
                    output+=result.samples
                    processedFrames+=result.consumed;lastBatchMs=result.elapsed
                }
            }
        }
        // A sealed round is retired only after its saved source frames were processed.
        rounds.firstOrNull {it.sealed && it.frames.isEmpty() && !it.finished}?.let {round->
            round.finished=true
            round.probe?.release();round.probe=null
            pending=Pending(round,false,worker.submit {
                try {Result(samples=adapter.finish(round.warmup))}
                finally {round.native?.let(adapter::close);round.native=null;round.warmup.clear()}
            })
            return
        }
        if(rounds.isEmpty())return
        repeat(rounds.size) {
            val round=rounds[cursor.mod(rounds.size)];cursor=(cursor+1).mod(rounds.size)
            if(round.finished)return@repeat
            val selected=mapId
            if(selected==null) {
                val probe=round.frames.firstOrNull {it.at>round.lastScanAt &&
                    (round.lastScanAt==Long.MIN_VALUE || it.at-round.lastScanAt>=300)}
                    ?: round.frames.firstOrNull {it.at>round.lastScanAt}
                    ?: round.probe?.takeIf {it.at>round.lastScanAt}
                if(probe!=null) {
                    round.lastScanAt=probe.at
                    val held=probe.retain();val hint=round.hint
                    pending=Pending(round,true,worker.submit {
                        try {Result(match=adapter.identify(held.value,hint),scanAt=held.at)}
                        catch(error: Exception) {Result(scanAt=held.at,error=error.toString())}
                        finally {held.release()}
                    })
                    return
                }
            }else if(round.frames.isNotEmpty()) {
                // Amortize the owner tick when several seconds of source frames are queued.
                // Keep the same time slice and chronological order for slow registrations.
                val batch=round.frames.take(if(round.frames.size>=64) 16 else 8).map {it.retain()}
                pending=Pending(round,false,worker.submit {
                    val samples=mutableListOf<RecoverySample<P>>()
                    var consumed=0
                    var start=clock()
                    try {
                        val native=round.native ?: adapter.create(selected,round.id).also {round.native=it}
                        for(source in batch) {
                            if(consumed>0 && clock()-start>=100)break
                            val position=adapter.track(native,source.value,source.at,!round.confirmed)
                            consumed++
                            if(position!=null) {
                                val sample=RecoverySample<P>(source.at,position)
                                if(round.confirmed)samples+=sample else {
                                    round.warmup+=sample
                                    if(adapter.accepted(round.warmup)) {
                                        round.confirmed=true;samples+=round.warmup;round.warmup.clear()
                                    }
                                }
                            }
                        }
                        Result(samples,consumed,elapsed=clock()-start)
                    }catch(error: Exception) {
                        Result(samples,consumed,error=error.toString(),elapsed=clock()-start)
                    }finally {batch.forEach {it.release()}}
                })
                return
            }
        }
    }

    fun drain(): List<RecoverySample<P>> = output.toList().also {output.clear()}

    fun resetGame() {
        check(!closed)
        game++;releaseRounds();mapId=null;droppedFrames=0;processedFrames=0;lastBatchMs=0;lastError=null
    }
    private fun releaseRounds() {
        current=null;pending=null;output.clear();cursor=0
        for(round in rounds) {
            round.frames.forEach {it.release()};round.frames.clear()
            round.probe?.release();round.probe=null
            worker.submit {round.native?.let(adapter::close);round.native=null;round.warmup.clear()}
        }
        rounds.clear()
        pendingBytes=0
    }
    fun close() {if(!closed) {game++;releaseRounds();closed=true}}
}
