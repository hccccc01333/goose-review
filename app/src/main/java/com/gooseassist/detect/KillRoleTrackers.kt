package com.gooseassist.detect

/** 目击到的一次击倒：凶手编号 + 地点 */
data class WitnessedKill(val killer: String, val area: String, val atMs: Long)

/** 复仇者：目击击倒后短时间内获得出刀能力 */
class AvengerTracker(private val windowMs: Long = 30_000L) {
    private val witnesses = mutableListOf<WitnessedKill>()

    fun recordWitness(event: WitnessedKill): Boolean {
        if (event.killer.isBlank()) return false
        if (witnesses.any { it.killer == event.killer && event.atMs - it.atMs < 15_000L }) return false
        witnesses += event
        return true
    }

    fun unlockedAt(atMs: Long): Boolean =
        witnesses.any { atMs - it.atMs in 0..windowMs }

    fun history(): List<WitnessedKill> = witnesses.toList()

    fun reset() {
        witnesses.clear()
    }
}

/** 一次出刀：目标 + 地点 */
data class GooseKill(val target: String, val area: String, val atMs: Long)

/** 正义使者：每局只能开一次枪 */
class VigilanteTracker {
    private val kills = mutableListOf<GooseKill>()

    /** @return 非空表示违规（本局已经用过），正常记录返回 null */
    fun record(kill: GooseKill): String? {
        if (kill.target.isBlank()) return null
        if (kills.isNotEmpty()) return "本局已经用过击倒，不能再用"
        kills += kill
        return null
    }

    fun used(): Boolean = kills.isNotEmpty()

    fun history(): List<GooseKill> = kills.toList()

    fun reset() {
        kills.clear()
    }
}

/** 警长：误伤鹅会一起出局，赛后身份揭示时核对 */
class SheriffTracker {
    private val kills = mutableListOf<GooseKill>()
    private val revealed = mutableMapOf<String, String>()

    fun record(kill: GooseKill): Boolean {
        if (kill.target.isBlank()) return false
        if (kills.any { it.target == kill.target && kill.atMs - it.atMs < 15_000L }) return false
        kills += kill
        return true
    }

    fun reveal(name: String, role: String) {
        if (name.isNotBlank() && role.isNotBlank()) revealed[name] = role
    }

    fun misfires(): List<String> = kills.filter { kill ->
        revealed[kill.target]?.let { it in setOf("鹅", "goose", "好人", "鹅阵营") } == true
    }.map { "误伤：${it.target} 是鹅，会一起出局" }

    fun history(): List<GooseKill> = kills.toList()

    fun reset() {
        kills.clear()
        revealed.clear()
    }
}
