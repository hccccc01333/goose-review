package com.gooseassist.ui

import android.graphics.Paint
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.meeting.MeetingSessionRecord
import com.gooseassist.meeting.Turn
import com.gooseassist.meeting.turnDurationMs
import com.gooseassist.util.TimeFmt

/**
 * 单场会议的轮麦泳道图：纵轴是座位，横轴是会议内相对时间。
 * 每段发言对应一条色块；托管轮和本人发言使用独立颜色。
 */
@Composable
internal fun MeetingSwimlaneChart(
    record: MeetingSessionRecord,
    turns: List<Turn>,
    modifier: Modifier = Modifier,
) {
    val seats = swimlaneSeats(record, turns)
    if (seats.isEmpty() || turns.isEmpty()) return
    val rangeMs = swimlaneRangeMs(record, turns)
    val selfSeat = record.opening?.selfSeat
    val rowHeight = 22.dp
    val labelWidth = 78.dp
    var revealed by remember(record.scope) { mutableStateOf(false) }
    LaunchedEffect(record.scope) { revealed = true }
    val reveal by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "swimlaneReveal",
    )

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.width(labelWidth)) {
                seats.forEach { seat ->
                    val name = record.observedSeatNames[seat]?.trim().orEmpty()
                    Box(
                        modifier = Modifier.height(rowHeight).fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            if (name.isEmpty()) "${seat}号" else "${seat}号 ${name.take(4)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height((rowHeight.value * seats.size).dp),
            ) {
                val rowHeightPx = size.height / seats.size
                val gridColor = Color(GooseArt.MUTED).copy(alpha = .20f)
                for (i in 1..3) {
                    val x = size.width * i / 4f
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                }
                seats.forEachIndexed { index, seat ->
                    val top = index * rowHeightPx
                    drawLine(
                        Color(GooseArt.MUTED).copy(alpha = .12f),
                        Offset(0f, top + rowHeightPx),
                        Offset(size.width, top + rowHeightPx),
                        strokeWidth = 1.dp.toPx(),
                    )
                    turns.filter { it.seat == seat }.forEach { turn ->
                        val duration = record.turnDurationMs(turn)
                        val startX = (turn.startMs.toFloat() / rangeMs * size.width).coerceIn(0f, size.width)
                        val endX = ((turn.startMs + duration).toFloat() / rangeMs * size.width)
                            .coerceIn(startX, size.width)
                        val barWidth = (endX - startX).coerceAtLeast(0f) * reveal
                        if (barWidth <= 0f) return@forEach
                        val barHeight = rowHeightPx * .58f
                        val color = when {
                            seat == selfSeat -> Color(GooseArt.GOLD)
                            turn.managed == true -> Color(GooseArt.MUTED).copy(alpha = .72f)
                            else -> seatColor(seat)
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(startX, top + rowHeightPx * .21f),
                            size = Size(barWidth, barHeight),
                            cornerRadius = CornerRadius(4.dp.toPx()),
                        )
                        if (barWidth >= 30.dp.toPx()) {
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                this.color = Color(GooseArt.INK).toArgb()
                                textSize = 9.sp.toPx()
                                textAlign = Paint.Align.CENTER
                                isFakeBoldText = true
                            }
                            drawContext.canvas.nativeCanvas.drawText(
                                "${duration / 1000}秒",
                                startX + barWidth / 2f,
                                top + rowHeightPx * .5f + 3.dp.toPx(),
                                paint,
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(labelWidth))
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("00:00", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(TimeFmt.mmss(rangeMs / 2), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(TimeFmt.mmss(rangeMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selfSeat != null && turns.any { it.seat == selfSeat }) {
                SwimlaneLegend(Color(GooseArt.GOLD), "我的发言")
            }
            if (turns.any { it.managed == true }) {
                SwimlaneLegend(Color(GooseArt.MUTED).copy(alpha = .72f), "托管轮")
            }
            SwimlaneLegend(Color(GooseArt.TEAL), "轮麦")
        }
    }
}

@Composable
private fun SwimlaneLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun swimlaneSeats(record: MeetingSessionRecord, turns: List<Turn>): List<Int> {
    val seatCount = record.opening?.seatCount?.takeIf { it in 1..15 }
    return buildSet {
        if(seatCount!=null)addAll(1..seatCount)
        record.expectedOrder.orEmpty().filterTo(this) {it in 1..15}
        record.observedSeatNames.keys.forEach { if (it in 1..15) add(it) }
        turns.forEach { if (it.seat in 1..15) add(it.seat) }
        record.vote?.seatVotes?.keys?.forEach { if (it in 1..15) add(it) }
        record.currentDeadSeats.forEach { if (it.seat in 1..15) add(it.seat) }
    }.sorted()
}

private fun swimlaneRangeMs(record: MeetingSessionRecord, turns: List<Turn>): Long {
    val maxEnd = turns.maxOf { it.startMs + record.turnDurationMs(it) }
    return maxOf(maxEnd, record.lastAtMs ?: 0L, 1L)
}
