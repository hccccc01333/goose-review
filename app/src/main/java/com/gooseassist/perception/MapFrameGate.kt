package com.gooseassist.perception

/** One classifier outlier may skip a sample, but must not destroy the current pose. */
internal class MapFrameGate {
    private var blockedFrames = 0
    fun shouldPause(canTrack: Boolean): Boolean {
        if (canTrack) { blockedFrames = 0; return false }
        blockedFrames++
        return blockedFrames >= 2
    }
}
