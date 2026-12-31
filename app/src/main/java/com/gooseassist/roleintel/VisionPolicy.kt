package com.gooseassist.roleintel

enum class VisionMode(val label: String) {
    NORMAL("普通视野"), ASTRAL("灵魂出窍"), BIRDWATCH("特殊观察视野"), UNKNOWN("特殊视野待确认"),
}

/** A transition invalidates delayed results even when the next mode is NORMAL again. */
data class VisionPolicy(val mode: VisionMode = VisionMode.NORMAL, val since: Long = 0, val epoch: Long = 0) {
    val identities: Boolean get() = mode == VisionMode.NORMAL || mode == VisionMode.BIRDWATCH
    val ownRoute: Boolean get() = mode == VisionMode.NORMAL || mode == VisionMode.BIRDWATCH
    val geometry: Boolean get() = mode == VisionMode.NORMAL
    fun acceptsIdentities(at: Long) = identities && at >= since
    fun acceptsRoute(at: Long) = ownRoute && at >= since
    fun acceptsCombat(at: Long) = geometry && at >= since
    fun transition(next: VisionMode, at: Long): VisionPolicy =
        if (at < since || next == mode) this else VisionPolicy(next, at, epoch + 1)
}
