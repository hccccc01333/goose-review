package com.gooseassist.meeting

import android.content.Context
import java.io.Closeable

internal class MeetingDecoder(context: Context) : Closeable {
    init { error("No local speech model installed") }
    fun decode(pcm: FloatArray): String = error("No local speech model installed")
    override fun close() = Unit
}
