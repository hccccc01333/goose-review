package com.gooseassist.meeting

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.Closeable

/** One recording per meeting. Closing stops input but allows already captured speech to drain. */
internal class MeetingTranscription(
    private val context:Context,private val projection:MediaProjection,private val microphone:Boolean,
    private val status:(String)->Unit,private val save:suspend (AudioPhrase,String)->Unit
) {
    val timeline=SpeakerTimeline()
    @Volatile private var stopped=false
    fun stop(){stopped=true}

    @SuppressLint("MissingPermission")
    private fun recorder():AudioRecord {
        val builder=AudioRecord.Builder().setAudioFormat(AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .setSampleRate(16000).build()).setBufferSizeInBytes(64000)
        if(microphone)builder.setAudioSource(MediaRecorder.AudioSource.MIC)
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val capture=AudioPlaybackCaptureConfiguration.Builder(projection)
            val uids=listOf("com.seayoo.ggd.mi","com.seayoo.ggd").mapNotNull {
                runCatching {context.packageManager.getApplicationInfo(it,0).uid}.getOrNull()
            }.distinct()
            check(uids.isNotEmpty()) {"未找到支持的游戏版本，请手动选择麦克风外放"}
            for (uid in uids) capture.addMatchingUid(uid)
            builder.setAudioPlaybackCaptureConfig(capture.build())
        } else {
            error("游戏内音需要 Android 10 或以上")
        }
        return builder.build()
    }

    fun start() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                coroutineScope {
                    val queue=Channel<AudioPhrase>(16)
                    launch(Dispatchers.Default) {
                        MeetingDecoder(context).use {decoder->
                            for(phrase in queue) {
                                val text=decoder.decode(phrase.pcm)
                                if(text.isNotBlank())save(phrase,text)
                            }
                        }
                    }
                    val audio=MeetingAudio(timeline) {
                        if(queue.trySend(it).isFailure)status("转写积压，有片段未记录")
                    }
                    val pending=ArrayDeque<Pair<Long,ShortArray>>()
                    val input=recorder()
                    try {
                        if(stopped)return@coroutineScope
                        input.startRecording()
                        check(input.recordingState==AudioRecord.RECORDSTATE_RECORDING) {"音频采集失败"}
                        val start=SystemClock.elapsedRealtime()
                        var at=start
                        var heard=false
                        while(isActive && !stopped) {
                            val block=ShortArray(320)
                            // A blocking read may return a partial 20 ms block.
                            var filled=0
                            while(filled<block.size && !stopped && isActive) {
                                val count=input.read(block,filled,block.size-filled,AudioRecord.READ_BLOCKING)
                                check(count>0) {"音频中断 ($count)"}
                                filled+=count
                            }
                            if(filled<block.size)break
                            if(!heard && block.any {kotlin.math.abs(it.toInt())>600}) {
                                heard=true
                                status("会议转写中 · "+if(microphone)"麦克风" else "游戏内音")
                            }
                            if(!heard && at-start==6000L)status("未收到声音。游戏可能限制内录，可手动切换到外放麦克风")
                            pending.addLast(at to block)
                            at+=20
                            if(pending.size>185)pending.removeFirst().let {audio.accept(it.first,it.second)}
                        }
                    } finally {
                        runCatching {input.stop()}
                        input.release()
                        pending.forEach {audio.accept(it.first,it.second)}
                        audio.flush()
                        queue.close()
                    }
                }
            } catch(e:Throwable) {status("本次会议转写中断 · "+(e.message ?: "音频不可用"))}
        }
    }
}
