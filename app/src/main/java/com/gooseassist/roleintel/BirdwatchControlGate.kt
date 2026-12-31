package com.gooseassist.roleintel

/** The word and the actual binocular/red-cross control must agree on the same source image. */
object BirdwatchControlGate {
    fun mode(word: String, captionScore: Double, margin: Double, iconScore: Double,
             redSupport: Double, redLeak: Double, normalLensSupport: Double): VisionMode? {
        if(!listOf(captionScore,margin,iconScore,redSupport,redLeak,normalLensSupport).all {it.isFinite()} ||
            captionScore<.62 || margin<.12 || iconScore<.80)return null
        return when(word) {
            "取消" -> if(redSupport>=.30 && redLeak<=.45)VisionMode.BIRDWATCH else null
            "观察" -> if(redSupport<=.08 && normalLensSupport>=.60)VisionMode.NORMAL else null
            else -> null
        }
    }
}
