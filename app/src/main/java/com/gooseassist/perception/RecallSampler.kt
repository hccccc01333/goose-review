package com.gooseassist.perception

/** Source timestamps. Once a group disperses, request one short follow-up for
 * the remaining plate even if the ordinary single-player interval is longer. */
internal class RecallSampler {
    private var at=Long.MIN_VALUE/2
    private var previous=emptySet<Int>()
    fun accept(now:Long, peers:Set<Int>):Boolean {
        val interval=when {
            peers.size>=3 && peers!=previous -> 45L
            previous.size>=3 && peers.isNotEmpty() -> 80L
            peers.isNotEmpty() && previous.isEmpty() -> 60L
            peers.any { it !in previous } -> 85L
            peers.size>=2 -> 110L
            peers.isNotEmpty() -> 180L
            else -> 500L
        }
        if(now-at<interval)return false
        previous=peers
        at=now
        return true
    }
}
