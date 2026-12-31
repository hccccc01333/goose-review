package com.gooseassist.assist

/** Pure rules for the two self-number sources. Kept separate so the priority is regression-tested. */
object SelfBindingRules {
    /** A centered camera body is only a fallback when neither a profile name nor a seat is known. */
    fun cameraGuessAllowed(selfName: String?, selfNumber: Int?): Boolean =
        selfName == null && selfNumber == null

    /** The player's nickname plus the adjacent seat plate is authoritative until verified. */
    fun namePlateBindingAllowed(selfName: String?, verified: Boolean): Boolean =
        selfName != null && !verified

    /** Return the corrected seat when a verified name plate disagrees with a provisional guess. */
    fun correctedSeat(current: Int?, plate: Int): Int? =
        plate.takeIf { it in 1..15 && current != null && it != current }
}
