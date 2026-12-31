package com.gooseassist.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gooseassist.meeting.*
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext


/**
 * 单局分析里的结构化会议复盘。数据来自本地 `files/meeting_sessions/game_<id>/meeting_<n>.json`，
 * 旧局可从起止时间吻合的画面日志恢复，未观测值显示为未知。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeetingReviewSection(gameId: Long, modifier: Modifier = Modifier, startedAt:Long=0,endedAt:Long?=null,names:Map<Int,String> = emptyMap(),speech:List<GameEvent> = emptyList()) {
    val context = LocalContext.current
    val records by produceState<List<MeetingSessionRecord>?>(initialValue = null, gameId,startedAt,endedAt) {
        value = withContext(Dispatchers.IO) {
            MeetingHistory.load(context.filesDir,gameId,startedAt,endedAt)
        }
    }
    val sessions = remember(records,names) { records?.map {it.copy(observedSeatNames=it.observedSeatNames+names)} }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArtCard(accent = Color(GooseArt.LAVENDER)) {
            SectionTitle("会议复盘", eyebrow = "MEETING REVIEW", trailing = {
                if (!sessions.isNullOrEmpty()) ArtPill("${sessions.size} 场", Color(GooseArt.LAVENDER))
            })
            when {
                sessions == null -> Text(
                    "正在读取自动会议记录…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                sessions.isEmpty() -> Text(
                    "这局还没有自动会议记录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> {
                    val stats = remember(sessions) { meetingReviewStats(sessions) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ArtPill("轮麦顺序 ${stats.orderKnown}/${stats.sessions}", Color(GooseArt.TEAL))
                        ArtPill("票面 ${stats.voteKnown}/${stats.sessions}", Color(GooseArt.GOLD))
                        ArtPill("结果 ${stats.outcomeKnown}/${stats.sessions}", Color(GooseArt.ROSE))
                    }
                }
            }
        }
        if (!sessions.isNullOrEmpty()) {
            sessions.forEachIndexed { index, record ->
                MeetingSessionCard(record, index, index == sessions.lastIndex,speech.filter {it.round==record.scope.meetingIndex},names)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeetingSessionCard(record: MeetingSessionRecord, index: Int, defaultExpanded: Boolean,speech:List<GameEvent>,names:Map<Int,String>) {
    var expanded by remember(record.scope.meetingIndex, index) { mutableStateOf(defaultExpanded) }
    val accent = Color(GooseArt.LAVENDER)
    ArtCard(accent = accent) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ArtPill("第${record.scope.meetingIndex}场", accent, filled = true)
            Text(
                record.outcomeLabel(),
                modifier = Modifier.weight(1f),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) {
                Text(if (expanded) "收起" else "展开")
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ArtPill(record.callerLabel(), Color(GooseArt.SKY))
            ArtPill(
                record.triggerLabel(),
                if (record.trigger == TriggerType.UNKNOWN) Color(GooseArt.MUTED) else Color(GooseArt.AMBER),
            )
            ArtPill(record.newDeadLabel(), Color(GooseArt.ROSE))
            if (record.expectedOrder != null) {
                ArtPill("轮麦顺序已确认", Color(GooseArt.TEAL))
            } else if (record.allTurns().isNotEmpty()) {
                ArtPill("轮麦顺序未确认", Color(GooseArt.MUTED))
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MeetingSpeechPanel(speech,names)
                MeetingTurnsBlock(record)
                MeetingVoteBlock(record)
                MeetingAnnotationBlock(record)
            }
        }
    }
}

@Composable
private fun MeetingTurnsBlock(record: MeetingSessionRecord) {
    val turns = record.allTurns()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("轮麦发言", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        if (turns.isEmpty()) {
            Text(
                "没有记录到轮麦发言。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            MeetingSwimlaneChart(record, turns)
            RecordedTurns(record,record.observedSeatNames)
        }
        val order = record.expectedOrder
        if (order != null && order.isNotEmpty()) {
            Text(
                "预期顺序：${order.joinToString(" → ") { "${it}号" }}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (record.currentDeadSeats.isNotEmpty() || record.currentDeadCoverage != Coverage.UNKNOWN) {
            Text(
                "${record.cumulativeDeadLabel()}（${coverageLabel(record.currentDeadCoverage)}）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MeetingVoteBlock(record: MeetingSessionRecord) {
    val vote = record.vote
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("公布票数", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            vote?.let {
                ArtPill("票面 ${coverageLabel(it.coverage)}", Color(GooseArt.GOLD))
                it.abstainCount?.let { count -> ArtPill("弃票 $count", Color(GooseArt.MUTED)) }
            }
        }
        if (vote == null) {
            Text(
                "没有读到公布阶段的票数。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val rows = record.voteRows()
            if (rows.isEmpty()) {
                Text(
                    if (vote.abstainCount != null) "只读到弃票数，没有读到各座位票数。" else "没有读到各座位票数。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                CareerRanking(
                    rows = rows.map { (seat, count) -> RankRow("${seat}号", count.toString(), "票") },
                    colors = rows.indices.map { sequenceColor(it) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeetingAnnotationBlock(record: MeetingSessionRecord) {
    if (record.effectiveAnnotations.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "卡片角色标注（本人标注，非身份）",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            record.effectiveAnnotations.toSortedMap().forEach { (seat, label) ->
                ArtPill("${seat}号 $label", Color(GooseArt.VIOLET))
            }
        }
    }
}

@Composable
private fun MeetingBarRow(
    label: String,
    value: Float,
    max: Float,
    valueText: String,
    color: Color,
    labelWidth: Dp,
    valueWidth: Dp,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            modifier = Modifier.width(labelWidth),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(GooseArt.MUTED).copy(alpha = .16f)),
        ) {
            val fraction = if (max <= 0f) 0f else (value / max).coerceIn(0f, 1f)
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Brush.horizontalGradient(listOf(color.copy(alpha = .65f), color))),
                )
            }
        }
        Text(
            valueText,
            modifier = Modifier.width(valueWidth),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun sequenceColor(index: Int): Long = listOf(
    GooseArt.TEAL, GooseArt.GOLD, GooseArt.VIOLET,
    GooseArt.ROSE, GooseArt.SKY, GooseArt.MINT,
)[index % 6]

@Composable
internal fun RecordedTurns(record:MeetingSessionRecord,names:Map<Int,String>) {
    val turns=record.allTurns()
    if(turns.isEmpty())return
    Column(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(if(record.source==MeetingHistory.REPLAY)"轮麦记录 · 从历史画面恢复" else "轮麦记录 · 画面提示",
            style=MaterialTheme.typography.titleSmall)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact=maxWidth<330.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale>1.25f
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                turns.forEach {turn->
                    val status=when {
                        turn.managed==true->"托管"
                        turn.speaking==true->"发言中"
                        else->"轮到发言"
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Text(TimeFmt.mmss(turn.startMs),style=MaterialTheme.typography.labelMedium)
                        SeatDot(turn.seat,30)
                        Column(Modifier.weight(1f)) {
                            Text(names[turn.seat] ?: "${turn.seat}号玩家",style=MaterialTheme.typography.bodyMedium)
                            if(compact)Text(status,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                        }
                        if(!compact)Text(status,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        Text("时间从本次会议开始计算。画面提示不能确认实际说话时长。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
