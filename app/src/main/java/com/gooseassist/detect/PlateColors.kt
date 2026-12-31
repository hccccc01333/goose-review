package com.gooseassist.detect

/** 名牌圆点的颜色归类。纯 Kotlin，便于单测 */
object PlateColors {

    fun nameOf(r: Int, g: Int, b: Int): String? {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        if (max < 60 || (max - min).toFloat() / max < 0.20f) return null
        val delta = (max - min).coerceAtLeast(1)
        val hue = when (max) {
            r -> (g - b).toFloat() / delta
            g -> (b - r).toFloat() / delta + 2f
            else -> (r - g).toFloat() / delta + 4f
        } * 60f
        val h = ((hue % 360f) + 360f) % 360f
        return when {
            h < 15f || h >= 345f -> "红"
            h < 45f -> "橙"
            h < 70f -> "黄"
            h < 160f -> "绿"
            h < 200f -> "青"
            h < 250f -> "蓝"
            h < 290f -> "紫"
            else -> "粉"
        }
    }
}
