package com.gooseassist.perception

/** Only a recent known pose can recover a genuinely observed low-light ring. The 1.5s
 * marker-loss window does not extend flow prediction (still 750ms); longer steps need
 * an actual current-frame registration. Relative
 * dimming matters: a pale map at half brightness can still exceed the old 35-gray cutoff. */
object MarkerVisibility {
    /** Measured white point inside the minimap. Avoid amplifying black frames. */
    fun wallGain(peak:Double):Double =
        if(peak in 48.0..179.0)(245.0/peak).coerceAtMost(4.0) else 1.0

    fun allowDimRecovery(mean: Double,lastClearMean: Double,ageMs: Long): Boolean =
        mean.isFinite() && mean>=0 && lastClearMean.isFinite() && lastClearMean>0 && ageMs in 1..1_500 &&
            mean<maxOf(35.0,lastClearMean*.75)

    fun normalizationGain(mean: Double,lastClearMean: Double,ageMs: Long): Double =
        if(mean>0 && allowDimRecovery(mean,lastClearMean,ageMs))(lastClearMean/mean).coerceIn(1.0,4.0) else 1.0
}
