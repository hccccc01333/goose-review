package com.gooseassist.debug

data class DebugFrame(val id: Long, val metadata: String, val jpeg: ByteArray)

/** A bounded in-memory diagnostic buffer. No files are removed or written on the phone. */
class DebugFrameBuffer(private val maxFrames: Int = 32, private val maxBytes: Int = 8 * 1024 * 1024) {
    private val frames = ArrayDeque<DebugFrame>()
    private var nextId = 1L
    private var bytes = 0
    @Synchronized fun append(metadata: String, jpeg: ByteArray): Long {
        val frame = DebugFrame(nextId++, metadata, jpeg)
        frames.addLast(frame); bytes += jpeg.size
        while (frames.size > maxFrames || bytes > maxBytes) bytes -= frames.removeFirst().jpeg.size
        return frame.id
    }
    @Synchronized fun after(cursor: Long): List<DebugFrame> = frames.filter { it.id > cursor }
    @Synchronized fun get(id: Long): DebugFrame? = frames.firstOrNull { it.id == id }
    @Synchronized fun clear() { frames.clear(); bytes = 0 }
}
