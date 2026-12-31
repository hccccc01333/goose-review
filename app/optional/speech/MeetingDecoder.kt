package com.gooseassist.meeting

import android.content.Context
import com.k2fsa.sherpa.onnx.*
import java.io.Closeable

internal class MeetingDecoder(context:Context):Closeable {
    private val recognizer=OfflineRecognizer(context.assets,OfflineRecognizerConfig().apply {
        modelConfig=OfflineModelConfig().apply {
            paraformer=OfflineParaformerModelConfig().apply {model="meeting_asr/model.onnx"}
            tokens="meeting_asr/tokens.txt"
            numThreads=2
        }
    })
    fun decode(pcm:FloatArray):String {
        val stream=recognizer.createStream()
        return try {
            stream.acceptWaveform(pcm,16000)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {stream.release()}
    }
    override fun close()=recognizer.release()
}
