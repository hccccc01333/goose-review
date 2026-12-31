package com.gooseassist.detect

import kotlin.math.sqrt

data class MatchResult(val score: Double, val x: Int, val y: Int)

/**
 * 归一化互相关（NCC）模板匹配，对亮度整体变化鲁棒。
 *
 * 两级搜索控制纯 Kotlin 实现的计算量：
 * 1. 粗搜：全帧 1/4 降采样 NCC（模板过小时自动降为 1/2 或全分辨率）
 * 2. 精搜：粗搜最佳位置 ±5px 内全分辨率 NCC
 */
object TemplateMatcher {

    private const val EPS = 1e-6
    private const val REFINE_RADIUS = 5

    /** 全分辨率直接搜索的算力上限（乘积：位置数 × 模板面积），超过则两级搜索 */
    private const val DIRECT_SEARCH_LIMIT = 100_000_000L

    /** 粗搜保留的候选数，逐一精搜取最优，避免噪声把粗搜峰值带偏 */
    private const val COARSE_TOP_K = 3

    fun match(frame: GrayFrame, template: GrayFrame): MatchResult {
        if (template.width < 8 || template.height < 8) return MatchResult(0.0, 0, 0)
        if (template.width > frame.width || template.height > frame.height) return MatchResult(0.0, 0, 0)

        val maxX = frame.width - template.width
        val maxY = frame.height - template.height
        val cost = maxX.toLong() * maxY * template.width * template.height
        if (cost <= DIRECT_SEARCH_LIMIT) {
            // 小帧/小模板：直接全分辨率搜索，结果精确
            return nccSearch(frame, template, 0, 0, maxX, maxY)
        }

        var factor = 4
        var coarseFrame = downsample(frame, factor)
        var coarseTpl = downsample(template, factor)
        while ((coarseTpl.width < 4 || coarseTpl.height < 4) && factor > 1) {
            factor /= 2
            coarseFrame = downsample(frame, factor)
            coarseTpl = downsample(template, factor)
        }

        val candidates = nccTopK(
            coarseFrame,
            coarseTpl,
            COARSE_TOP_K,
            0,
            0,
            coarseFrame.width - coarseTpl.width,
            coarseFrame.height - coarseTpl.height,
        )
        var best = MatchResult(-2.0, 0, 0)
        for (candidate in candidates) {
            val cx = candidate.x * factor
            val cy = candidate.y * factor
            val minX = (cx - REFINE_RADIUS).coerceIn(0, maxX)
            val minY = (cy - REFINE_RADIUS).coerceIn(0, maxY)
            val rMaxX = (cx + REFINE_RADIUS).coerceIn(0, maxX)
            val rMaxY = (cy + REFINE_RADIUS).coerceIn(0, maxY)
            val refined = nccSearch(frame, template, minX, minY, rMaxX, rMaxY)
            if (refined.score > best.score) best = refined
        }
        return best
    }

    /** 粗搜全部位置，按得分降序取前 topK 个候选 */
    private fun nccTopK(
        frame: GrayFrame,
        tpl: GrayFrame,
        topK: Int,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
    ): List<MatchResult> {
        val n = tpl.width * tpl.height
        var tSum = 0.0
        var tSq = 0.0
        var i = 0
        while (i < tpl.pixels.size) {
            val v = tpl.pixels[i].toInt() and 0xFF
            tSum += v
            tSq += v * v
            i++
        }
        val tMean = tSum / n
        val tStd = sqrt((tSq / n - tMean * tMean).coerceAtLeast(EPS))

        val results = ArrayList<MatchResult>((maxX - minX + 1) * (maxY - minY + 1))
        var wy = minY
        while (wy <= maxY) {
            var wx = minX
            while (wx <= maxX) {
                results.add(MatchResult(nccAt(frame, tpl, wx, wy, tMean, tStd), wx, wy))
                wx++
            }
            wy++
        }
        results.sortByDescending { it.score }
        return results.take(topK)
    }

    /** 在顶点范围 minX..maxX 与 minY..maxY 内搜索最佳 NCC 位置 */
    private fun nccSearch(frame: GrayFrame, tpl: GrayFrame, minX: Int, minY: Int, maxX: Int, maxY: Int): MatchResult {
        val n = tpl.width * tpl.height
        var tSum = 0.0
        var tSq = 0.0
        var i = 0
        while (i < tpl.pixels.size) {
            val v = tpl.pixels[i].toInt() and 0xFF
            tSum += v
            tSq += v * v
            i++
        }
        val tMean = tSum / n
        val tStd = sqrt((tSq / n - tMean * tMean).coerceAtLeast(EPS))

        var best = MatchResult(-2.0, minX, minY)
        var wy = minY
        while (wy <= maxY) {
            var wx = minX
            while (wx <= maxX) {
                val score = nccAt(frame, tpl, wx, wy, tMean, tStd)
                if (score > best.score) best = MatchResult(score, wx, wy)
                wx++
            }
            wy++
        }
        return best
    }

    private fun nccAt(frame: GrayFrame, tpl: GrayFrame, wx: Int, wy: Int, tMean: Double, tStd: Double): Double {
        val tw = tpl.width
        val th = tpl.height
        val n = tw * th
        val fw = frame.width
        var sum = 0.0
        var sumSq = 0.0
        var dot = 0.0
        var ty = 0
        while (ty < th) {
            val fBase = (wy + ty) * fw + wx
            val tBase = ty * tw
            var tx = 0
            while (tx < tw) {
                val fv = frame.pixels[fBase + tx].toInt() and 0xFF
                val tv = tpl.pixels[tBase + tx].toInt() and 0xFF
                sum += fv
                sumSq += fv * fv
                dot += fv * tv
                tx++
            }
            ty++
        }
        val wMean = sum / n
        val wStd = sqrt((sumSq / n - wMean * wMean).coerceAtLeast(EPS))
        return (dot / n - tMean * wMean) / (tStd * wStd)
    }

    private fun downsample(src: GrayFrame, factor: Int): GrayFrame {
        val w = src.width / factor
        val h = src.height / factor
        if (w <= 0 || h <= 0) return GrayFrame(1, 1, byteArrayOf(src.pixels[0]))
        val out = ByteArray(w * h)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                out[y * w + x] = src.pixels[y * factor * src.width + x * factor]
                x++
            }
            y++
        }
        return GrayFrame(w, h, out)
    }
}
