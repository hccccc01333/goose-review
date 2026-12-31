package com.gooseassist.perception

/** Source images, not the conflated scene preview, preserve turns. A 125ms gate became
 * 150–235ms on the tested phone and skipped the entire bend at a room corner. */
internal class RouteSourceCadence {
    private var next: Long?=null
    fun accept(at: Long): Boolean {
        val deadline=next
        if(deadline!=null && at<deadline)return false
        // Keep the scheduled phase: 0,55,100,168ms all contain useful frames. Advancing
        // from the last actual sample would drop 100ms and create another 113ms gap.
        next=if(deadline==null)at+INTERVAL_MS else deadline+((at-deadline)/INTERVAL_MS+1)*INTERVAL_MS
        return true
    }
    fun reset() {next=null}
    companion object {const val INTERVAL_MS=50L}
}
