package com.gooseassist.meeting

import java.text.Normalizer
import kotlin.math.abs

/**
 * Seat-anchored nickname evidence for meeting UI. It complements the strict exact-only
 * [MeetingNameResolver]: repeated observations and known plate/self names can correct a
 * stylized OCR misread only when one candidate clearly dominates for that seat and its name is
 * unique across seats. Unclear conflicts are left untouched or unresolved.
 */
class SeatNameEvidence {
    data class Candidate(val raw: String, val normalized: String, val weight: Float, val count: Int, val source: String)

    private data class Acc(var weight: Float = 0f, var count: Int = 0, var display: String = "", var bestSource: String = "", var bestWeight: Float = 0f)
    private val bySeat = mutableMapOf<Int, MutableMap<String, Acc>>()

    @Synchronized
    fun observe(seat: Int, rawName: String?, weight: Float = 0.7f, source: String = "seat_card") {
        if (seat !in 1..15 || rawName == null) return
        val raw = cleanSeatDisplayName(rawName) ?: return
        val normalized = normalizeSeatName(raw) ?: return
        val w = weight.coerceIn(0.1f, 2f)
        val acc = bySeat.getOrPut(seat) { linkedMapOf() }.getOrPut(normalized) { Acc() }
        acc.weight += w
        acc.count += 1
        if (acc.display.isBlank() || w > acc.bestWeight || (w == acc.bestWeight && raw.length > acc.display.length)) {
            acc.display = raw
            acc.bestWeight = w
            acc.bestSource = source
        }
    }

    @Synchronized
    fun observeMap(names: Map<Int, String>, weight: Float = 0.7f, source: String = "seat_card") {
        names.forEach { (seat, raw) -> observe(seat, raw, weight, source) }
    }

    @Synchronized
    fun candidates(seat: Int): List<Candidate> = bySeat[seat].orEmpty().map { (norm, acc) ->
        Candidate(acc.display, norm, acc.weight, acc.count, acc.bestSource)
    }.sortedByDescending { it.weight }

    /**
     * Apply only clear, seat-local evidence. Existing names stay when evidence ties or is weak.
     * Missing seats are filled only with a repeat-supported candidate or a high-weight known/self
     * source, and only when the candidate name is unique across all seats.
     */
    @Synchronized
    fun resolveSeatNames(current: Map<Int, String>, fillMissing: Boolean = false): Map<Int, String> {
        val canonical = linkedMapOf<Int, Candidate>()
        for (seat in 1..15) {
            val list = candidates(seat)
            val top = list.firstOrNull() ?: continue
            val second = list.getOrNull(1)
            val clear = (top.count >= 2 || top.weight >= 1.5f) &&
                (second == null || top.weight >= second.weight * 1.5f + 0.35f)
            if (clear) canonical[seat] = top
        }
        val normSeats = canonical.values.groupingBy { it.normalized }.eachCount()
        val valid = canonical.filterValues { normSeats[it.normalized] == 1 }
        val out = linkedMapOf<Int, String>()
        current.toSortedMap().forEach { (seat, raw) ->
            if (seat !in 1..15) return@forEach
            val target = valid[seat]
            if (target == null) {
                out[seat] = raw
                return@forEach
            }
            val rawNorm = normalizeSeatName(raw)
            if (rawNorm == target.normalized) {
                out[seat] = target.raw
                return@forEach
            }
            val rawWeight = bySeat[seat]?.get(rawNorm)?.weight ?: 0f
            val distance = rawNorm?.let { editDistance(it, target.normalized) } ?: Int.MAX_VALUE
            val allowed = allowedDistance(target.normalized)
            if (distance <= allowed && target.weight >= rawWeight * 1.5f + 0.5f &&
                (target.count >= 2 || target.weight >= 2f)) {
                out[seat] = target.raw
            } else {
                out[seat] = raw
            }
        }
        if (fillMissing) {
            valid.forEach { (seat, target) ->
                if (seat !in out && target.count >= 2 && target.weight >= 1.6f) out[seat] = target.raw
            }
        }
        return out.toSortedMap()
    }

    @Synchronized
    fun reset() {
        bySeat.clear()
    }

    private fun allowedDistance(normalized: String): Int = when {
        normalized.length >= 6 -> 2
        normalized.length >= 3 -> 1
        else -> 0
    }

    private fun cleanSeatDisplayName(raw: String): String? {
        val cleaned = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
            .replace(Regex("^[\\s@#|]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.length !in 1..28) return null
        if (cleaned.lowercase() in setOf("null", "已离开", "逃跑", "玩家", "主持鹅", "输入聊天消息", "总任务进度")) return null
        return cleaned
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
