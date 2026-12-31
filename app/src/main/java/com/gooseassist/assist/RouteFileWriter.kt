package com.gooseassist.assist

import com.gooseassist.data.UserDataFiles

import android.content.Context
import java.io.File
import java.io.Writer
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.json.JSONObject

@OptIn(ExperimentalCoroutinesApi::class)
class RouteFileWriter internal constructor(val file: File, scope: CoroutineScope,
    private val clock: () -> Long = {System.nanoTime()/1_000_000},
    private val onFailure: (Throwable) -> Unit = {},
    private val openWriter: () -> Writer = {file.bufferedWriter()}) {
    constructor(context: Context,onFailure: (Throwable)->Unit = {}) : this(
        File(UserDataFiles(context.filesDir).routes.apply {mkdirs()},"route_${UUID.randomUUID()}.jsonl"),
        CoroutineScope(Dispatchers.IO+SupervisorJob()),onFailure=onFailure)

    private sealed interface Write {
        data class Point(val value: RoutePoint): Write
        data class Scale(val value: ProjectionScale): Write
        data object Flush: Write
    }
    private val queue=Channel<Write>(256)
    @Volatile var failure: Throwable?=null
        private set
    private val scaleFile=File(file.parentFile,"projection_"+file.name.removePrefix("route_").removeSuffix(".jsonl")+".json")
    private val job=scope.launch {
        try {
            openWriter().use {writer->
                var flushed=clock()
                while(true) {
                    // A stopped mini-map/meeting may produce no more points. Flush on the
                    // deadline itself, rather than waiting for another point to wake us up.
                    // The timer competes atomically with receive. A timeout coroutine around
                    // receiveCatching could cancel after removing a point from the channel.
                    val record=select<Write?> {
                        queue.onReceiveCatching {it.getOrNull()}
                        onTimeout((1_000-(clock()-flushed)).coerceAtLeast(1)) {Write.Flush}
                    } ?: break
                    when(val value=record) {
                        is Write.Scale->scaleFile.writeText(value.value.json().toString())
                        is Write.Point->{
                            val p=value.value
                            writer.append(JSONObject().put("round",p.round).put("capturedElapsedMs",p.capturedAt)
                                .put("offsetMs",p.offsetMs).put("wallClock",p.wallClock).put("x",p.x.toDouble()).put("y",p.y.toDouble())
                                .put("confidence",p.confidence.toDouble()).put("source",p.source).put("segment",p.segment)
                                .put("relativeX",p.relativeX).put("relativeY",p.relativeY).put("motionEpoch",p.motionEpoch).put("mapId",p.mapId)
                                .put("breakBefore",p.breakBefore).put("interruptedAfter",p.interruptedAfter).toString()).append('\n')
                        }
                        else->Unit
                    }
                    if(record==Write.Flush || clock()-flushed>=1_000) {
                        writer.flush();flushed=clock()
                    }
                }
            }
        }catch(error: Throwable) {
            if(error is CancellationException)throw error
            failure=error
            queue.cancel()
            // A failed disk writer must not leave an accepting queue with no consumer,
            // or escape an independent IO coroutine and terminate the Android process.
            runCatching {onFailure(error)}
        }
    }
    fun append(point: RoutePoint): Boolean=queue.trySend(Write.Point(point)).isSuccess
    fun updateScale(scale: ProjectionScale): Boolean=queue.trySend(Write.Scale(scale)).isSuccess
    fun flush(): Boolean=queue.trySend(Write.Flush).isSuccess
    fun close() { queue.close() }
    internal suspend fun awaitClosed() {job.join()}
}
