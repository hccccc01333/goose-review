package com.gooseassist.perception

/** Two bounded local searches after losing a wall-adjacent pose. No extrapolation. */
internal class EdgeFrameRetry {
    private var origin:Pair<Double,Double>?=null
    private var anchor=0L
    private var last=0L
    private var left=0
    fun start(at:Long,x:Double,y:Double) {
        reset()
        if(!x.isFinite() || !y.isFinite())return
        origin=x to y
        anchor=at
        last=at
        left=2
    }
    fun next(at:Long):Pair<Double,Double>? {
        if(at-anchor>400)reset()
        if(left==0 || at<=last)return null
        left--
        last=at
        return origin
    }
    fun reset() {origin=null;left=0}
}
