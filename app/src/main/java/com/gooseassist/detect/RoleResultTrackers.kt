package com.gooseassist.detect

/** 通灵者：一次通灵读到的存活/阵亡人数 */
data class MediumReading(val alive: Int, val dead: Int, val atMs: Long)

data class MediumChange(val fromDead: Int?, val toDead: Int, val atMs: Long)

/** 通灵人数跟踪：首次读数建立基线，之后只在死亡数变化时给出增量。 */
class MediumTracker {
    private val history = mutableListOf<MediumReading>()

    fun record(reading: MediumReading): MediumChange? {
        val previous = history.lastOrNull()
        history += reading
        if (previous == null) return MediumChange(null, reading.dead, reading.atMs)
        if (previous.dead == reading.dead) return null
        return MediumChange(previous.dead, reading.dead, reading.atMs)
    }

    fun history(): List<MediumReading> = history.toList()

    fun reset() {
        history.clear()
    }
}

/** 殡仪员：验尸拿到的尸体身份 */
data class BodyCheck(val area: String, val role: String, val atMs: Long)

class BodyCheckTracker {
    private val checks = mutableListOf<BodyCheck>()

    fun record(check: BodyCheck): Boolean {
        if (check.role.isBlank() || checks.any {
                it.role == check.role && it.area == check.area && check.atMs - it.atMs < 10_000L
            }
        ) return false
        checks += check
        return true
    }

    /** 验尸地点与时间落在死亡窗口内时，给出可复核的关联描述 */
    fun link(windows: List<DeathWindow>): List<String> = checks.mapNotNull { check ->
        windows.firstOrNull { window ->
            window.area == check.area && check.atMs in window.fromMs - 30_000L..window.toMs + 30_000L
        }?.let { window ->
            "${check.area} ${check.role} → 落在 ${window.fromMs}~${window.toMs} 死亡窗口，期间见过：${window.witnesses.joinToString("、").ifBlank { "无人" }}"
        }
    }

    fun history(): List<BodyCheck> = checks.toList()

    fun reset() {
        checks.clear()
    }
}

enum class CheckResult { RED, WHITE }

/** 侦探：查验目标得到的结果（红刀=刀过人） */
data class DetectiveCheck(val target: String, val result: CheckResult, val atMs: Long)

class DetectiveTracker {
    private val checks = mutableListOf<DetectiveCheck>()

    fun record(check: DetectiveCheck): Boolean {
        if (check.target.isBlank()) return false
        if (checks.any { it.target == check.target && it.result == check.result }) return false
        checks += check
        return true
    }

    /** 同一目标被多次查验且结果冲突时，提示复核 */
    fun conflicts(): List<String> = checks.groupBy { it.target }
        .filter { it.value.map { c -> c.result }.toSet().size > 1 }
        .map { "${it.key} 的红刀/白刀结果冲突，需要复核" }

    fun redKnives(): List<String> = checks.filter { it.result == CheckResult.RED }.map { it.target }

    fun history(): List<DetectiveCheck> = checks.toList()

    fun reset() {
        checks.clear()
    }
}
