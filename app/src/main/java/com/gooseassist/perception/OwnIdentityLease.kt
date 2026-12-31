package com.gooseassist.perception

import com.gooseassist.detect.Phase

/** A late identity inference must not cross game creation, a round reset, or a phase boundary. */
data class OwnIdentityLease(val gameEpoch: Long, val roundAnchor: Long, val gameId: Long?) {
    fun accepts(current: OwnIdentityLease, phase: Phase, sourceAt: Long): Boolean =
        this == current && phase == Phase.ROUND && sourceAt >= roundAnchor
}
