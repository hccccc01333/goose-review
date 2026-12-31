package com.gooseassist.detect

import kotlin.math.abs

/** 使用者主视角里"在某地遇见某人"的目击记录 */
data class Encounter(val name: String, val area: String, val atMs: Long)

data class IdentityCandidate(val dotId: String, val name: String, val confidence: Double)

/**
 * 把匿名红点和目击到的编号关联起来：
 * 同一时刻、同一区域的目击可以和该区域的红点配对；
 * 区域里红点越多，单个配对的置信度越低。结果始终是"推测"，不写成事实。
 */
object IdentityCorrelator {

    fun correlate(
        paths: Map<String, List<MapDot>>,
        encounters: List<Encounter>,
        windowMs: Long = 20_000L,
    ): Map<String, List<IdentityCandidate>> {
        val result = mutableMapOf<String, MutableList<IdentityCandidate>>()
        paths.forEach { (id, path) ->
            val last = path.last()
            val matches = encounters.filter { encounter ->
                encounter.area == last.area && abs(encounter.atMs - last.atMs) <= windowMs
            }
            if (matches.isEmpty()) return@forEach
            val crowd = paths.values.count { it.last().area == last.area }.coerceAtLeast(1)
            val confidence = (0.90 / crowd).coerceAtLeast(0.20)
            matches.forEach { encounter ->
                result.getOrPut(id) { mutableListOf() } +=
                    IdentityCandidate(id, encounter.name, confidence)
            }
        }
        return result
    }
}
