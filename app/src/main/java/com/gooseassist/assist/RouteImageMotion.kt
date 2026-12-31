package com.gooseassist.assist

import kotlin.math.abs
import kotlin.math.hypot

/** Recorded image motion can contradict a nominal walking-speed assumption. It does not
 * waive a wall, a missing interval or a source boundary. All quantities are reference pixels. */
object RouteImageMotion {
    fun kind(source: String)=source.removePrefix("historical:")
    private val nativeSources=setOf("flow","wall_flow","recovered_flow_async","direct","direct_dim",
        "registered","registered_async","recovered_async","registered_current")

    fun supports(before: RoutePoint,after: RoutePoint,geometry: RouteGeometry): Boolean {
        val beforeSource=kind(before.source)
        val afterSource=kind(after.source)
        if(before.mapId!=after.mapId || before.round!=after.round ||
            after.capturedAt-before.capturedAt !in 1..750 || afterSource !in nativeSources)return false
        val dx=(after.x-before.x)*geometry.width
        val dy=(after.y-before.y)*geometry.height
        if(before.motionEpoch!=0L && before.motionEpoch==after.motionEpoch &&
            before.relativeX!=null && before.relativeY!=null && after.relativeX!=null && after.relativeY!=null) {
            val observedX=(after.relativeX-before.relativeX)*geometry.width
            val observedY=(after.relativeY-before.relativeY)*geometry.height
            // Same motion chain, measured image displacement agrees with the absolute step.
            // 65px is the existing native flow bound, not a new global speed allowance.
            if(hypot(dx,dy)<=65f && hypot(dx-observedX,dy-observedY)<=3.25f)return true
        }
        // Two unique local template registrations independently observed both positions.
        // Without shared flow, the existing +/-24px local search bounds this recovery.
        return beforeSource=="direct" && afterSource=="direct" && abs(dx)<=24f && abs(dy)<=24f
    }
}
