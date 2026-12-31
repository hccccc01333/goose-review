package com.gooseassist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun resultLabel(sr: SunnyRow) = when (sr.row.result) {
    true -> "胜"
    false -> "负"
    null -> "胜负未知"
}

@Composable
internal fun ChartNote(text: String, color: Color = Sunny.Muted) {
    Text(text, fontSize = 11.sp, lineHeight = 16.sp, color = color, fontWeight = FontWeight.Medium)
}

@Composable
internal fun FactsStatus(rows: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>) {
    val missing = rows.count { facts[it.row.game.id]?.unavailable == true }
    when {
        rows.any { it.row.game.id !in facts } -> ChartNote("正在读取本机对局记录…")
        missing > 0 -> ChartNote("${missing} 局事件未能读取，图表只显示可用记录")
    }
}

@Composable
internal fun ChartPanel(title: String, modifier: Modifier = Modifier, body: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().shadow(6.dp, shape).clip(shape).background(Sunny.Card).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 14.sp, color = Sunny.Ink, fontWeight = FontWeight.Black)
        body()
    }
}

internal fun winCurve(results: List<Boolean?>): List<Float?> {
    var wins = 0
    var known = 0
    return results.map {
        if (it != null) {
            known++
            if (it) wins++
        }
        if (known == 0) null else wins.toFloat() / known
    }
}

@Composable
internal fun ResultsTrend(rows: List<SunnyRow>) {
    val results = remember(rows) { rows.sortedBy { it.row.date }.map { it.row.result } }
    val curve = remember(results) { winCurve(results) }
    val wins = results.count { it == true }
    val losses = results.count { it == false }
    val unknown = rows.size - wins - losses
    val rate = curve.lastOrNull()?.let { "${Math.round(it * 100)}%" } ?: "—"
    val label = "累计胜率 $rate · $wins 胜 $losses 负 · $unknown 局未知"
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        ChartNote(label, Sunny.Ink)
        if (results.isEmpty()) return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.height(86.dp), verticalArrangement = Arrangement.SpaceBetween) {
                ChartNote("100%")
                ChartNote("50%")
                ChartNote("0%")
            }
            Canvas(Modifier.weight(1f).height(86.dp).padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                .semantics { contentDescription = label }) {
                for (i in 0..2) {
                    val y = size.height * i / 2
                    drawLine(Sunny.Line, Offset(0f,y), Offset(size.width,y), 1.dp.toPx())
                }
                val step = size.width / results.size
                var last: Offset? = null
                curve.forEachIndexed { i, rateAtGame ->
                    if (rateAtGame != null) {
                        val here = Offset((i+.5f)*step, size.height*(1-rateAtGame))
                        last?.let { drawLine(Sunny.Blue, it, here, 2.dp.toPx()) }
                        if (results[i] != null && (results.size <= 45 || last == null))
                            drawCircle(Sunny.Blue, 3.dp.toPx(), here)
                        last = here
                    }
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(7.dp).padding(start = 38.dp,end = 4.dp)) {
            val step = size.width / results.size
            results.forEachIndexed { i, win ->
                val color = when(win) { true -> Sunny.Blue; false -> Sunny.Coral; null -> Sunny.Muted.copy(.4f) }
                drawLine(color, Offset(i*step,center.y), Offset((i+1)*step-minOf(2.dp.toPx(),step*.15f),center.y), size.height)
            }
        }
        ChartNote("从早到晚   蓝色胜 · 珊瑚色负 · 灰色未知，未知不计胜率")
    }
}

@Composable
private fun Meter(value: Int, max: Int, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.height(8.dp).clip(CircleShape).background(Sunny.Bg)) {
        if (max > 0) Box(Modifier.fillMaxWidth((value.toFloat()/max).coerceIn(0f,1f)).fillMaxHeight().background(color))
    }
}

@Composable
internal fun RolesDetail(rows: List<SunnyRow>, open: (Long) -> Unit) {
    val groups = remember(rows) { rows.groupBy { it.row.game.myRole }.entries.sortedByDescending { it.value.size } }
    val factions = remember(rows) { rows.groupingBy { sunnyRoleFaction(it.row.game.myRole) }.eachCount() }
    val colors = listOf(Sunny.Blue, Sunny.Coral, Sunny.Lemon, Sunny.Muted)
    val slices = listOf("goose", "duck", "neutral", null)
    ChartPanel("阵营分布", Modifier.padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.size(108.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(9.dp)) {
                    var angle = -90f
                    slices.forEachIndexed { i, key ->
                        val sweep = 360f * (factions[key] ?: 0) / rows.size.coerceAtLeast(1)
                        if (sweep > 0) drawArc(colors[i], angle, sweep, false, style = Stroke(15.dp.toPx()))
                        angle += sweep
                    }
                }
                Text("${rows.size} 局", color = Sunny.Ink, fontWeight = FontWeight.Bold)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                slices.forEachIndexed { i, key ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(9.dp).background(colors[i], CircleShape))
                        ChartNote((key?.let { sunnyFactionName(it) } ?: "未知") + "   ${factions[key] ?: 0} 局", Sunny.Ink)
                    }
                }
            }
        }
    }
    ChartPanel("角色出场排行", Modifier.padding(top = 10.dp)) {
        ChartNote("点角色展开本期对局 · 胜率按已知胜负计算")
        var selected by remember(rows) { mutableIntStateOf(-1) }
        groups.forEachIndexed { index, (role, games) ->
            val known = games.count { it.row.result != null }
            val rate = if (known == 0) "—" else "${Math.round(100f * games.count { it.row.result == true } / known)}%"
            Row(Modifier.fillMaxWidth().clickable { selected = if (selected == index) -1 else index }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SunnyRoleImage(role, Modifier.size(32.dp))
                Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChartNote("${games.first().row.roleName ?: "身份未知"} · ${games.size} 局", Sunny.Ink)
                    Meter(games.size, groups.first().value.size, Sunny.Blue, Modifier.fillMaxWidth())
                }
                ChartNote("胜率 $rate\n已知 $known 局")
            }
            if (selected == index) GameLinks(games, open)
        }
    }
}

@Composable
private fun GameLinks(games: List<SunnyRow>, open: (Long) -> Unit) {
    games.forEach { sr ->
        Row(Modifier.fillMaxWidth().clickable { open(sr.row.game.id) }.padding(vertical = 9.dp)) {
            ChartNote("${sunnyDateLabel(sr)} · 第 ${sr.row.game.id} 局 · ${sr.row.roleName ?: "身份未知"} · ${resultLabel(sr)}  ›", Sunny.Blue)
        }
    }
}

@Composable
internal fun BallotGrid(votes: List<SunnyBallot>, open: (Long) -> Unit) {
    if (votes.isEmpty()) ChartNote("本期暂无投票记录")
    votes.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { vote ->
                ChartPanel("第 ${vote.gameId} 局 · 第 ${vote.round} 轮", Modifier.weight(1f).clickable { open(vote.gameId) }) {
                    ChartNote(vote.outcome, Sunny.Ink)
                    val counts = vote.counts.entries.sortedByDescending { it.value }.map { "${it.key}号" to it.value } +
                        listOfNotNull(vote.abstain?.let { "弃票" to it })
                    if (counts.isEmpty()) ChartNote("票数未读到")
                    counts.forEach { (label, n) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            ChartNote(label)
                            Meter(n, vote.total, if (label=="弃票") Sunny.Apricot else Sunny.Blue, Modifier.weight(1f))
                            ChartNote("$n", Sunny.Ink)
                        }
                    }
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
internal fun VotesDetail(rows: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>, open: (Long) -> Unit) {
    val votes = rows.flatMap { facts[it.row.game.id]?.ballots.orEmpty().asReversed() }
    var limit by remember(rows) { mutableIntStateOf(12) }
    ChartNote("按会议倒序 · 柱长为已读票数占比，缺失票数不补零")
    BallotGrid(votes.take(limit), open)
    if (votes.size > limit) More { limit += 12 }
}

@Composable
private fun More(onClick: () -> Unit) {
    Text("查看更多 ↓", color = Sunny.Blue, fontSize = 12.sp, modifier = Modifier.clickable(onClick = onClick).padding(12.dp))
}

@Composable
internal fun MomentTimeline(rows: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>, skills: Boolean, open: (Long) -> Unit) {
    val groups = remember(rows, facts, skills) {
        rows.mapNotNull { sr ->
            val item = facts[sr.row.game.id] ?: return@mapNotNull null
            val moments = if (skills) item.skills else item.encounters
            if (moments.isEmpty()) null else sr to moments
        }
    }
    if (groups.isEmpty()) ChartNote(if (skills) "暂无技能证据" else "暂无带座号的相遇记录")
    else ChartNote(if (skills) "按轮内时间排列 · 包含技能读数和回忆画面，点按查看原局" else "按轮内时间排列 · 同一号码可能多次出现，点按查看原局")
    var limit by remember(rows) { mutableIntStateOf(6) }
    groups.take(limit).forEach { (sr, moments) ->
        val id = sr.row.game.id
        var expanded by remember(id) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp))
            .background(if (skills) Sunny.Bg else Sunny.Card).clickable { open(id) }.padding(11.dp)) {
            ChartNote("第 $id 局 · ${sr.row.roleName ?: "身份未知"} · ${moments.size} 条  ›", Sunny.Ink)
            moments.take(if (expanded) moments.size else 4).forEach { moment ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.width(10.dp).height(32.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(2.dp).fillMaxHeight().background(Sunny.Sky))
                        Box(Modifier.size(8.dp).background(if (skills) Sunny.Blue else Sunny.Coral, CircleShape))
                    }
                    ChartNote("第${moment.round}轮  ${sunnyDurationShort(moment.offset)}")
                    ChartNote(moment.label, Sunny.Ink)
                }
            }
            if (moments.size > 4 && !expanded) More { expanded = true }
        }
    }
    if (groups.size > limit) More { limit += 6 }
}

internal fun deathBuckets(ms: List<Long>): List<Int> {
    val bins = MutableList(6) { 0 }
    ms.filter { it >= 0 }.forEach { bins[(it / 120000L).coerceAtMost(5).toInt()]++ }
    return bins
}

@Composable
internal fun SurvivalChart(rows: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>) {
    val deaths = rows.mapNotNull { sr -> facts[sr.row.game.id]?.death?.let { it to it.time - sr.row.game.startedAt } }
    if (deaths.isEmpty()) {
        ChartNote("暂无已确认的本人出局时间。提前退出或缺少结算不会被算作死亡。")
        return
    }
    val bins = deathBuckets(deaths.map { it.second })
    ChartNote("已确认出局 ${deaths.size} 局 · 首轮 ${deaths.count { it.first.round == 1 }} 局 · 平均 ${sunnyDurationShort(deaths.map { it.second }.average().toLong())}", Sunny.Ink)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        bins.forEachIndexed { i, n ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                ChartNote("$n")
                Box(Modifier.fillMaxWidth(.65f).height((68f*n/bins.max().coerceAtLeast(1)).dp).background(if (i==0) Sunny.Coral else Sunny.Blue, RoundedCornerShape(5.dp)))
                ChartNote(if (i==5) "10+" else "${i*2}–${i*2+2}")
            }
        }
    }
    ChartNote("开局至确认出局时间（分钟，含会议）· 其余 ${rows.size-deaths.size} 局无确认时间")
}

@Composable
internal fun ActivityCalendar(rows: List<SunnyRow>, kind: SunnyPeriodKind, open: (Long) -> Unit) {
    val days = remember(rows) { rows.groupBy { it.row.date.toLocalDate() } }
    val latest = days.keys.maxOrNull() ?: return ChartNote("暂无对局")
    val first = when(kind) {
        SunnyPeriodKind.WEEK -> latest.minusDays(latest.dayOfWeek.value-1L)
        SunnyPeriodKind.MONTH -> latest.withDayOfMonth(1)
        SunnyPeriodKind.YEAR -> latest.withDayOfYear(1)
    }
    val end = when(kind) {
        SunnyPeriodKind.WEEK -> first.plusDays(7)
        SunnyPeriodKind.MONTH -> first.plusMonths(1)
        SunnyPeriodKind.YEAR -> first.plusYears(1)
    }
    var selected by remember(latest, kind) { mutableStateOf(latest) }
    val peak = days.values.maxOf { it.size }
    val gridStart = first.minusDays(first.dayOfWeek.value-1L)
    val singleWeek = kind == SunnyPeriodKind.WEEK
    val weeks = if (singleWeek) 7 else ((end.toEpochDay()-gridStart.toEpochDay()+6)/7).toInt()
    val scroll = rememberScrollState()
    LaunchedEffect(first, scroll.maxValue) { if (scroll.maxValue != Int.MAX_VALUE) scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(weeks) { week ->
            val start = if (singleWeek) first.plusDays(week.toLong()) else gridStart.plusWeeks(week.toLong())
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(if (singleWeek) 1 else 7) { index ->
                    val day = start.plusDays(index.toLong())
                    val count = days[day]?.size ?: 0
                    val size = if (kind == SunnyPeriodKind.YEAR) 22.dp else 32.dp
                    if (day < first || day >= end) Spacer(Modifier.size(size))
                    else {
                        val shade = if (count == 0) Sunny.Bg else Sunny.Blue.copy(alpha = .22f + .78f*count/peak)
                        Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(shade)
                            .then(if (day == selected) Modifier.border(2.dp, Sunny.Ink, RoundedCornerShape(6.dp)) else Modifier)
                            .semantics { contentDescription = "$day，$count 局" }.clickable { selected = day },
                            contentAlignment = Alignment.Center) {
                            Text("${day.dayOfMonth}", fontSize = 10.sp, color = if (count*2>=peak) Color.White else Sunny.Ink)
                        }
                    }
                }
            }
        }
    }
    val games = days[selected].orEmpty()
    ChartNote((if (singleWeek) "周一至周日" else "每列一周 · 周一至周日") + " · 颜色越深场次越多（最多 $peak 局）")
    ChartNote("$selected   ${games.size} 局 · ${sunnyDurationCn(sunnyTotals(games).totalMs)}", Sunny.Ink)
    GameLinks(games, open)
}
