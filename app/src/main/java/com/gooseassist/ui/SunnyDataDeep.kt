package com.gooseassist.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal enum class SunnyPeriodKind(val label: String) { WEEK("周报"), MONTH("月报"), YEAR("年报") }

internal data class SunnyReportSummary(
    val kind: SunnyPeriodKind,
    val rangeLabel: String,
    val subline: String,
    val games: Int, val settled: Int, val wins: Int, val meetings: Int,
    val totalMs: Long, val days: Int, val voteResults: Int, val voteOut: Int, val voteSafe: Int,
    val voteCells: Int = 0, val abstainVotes: Int = 0, val voteOutcomeKnown: Boolean = true,
    val longestMs: Long = 0L, val shortestMs: Long = 0L, val medianMs: Long = 0L,
    val encounters: Int, val gameIds: List<Long>, val previous: SunnyReportSummary? = null,
)

/**
 * 报告只读取已经保存的真实对局行 + 单局事实层。周报锚定最近一局所在的 ISO 周，月报/年报按自然月/年。
 * 不对任何游戏 ID 写统计映射；新对局的事实由 SunnyFacts 从本机事件自动汇总。
 */
internal object SunnyReports {
    @Composable
    fun periods(rows: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>): List<SunnyReportSummary> {
        val real = remember(rows) { realRows(rows) }
        return remember(real, facts) { buildPeriods(real, facts) }
    }

    fun periodFor(rows: List<SunnyRow>, period: Int, facts: Map<Long, SunnyGameFacts> = emptyMap()): SunnyReportSummary {
        val all = buildPeriods(realRows(rows), facts)
        return all.getOrNull(period.coerceIn(0, 2)) ?: all.first()
    }

    private fun realRows(rows: List<SunnyRow>) = rows.filter {
        !it.row.game.training && !it.row.game.sample && it.row.game.endedAt != null
    }

    private fun buildPeriods(real: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>): List<SunnyReportSummary> {
        val latest = real.map { it.row.date.toLocalDate() }.maxOrNull() ?: LocalDate.now()
        val month = YearMonth.from(latest)
        val weekStart = latest.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekEnd = weekStart.plusDays(6)
        val monthStart = month.atDay(1)
        val monthEnd = month.atEndOfMonth()
        val yearStart = LocalDate.of(latest.year, 1, 1)
        val yearEnd = LocalDate.of(latest.year, 12, 31)
        val md = DateTimeFormatter.ofPattern("M.d")
        fun summary(kind: SunnyPeriodKind, label: String, start: LocalDate, end: LocalDate, previous: SunnyReportSummary? = null): SunnyReportSummary {
            val items = real.filter { it.row.date.toLocalDate() in start..end }
            val ids = items.map { it.row.game.id }
            val votes = ids.sumOf { facts[it]?.voteResults ?: 0 }
            val out = ids.sumOf { facts[it]?.voteOut ?: 0 }
            val safe = ids.sumOf { facts[it]?.voteSafe ?: 0 }
            val durations = items.map { sunnyGameMs(it, facts) }.sorted()
            val median = when {
                durations.isEmpty() -> 0L
                durations.size % 2 == 1 -> durations[durations.size / 2]
                else -> (durations[durations.size / 2 - 1] + durations[durations.size / 2]) / 2
            }
            return SunnyReportSummary(
                kind = kind,
                rangeLabel = label,
                subline = "${items.size} 局 · ${items.count { it.row.result != null }} 场胜负已知 · $votes 次投票",
                games = items.size,
                settled = items.count { it.row.result != null },
                wins = items.count { it.row.result == true },
                meetings = items.sumOf { it.row.meetings },
                totalMs = durations.sum(),
                days = items.map { it.row.date.toLocalDate() }.distinct().size,
                voteResults = votes, voteOut = out, voteSafe = safe,
                voteCells = ids.sumOf { facts[it]?.voteCells ?: 0 },
                abstainVotes = ids.sumOf { facts[it]?.abstainVotes ?: 0 },
                voteOutcomeKnown = ids.isEmpty() || ids.all { facts[it]?.voteOutcomeKnown == true },
                longestMs = durations.lastOrNull() ?: 0L,
                shortestMs = durations.firstOrNull() ?: 0L,
                medianMs = median,
                encounters = ids.sumOf { facts[it]?.encounterNumbers?.size ?: 0 },
                gameIds = ids, previous = previous,
            )
        }
        fun previousOrNull(kind: SunnyPeriodKind, label: String, start: LocalDate, end: LocalDate): SunnyReportSummary? {
            val items = real.filter { it.row.date.toLocalDate() in start..end }
            return if (items.isEmpty()) null else summary(kind, label, start, end)
        }
        val prevWeekStart = weekStart.minusWeeks(1); val prevWeekEnd = prevWeekStart.plusDays(6)
        val prevMonth = month.minusMonths(1)
        val prevYear = latest.year - 1
        return listOf(
            summary(SunnyPeriodKind.WEEK, "${weekStart.format(md)}–${weekEnd.format(md)}", weekStart, weekEnd,
                previousOrNull(SunnyPeriodKind.WEEK, "${prevWeekStart.format(md)}–${prevWeekEnd.format(md)}", prevWeekStart, prevWeekEnd)),
            summary(SunnyPeriodKind.MONTH, "${month.year}年${month.monthValue}月", monthStart, monthEnd,
                previousOrNull(SunnyPeriodKind.MONTH, "${prevMonth.year}年${prevMonth.monthValue}月", prevMonth.atDay(1), prevMonth.atEndOfMonth())),
            summary(SunnyPeriodKind.YEAR, "${latest.year}年", yearStart, yearEnd,
                previousOrNull(SunnyPeriodKind.YEAR, "${prevYear}年", LocalDate.of(prevYear, 1, 1), LocalDate.of(prevYear, 12, 31))),
        )
    }
}

private fun sunnyGameMs(sr: SunnyRow, facts: Map<Long, SunnyGameFacts>): Long {
    val g = sr.row.game
    return facts[g.id]?.durationMs ?: ((g.endedAt ?: g.startedAt) - g.startedAt).coerceAtLeast(0L)
}

internal fun SunnyReportSummary.select(rows: List<SunnyRow>): List<SunnyRow> {
    val ids = gameIds.toSet()
    return rows.filter { it.row.game.id in ids }.sortedByDescending { it.row.date }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SunnyDataDetailScreen(kind: String, period: Int, onBack: () -> Unit, onOpenGame: (Long) -> Unit) {
    val rows = rememberSunnyRows()
    val facts = rememberSunnyFacts(rows)
    var poster by remember { mutableStateOf<SharePoster?>(null) }
    poster?.let { SharePreview(it) { poster = null } }
    val reports = SunnyReports.periods(rows, facts)
    val report = reports.getOrNull(period.coerceIn(0, 2)) ?: reports.first()
    val real = remember(rows, report.gameIds) { report.select(rows) }
    val title = when (kind) {
        "votes" -> "投票分析"
        "roles" -> "身份轨迹"
        "maps" -> "地图足迹"
        "encounters" -> "相遇记录"
        else -> report.kind.label
    }
    val subtitle = "${report.kind.label} · ${report.rangeLabel} · ${report.games} 局"

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 860.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 8.dp, bottom = 24.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CLUB ANALYTICS", fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Text("本期记录", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.background(Sunny.Card, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp))
                    }
                    Text(title, fontSize = if (wide) 44.sp else 38.sp, lineHeight = if (wide) 48.sp else 42.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.4).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 8.dp))
                    Text(subtitle, fontSize = 10.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp))

                    FactsStatus(real, facts)
                    when (kind) {
                        "votes" -> VotesDetail(real, facts, onOpenGame)
                        "roles" -> RolesDetail(real, onOpenGame)
                        "maps" -> MapsDetail(rows = real, wide = wide, onOpenGame = onOpenGame, facts = facts)
                        "encounters" -> MomentTimeline(real, facts, false, onOpenGame)
                        else -> ReportDetail(report = report, rows = real, facts = facts, onOpenGame = onOpenGame, onShare = { poster = sunnyReportPoster(report) })
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun MapsDetail(rows: List<SunnyRow>, wide: Boolean, onOpenGame: (Long) -> Unit, facts: Map<Long, SunnyGameFacts>) {
    val totals = sunnyTotals(rows)
    val byMap = remember(rows) { rows.groupBy { it.row.mapName ?: "地图" } }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeepStat(Modifier.weight(1f), rows.size.toString(), "局样本", Sunny.Card)
            DeepStat(Modifier.weight(1f), rows.mapNotNull { it.row.mapName }.distinct().size.toString(), "张地图", Sunny.Mint)
            DeepStat(Modifier.weight(1f), sunnyDurationShort(totals.totalMs), "总时长", Sunny.Apricot)
            DeepStat(Modifier.weight(1f), totals.days.toString(), "个活跃日", Sunny.Lilac)
        }
        val cards = byMap.entries.sortedByDescending { it.value.size }.map { (name, games) ->
            val total = games.sumOf { sunnyGameMs(it, facts) }
            val meetings = games.sumOf { it.row.meetings }
            name to Triple(games, total, meetings)
        }
        cards.forEachIndexed { index, (name, data) ->
            val games = data.first
            val total = data.second
            val meetings = data.third
            Column(Modifier.fillMaxWidth().padding(top = if (index == 0) 12.dp else 8.dp).shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Sunny.Bg)) { SunnyMapImage(name, Modifier.fillMaxSize()) }
                    Column(Modifier.weight(1f)) {
                        Text(name, fontSize = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                        Text("${games.size} 局 · ${sunnyDurationShort(total)} · ${meetings} 次会议", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
                    }
                    Text("×${games.size}", fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                }
                MapHeat(name, games, facts)
                games.forEach { sr ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clickable { onOpenGame(sr.row.game.id) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(22.dp).background(Sunny.Bg, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) { SunnyRoleImage(sr.row.game.myRole, Modifier.size(17.dp)) }
                        Text("${sr.row.date.format(DateTimeFormatter.ofPattern("M.d"))} · ${sr.row.roleName ?: "本局"}", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("${sr.row.rounds} 轮 · ${sr.row.meetings} 会 · ${sunnyDurationShort(sunnyGameMs(sr, facts))}", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                        GlyphIcon(LineGlyph.ARROW, tint = Sunny.Muted, modifier = Modifier.size(10.dp))
                    }
                }
            }
        }
        if (rows.isEmpty()) ChartNote("本期暂无地图记录")
    }
}

@Composable
private fun ReportDetail(report: SunnyReportSummary, rows: List<SunnyRow>, facts: Map<Long, SunnyGameFacts>, onOpenGame: (Long) -> Unit, onShare: () -> Unit) {
    val periodRows = rows
    val avgMs = if (report.games > 0) report.totalMs / report.games else 0L
    val medianMs = report.medianMs
    val longest = periodRows.maxByOrNull { sunnyGameMs(it, facts) }
    val shortest = periodRows.minByOrNull { sunnyGameMs(it, facts) }
    fun pct(part: Int, total: Int) = if (total > 0) "${Math.round(part * 100f / total)}%" else "—"
    val meetingDensity = if (report.games > 0) String.format(Locale.US, "%.1f", report.meetings.toFloat() / report.games) else "—"
    val headline = sunnyReportHeadline(report)
    val bullets = sunnyReportInsights(report)

    Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 本期一句话
        Column(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.BlueSoft).padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${report.kind.label} · ${report.rangeLabel}", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue)
                Text("${report.games} 局样本", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted)
            }
            Text(headline.first, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Black, letterSpacing = (-.8).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 8.dp))
            Text(headline.second, fontSize = 27.sp, lineHeight = 31.sp, fontWeight = FontWeight.Black, letterSpacing = (-.8).sp, color = Sunny.Blue, modifier = Modifier.padding(top = 1.dp))
            Text(headline.third, fontSize = 9.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xC8121620), modifier = Modifier.padding(top = 7.dp))
        }

        // 派生指标：不重复首页的 对局/结算/会议/记录时长
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeepStat(Modifier.weight(1f), sunnyDurationShort(avgMs), "场均时长", Sunny.Card)
            DeepStat(Modifier.weight(1f), pct(report.wins, report.settled), "已知胜率", Sunny.Lilac)
            DeepStat(Modifier.weight(1f), if (report.voteOutcomeKnown) pct(report.voteSafe, report.voteResults) else "—", "未放逐占比", Sunny.Mint)
            DeepStat(Modifier.weight(1f), report.abstainVotes.toString(), "已读弃票", Sunny.Apricot)
        }

        ChartPanel("胜负趋势") { ResultsTrend(periodRows) }
        ChartPanel("活跃日历") { ActivityCalendar(periodRows, report.kind, onOpenGame) }
        ChartPanel("生存分析") { SurvivalChart(periodRows, facts) }
        ChartPanel("技能时间轴") { MomentTimeline(periodRows, facts, true, onOpenGame) }

        // 时间结构
        Column(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(13.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("时间结构", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                    Text("time shape", fontSize = 12.sp, fontFamily = Sunny.SerifItalic, fontStyle = FontStyle.Italic, color = Sunny.Muted, modifier = Modifier.padding(start = 5.dp, bottom = 1.dp))
                }
                Text("${report.days} 个活跃日", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReportFact(Modifier.weight(1f), "最长一局", longest?.let { sunnyDurationShort(sunnyGameMs(it, facts)) } ?: "—", longest?.let { "${it.row.mapName ?: "地图"} · ${it.row.roleName ?: "本局"}" } ?: "暂无对局")
                ReportFact(Modifier.weight(1f), "最短一局", shortest?.let { sunnyDurationShort(sunnyGameMs(it, facts)) } ?: "—", shortest?.let { "${it.row.mapName ?: "地图"} · ${it.row.roleName ?: "本局"}" } ?: "暂无对局")
                ReportFact(Modifier.weight(1f), "中位时长", if (medianMs > 0) sunnyDurationShort(medianMs) else "—", "${report.games} 局样本")
            }
            Text("场均 ${sunnyDurationShort(avgMs)} · 平均每局 ${meetingDensity} 次会议", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 9.dp))
        }

        // 投票与相遇
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(12.dp)) {
                Text("投票画像", fontSize = 11.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                Text("${report.voteResults} 次结果", fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.padding(top = 7.dp))
                Text(
                    if (report.voteOutcomeKnown) "放逐 ${report.voteOut} · 安全 ${report.voteSafe} · 弃票格 ${report.abstainVotes}/${report.voteCells}"
                    else "${report.voteResults} 次结果 · 放逐与安全明细待核对",
                    fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp),
                )
            }
            Column(Modifier.weight(1f).shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(12.dp)) {
                Text("相遇画像", fontSize = 11.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                Text("${report.encounters} 个座次", fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.padding(top = 7.dp))
                Text("局内按号码去重 · 场均 ${String.format(Locale.US, "%.1f", if (report.games > 0) report.encounters.toFloat() / report.games else 0f)} 次", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // 与上一周期比较
        val prev = report.previous
        Column(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(13.dp)) {
            Text("与上一周期比较", fontSize = 13.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
            if (prev == null) {
                Text("本机上一周期没有对局记录，暂不做环比。先把这一期留下的数字读清楚。", fontSize = 9.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 6.dp))
            } else {
                Text("上一周期：${prev.rangeLabel} · ${prev.games} 局", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp))
                Row(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    CompareCell("对局", "${prev.games} → ${report.games}", Modifier.weight(1f))
                    CompareCell("总时长", "${sunnyDurationShort(prev.totalMs)} → ${sunnyDurationShort(report.totalMs)}", Modifier.weight(1f))
                    CompareCell("投票", "${prev.voteResults} → ${report.voteResults}", Modifier.weight(1f))
                    CompareCell("相遇", "${prev.encounters} → ${report.encounters}", Modifier.weight(1f))
                }
            }
        }

        // 本期对局
        Text("本期对局", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, modifier = Modifier.padding(top = 2.dp))
        if (periodRows.isEmpty()) {
            Text("这个周期没有已结束的对局", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
        } else {
            Column(Modifier.fillMaxWidth().shadow(5.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(horizontal = 11.dp, vertical = 4.dp)) {
                periodRows.forEachIndexed { index, sr ->
                    Row(Modifier.fillMaxWidth().height(42.dp).clickable { onOpenGame(sr.row.game.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(sr.row.date.format(DateTimeFormatter.ofPattern("M.d")), fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, color = Sunny.Muted, modifier = Modifier.width(34.dp))
                        Box(Modifier.size(24.dp).background(Sunny.Bg, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) { SunnyRoleImage(sr.row.game.myRole, Modifier.size(19.dp)) }
                        Text("${sr.row.mapName ?: "地图"} · ${sr.row.roleName ?: "本局"}", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${sr.row.rounds} 轮 · ${sr.row.meetings} 会 · ${sunnyDurationShort(sunnyGameMs(sr, facts))}", fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                        Text(resultLabel(sr), fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = if (sr.row.result == true) Sunny.Blue else Sunny.Muted)
                    }
                    if (index < periodRows.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(Sunny.Line))
                }
            }
        }

        // 数据观察
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("数据观察", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
            bullets.forEachIndexed { index, line -> InsightCard("观察 ${index + 1}", line, listOf(Sunny.BlueSoft, Sunny.Lilac, Sunny.Mint, Sunny.Apricot).getOrElse(index) { Sunny.BlueSoft }) }
        }

        // 分享报告
        Row(Modifier.fillMaxWidth().shadow(7.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Ink).clickable(onClick = onShare).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("把这份${report.kind.label}带走", fontSize = 12.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text("生成 1080×1440 图片，只带统计结论与日期，不带昵称", fontSize = 8.sp, color = Color.White.copy(alpha = .64f), modifier = Modifier.padding(top = 2.dp))
            }
            Row(Modifier.background(Sunny.Lemon, RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("分享图片", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                GlyphIcon(LineGlyph.ARROW, tint = Sunny.Ink, modifier = Modifier.size(11.dp))
            }
        }

        Text("周报按最近一局所在周（周一至周日）统计；月报按自然月、年报按自然年统计。", fontSize = 8.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun ReportFact(modifier: Modifier, label: String, value: String, sub: String) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Sunny.Bg).padding(horizontal = 8.dp, vertical = 7.dp)) {
        Text(label, fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
        Text(value, fontSize = 15.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp), maxLines = 1)
        Text(sub, fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CompareCell(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Sunny.Bg).padding(horizontal = 7.dp, vertical = 6.dp)) {
        Text(label, fontSize = 7.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
        Text(value, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.padding(top = 2.dp), maxLines = 1)
    }
}

@Composable
private fun DeepStat(modifier: Modifier, value: String, label: String, bg: Color) {
    Column(modifier.heightIn(min = 66.dp).shadow(6.dp, RoundedCornerShape(18.dp), clip = false).clip(RoundedCornerShape(18.dp)).background(bg).padding(horizontal = 9.dp, vertical = 8.dp)) {
        Text(value, fontSize = if (value.length >= 5) 17.sp else 21.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, letterSpacing = (-.6).sp, color = Sunny.Ink, maxLines = 1)
        Text(label, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = if (bg == Sunny.Card) Sunny.Muted else Color(0xA6121620), modifier = Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun InsightCard(title: String, body: String, bg: Color, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(bg).padding(12.dp)) {
        Text(title, fontSize = 10.5.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
        Text(body, fontSize = 9.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xD9121620), modifier = Modifier.padding(top = 4.dp))
    }
}
