package com.gooseassist.capture

import android.graphics.Bitmap
import kotlin.math.hypot
import kotlin.math.roundToInt

data class ColorBlob(val color: String, val x: Float, val y: Float, val size: Int)
data class GroundRing(val x: Float, val y: Float, val size: Int)
data class FastPlayerFrame(val blobs: List<ColorBlob>, val rings: List<GroundRing>)

/** 快速颜色/绿圈检测：只做低分辨率像素扫描，不跑 OCR。坐标为整屏归一化值。 */
object FastPlayerDetector {

    fun detect(bitmap: Bitmap): FastPlayerFrame {
        val targetW = 320
        val scale = targetW.toFloat() / bitmap.width
        val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val pixels = IntArray(targetW * targetH)
        small.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)

        val x0 = (targetW * 0.24f).toInt()
        val x1 = (targetW * 0.92f).toInt()
        val y0 = (targetH * 0.34f).toInt()
        val y1 = (targetH * 0.86f).toInt()
        val groups = mutableMapOf<String, MutableList<Pair<Int, Int>>>()
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val p = pixels[y * targetW + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val color = colorOf(r, g, b)
                if (color != null) groups.getOrPut(color) { mutableListOf() } += x to y
                x += 2
            }
            y += 2
        }
        val blobs = groups.entries
            .flatMap { (color, points) -> cluster(points, targetW, targetH).map { ColorBlob(color, it.x, it.y, it.size) } }
            .filter { it.size >= if (it.color == "白") 18 else 12 }
            .sortedByDescending { it.size }
            .take(8)
        val rings = (groups["绿"] ?: emptyList())
            .let { cluster(it, targetW, targetH) }
            .filter { it.size >= 8 }
            .sortedByDescending { it.size }
            .take(3)
            .map { GroundRing(it.x, it.y, it.size) }
        return FastPlayerFrame(blobs, rings)
    }

    internal fun colorOf(r: Int, g: Int, b: Int): String? {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        if (max < 70) return null
        if (min > 175 && max - min < 45) return "白"
        if (r > 150 && r > g * 1.4f && r > b * 1.3f) return "红"
        if (r > 170 && g > 80 && g < 190 && b < 100 && r > g * 1.25f) return "橙"
        if (r > 170 && g > 170 && b < 120) return "黄"
        if (g > 105 && g > r * 1.25f && g > b * 1.12f) return "绿"
        if (g > 130 && b > 130 && r < 120) return "青"
        if (b > 125 && b > r * 1.3f && b > g * 1.12f) return "蓝"
        if (r > 110 && b > 140 && r > g * 1.2f && b > g * 1.2f) return "紫"
        if (r > 170 && b > 120 && r > g * 1.3f && b > g * 1.15f) return "粉"
        return null
    }

    private data class Cluster(val x: Float, val y: Float, val size: Int)

    private fun cluster(points: List<Pair<Int, Int>>, width: Int, height: Int): List<Cluster> {
        val groups = mutableListOf<MutableList<Pair<Int, Int>>>()
        points.forEach { point ->
            val target = groups.firstOrNull { group ->
                val cx = group.sumOf { it.first }.toFloat() / group.size
                val cy = group.sumOf { it.second }.toFloat() / group.size
                hypot(cx - point.first, cy - point.second) <= 10f
            }
            if (target != null) target += point else groups += mutableListOf(point)
        }
        return groups.filter { it.size >= 4 }.map { group ->
            Cluster(
                group.sumOf { it.first }.toFloat() / group.size / width,
                group.sumOf { it.second }.toFloat() / group.size / height,
                group.size,
            )
        }
    }
}
