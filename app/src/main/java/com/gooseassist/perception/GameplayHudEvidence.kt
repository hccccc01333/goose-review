package com.gooseassist.perception

import com.gooseassist.capture.OcrLine

/** A current role HUD plus the duty caption can establish play when the scene classifier calls a map LOADING. */
object GameplayHudEvidence {
    fun matches(lines: List<OcrLine>, width: Int, height: Int, roleName: String?): Boolean {
        if (width <= 0 || height <= 0 || roleName.isNullOrBlank()) return false
        fun inSlot(line: OcrLine, xRange: ClosedFloatingPointRange<Float>, yRange: ClosedFloatingPointRange<Float>): Boolean =
            (line.left + line.right) / 2f / width in xRange && (line.top + line.bottom) / 2f / height in yRange
        val role = lines.any { it.text.trim() == roleName && inSlot(it, .28f.. .38f, .08f.. .17f) }
        val duty = lines.any { ("职责" in it.text || "职贵" in it.text) &&
            inSlot(it, .05f.. .28f, .07f.. .17f) }
        return role && duty
    }
}

/** A positive HUD read is a short lease, never a permanent override of the scene model. */
data class GameplayHudProof(val gameId: Long, val anchor: Long, val roleId: String?, val sourceAt: Long) {
    fun accepts(game: Long?, roundAnchor: Long, role: String?, at: Long): Boolean =
        gameId == game && anchor == roundAnchor && roleId == role && at >= anchor && at-sourceAt in 0..1200
}
