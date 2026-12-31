package com.gooseassist.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.gooseassist.R
import java.util.Locale

internal fun sunnyReportHeadline(report: SunnyReportSummary): Triple<String, String, String> {
    val avg = if (report.games > 0) sunnyDurationShort(report.totalMs / report.games) else "—"
    val median = if (report.medianMs > 0) sunnyDurationShort(report.medianMs) else "—"
    val month = report.rangeLabel.substringAfter("年", report.rangeLabel).removeSuffix("月")
    val year = report.rangeLabel.removeSuffix("年")
    return when (report.kind) {
        SunnyPeriodKind.WEEK -> Triple(
            "这一周，",
            if (report.games == 1) "1 局，${sunnyDurationShort(report.totalMs)}。" else "${report.games} 局样本。",
            if (report.games > 0) "${report.rangeLabel} · ${report.meetings} 次会议 · ${report.voteResults} 次投票结果" else "${report.rangeLabel} · 本机没有已结束的对局",
        )
        SunnyPeriodKind.MONTH -> Triple(
            "${month}月，",
            "${report.games} 局，${report.settled} 场胜负已知。",
            "${report.wins} 胜 ${report.settled - report.wins} 负 · 场均 $avg · 中位 $median · ${report.voteResults} 次投票结果",
        )
        SunnyPeriodKind.YEAR -> Triple(
            "${year}，",
            "${report.games} 局样本。",
            "胜负已知 ${report.settled} 次 · ${report.wins} 胜 · ${report.meetings} 次会议 · ${sunnyDurationShort(report.totalMs)}",
        )
    }
}

internal fun sunnyReportInsights(report: SunnyReportSummary): List<String> {
    if (report.games == 0) return listOf(
        "${report.kind.label}范围 ${report.rangeLabel} 内没有已结束的对局，暂不生成趋势结论。",
        "只统计本机已保存的真实对局；周报按最近一局所在周，月报/年报按自然月、自然年。",
    )
    fun pct(a: Int, b: Int) = if (b > 0) "${Math.round(a * 100f / b)}%" else "—"
    val out = mutableListOf<String>()
    out += "${report.games} 局共 ${sunnyDurationShort(report.totalMs)}：场均 ${sunnyDurationShort(report.totalMs / report.games)}，中位 ${sunnyDurationShort(report.medianMs)}；最长 ${sunnyDurationShort(report.longestMs)}，最短 ${sunnyDurationShort(report.shortestMs)}。"
    out += "胜负已知 ${report.settled}/${report.games}，其中 ${report.wins} 胜、${report.settled-report.wins} 负。胜率 ${pct(report.wins,report.settled)}，未确认的对局不计入胜负。"
    out += if (report.voteResults == 0) "这个周期还没有公开投票记录。" else buildString {
        append("${report.voteResults} 次投票结果：")
        if (report.voteOutcomeKnown) append("放逐 ${report.voteOut} 次、安全 ${report.voteSafe} 次")
        else append("放逐 / 安全明细待核对")
        if (report.voteCells > 0 && report.voteOutcomeKnown) append("；已读弃票 ${report.abstainVotes}/${report.voteCells}（${pct(report.abstainVotes, report.voteCells)}）")
        append("。")
    }
    out += if (report.encounters > 0) "相遇 ${report.encounters} 个座次${report.previous?.let { "；上一周期 ${it.encounters} 个座次" } ?: ""}。" else "这个周期还没有记录到相遇号码。"
    report.previous?.let { p ->
        out += "与上一周期相比：对局 ${p.games}→${report.games}，总时长 ${sunnyDurationShort(p.totalMs)}→${sunnyDurationShort(report.totalMs)}，投票 ${p.voteResults}→${report.voteResults}，相遇 ${p.encounters}→${report.encounters}。"
    } ?: run {
        out += "本机上一周期没有对局记录，暂不做环比。"
    }
    return out
}

internal fun sunnyReportPoster(report: SunnyReportSummary): SharePoster = SunnyReportPoster(report)

/** 1080×1440 的数据报告分享卡，纯 Canvas 绘制；不依赖页面状态。 */
internal class SunnyReportPoster(private val report: SunnyReportSummary) : SharePoster {
    override val name: String get() = "${report.kind.label}分享图"

    override fun render(context: Context): Bitmap {
        val w = 1080
        val h = 1440
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = w / 430f
        fun x(v: Float) = v * s
        fun y(v: Float) = v * s
        val sans = Typeface.create("sans-serif", Typeface.BOLD)
        val sansBlack = runCatching { Typeface.create("sans-serif-black", Typeface.NORMAL) }.getOrDefault(sans)
        val serifCn = Typeface.create("serif", Typeface.NORMAL)
        val instrument = Typeface.create("serif", Typeface.ITALIC)
        val grotesk = sans
        fun tp(sizeCss: Float, tf: Typeface, color: Long, alpha: Int = 255) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizeCss * s
            typeface = tf
            this.color = color.toInt()
            this.alpha = alpha
        }
        fun text(text: String, xCss: Float, yCss: Float, paint: Paint, align: Paint.Align = Paint.Align.LEFT) {
            paint.textAlign = align
            c.drawText(text, x(xCss), y(yCss), paint)
        }
        fun rr(left: Float, top: Float, right: Float, bottom: Float, radius: Float, paint: Paint) {
            c.drawRoundRect(RectF(x(left), y(top), x(right), y(bottom)), x(radius), x(radius), paint)
        }
        fun fill(color: Long) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toInt() }

        // background: warm paper with a cobalt bloom
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fill(0xFFF1F4FB))
        c.drawCircle(x(414f), y(18f), x(142f), fill(0xFFDCE5FF))
        c.drawCircle(x(383f), y(54f), x(34f), fill(0xFFFFE27E))
        c.drawCircle(x(30f), y(580f), x(108f), fill(0xFFC5F2DF))

        // brand row
        c.drawCircle(x(28f), y(28f), x(5.5f), fill(0xFF315BFF))
        text("GOOSE CLUB", 40f, 32f, tp(9.5f, grotesk, 0xFF121620.toLong()))
        text("DATA REPORT · LOCAL", 408f, 32f, tp(7.5f, sans, 0xFF121620.toLong(), 150), Paint.Align.RIGHT)

        val kindColor = when (report.kind) {
            SunnyPeriodKind.WEEK -> 0xFF315BFF.toLong()
            SunnyPeriodKind.MONTH -> 0xFFB06600.toLong()
            else -> 0xFF176B52.toLong()
        }
        text("${report.kind.label} · ${report.rangeLabel}", 22f, 56f, tp(9f, sans, kindColor))
        val head = sunnyReportHeadline(report)
        text(head.first, 22f, 104f, tp(40f, sansBlack, 0xFF121620.toLong()))
        text(head.second, 22f, 148f, tp(34f, serifCn, 0xFF315BFF.toLong()))
        drawWrapped(c, head.third, 22f, 170f, 385f, tp(9f, sans, 0xFF121620.toLong(), 190), s, 13f, 2, sans)

        // three derived metrics
        val avgMs = if (report.games > 0) report.totalMs / report.games else 0L
        fun pct(a: Int, b: Int) = if (b > 0) "${Math.round(a * 100f / b)}%" else "—"
        val metricY = 196f
        val metricTitles = listOf("场均时长", "投票安全率", "弃票率")
        val metricValues = listOf(
            if (avgMs > 0) sunnyDurationShort(avgMs) else "—",
            if (report.voteOutcomeKnown) pct(report.voteSafe, report.voteResults) else "—",
            pct(report.abstainVotes, report.voteCells),
        )
        metricTitles.indices.forEach { i ->
            val left = 22f + i * 130f
            rr(left, metricY, left + 122f, metricY + 64f, 15f, fill(0xFFFFFFFF))
            text(metricValues[i], left + 10f, metricY + 34f, tp(21f, grotesk, 0xFF121620.toLong()))
            text(metricTitles[i], left + 10f, metricY + 52f, tp(8f, sans, 0xFF7A8398.toLong()))
        }

        // insight card
        val cardTop = 276f
        rr(22f, cardTop, 408f, 492f, 22f, fill(0xFFFFFFFF))
        text("本期读到的几件事", 36f, cardTop + 25f, tp(15f, sansBlack, 0xFF121620.toLong()))
        text("what the data says", 384f, cardTop + 25f, tp(13f, instrument, 0xFF7A8398.toLong(), 210), Paint.Align.RIGHT)
        val bullets = sunnyReportInsights(report).take(4)
        var by = cardTop + 47f
        bullets.forEachIndexed { i, line ->
            val dotColor = listOf(0xFF315BFF, 0xFFFF7D6B, 0xFF1D9A78, 0xFFB06600)[i % 4].toLong()
            c.drawCircle(x(40f), y(by - 3f), x(2.8f), fill(dotColor))
            val next = drawWrapped(c, line, 48f, by, 344f, tp(9.2f, sans, 0xFF121620.toLong(), 228), s, 13.2f, 2, sans)
            by = next + 5.5f
        }

        // bottom dark band
        c.drawRect(x(22f), y(505f), x(408f), y(562f), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF121620.toInt()
        })
        rr(22f, 505f, 408f, 562f, 20f, fill(0xFF121620))
        text("GOOSE ASSIST", 38f, 528f, tp(8f, grotesk, 0xFFFFFFFF.toLong(), 215))
        text("${report.kind.label} · ${report.rangeLabel}", 38f, 548f, tp(19f, sansBlack, 0xFFFFFFFF.toLong()))
        val sticker = when (report.kind) { SunnyPeriodKind.WEEK -> "W"; SunnyPeriodKind.MONTH -> "M"; else -> "Y" }
        c.drawCircle(x(374f), y(533f), x(20f), fill(0xFFFFE27E))
        text(sticker, 374f, 541f, tp(21f, grotesk, 0xFF121620.toLong()), Paint.Align.CENTER)

        // tiny footer
        text("本图只基于本机已保存的 ${report.games} 局记录 · 不含昵称", 22f, 569f, tp(6.5f, sans, 0xFF7A8398.toLong(), 190))
        return bmp
    }

    private fun drawWrapped(
        canvas: Canvas, text: String, xCss: Float, yCss: Float, maxWidthCss: Float, paint: Paint,
        scale: Float, lineHeightCss: Float, maxLines: Int, typeface: Typeface,
    ): Float {
        val maxWidth = maxWidthCss * scale
        var line = ""
        var y = yCss
        var lines = 0
        fun flush() {
            if (line.isNotEmpty() && lines < maxLines) {
                canvas.drawText(line, xCss * scale, y * scale, paint)
                y += lineHeightCss
                lines += 1
            }
        }
        for (ch in text) {
            val next = line + ch
            if (paint.measureText(next) > maxWidth && line.isNotEmpty()) {
                flush(); line = ""
            }
            line += ch
        }
        flush()
        return y
    }
}
