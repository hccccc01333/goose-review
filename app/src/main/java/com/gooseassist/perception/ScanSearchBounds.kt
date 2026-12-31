package com.gooseassist.perception

import com.gooseassist.roleintel.ScanMapFit
import kotlin.math.*

data class ScanSearchBounds(val left: Int,val top: Int,val width: Int,val height: Int)

/** Restrict pixel work only after this frame's map pose has been verified. */
fun ScanMapFit.searchBounds(sourceWidth: Int,sourceHeight: Int,padding: Int=30): ScanSearchBounds? {
    require(padding in 0..128)
    val determinant=a*d-b*c
    if(!determinant.isFinite() || determinant<=0)return null
    val corners=listOf(0.0 to 0.0,width.toDouble() to 0.0,0.0 to height.toDouble(),width.toDouble() to height.toDouble()).map {(x,y)->
        ((d*(x-tx)-b*(y-ty))/determinant) to ((-c*(x-tx)+a*(y-ty))/determinant)
    }
    if(corners.any {!it.first.isFinite() || !it.second.isFinite()})return null
    // Preserve the complete 52px matching window plus local search around edge markers.
    val left=(floor(corners.minOf {it.first})-padding).toInt().coerceIn(0,sourceWidth)
    val top=(floor(corners.minOf {it.second})-padding).toInt().coerceIn(0,sourceHeight)
    val right=(ceil(corners.maxOf {it.first})+padding).toInt().coerceIn(0,sourceWidth)
    val bottom=(ceil(corners.maxOf {it.second})+padding).toInt().coerceIn(0,sourceHeight)
    return if(right>left && bottom>top)ScanSearchBounds(left,top,right-left,bottom-top) else null
}

object ScanCadence {
    fun captureInterval(now: Long,lastCandidateAt: Long)=if(lastCandidateAt>0 && now-lastCandidateAt in 0..1000L)250L else 500L
    fun shouldSave(sourceAt: Long,lastSavedAt: Long)=sourceAt>lastSavedAt && sourceAt-lastSavedAt>=500
}
