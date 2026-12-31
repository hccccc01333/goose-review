package com.gooseassist.detect

import kotlin.math.hypot

/** 带时间戳的匿名红点；坐标是地图 0~1000 归一化值 */
data class MapDot(val id: String, val x: Float, val y: Float, val area: String, val atMs: Long)

/**
 * 匿名红点轨迹：跨扫描按坐标最近匹配，同一个人给同一个 D 编号。
 * 只推断"这个点从哪走到哪"，不指认身份。
 */
class DotTrajectoryTracker(private val maxDistance: Float = 120f) {

    private val tracks = mutableMapOf<String, MutableList<MapDot>>()
    private var nextId = 1

    /** @return 本次扫描中区域发生变化的轨迹描述 */
    fun update(dots: List<MapDot>): List<String> {
        val used = mutableSetOf<String>()
        val events = mutableListOf<String>()
        for (dot in dots) {
            val best = tracks.entries
                .filter { it.key !in used }
                .mapNotNull { (id, path) ->
                    val last = path.last()
                    val distance = hypot((last.x - dot.x).toDouble(), (last.y - dot.y).toDouble()).toFloat()
                    if (distance <= maxDistance) id to distance else null
                }
                .minByOrNull { it.second }?.first
            val id = best ?: "D${nextId++}"
            used += id
            val path = tracks.getOrPut(id) { mutableListOf() }
            val previousArea = path.lastOrNull()?.area
            path += dot.copy(id = id)
            if (previousArea != null && previousArea != dot.area) {
                events += "$id：$previousArea → ${dot.area}"
            }
        }
        return events
    }

    fun paths(): Map<String, List<MapDot>> = tracks.mapValues { it.value.toList() }

    fun reset() {
        tracks.clear()
        nextId = 1
    }
}
