package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import java.text.Normalizer

private val OcrLine.centerX: Float get() = (left + right) / 2f
private val OcrLine.centerY: Float get() = (top + bottom) / 2f

/**
 * Shared report-opening anchor used by the OCR parser and the pixel board reader.
 *
 * The opening block is vertically centred. Its internal spacing is stable, but the title itself
 * moves with the available design height (16:10 title centre y=163, 20:9 y=52). Therefore both
 * readers locate the actual title first and derive every other opening row from it. All numbers
 * below are 1280-wide design pixels, not fractions of the screen height.
 */
internal object MeetingOpeningLayout {
    const val REFERENCE_TITLE_CENTER_Y = 163f
    const val HOST_DY = 98f
    const val OUT_LABEL_DY = 142.5f
    const val CALLER_DY = 39.5f
    const val DEAD_CARD_DY = 182.5f
    const val NO_DEAD_DY = 219f
    const val TITLE_MIN_Y = 10f
    const val TITLE_MAX_Y = 340f
    const val TITLE_X_MIN_FRACTION = .25f
    const val TITLE_X_MAX_FRACTION = .60f

    private val REPORT_TITLE_VARIANTS = setOf("报告", "报吉", "报苦", "报吿")
    private val OUT_LABEL_VARIANTS = setOf("出局", "出局!", "出局！", "出局:", "出局：")
    private val HOST_DEAD_REGEX = Regex("本回[合台]?有([0-9OolI]{1,2})?位玩家出局")

    internal data class Anchor(
        val title: OcrLine,
        val centerX: Float,
        val centerY: Float,
    )

    /**
     * Find a report title that has supporting opening evidence below it (an 出局 label or a
     * 主持鹅/本回合有N位玩家出局 host line). A lone HUD "报告" button is not enough.
     */
    fun findTitleAnchor(lines: List<OcrLine>, designWidth: Int, designHeight: Float): Anchor? {
        if (designWidth <= 0 || designHeight <= 0f) return null
        val titleCandidates = lines.mapNotNull { line ->
            val compact = normalizeText(line.text)
            if (compact !in REPORT_TITLE_VARIANTS) return@mapNotNull null
            val cx = line.centerX
            val cy = line.centerY
            if (cx < designWidth * TITLE_X_MIN_FRACTION ||
                cx > designWidth * TITLE_X_MAX_FRACTION ||
                cy < TITLE_MIN_Y || cy > minOf(TITLE_MAX_Y, designHeight - 4f)
            ) return@mapNotNull null
            val out = findOutLabel(lines, line)
            val host = findHostLine(lines, line)
            if (out == null && host == null) return@mapNotNull null
            Triple(line, out, host)
        }
        return titleCandidates
            .sortedWith(
                compareByDescending<Triple<OcrLine, OcrLine?, OcrLine?>> { (_, out, host) ->
                    (if (out != null) 2 else 0) + (if (host != null) 2 else 0)
                }.thenByDescending { (title, _, _) ->
                    (title.right - title.left).toFloat() * (title.bottom - title.top)
                }.thenBy { (title, _, _) -> title.centerY },
            )
            .firstOrNull()
            ?.let { (title, _, _) -> Anchor(title, title.centerX, title.centerY) }
    }

    fun findOutLabel(lines: List<OcrLine>, title: OcrLine): OcrLine? = lines.firstOrNull { line ->
        if (normalizeText(line.text) !in OUT_LABEL_VARIANTS) return@firstOrNull false
        val dy = line.centerY - title.centerY
        kotlin.math.abs(line.centerX - title.centerX) <= 80f && dy in 110f..180f
    }

    fun findHostLine(lines: List<OcrLine>, title: OcrLine): OcrLine? = lines.firstOrNull { line ->
        val compact = normalizeText(line.text)
        if (!HOST_DEAD_REGEX.containsMatchIn(compact)) return@firstOrNull false
        val dy = line.centerY - title.centerY
        val dx = line.centerX - title.centerX
        dy in 60f..140f && dx in 100f..560f
    }

    fun findNoDeadLine(lines: List<OcrLine>, title: OcrLine): OcrLine? = lines.firstOrNull { line ->
        if (!normalizeText(line.text).contains("无人出局")) return@firstOrNull false
        val dy = line.centerY - title.centerY
        kotlin.math.abs(line.centerX - title.centerX) <= 250f && dy in 180f..260f
    }

    fun isReportTitle(text: String): Boolean = normalizeText(text) in REPORT_TITLE_VARIANTS

    fun parseHostDeadCount(raw: String): Int? {
        val m = HOST_DEAD_REGEX.find(normalizeText(raw)) ?: return null
        val digits = m.groupValues[1]
        if (digits.isBlank()) return null
        return repairNumber(digits)?.takeIf { it in 0..15 }
    }

    fun normalizeText(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .replace(Regex("\\s+"), "")
            .trim(
                '!', '！', '。', '.', ',', '，', ':', '：', ';', '；', '?', '？',
                '|', '丨', '-', '—', '~', '～', '[', ']', '【', '】',
                '(', ')', '（', '）', '「', '」', '『', '』',
            )

    private fun repairNumber(text: String): Int? = buildString {
        text.forEach { c ->
            append(
                when (c) {
                    'I', 'l', '|' -> '1'
                    'O', 'o' -> '0'
                    'S', 's' -> '5'
                    'B' -> '8'
                    else -> c
                },
            )
        }
    }.toIntOrNull()
}
