package com.gooseassist.capture

import android.graphics.Bitmap
import com.gooseassist.detect.PlateColors

/** 从名牌数字周围的彩色圆点取平均色，归类为「紫色/绿色/…」 */
object PlateColor {

    fun sample(bitmap: Bitmap, line: OcrLine): String? {
        val w = (line.right - line.left).coerceAtLeast(1)
        val h = (line.bottom - line.top).coerceAtLeast(1)
        // 数字在圆点中心，向外扩一点才能取到圆点底色而不是数字本身
        val left = (line.left - w * 0.6f).toInt().coerceIn(0, bitmap.width - 1)
        val right = (line.right + w * 0.6f).toInt().coerceIn(left, bitmap.width - 1)
        val top = (line.top - h * 0.6f).toInt().coerceIn(0, bitmap.height - 1)
        val bottom = (line.bottom + h * 0.6f).toInt().coerceIn(top, bitmap.height - 1)
        val step = maxOf(1, minOf(w, h) / 6)

        var r = 0
        var g = 0
        var b = 0
        var count = 0
        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                val p = bitmap.getPixel(x, y)
                val pr = (p shr 16) and 0xFF
                val pg = (p shr 8) and 0xFF
                val pb = p and 0xFF
                val max = maxOf(pr, pg, pb)
                if (max > 80 && (max - minOf(pr, pg, pb)).toFloat() / max > 0.25f) {
                    r += pr
                    g += pg
                    b += pb
                    count++
                }
                x += step
            }
            y += step
        }
        if (count == 0) return null
        return PlateColors.nameOf(r / count, g / count, b / count)
    }

    /** 名牌编号小区间取色：白色圆点饱和度低，需要单独识别。 */
    fun sampleRegion(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int): String? {
        val l = left.coerceIn(0, bitmap.width - 1)
        val t = top.coerceIn(0, bitmap.height - 1)
        val r = right.coerceIn(l + 1, bitmap.width)
        val b = bottom.coerceIn(t + 1, bitmap.height)
        val step = maxOf(1, minOf(r - l, b - t) / 8)
        var total = 0
        var bright = 0
        var sr = 0
        var sg = 0
        var sb = 0
        var saturated = 0
        var y = t
        while (y < b) {
            var x = l
            while (x < r) {
                val p = bitmap.getPixel(x, y)
                val pr = (p shr 16) and 0xFF
                val pg = (p shr 8) and 0xFF
                val pb = p and 0xFF
                val max = maxOf(pr, pg, pb)
                val min = minOf(pr, pg, pb)
                total++
                if (min > 170) bright++
                if (max > 80 && (max - min).toFloat() / max > 0.25f) {
                    sr += pr
                    sg += pg
                    sb += pb
                    saturated++
                }
                x += step
            }
            y += step
        }
        if (total == 0) return null
        if (bright.toFloat() / total > 0.08f) return "白"
        if (saturated == 0) return null
        return PlateColors.nameOf(sr / saturated, sg / saturated, sb / saturated)
    }
}
