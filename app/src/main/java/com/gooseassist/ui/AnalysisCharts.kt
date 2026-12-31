package com.gooseassist.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val clockWeekdays = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * 开局时间矩阵：一周 × 24 小时，每个圆点是一局的开始时间，颜色表示公开结果。
 * 相比空白色块网格，稀疏数据时更清晰，也不会因为只有 1 局就把所有非空格标成“最高”。
 */
@Composable
internal fun PlayClockCard(stats: CareerStats, factionByName: Map<String, String>) {
    val outcomes = remember(stats.games, factionByName) { stats.games.map { outcomeOf(it, factionByName) } }
    val grouped = remember(stats.games) {
        stats.games.withIndex().groupBy { (_, game) ->
            (game.date.dayOfWeek.value - 1) to game.date.hour
        }
    }
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    ArtCard {
        SectionTitle(
            "开局时间矩阵",
            eyebrow = "PLAY CLOCK",
            trailing = {
                stats.favoriteHour?.let { hour ->
                    ArtPill("常开局 ${"%02d".format(hour)} 点", Color(GooseArt.GOLD))
                }
            },
        )
        Canvas(Modifier.fillMaxWidth().height(196.dp)) {
            val lp = 22.dp.toPx()
            val rp = size.width - 6.dp.toPx()
            val top = 6.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            val w = rp - lp
            val rowH = (bottom - top) / 7f
            val gridColor = Color(GooseArt.LINE)
            for (d in 0..6) {
                val y = top + rowH * (d + .5f)
                drawLine(gridColor, Offset(lp, y), Offset(rp, y), 1.dp.toPx())
            }
            for (h in listOf(0, 6, 12, 18, 24)) {
                val x = lp + w * h / 24f
                drawLine(gridColor.copy(alpha = .65f), Offset(x, top), Offset(x, bottom), 1.dp.toPx())
            }
            val winColor = Color(GooseArt.TEAL)
            val lossColor = Color(GooseArt.ROSE)
            val unknownColor = Color(GooseArt.MUTED)
            grouped.forEach { (slot, items) ->
                val baseX = lp + w * ((slot.second + .5f) / 24f)
                val baseY = top + rowH * (slot.first + .5f)
                val n = items.size
                items.forEachIndexed { i, indexed ->
                    val dotColor = when (outcomes.getOrNull(indexed.index)) {
                        true -> winColor
                        false -> lossColor
                        null -> unknownColor
                    }
                    val spread = if (n > 1) (i - (n - 1) / 2f) * 7.dp.toPx() else 0f
                    val x = (baseX + spread).coerceIn(lp + 5.dp.toPx(), rp - 5.dp.toPx())
                    drawCircle(Color(GooseArt.PAPER), 6.2.dp.toPx(), Offset(x, baseY))
                    drawCircle(dotColor, 4.2.dp.toPx(), Offset(x, baseY))
                }
            }
            val paint = Paint().apply {
                isAntiAlias = true
                textSize = 9.sp.toPx()
                color = labelColor.toArgb()
            }
            paint.textAlign = Paint.Align.RIGHT
            for (d in 0..6) {
                drawContext.canvas.nativeCanvas.drawText(
                    clockWeekdays[d],
                    lp - 7.dp.toPx(),
                    top + rowH * (d + .5f) + 3.dp.toPx(),
                    paint,
                )
            }
            paint.textAlign = Paint.Align.CENTER
            for (h in listOf(6, 12, 18)) {
                drawContext.canvas.nativeCanvas.drawText(
                    "$h",
                    lp + w * h / 24f,
                    size.height - 7.dp.toPx(),
                    paint,
                )
            }
            paint.textAlign = Paint.Align.LEFT
            drawContext.canvas.nativeCanvas.drawText("0", lp, size.height - 7.dp.toPx(), paint)
            paint.textAlign = Paint.Align.RIGHT
            drawContext.canvas.nativeCanvas.drawText("24", rp, size.height - 7.dp.toPx(), paint)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            listOf(
                "胜" to Color(GooseArt.TEAL),
                "负" to Color(GooseArt.ROSE),
                "未记录" to Color(GooseArt.MUTED),
            ).forEach { (label, color) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * 角色胜率星图：无论样本多少都保留星图；样本少时用下方角色列表补足细节。
 * 未记录公开结果的局不推定为胜/负，仍列在待结算区。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoleWinScatterCard(
    stats: CareerStats,
    factionByName: Map<String, String>,
    onOpenRole: (RoleTally) -> Unit,
) {
    val rows = remember(stats.roles, stats.games, factionByName) {
        roleInsights(stats.roles, stats.games, factionByName)
    }
    val known = remember(rows) {
        rows.filter { it.known > 0 }
            .sortedWith(compareByDescending<RoleInsightRow> { it.tally.count }.thenBy { it.tally.name })
            .take(6)
    }
    val unknown = remember(rows) { rows.filter { it.known == 0 } }
    val fallbackRows = remember(rows) {
        rows.sortedWith(compareByDescending<RoleInsightRow> { it.tally.count }.thenBy { it.tally.name }).take(8)
    }
    ArtCard {
        SectionTitle(
            "角色胜率星图",
            eyebrow = "ROLE CONSTELLATION",
            trailing = { ArtPill("公开结算 ${stats.knownResults} 局", Color(GooseArt.TEAL)) },
        )
        if (rows.isEmpty()) {
            Text(
                "还没有识别到角色",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            if (known.isNotEmpty()) {
                RoleWinScatterPlot(known, onOpenRole)
                Spacer(Modifier.height(8.dp))
                RoleReportRows(known, onOpenRole)
            } else {
                RoleReportRows(fallbackRows, onOpenRole)
            }
            if (known.isNotEmpty() && unknown.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "结算未记录",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                    )
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        unknown.take(8).forEach { info ->
                            ArtPill(
                                "${info.tally.name} · ${info.tally.count} 局",
                                Color(GooseArt.factionColor(info.tally.faction)),
                            )
                        }
                        if (unknown.size > 8) {
                            ArtPill("另有 ${unknown.size - 8} 个", Color(GooseArt.MUTED))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoleReportRows(
    rows: List<RoleInsightRow>,
    onOpenRole: (RoleTally) -> Unit,
) {
    val winColor = Color(GooseArt.TEAL)
    val lossColor = Color(GooseArt.ROSE)
    val unknownColor = Color(GooseArt.MUTED)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEachIndexed { index, info ->
            val total = info.tally.count
            val losses = info.known - info.wins
            val unknown = total - info.known
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenRole(info.tally) }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                CareerIcon(info.tally.roleId, 40)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            info.tally.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "$total 局",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val maxDots = 12
                        val winDots = minOf(info.wins, maxDots)
                        val lossDots = minOf(losses, maxDots - winDots)
                        val unknownDots = minOf(unknown, maxDots - winDots - lossDots)
                        repeat(winDots) { Box(Modifier.size(7.dp).clip(CircleShape).background(winColor)) }
                        repeat(lossDots) { Box(Modifier.size(7.dp).clip(CircleShape).background(lossColor)) }
                        repeat(unknownDots) { Box(Modifier.size(7.dp).clip(CircleShape).background(unknownColor)) }
                        if (total > maxDots) {
                            Text(
                                "+${total - maxDots}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            if (info.known > 0) "胜 ${info.wins} · 负 $losses · 未记录 $unknown"
                            else "还没有读到公开结算",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (info.known > 0) {
                        Text(
                            "${info.wins * 100 / info.known}%",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "公开胜率",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            "—",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "结算未记录",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (index < rows.lastIndex) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(GooseArt.LINE)))
            }
        }
    }
}

@Composable
private fun RoleWinScatterPlot(
    rows: List<RoleInsightRow>,
    onOpenRole: (RoleTally) -> Unit,
) {
    val maxCount = remember(rows) { rows.maxOf { it.tally.count }.coerceAtLeast(1) }
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val axisColor = Color(GooseArt.LINE)
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(260.dp)) {
            val topPad = 26.dp
            val bottomPad = 64.dp
            val leftPad = 38.dp
            val rightPad = 34.dp
            val plotWidth = maxWidth - leftPad - rightPad
            val plotHeight = 260.dp - topPad - bottomPad
            Canvas(Modifier.fillMaxSize()) {
                val lp = leftPad.toPx()
                val tp = topPad.toPx()
                val w = plotWidth.toPx()
                val h = plotHeight.toPx()
                val right = lp + w
                for (i in 0..4) {
                    val y = tp + h * i / 4f
                    drawLine(axisColor, Offset(lp, y), Offset(right, y), 1.dp.toPx())
                }
                for (c in 1..maxCount) {
                    val x = lp + w * c / maxCount
                    drawLine(axisColor.copy(alpha = .55f), Offset(x, tp), Offset(x, tp + h), 1.dp.toPx())
                }
                val paint = Paint().apply {
                    isAntiAlias = true
                    textAlign = Paint.Align.RIGHT
                    textSize = 9.sp.toPx()
                    color = labelColor.toArgb()
                }
                for (i in 0..4) {
                    val pct = 100 - i * 25
                    val y = tp + h * i / 4f
                    drawContext.canvas.nativeCanvas.drawText(
                        "$pct%",
                        lp - 5.dp.toPx(),
                        y + 3.dp.toPx(),
                        paint,
                    )
                }
                paint.textAlign = Paint.Align.CENTER
                for (c in 1..maxCount) {
                    val x = lp + w * c / maxCount
                    drawContext.canvas.nativeCanvas.drawText(
                        "${c}局",
                        x,
                        size.height - 16.dp.toPx(),
                        paint,
                    )
                }
            }
            rows.forEach { info ->
                val count = info.tally.count
                val rate = info.wins.toFloat() / info.known
                val x = leftPad + plotWidth * (count.toFloat() / maxCount)
                val y = topPad + plotHeight * (1f - rate)
                val factionColor = Color(GooseArt.factionColor(info.tally.faction))
                Box(
                    modifier = Modifier
                        .offset(x = x - 23.dp, y = y - 23.dp)
                        .size(46.dp)
                        .clickable { onOpenRole(info.tally) },
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                            .background(Color(GooseArt.PAPER))
                            .border(2.dp, factionColor, CircleShape)
                            .padding(3.dp),
                    ) {
                        CareerIcon(info.tally.roleId, 40)
                    }
                }
            }
        }
    }
}
