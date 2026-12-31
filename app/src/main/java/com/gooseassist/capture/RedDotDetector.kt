package com.gooseassist.capture

import android.graphics.Bitmap
import kotlin.math.hypot

/** 本地即时红点检测：不等 VLM 网络返回，扫描展开地图时直接从像素找红点 */
object RedDotDetector {

    /** 地图上的红点：0~1000 归一化坐标 */
    data class Dot(val x: Float, val y: Float)

    fun isRed(r: Int, g: Int, b: Int): Boolean =
        r > 165 && g < 130 && b < 130 && r > g * 1.45f && r > b * 1.45f

    /** 相邻红色像素聚成一团；孤立的 1 像素噪声直接丢掉 */
    fun cluster(points: List<Pair<Int, Int>>, radius: Int = 18): List<Pair<Float, Float>> {
        val groups = mutableListOf<MutableList<Pair<Int, Int>>>()
        points.sortedBy { it.first }.forEach { point ->
            val target = groups.firstOrNull { group ->
                val cx = group.sumOf { it.first }.toFloat() / group.size
                val cy = group.sumOf { it.second }.toFloat() / group.size
                hypot(cx - point.first, cy - point.second) <= radius
            }
            if (target != null) target += point else groups += mutableListOf(point)
        }
        return groups.filter { it.size >= 2 }.map { group ->
            group.sumOf { it.first }.toFloat() / group.size to
                group.sumOf { it.second }.toFloat() / group.size
        }
    }

    fun detect(bitmap: Bitmap): List<Dot> {
        val w = bitmap.width
        val h = bitmap.height
        // 避开右上角红色关闭按钮与边缘 UI
        val x0 = (w * 0.12f).toInt()
        val x1 = (w * 0.88f).toInt()
        val y0 = (h * 0.12f).toInt()
        val y1 = (h * 0.85f).toInt()
        val pixels = mutableListOf<Pair<Int, Int>>()
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = bitmap.getPixel(x, y)
                if (isRed((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)) pixels += x to y
                x += 2
            }
            y += 2
        }
        return cluster(pixels).map { (cx, cy) -> Dot(cx / w * 1000f, cy / h * 1000f) }
    }
}
