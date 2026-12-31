package com.gooseassist.detect

import kotlin.math.hypot

/** 一对持续同行的匿名红点：一方消失后，另一方是重点怀疑对象 */
data class CompanionAlert(
    val goneId: String,
    val partnerId: String,
    val area: String,
)

/**
 * 同行/结伴分析：扫描中距离很近的两个红点视为结伴，连续两次出现的组合才确认。
 * 只做关系推断，不指认身份。
 */
class CompanionTracker(private val closeDistance: Float = 90f) {

    private data class PairKey(val first: String, val second: String) {
        companion object {
            fun of(a: String, b: String): PairKey =
                if (a <= b) PairKey(a, b) else PairKey(b, a)
        }
    }

    private val pairStreak = mutableMapOf<PairKey, Int>()
    private val confirmed = mutableSetOf<PairKey>()
    private val lastPartners = mutableMapOf<String, Set<String>>()
    private val lastAreas = mutableMapOf<String, String>()

    fun update(dots: List<MapDot>): List<CompanionAlert> {
        val ids = dots.map { it.id }.toSet()
        // 上一次的同行者本次不见了 → 报警，指向留下来的人
        val alerts = lastPartners.flatMap { (id, partners) ->
            if (id in ids) return@flatMap emptyList()
            partners.filter { it in ids }.map { partner ->
                CompanionAlert(id, partner, lastAreas[id] ?: "未知区域")
            }
        }

        val current = mutableSetOf<PairKey>()
        for (i in dots.indices) {
            for (j in i + 1 until dots.size) {
                val a = dots[i]
                val b = dots[j]
                if (hypot(a.x - b.x, a.y - b.y) <= closeDistance) {
                    current += PairKey.of(a.id, b.id)
                }
            }
        }
        (pairStreak.keys - current).forEach { pairStreak.remove(it) }
        current.forEach { pair ->
            val streak = (pairStreak[pair] ?: 0) + 1
            pairStreak[pair] = streak
            if (streak >= 2) confirmed += pair
        }

        lastPartners.clear()
        lastAreas.clear()
        confirmed.forEach { pair ->
            if (pair.first in ids) {
                lastPartners[pair.first] = lastPartners.getOrPut(pair.first) { emptySet() } + pair.second
                lastAreas[pair.first] = dots.firstOrNull { it.id == pair.first }?.area ?: "未知区域"
            }
            if (pair.second in ids) {
                lastPartners[pair.second] = lastPartners.getOrPut(pair.second) { emptySet() } + pair.first
                lastAreas[pair.second] = dots.firstOrNull { it.id == pair.second }?.area ?: "未知区域"
            }
        }
        return alerts
    }

    fun pairs(): List<Pair<String, String>> = confirmed.map { it.first to it.second }

    fun reset() {
        pairStreak.clear()
        confirmed.clear()
        lastPartners.clear()
        lastAreas.clear()
    }
}
