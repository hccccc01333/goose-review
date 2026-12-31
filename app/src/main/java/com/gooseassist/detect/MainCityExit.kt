package com.gooseassist.detect

/** Feed fresh state OCR only. A delayed sample must not close a later round. */
internal class MainCityExit {
    private val detector=OcrStateDetector()
    private var first:Long?=null
    fun reset() { first=null }
    fun update(at:Long, lines:List<String>):Boolean {
        val previous=first
        if(previous!=null && at<=previous)return false
        if(!detector.mainCityVisible(lines)) {reset();return false}
        if(previous==null || at-previous>5000) {first=at;return false}
        reset()
        return true
    }
}
