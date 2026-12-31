package com.gooseassist.perception

import com.gooseassist.capture.OcrLine
import com.gooseassist.detect.CooldownReading
import kotlin.math.abs

/** Agreement across threshold views of the same pixels is shape support, not independent accuracy. */
object ScanCooldownConsensus {
    fun select(reads: List<CooldownUiRead>, width: Int, height: Int, minimum: Int=2): CooldownUiRead? {
        if(width<=0 || height<=0 || minimum<1)return null
        data class Candidate(val read: CooldownUiRead,val label: OcrLine,val value: Long)
        val candidates=reads.mapNotNull { read ->
            if("扫描" in read.ambiguousLabels)return@mapNotNull null
            val label=read.lines.singleOrNull {it.text=="扫描"} ?: return@mapNotNull null
            val cx=(label.left+label.right)/2.0/width;val cy=(label.top+label.bottom)/2.0/height
            if(cx !in .28.. .42 || cy !in .62.. .78 || label.left<0 || label.right>width || label.top<0 || label.bottom>height)return@mapNotNull null
            val digits=read.lines.filter {CooldownReading.parse(it.text)!=null}
            val digit=digits.singleOrNull() ?: return@mapNotNull null
            val h=(digit.bottom-digit.top).coerceAtLeast(1)
            if(abs((digit.left+digit.right-label.left-label.right)/2.0)>h || label.top-digit.bottom !in 0..h*4)return@mapNotNull null
            Candidate(read,label,CooldownReading.parse(digit.text)!!.remainingMs)
        }
        if(candidates.size<minimum || candidates.map {it.value}.distinct().size!=1)return null
        val first=candidates.first().label
        if(candidates.any {abs(it.label.left-first.left)>width*.02 || abs(it.label.top-first.top)>height*.02})return null
        return candidates[candidates.size/2].read
    }
}

/** Map-state changes invalidate an in-flight result; only reviewed detector scan controls opt in. */
object CooldownMapPolicy {
    fun canCapture(roleId: String?,mapOpen: Boolean)=!mapOpen || roleId=="detector"
    fun acceptsSource(roleId: String,sourceMapOpen: Boolean,currentMapOpen: Boolean)=
        sourceMapOpen==currentMapOpen && canCapture(roleId,currentMapOpen)
    fun accepts(roleId: String,sourceMapOpen: Boolean,currentMapOpen: Boolean,verifiedScan: Boolean)=
        acceptsSource(roleId,sourceMapOpen,currentMapOpen) && (!sourceMapOpen || verifiedScan)
}
