package com.gooseassist.detect

import com.gooseassist.data.MotherGooseMap
import kotlin.math.abs

/** 大地图打开判定：中央地图区房间词（允许 OCR 错字）+ 关闭按钮，连续两帧确认。 */
class MapOpenDetector {

    private var streak = 0
    private var clearFrames = 0
    /** Block player recognition on the FIRST suspect map frame; resume after two clear frames. */
    var isObscured: Boolean = false
        private set

    fun update(lines: List<String>, visualHint: Boolean = false): Boolean {
        val roomHits = (com.gooseassist.data.GameAreas.ALL + MotherGooseMap.rooms.map { it.name }).distinct()
            .count { room -> lines.any { similar(it.trim(), room) } }
        val hasClose = lines.any { "关闭" in it }
        val open = (hasClose && roomHits >= 2) || roomHits >= 4 || (visualHint && roomHits >= 3)
        streak = if (open) streak + 1 else 0
        if (open) { isObscured = true; clearFrames = 0 }
        else { clearFrames++; if (clearFrames >= 2) isObscured = false }
        return streak >= 2
    }

    fun reset() {
        streak = 0
        clearFrames = 0
        isObscured = false
    }

    private fun similar(text: String, room: String): Boolean {
        if (room in text) return true
        if (abs(text.length - room.length) > 2 || text.length < 3) return false
        val threshold = if (maxOf(room.length, text.length) >= 4) 2 else 1
        return editDistance(text, room) <= threshold
    }

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost,
                )
            }
            previous = current
        }
        return previous[b.length]
    }
}
