package com.gooseassist.perception

import kotlin.math.hypot

/** A global descriptor match must agree with an already tracked viewport. */
object MapRegistrationGate {
    fun agrees(expectedX: Double,expectedY: Double,candidateX: Double,candidateY: Double): Boolean =
        expectedX.isFinite() && expectedY.isFinite() && candidateX.isFinite() && candidateY.isFinite() &&
            hypot(candidateX-expectedX,candidateY-expectedY)<=48.0
}
