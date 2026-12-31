package com.gooseassist.perception

import com.gooseassist.roleintel.MediumFraction
import kotlin.math.abs
import kotlin.math.ceil

/** White strokes on the two photographed result strips. Other fractions go through normal OCR. */
internal object MediumFractionGlyphs {
    fun read(pixels: IntArray, width: Int, height: Int): MediumFraction? {
        if (width < 12 || height < 8 || pixels.size != width * height) return null
        // The existing portrait-relative box includes the bright bottom edge of the card.
        val textHeight = (height * .83).toInt()
        val luminance = IntArray(width * textHeight) { index ->
            val rgb = pixels[index]
            (299 * (rgb ushr 16 and 255) + 587 * (rgb ushr 8 and 255) + 114 * (rgb and 255)) / 1000
        }
        val low = readAtThreshold(luminance, width, textHeight, 165) ?: return null
        return low.takeIf { it == readAtThreshold(luminance, width, textHeight, 170) }
    }

    private fun readAtThreshold(luma: IntArray, width: Int, height: Int, threshold: Int): MediumFraction? {
        fun bright(x: Int, y: Int) = luma[y * width + x] > threshold
        val columns = runs(width) { x -> (0 until height).any { y -> bright(x, y) } }
        if (columns.size != 4 || columns.first().first == 0 || columns.last().last == width - 1) return null
        val glyphs = columns.map { xs ->
            val rows = runs(height) { y -> xs.any { x -> bright(x, y) } }
            val ys = rows.singleOrNull() ?: return null
            if (ys.first == 0 || ys.last == height - 1 || ys.last - ys.first + 1 < 6) return null
            Glyph(xs, ys, ::bright)
        }
        val tallest = glyphs.maxOf { it.height }
        val commonRows = glyphs.minOf { it.rows.last } - glyphs.maxOf { it.rows.first } + 1
        if (commonRows < tallest * .72) return null
        if (!glyphs[1].isNarrow(slash = true) || !glyphs[2].isNarrow(slash = false) || !glyphs[3].isWide(zero = false)) return null
        return when {
            glyphs[0].isNarrow(slash = false) -> MediumFraction(1, 13)
            glyphs[0].isWide(zero = true) -> MediumFraction(0, 13)
            else -> null
        }
    }

    private class Glyph(val columns: IntRange, val rows: IntRange, val bright: (Int, Int) -> Boolean) {
        val height = rows.last - rows.first + 1
        val width = columns.last - columns.first + 1
        val aspect = width.toDouble() / height

        fun isNarrow(slash: Boolean): Boolean {
            if (aspect !in (if (slash) .22.. .55 else .065.. .30)) return false
            fun centerX(ys: IntRange): Double = ys.flatMap { y -> columns.filter { x -> bright(x, y) } }.average()
            val band = height / 3
            val slant = (centerX(rows.first until rows.first + band) - centerX(rows.last - band + 1..rows.last)) / height
            return if (slash) slant in .13.. .36 else abs(slant) <= .08
        }

        fun isWide(zero: Boolean): Boolean {
            if (aspect !in .45.. .80) return false
            // The center column crosses both caps of 0 and all three horizontal strokes of 3.
            val bars = runs(height) { y -> bright(columns.first + width / 2, rows.first + y) }
            val centers = if (zero) listOf(.12, .88) else listOf(.12, .50, .88)
            if (bars.size != centers.size || bars.indices.any { i ->
                    val center = (bars[i].first + bars[i].last + 1) / (2.0 * height)
                    abs(center - centers[i]) > .14
                }) return false
            // In the gaps a 0 has two side strokes. A 3 has only the right stroke.
            val edge = ceil(width * .4).toInt()
            return bars.zipWithNext().all { (a, b) ->
                val y = rows.first + (a.last + b.first) / 2
                (columns.first until columns.first + edge).any { bright(it, y) } == zero &&
                    (columns.last - edge + 1..columns.last).any { bright(it, y) }
            }
        }
    }

    private inline fun runs(size: Int, occupied: (Int) -> Boolean): List<IntRange> = buildList {
        var start = -1
        for (i in 0..size) {
            if (i < size && occupied(i)) {
                if (start < 0) start = i
            } else if (start >= 0) {
                add(start until i)
                start = -1
            }
        }
    }
}
