package com.gooseassist.roleintel

import com.gooseassist.detect.CooldownChannel

/** Keep raw HUD updates independent from the persistent timeline. */
internal class CooldownHighlights {
    private val last = mutableMapOf<Triple<String, CooldownChannel, Int>, CooldownStatus>()
    fun reset() = last.clear()

    fun accept(reading: SkillCooldown): Boolean {
        val key = Triple(reading.label, reading.channel, reading.cycle)
        val old = last[key]
        if (reading.status == CooldownStatus.UNKNOWN || old == reading.status ||
            old == CooldownStatus.ZERO_OBSERVED ||
            old == CooldownStatus.END_ESTIMATED && reading.status != CooldownStatus.ZERO_OBSERVED) return false
        last[key] = reading.status
        return true
    }
}

internal class VentButtonMemory {
    private var inside = false
    val inVent get() = inside
    private var pendingAt: Long? = null
    private var lastSequence = -1L
    private var lastAt = -1L

    fun reset() {
        inside = false
        pendingAt = null
        lastSequence = -1L
        lastAt = -1L
    }

    fun observe(sequence: Long, at: Long, labels: List<String>): String? {
        if (sequence <= lastSequence || at <= lastAt) return null
        lastSequence = sequence
        lastAt = at
        val next = labels.mapNotNull(::caption).distinct().singleOrNull()
        if (next == null || next == inside) {
            pendingAt = null
            return null
        }
        val first = pendingAt
        if (first == null || at - first > 2500) {
            pendingAt = at
            return null
        }
        if (at - first < 100) return null
        pendingAt = null
        inside = next
        return if (inside) "地道内 · 连续读到离开地道按钮" else "地道外 · 连续读到进入地道按钮"
    }

    companion object {
        // Independent full-HUD OCR already runs for the scene. Ignore names, chat,
        // maps and meeting cards even if they contain a valid button caption.
        fun hudLabels(lines:List<com.gooseassist.capture.OcrLine>,width:Int,height:Int):List<String> =
            lines.filter { row ->
                width>0 && height>0 && (row.left+row.right)/2f/width in .79f.. .94f &&
                    (row.top+row.bottom)/2f/height in .84f.. .98f && caption(row.text)!=null
            }.map { it.text }

        fun caption(text: String): Boolean? = when (text.trim { it.isWhitespace() || it in "|。-" }) {
            "离开地道" -> true
            "进入地道", "进人地道" -> false
            else -> null
        }
    }
}

internal class WatchSightings {
    private var epoch = -1L
    private var round = -1L
    private val seen = mutableMapOf<Int,Long>()

    fun fresh(anchor: Long, view: Long, self: Int, numbers: List<Int>, at: Long = anchor): List<Int> {
        if (anchor != round || epoch != view) {
            seen.clear()
            round = anchor
            epoch = view
        }
        return numbers.distinct().filter { n ->
            if(n==self || n !in 1..15) return@filter false
            val last=seen[n]
            if(last==null || at>last) seen[n]=at
            last==null || at-last>=9000L
        }.sorted()
    }
}
