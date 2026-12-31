package com.gooseassist.perception

/** Source pixels survive replacement of a scene-preview frame. No native work runs here. */
internal data class RouteCapture(val epoch: Long,val anchor: Long,val at: Long,val jpeg: ByteArray,val hint: String?)
internal class RouteCaptureInbox(private val maxBytes: Long=32L*1024*1024) {
    private val frames=ArrayDeque<RouteCapture>()
    private var bytes=0L
    var dropped=0L;private set
    @Synchronized fun offer(frame: RouteCapture): Boolean {
        if(frame.jpeg.size>maxBytes-bytes) {dropped++;return false}
        frames.addLast(frame);bytes+=frame.jpeg.size
        return true
    }
    @Synchronized fun drain(): List<RouteCapture> = frames.toList().also {frames.clear();bytes=0}
    @Synchronized fun clear() {frames.clear();bytes=0;dropped=0}
}
