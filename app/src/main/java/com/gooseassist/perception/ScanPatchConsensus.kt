package com.gooseassist.perception

import com.gooseassist.roleintel.ScanPatchVerification
import kotlin.math.*

data class ScanPatchMatch(val dx: Double,val dy: Double,val referenceX: Double,val referenceY: Double,val correlation: Double)

/** Translation is usable only with broad current-frame agreement, not a single familiar room. */
object ScanPatchConsensus {
    fun verify(matches: List<ScanPatchMatch>,available: Int,referencePixelsPerSourcePixel: Double): ScanPatchVerification? {
        if(available !in 5..12 || matches.size>available || !referencePixelsPerSourcePixel.isFinite() || referencePixelsPerSourcePixel<=0)return null
        val usable=matches.filter {m->listOf(m.dx,m.dy,m.referenceX,m.referenceY,m.correlation).all {it.isFinite()} &&
            abs(m.dx)<6 && abs(m.dy)<6 && m.referenceX in 0.0..1.0 && m.referenceY in 0.0..1.0 && m.correlation in .92..1.0}
        val group=usable.map {center->usable.filter {hypot(it.dx-center.dx,it.dy-center.dy)*referencePixelsPerSourcePixel<=2}}
            .maxByOrNull {it.size} ?: return null
        if(group.size<max(5,ceil(available*.6).toInt()))return null
        val dx=group.map {it.dx}.sorted()[group.size/2];val dy=group.map {it.dy}.sorted()[group.size/2]
        val agreed=group.filter {hypot(it.dx-dx,it.dy-dy)*referencePixelsPerSourcePixel<=2}
        if(agreed.size<max(5,ceil(available*.6).toInt()))return null
        val spanX=agreed.maxOf {it.referenceX}-agreed.minOf {it.referenceX}
        val spanY=agreed.maxOf {it.referenceY}-agreed.minOf {it.referenceY}
        if(spanX<.55 || spanY<.45)return null
        return ScanPatchVerification(agreed.size,available,agreed.minOf {it.correlation},
            agreed.maxOf {hypot(it.dx-dx,it.dy-dy)*referencePixelsPerSourcePixel},spanX,spanY,dx,dy)
    }
}
