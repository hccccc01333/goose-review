package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import java.text.Normalizer

/**
 * 仅从“会前明确的大横幅报告文案”检测触发证据；不从“报告”标题、阵亡卡或票数推断。
 *
 * 目前只识别“发现受害者”这类尸体报告横幅（含少量 OCR 近形变体），返回 BODY_REPORT。
 * “拉铃”等其它触发文案不在本检测器范围，返回 null（由调用方/未来证据源提供）。
 *
 * 字号门槛使用 1280 宽设计像素：真实 20:9 横幅约 292.7x61.3 设计 px，聊天消息通常高
 * 14~24 设计 px。固定要求高度 >= 48、宽度 >= 192 设计 px（不随屏高缩放），并限制在
 * 屏幕中区（高度中心 ±200 设计 px），可排除聊天区同文案误命中。
 */
object MeetingTriggerDetector {
    const val MIN_BANNER_HEIGHT_DESIGN_PX = 48f
    const val MIN_BANNER_WIDTH_DESIGN_PX = 192f
    const val CENTER_BAND_HALF_HEIGHT_DESIGN_PX = 200f
    /** Legacy fraction constants retained for source compatibility; detection uses design px. */
    const val MIN_BANNER_HEIGHT_FRACTION = .06f
    const val MIN_BANNER_WIDTH_FRACTION = .15f
    const val ROI_X1 = .08f
    const val ROI_X2 = .92f
    const val ROI_Y1 = .10f
    const val ROI_Y2 = .78f

    // 发现受害者 / 發現受害者（传统字暂经 OCR 兼容）+ 常见近形错字。
    private val victimBannerRegex = Regex("^[发發][现現观觀规視视]受[害割容][者着看]?$")

    fun detect(
        lines: List<OcrLine>,
        stateWidth: Int = 1280,
        stateHeight: Int = 800,
        frameSeq: Long? = null,
        atMs: Long? = null,
    ): TriggerEvidence? {
        if (stateWidth <= 0 || stateHeight <= 0) return null
        val match = lines.asSequence().mapNotNull { line ->
            val box = Box(line.left, line.top, line.right, line.bottom)
            if (box.width <= 0 || box.height <= 0) return@mapNotNull null
            val cx = box.centerX / stateWidth
            val cy = box.centerY
            val centerY = stateHeight / 2f
            if (box.width < MIN_BANNER_WIDTH_DESIGN_PX ||
                box.height < MIN_BANNER_HEIGHT_DESIGN_PX ||
                cx !in ROI_X1..ROI_X2 ||
                kotlin.math.abs(cy - centerY) > CENTER_BAND_HALF_HEIGHT_DESIGN_PX
            ) return@mapNotNull null
            if (!victimBannerRegex.matches(normalizeBannerText(line.text))) return@mapNotNull null
            Triple(line, box, box.width.toFloat() * box.height)
        }.maxByOrNull { it.third } ?: return null

        return TriggerEvidence(
            kind = TriggerType.BODY_REPORT,
            frameSeq = frameSeq,
            atMs = atMs,
            text = match.first.text.trim(),
            box = match.second,
        )
    }

    private fun normalizeBannerText(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .replace(Regex("\\s+"), "")
            .trim(
                '!', '！', '。', '.', ',', '，', ':', '：', ';', '；', '?', '？',
                '|', '丨', '-', '—', '~', '～', '[', ']', '【', '】',
                '(', ')', '（', '）', '「', '」', '『', '』',
            )
}
