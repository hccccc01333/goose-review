package com.gooseassist.perception

import kotlin.math.min

data class MapMotion(val from: Long,val to: Long,val dx: Double,val dy: Double,val confidence: Double)

/** Join an older absolute registration to today's independently measured flow.
 * An unsupported interval is a barrier, never interpolated movement. */
class MapMotionChain {
    private val steps=ArrayDeque<MapMotion>()
    fun add(step: MapMotion) {
        if(step.to<=step.from || step.to-step.from>750 || !step.dx.isFinite() || !step.dy.isFinite() || step.confidence !in .65..1.0) {clear();return}
        if(steps.lastOrNull()?.to?.let {it!=step.from}==true)clear()
        steps.addLast(step);while(steps.size>128 || step.to-steps.first().from>2000)steps.removeFirst()
    }
    fun since(from: Long,to: Long): MapMotion? {
        if(to-from !in 1..1500)return null
        var cursor=from;var dx=0.0;var dy=0.0;var confidence=1.0
        for(step in steps) {
            if(step.from<cursor)continue
            if(step.from!=cursor || step.to>to)return null
            dx+=step.dx;dy+=step.dy;confidence=min(confidence,step.confidence);cursor=step.to
            if(cursor==to)return MapMotion(from,to,dx,dy,confidence)
        }
        return null
    }
    fun clear()=steps.clear()
}
