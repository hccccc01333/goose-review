package com.gooseassist.capture

import android.graphics.Bitmap

enum class ScreenKind(val label: String) {
    RESULT("结算页"),
    MEETING("会议页"),
    ASTRAL("灰色出窍画面"),
    ROLE_CARD("身份牌"),
    MATCHING("匹配等待页"),
    NORMAL("普通游戏画面"),
}

/**
 * 基于用户提供的 16 张真实截图提取的画面色彩特征：
 * 结算页偏红高饱和；会议页整体暗、低明度；出窍页去色偏灰；身份牌高对比。
 * 这是 OCR 之外的第二路快速判断，两个信号共同进状态机（重复信号会被忽略）。
 */
object ScreenClassifier {

    fun classify(bitmap: Bitmap): ScreenKind {
        val small = Bitmap.createScaledBitmap(bitmap, 32, 18, false)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        var r = 0
        var g = 0
        var b = 0
        var bright = 0
        var colorful = 0
        pixels.forEach { p ->
            val pr = (p shr 16) and 0xFF
            val pg = (p shr 8) and 0xFF
            val pb = p and 0xFF
            r += pr
            g += pg
            b += pb
            if (minOf(pr, pg, pb) > 200) bright++
            val pMax = maxOf(pr, pg, pb)
            if (pMax > 80 && (pMax - minOf(pr, pg, pb)).toFloat() / pMax > 0.5f) colorful++
        }
        val n = pixels.size.coerceAtLeast(1)
        return classifyColors(
            r.toFloat() / n,
            g.toFloat() / n,
            b.toFloat() / n,
            bright.toFloat() / n,
            colorful.toFloat() / n,
        )
    }

    /**
     * 纯 Kotlin 版本，便于单测。
     * brightFraction / colorFraction 为近白像素与高饱和彩色像素占比，仅用于
     * 区分「灰底身份牌、黑底匹配页、纯灰出窍画面」这几种均值接近的界面。
     */
    fun classifyColors(
        ar: Float,
        ag: Float,
        ab: Float,
        brightFraction: Float = 0f,
        colorFraction: Float = 0f,
    ): ScreenKind {
        val max = maxOf(ar, ag, ab)
        val min = minOf(ar, ag, ab)
        val saturation = if (max <= 0f) 0f else (max - min) / max
        val value = max / 255f

        // 结算页实测均值 RGB≈(128,76,74)，红色显著且饱和度高
        if (ar > ag * 1.35f && ar > ab * 1.3f && saturation > 0.4f && value > 0.35f) return ScreenKind.RESULT
        // 身份牌：灰底聚光灯 + 亮白文字与彩色角色，须先于出窍页判断。
        // 原图四角较暗，明度下限放宽到 0.25；纯白文字与彩色角色是区分出窍页的关键。
        if (saturation < 0.12f && value in 0.25f..0.85f &&
            brightFraction >= 0.08f && colorFraction >= 0.01f
        ) return ScreenKind.ROLE_CARD
        // 匹配成功：黑底 + 橙白大字 + 彩色纸屑，须先于会议页判断。
        // 原图里纯白只占几个百分点（大字主体是橙色），亮白门槛取 0.03 而非缩略图估的 0.08。
        if (value < 0.30f && ar > ag * 1.1f && ag > ab &&
            brightFraction >= 0.03f && colorFraction >= 0.04f
        ) return ScreenKind.MATCHING
        // 出窍/灰度画面实测饱和度≈0.08~0.10，且几乎没有亮白或彩色像素
        if (saturation < 0.12f && value in 0.3f..0.8f) return ScreenKind.ASTRAL
        // 会议页实测明度≈0.24~0.26，低明度中等饱和
        if (value < 0.34f && saturation in 0.18f..0.45f) return ScreenKind.MEETING
        return ScreenKind.NORMAL
    }
}
