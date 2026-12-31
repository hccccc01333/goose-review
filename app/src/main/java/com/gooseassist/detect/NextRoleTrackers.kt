package com.gooseassist.detect

/** 跟踪者：箭头指向的目标在某区域的落点 */
data class TrackPoint(val target: String, val area: String, val atMs: Long)

class TrackedPlayerTracker {
    private val history = mutableListOf<TrackPoint>()

    fun record(point: TrackPoint): Boolean {
        if (point.target.isBlank() || point.area.isBlank()) return false
        if (history.any {
                it.target == point.target && it.area == point.area && point.atMs - it.atMs < 10_000L
            }
        ) return false
        history += point
        return true
    }

    /** 按时间串起某目标的去向；重复经过同一区域只保留一次 */
    fun path(target: String): List<String> = history.filter { it.target == target }
        .distinctBy { it.area }.map { it.area }

    /** 连续两次没再看到的目标，提示可能已出局 */
    fun missing(nowMs: Long, timeoutMs: Long = 45_000L): List<String> =
        history.groupBy { it.target }
            .filter { nowMs - it.value.last().atMs > timeoutMs }
            .map { it.key }

    fun history(): List<TrackPoint> = history.toList()

    fun reset() {
        history.clear()
    }
}

/** 工程师：地图红圈（破坏点）与管道出入 */
data class SabotagePoint(val area: String, val atMs: Long)

data class VentUse(val area: String, val atMs: Long)

class EngineerTracker {
    private val sabotages = mutableListOf<SabotagePoint>()
    private val vents = mutableListOf<VentUse>()

    fun recordSabotage(point: SabotagePoint): Boolean {
        if (point.area.isBlank() || sabotages.any {
                it.area == point.area && point.atMs - it.atMs < 15_000L
            }
        ) return false
        sabotages += point
        return true
    }

    fun recordVent(use: VentUse): Boolean {
        if (use.area.isBlank() || vents.any {
                it.area == use.area && use.atMs - it.atMs < 10_000L
            }
        ) return false
        vents += use
        return true
    }

    /** 还在有效期的破坏点：按时间倒序，开会前可直接复述 */
    fun activeSabotages(nowMs: Long, windowMs: Long = 25_000L): List<String> =
        sabotages.filter { nowMs - it.atMs <= windowMs }.map { it.area }

    /** 15 秒内的两次管道出入视为穿越路线 */
    fun ventRoutes(): List<String> {
        val routes = mutableListOf<String>()
        for (i in vents.indices) {
            for (j in i + 1 until vents.size) {
                if (vents[j].atMs - vents[i].atMs <= 15_000L && vents[i].area != vents[j].area) {
                    routes += "${vents[i].area} → ${vents[j].area}"
                }
            }
        }
        return routes.distinct()
    }

    fun sabotages(): List<SabotagePoint> = sabotages.toList()
    fun vents(): List<VentUse> = vents.toList()

    fun reset() {
        sabotages.clear()
        vents.clear()
    }
}

/** 加拿大鹅：被刀触发自动报告，报告人最可疑 */
data class AutoReport(val reporter: String, val atMs: Long)

class CanadianTracker {
    private var killedAtMs: Long? = null
    private val reports = mutableListOf<AutoReport>()

    fun recordKill(atMs: Long) {
        killedAtMs = atMs
    }

    fun recordReport(reporter: String, atMs: Long): Boolean {
        if (reporter.isBlank() || reports.any { it.reporter == reporter && atMs - it.atMs < 20_000L }) {
            return false
        }
        reports += AutoReport(reporter, atMs)
        return true
    }

    /** 自动报告紧跟被刀时，报告人就是首要怀疑对象 */
    fun primeSuspect(windowMs: Long = 30_000L): String? {
        val death = killedAtMs ?: return null
        return reports.firstOrNull { it.atMs - death in 0..windowMs }?.reporter
    }

    fun history(): List<AutoReport> = reports.toList()

    fun reset() {
        killedAtMs = null
        reports.clear()
    }
}
