package com.gooseassist.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gooseassist.meeting.*
import com.gooseassist.util.TimeFmt
import java.time.format.DateTimeFormatter

private val meetingDayFormat = DateTimeFormatter.ofPattern("MM-dd")

private data class OutcomeSeries(
    val label: String,
    val color: Long,
    val count: (MeetingOutcomeCounts) -> Int,
)

private val outcomeSeries = listOf(
    OutcomeSeries("放逐", GooseArt.ROSE) { it.exiled },
    OutcomeSeries("平票", GooseArt.TEAL) { it.tie },
    OutcomeSeries("多数弃票", GooseArt.GOLD) { it.majorityAbstain },
    OutcomeSeries("无人出局·未知", GooseArt.LAVENDER) { it.noEliminationUnknown },
    OutcomeSeries("未记录", GooseArt.MUTED) { it.unknown },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeetingCareerFilterBar(
    periodDays: Int,
    onPeriodDays: (Int) -> Unit,
    maps: List<Pair<String, String>>,
    selectedMapId: String,
    onMapId: (String) -> Unit,
    roles: List<Pair<String, String>>,
    selectedRoleId: String,
    onRoleId: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(0 to "全部", 7 to "近 7 天", 30 to "近 30 天").forEach { (days, label) ->
                FilterChip(
                    selected = periodDays == days,
                    onClick = { onPeriodDays(days) },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFFAE8DC),
                        selectedLabelColor = Color(GooseArt.GOLD),
                    ),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MeetingFilterMenu(
                title = "地图",
                selectedLabel = maps.firstOrNull { it.first == selectedMapId }?.second ?: "全部",
                options = maps,
                onSelect = onMapId,
                modifier = Modifier.weight(1f),
            )
            MeetingFilterMenu(
                title = "我的角色",
                selectedLabel = roles.firstOrNull { it.first == selectedRoleId }?.second ?: "全部",
                options = roles,
                onSelect = onRoleId,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MeetingFilterMenu(
    title: String,
    selectedLabel: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                "$title：$selectedLabel",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            DropdownMenuItem(text = { Text("全部") }, onClick = {
                open = false
                onSelect("")
            })
            options.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = {
                    open = false
                    onSelect(id)
                })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeetingCareerStatsContent(
    stats: MeetingCareerStats,
    mine: MyMeetingStats,
    meta: Map<Long, MeetingGameMeta>,
    onOpenGame: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ArtCard(accent = Color(GooseArt.GOLD)) {
            SectionTitle("会议统计", eyebrow = "MEETING STATS", trailing = {
                ArtPill("${stats.sessions} 场", Color(GooseArt.GOLD))
            })
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ArtPill("已收尾 ${stats.finalSessions}/${stats.sessions}", Color(GooseArt.TEAL))
                ArtPill("覆盖对局 ${stats.games}", Color(GooseArt.VIOLET))
                ArtPill("轮麦顺序 ${stats.orderKnown}/${stats.sessions}", Color(GooseArt.SKY))
                ArtPill("票面 ${stats.voteKnown}/${stats.sessions}", Color(GooseArt.AMBER))
                ArtPill("结果 ${stats.outcomeKnown}/${stats.sessions}", Color(GooseArt.ROSE))
            }
        }
        if (stats.sessions == 0) {
            ArtCard {
                Text(
                    "没有符合条件的会议记录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }
        if (mine.attributedSessions > 0) {
            ArtCard(accent = Color(GooseArt.LAVENDER)) {
                SectionTitle("我的会议", eyebrow = "MY MEETINGS", trailing = {
                    ArtPill("${mine.attributedSessions} 场", Color(GooseArt.LAVENDER))
                })
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (mine.caller > 0) ArtPill("发起 ${mine.caller} 次", Color(GooseArt.VIOLET))
                    if (mine.turns > 0) ArtPill("轮麦 ${mine.turns} 轮", Color(GooseArt.TEAL))
                    if (mine.managedTurns > 0) ArtPill("托管 ${mine.managedTurns} 轮", Color(GooseArt.MUTED))
                    if (mine.speakingMs > 0) {
                        ArtPill("轮麦时长 ${formatDwell(mine.speakingMs)}", Color(GooseArt.SKY))
                    }
                    if (mine.votesReceived > 0) {
                        ArtPill("被投 ${mine.votesReceived} 票 · ${mine.timesVoted} 场", Color(GooseArt.GOLD))
                    }
                    if (mine.timesExiled > 0) ArtPill("放逐 ${mine.timesExiled} 次", Color(GooseArt.ROSE))
                    if (mine.caller == 0 && mine.turns == 0 && mine.votesReceived == 0 &&
                        mine.timesExiled == 0
                    ) {
                        ArtPill("仅在座", Color(GooseArt.MUTED))
                    }
                }
            }
        }
        StatTilesGrid(
            listOf(
                "会议场次" to "${stats.sessions}",
                "有结果" to "${stats.outcomeKnown}",
                "公布票数" to "${stats.totalVotes}",
                "弃票" to "${stats.totalAbstains}",
            ),
            listOf(GooseArt.GOLD, GooseArt.ROSE, GooseArt.VIOLET, GooseArt.TEAL),
        )
        ArtCard {
            SectionTitle("结果构成", eyebrow = "OUTCOMES")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                CareerDonut(
                    slices = outcomeSeries.map { it.color to it.count(stats.outcomeCounts) },
                    modifier = Modifier.size(150.dp),
                    centerTop = "${stats.outcomeKnown}",
                    centerBottom = "有结果",
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    outcomeSeries.forEach { series ->
                        val count = series.count(stats.outcomeCounts)
                        if (count > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Box(Modifier.size(8.dp).background(Color(series.color), RoundedCornerShape(50)))
                                Text(
                                    series.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "$count 场",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Black,
                                )
                            }
                        }
                    }
                }
            }
        }
        ArtCard {
            SectionTitle("最近会议", eyebrow = "RECENT")
            stats.recent.take(8).forEach { record ->
                val gameId = record.scope.gameId
                val info = gameId?.let { meta[it] }
                val infoText = listOfNotNull(
                    info?.date?.format(meetingDayFormat),
                    info?.mapName,
                ).joinToString(" · ")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "对局 #${gameId ?: "未知"} · 第${record.scope.meetingIndex}场",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                record.outcomeLabel(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (infoText.isNotEmpty()) {
                            Text(
                                infoText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            record.voteSummaryLabel(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (gameId != null) {
                        TextButton(onClick = { onOpenGame(gameId) }) { Text("查看") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeetingCareerPlayersContent(
    profiles: List<MeetingPlayerProfile>,
    stats: MeetingCareerStats,
    records: List<MeetingSessionRecord>,
    meta: Map<Long, MeetingGameMeta>,
    modifier: Modifier = Modifier,
) {
    var expandedName by remember { mutableStateOf<String?>(null) }
    var heatMetric by remember { mutableStateOf(MeetingHeatMetric.SPEAKING_MS) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ArtCard(accent = Color(GooseArt.ROSE)) {
            SectionTitle("玩家会议画像", eyebrow = "MEETING PROFILES", trailing = {
                ArtPill("${profiles.size} 位", Color(GooseArt.ROSE))
            })
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ArtPill("会议 ${stats.sessions} 场", Color(GooseArt.GOLD))
                ArtPill("可归属玩家 ${profiles.size} 位", Color(GooseArt.TEAL))
            }
        }
        if (profiles.isEmpty()) {
            ArtCard {
                Text(
                    "没有符合条件的会议玩家。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }
        if (records.isNotEmpty()) {
            val heatmap = remember(records, profiles, heatMetric) {
                buildMeetingHeatmap(records, profiles, heatMetric)
            }
            if (heatmap.columns.isNotEmpty() && heatmap.rows.isNotEmpty()) {
                ArtCard {
                    SectionTitle("玩家 × 会议", eyebrow = "HEATMAP", trailing = {
                        ArtPill("${heatmap.columns.size} 场", Color(GooseArt.TEAL))
                    })
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            MeetingHeatMetric.SPEAKING_MS to "发言时长",
                            MeetingHeatMetric.VOTES_RECEIVED to "被投",
                            MeetingHeatMetric.EXILED to "放逐",
                        ).forEach { (metric, label) ->
                            FilterChip(
                                selected = heatMetric == metric,
                                onClick = { heatMetric = metric },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFFAE8DC),
                                    selectedLabelColor = Color(GooseArt.GOLD),
                                ),
                            )
                        }
                    }
                    MeetingHeatmapView(heatmap, heatMetric, meta)
                }
            }
        }
        profiles.take(20).forEach { profile ->
            val expanded = expandedName == profile.normalizedName
            ArtCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        profile.displayName,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${profile.meetings} 场会议 · ${profile.games} 局",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        expandedName = if (expanded) null else profile.normalizedName
                    }) {
                        Text(if (expanded) "收起" else "历史")
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (profile.turns > 0) ArtPill("轮麦 ${profile.turns} 轮", Color(GooseArt.TEAL))
                    if (profile.managedTurns > 0) ArtPill("托管 ${profile.managedTurns} 轮", Color(GooseArt.MUTED))
                    if (profile.speakingMs > 0) {
                        ArtPill("轮麦时长 ${formatDwell(profile.speakingMs)}", Color(GooseArt.SKY))
                    }
                    if (profile.votesReceived > 0) {
                        ArtPill("被投 ${profile.votesReceived} 票 · ${profile.timesVoted} 场", Color(GooseArt.GOLD))
                    }
                    if (profile.timesExiled > 0) ArtPill("放逐 ${profile.timesExiled} 次", Color(GooseArt.ROSE))
                    if (profile.timesCaller > 0) ArtPill("发起 ${profile.timesCaller} 次", Color(GooseArt.VIOLET))
                    if (profile.turns == 0 && profile.votesReceived == 0 &&
                        profile.timesExiled == 0 && profile.timesCaller == 0
                    ) {
                        ArtPill("仅在座", Color(GooseArt.MUTED))
                    }
                }
                AnimatedVisibility(
                    visible = expanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val histories = buildMeetingPlayerHistories(records, profile.normalizedName)
                        if (histories.isEmpty()) {
                            Text(
                                "没有会议历史。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            histories.forEach { history ->
                                PlayerHistoryCard(history, meta)
                            }
                        }
                    }
                }
            }
        }
        if (profiles.size > 20) {
            Text(
                "仅显示前 20 位，共 ${profiles.size} 位",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PlayerHistoryCard(history: MeetingPlayerHistory, meta: Map<Long, MeetingGameMeta>) {
    val record = history.record
    val gameId = record.scope.gameId
    val info = gameId?.let { meta[it] }
    val infoText = listOfNotNull(info?.date?.format(meetingDayFormat), info?.mapName).joinToString(" · ")
    val voteAtMs = record.vote?.evidence?.firstOrNull { it.atMs != null }?.atMs
    val lines = buildList {
        if (history.wasCaller) add(TimelineLine(record.opening?.callerEvidence?.atMs, 0, "发起会议"))
        history.turns.forEach { turn ->
            val label = if (turn.managed == true) "托管轮" else "轮麦"
            add(TimelineLine(turn.startMs, 1, "$label ${formatDwell(record.turnDurationMs(turn))}"))
        }
        if (history.votesReceived > 0) {
            add(TimelineLine(voteAtMs, 2, "被投 ${history.votesReceived} 票"))
        }
        if (history.wasExiled) add(TimelineLine(record.outcome?.evidence?.atMs, 3, "放逐"))
    }.sortedWith(compareBy<TimelineLine> { it.order }.thenBy { it.timeMs ?: Long.MAX_VALUE })
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "对局 #${gameId ?: "未知"} · 第${record.scope.meetingIndex}场",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    record.outcomeLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (infoText.isNotEmpty()) {
                Text(
                    infoText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (lines.isEmpty()) {
                Text(
                    "仅在座",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                lines.forEach { line ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            line.timeMs?.let { TimeFmt.mmss(it) } ?: "",
                            modifier = Modifier.width(42.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(line.text, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingHeatmapView(
    heatmap: MeetingHeatmap,
    metric: MeetingHeatMetric,
    meta: Map<Long, MeetingGameMeta>,
) {
    val cellWidth = 52.dp
    val labelWidth = 82.dp
    val maxValue = heatmap.rows.asSequence()
        .flatMap { it.cells.asSequence() }
        .filter { it.present }
        .maxOfOrNull { it.value } ?: 0L
    val baseColor = when (metric) {
        MeetingHeatMetric.SPEAKING_MS -> GooseArt.TEAL
        MeetingHeatMetric.VOTES_RECEIVED -> GooseArt.GOLD
        MeetingHeatMetric.EXILED -> GooseArt.ROSE
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Spacer(Modifier.width(labelWidth))
                heatmap.columns.forEach { record ->
                    Column(
                        modifier = Modifier.width(cellWidth).padding(horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val date = record.scope.gameId?.let { meta[it]?.date }?.format(meetingDayFormat)
                            ?: "#${record.scope.gameId ?: "?"}"
                        Text(
                            date,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Text(
                            "第${record.scope.meetingIndex}场",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            heatmap.rows.forEach { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        row.profile.displayName,
                        modifier = Modifier.width(labelWidth).padding(end = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    row.cells.forEach { cell ->
                        val alpha = heatCellAlpha(metric, cell.value, maxValue)
                        val cellColor by animateColorAsState(
                            targetValue = if (cell.present) Color(baseColor).copy(alpha = alpha) else Color.Transparent,
                            animationSpec = tween(220),
                            label = "heatCell",
                        )
                        val textColor by animateColorAsState(
                            targetValue = if (alpha >= .55f) Color.White else MaterialTheme.colorScheme.onSurface,
                            animationSpec = tween(220),
                            label = "heatText",
                        )
                        Box(
                            modifier = Modifier.width(cellWidth).height(28.dp).padding(1.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(cellColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (cell.present) {
                                Text(
                                    heatValueText(metric, cell.value),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = textColor,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun heatValueText(metric: MeetingHeatMetric, value: Long): String = when (metric) {
    MeetingHeatMetric.SPEAKING_MS -> "${(value + 500) / 1000}秒"
    MeetingHeatMetric.VOTES_RECEIVED -> value.toString()
    MeetingHeatMetric.EXILED -> if (value > 0L) "放逐" else "0"
}

private fun heatCellAlpha(metric: MeetingHeatMetric, value: Long, maxValue: Long): Float {
    if (value <= 0L) return .10f
    if (metric == MeetingHeatMetric.EXILED) return .90f
    val ratio = if (maxValue <= 0L) 1f else (value.toFloat() / maxValue).coerceIn(0f, 1f)
    return .28f + .62f * ratio
}

private data class TimelineLine(val timeMs: Long?, val order: Int, val text: String)
