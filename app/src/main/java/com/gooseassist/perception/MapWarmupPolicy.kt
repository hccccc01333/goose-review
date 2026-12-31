package com.gooseassist.perception

import com.gooseassist.assist.GameMaps

/**
 * Warm-up verifies the first absolute route anchor against a short continuous stretch.
 * With client walk geometry, the score is a weight, not an acceptance threshold: floor
 * membership and temporal agreement decide. Named rooms are only a geometry-free fallback.
 *
 * The room test must not be `GameMaps.area(...) != null`: on the ship that helper falls back to
 * the corridor label for every in-image point, so it would accept the black void the 17:44
 * failure taught us to reject. [GameMaps.namedArea] excludes that fallback.
 */
object MapWarmupPolicy {

    /** A stale completion owns no frames in the current game's/round's buffer. */
    fun discardPending(buildEpoch: Long?, currentEpoch: Long, verified: Boolean): Boolean =
        buildEpoch==currentEpoch && !verified

    fun accepted(history: List<RecoveredMapPosition>,geometry: com.gooseassist.assist.RouteGeometry?=null): Boolean {
        val first = history.firstOrNull()?.position ?: return false
        val span = history.lastOrNull()?.at?.minus(history.first().at) ?: 0
        if (history.size < 2 || span < 150 || first.source.contains("flow")) return false
        if(geometry!=null) {
            if(!geometry.inside(first.x,first.y))return false
            // An earlier failed link cannot poison warm-up forever. Confirm a recent
            // continuous stretch; the route model still separates incompatible old points.
            val last=history.last()
            for(index in history.lastIndex downTo 1) {
                val a=history[index-1];val b=history[index]
                if(a.position.mapId!=b.position.mapId || !geometry.canLink(a.position.x,a.position.y,
                        b.position.x,b.position.y,b.at-a.at))return false
                if(last.at-a.at>=150)return true
            }
            return false
        }
        return GameMaps.namedArea(first.mapId, first.x, first.y) != null
    }
}
