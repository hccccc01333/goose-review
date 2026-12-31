package com.gooseassist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.GameMaps
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

@Composable
internal fun AdaptivePair(modifier:Modifier=Modifier,first:@Composable ColumnScope.()->Unit,second:@Composable ColumnScope.()->Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if(maxWidth>=660.dp) Row(horizontalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp),content=first)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp),content=second)
        } else Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {first();second()}
    }
}

private fun buckets(stats:CareerStats):Pair<List<Int>,List<String>> {
    val days=stats.days
    if(days.isEmpty())return emptyList<Int>() to emptyList()
    if(days.size<=12) return days.map {it.second} to days.map {"${it.first.monthValue}/${it.first.dayOfMonth}"}
    val size=max(7,(days.size+7)/8)
    val chunks=days.chunked(size)
    val values=chunks.map {chunk->chunk.sumOf {it.second}}
    val labels=chunks.map {chunk->"${chunk.first().first.monthValue}/${chunk.first().first.dayOfMonth}"}
    return values to labels
}

@Composable
private fun PeriodSelector(period:Int,onChange:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp),
        verticalAlignment=Alignment.CenterVertically) {
        listOf(7 to "近 7 天",30 to "近 30 天",0 to "全部手账").forEach {(value,label)->
            FilterChip(selected=period==value,onClick={onChange(value)},label={Text(label)},
                colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Color(GooseArt.GOLD).copy(alpha=.16f),selectedLabelColor=Color(GooseArt.GOLD)))
        }
    }
}

@Composable
private fun OutcomeStrip(games:List<ReportGame>,factionByName:Map<String,String>,modifier:Modifier=Modifier,dark:Boolean=false) {
    if(games.isEmpty())return
    val recent=games.sortedBy {it.date}.takeLast(18)
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            recent.forEach {g->
                val won=outcomeOf(g,factionByName)
                val color=when(won) {true->Color(GooseArt.TEAL);false->Color(GooseArt.ROSE);null->Color(GooseArt.MUTED).copy(alpha=.45f)}
                Box(Modifier.weight(1f).height(26.dp).clip(RoundedCornerShape(7.dp)).background(color))
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            listOf("胜" to GooseArt.TEAL,"负" to GooseArt.ROSE,"未记录" to GooseArt.MUTED).forEach {(label,color)->
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(color).copy(alpha=.75f)))
                    Text(label,style=MaterialTheme.typography.labelSmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun FactionLegend(factions:Map<String,Int>) {
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        listOf("goose" to "鹅阵营","duck" to "鸭阵营","neutral" to "中立").forEach {(key,label)->
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(Color(GooseArt.factionColor(key))))
                Text("$label ${factions[key] ?: 0}",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun MapFootprintCard(stats:CareerStats, factionByName:Map<String,String>) {
    val insights = remember(stats.games, factionByName) {
        mapInsights(stats, factionByName).filter { it.games > 0 }
    }
    ArtCard {
        SectionTitle("地图足迹",eyebrow="MAP FOOTPRINT",trailing={ArtPill("${stats.uniqueMaps}/7 张地图",Color(GooseArt.TEAL))})
        if(insights.isEmpty())Text("对局尚未识别到地图",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            CareerRanking(
                rows = insights.map { map ->
                    RankRow(
                        label = map.name,
                        value = map.games.toString(),
                        unit = "局",
                        note = "公开胜率 " + if (map.known > 0) "${map.wins * 100 / map.known}%" else "—",
                    )
                },
                colors = listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.VIOLET,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT,GooseArt.AMBER),
            )
            val missing=GameMaps.all.size - insights.size
            if(missing>0)Text("另有 $missing 张地图未探索",
                style=MaterialTheme.typography.labelMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WinCard(stats:CareerStats,factionByName:Map<String,String>) {
    ArtCard(dark=true,accent=Color(GooseArt.GOLD)) {
        SectionTitle("胜负手账",eyebrow="WINS & LOSSES",trailing={ArtPill("记录 ${stats.knownResults} 局",Color(GooseArt.GOLD))})
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            CareerDonut(listOf(GooseArt.TEAL to stats.wins,GooseArt.ROSE to stats.losses,0xFF5A4D7E to stats.unknownResults),
                Modifier.size(142.dp),stats.winRateText,"胜率")
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                listOf("胜局" to stats.wins,"负局" to stats.losses,"未记录" to stats.unknownResults).forEachIndexed {i,(label,value)->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(Color(listOf(GooseArt.TEAL,GooseArt.ROSE,0xFF5A4D7E)[i])))
                        Spacer(Modifier.width(7.dp))
                        Text(label,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelMedium,modifier=Modifier.weight(1f))
                        Text("$value 局",color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Black)
                    }
                }
            }
        }
        Text("最近战绩",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            stats.games.sortedBy { it.date }.takeLast(12).forEach { game ->
                val outcome = outcomeOf(game, factionByName)
                val color = when (outcome) {
                    true -> Color(GooseArt.TEAL)
                    false -> Color(GooseArt.ROSE)
                    else -> Color(GooseArt.MUTED)
                }
                Surface(
                    shape = RoundedCornerShape(50.dp),
                    color = color.copy(alpha = .12f),
                    border = BorderStroke(1.dp, color.copy(alpha = .32f)),
                ) {
                    Text(
                        when (outcome) { true -> "胜"; false -> "负"; else -> "未记录" },
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarStats(stats:CareerStats):List<Pair<String,Float>> {
    val span=max(1,stats.days.size)
    val axes=listOf(
        "出勤" to (stats.activeDays.toFloat()/min(span,30)).coerceIn(.08f,1f),
        "稳定" to (stats.longestStreak/12f).coerceIn(.08f,1f),
        "角色" to (stats.roles.size/8f).coerceIn(.08f,1f),
        "探索" to (stats.uniqueMaps/7f).coerceIn(.08f,1f),
        "胜率" to (stats.winRate ?: .3f).coerceIn(.08f,1f),
        "会议" to (stats.meetings.toFloat()/(stats.total*2f).coerceAtLeast(1f)).coerceIn(.08f,1f),
    )
    return axes
}

@Composable
private fun PlayerDnaCard(stats: CareerStats) {
    val axes = RadarStats(stats)
    val metrics = listOf(
        "出勤" to "${stats.activeDays} 天",
        "稳定" to "${stats.longestStreak} 天",
        "角色" to "${stats.roles.size} 种",
        "探索" to "${stats.uniqueMaps}/7 张",
        "胜率" to stats.winRateText,
        "会议" to "${stats.meetings} 次",
    )
    ArtCard {
        SectionTitle("玩家六维", eyebrow = "PLAYER DNA", trailing = { ArtPill("${stats.total} 局", Color(GooseArt.VIOLET)) })
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 560.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CareerRadar(axes, Modifier.width(238.dp))
                    DnaValues(metrics, Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CareerRadar(axes, Modifier.fillMaxWidth())
                    DnaValues(metrics, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun DnaValues(metrics: List<Pair<String, String>>, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val columns = if (maxWidth >= 300.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            metrics.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (label, value) ->
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                value,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun PersonalStatsContent(
    stats:CareerStats,
    period:Int,
    onPeriod:(Int)->Unit,
    factionByName:Map<String,String>,
    onOpenRole:(RoleTally)->Unit,
    onShareLong:()->Unit,
    onShareShort:()->Unit,
) {
    val accent=Color(GooseArt.accent(stats.favoriteRole?.roleId))
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        PeriodSelector(period,onPeriod)
        ShareStrip(onLong=onShareLong,onShort=onShareShort,label="个人分析")
        ArtBanner(stats.favoriteRole?.roleId,"PERSONAL FILE · 个人分析","我的鹅鸭杀档案",
            "把每一局的心跳、相遇与胜利，收进你的侦探手账",accent=accent,seed=4) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ArtPill("${stats.start} — ${stats.end}",Color(GooseArt.MINT))
                ArtPill("${stats.total} 局 · ${stats.activeDays} 天",Color(GooseArt.GOLD))
            }
        }
        StatTilesGrid(listOf("归档对局" to "${stats.total}","活跃天数" to "${stats.activeDays}",
            "参加会议" to "${stats.meetings}","结算胜率" to stats.winRateText),listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.LAVENDER,GooseArt.ROSE))
        if(stats.total==0) {
            ArtCard {
                Column(Modifier.fillMaxWidth().padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Detective(78)
                    Text("这段时间还没有已结束的对局",style=MaterialTheme.typography.titleMedium)
                    Text("换个时间范围，或者先开启一局。每局结束后，图鉴会自动更新。",style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
                }
            }
        } else {
            ArtCard(dark=true,accent=accent) {
                SectionTitle("出勤日历",eyebrow="PLAY CALENDAR",trailing={ArtPill("最长连玩 ${stats.longestStreak} 天",Color(GooseArt.GOLD))})
                Box(Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha=.72f)).padding(10.dp)) {
                    CareerHeatmap(stats.days,accent=Color(GooseArt.TEAL),dark=true)
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    val best=stats.bestDay?.let {"${it.monthValue}月${it.dayOfMonth}日 · ${stats.bestDayCount} 局"} ?: "—"
                    StatTile("最活跃的一天",best,Modifier.fillMaxWidth(),Color(GooseArt.GOLD),dark=true)
                }
            }
            AdaptivePair(first = {
                PlayClockCard(stats, factionByName)
            }, second = {
                ArtCard {
                    SectionTitle("阵营罗盘",eyebrow="FACTIONS")
                    val slices=listOf(GooseArt.TEAL to (stats.factions["goose"] ?: 0),GooseArt.DUCK_RED to (stats.factions["duck"] ?: 0),GooseArt.GOLD to (stats.factions["neutral"] ?: 0))
                    CareerDonut(slices,Modifier.size(176.dp).align(Alignment.CenterHorizontally),"${stats.knownRoleGames}","已识别角色")
                    FactionLegend(stats.factions)
                }
            })
            AdaptivePair(first = { WinCard(stats,factionByName) }, second = { MapFootprintCard(stats, factionByName) })
            PlayerDnaCard(stats)
            RoleWinScatterCard(stats, factionByName, onOpenRole)
            MeetingRhythmCard(stats, factionByName)
        }
    }
}

@Composable
private fun MeetingRhythmCard(stats: CareerStats, factionByName: Map<String, String>) {
    val recent = stats.games.sortedBy { it.date }.takeLast(6)
    val average = if (stats.total > 0) "%.1f".format(stats.meetings.toFloat() / stats.total) else "0"
    val most = stats.games.maxOfOrNull { it.meetings } ?: 0
    val withMeetings = stats.games.count { it.meetings > 0 }
    ArtCard {
        SectionTitle("会议节奏", eyebrow = "MEETING RHYTHM", trailing = { ArtPill("共 ${stats.meetings} 次", Color(GooseArt.VIOLET)) })
        DnaValues(
            listOf(
                "平均每局" to "$average 次",
                "最多一局" to "$most 次",
                "有会议对局" to "$withMeetings/${stats.total} 局",
            ),
            Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recent.forEach { game ->
                val outcome = outcomeOf(game, factionByName)
                val color = when (outcome) {
                    true -> Color(GooseArt.TEAL)
                    false -> Color(GooseArt.ROSE)
                    else -> Color(GooseArt.MUTED)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CareerIcon(game.roleId, 34)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        repeat(game.meetings.coerceAtMost(6)) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
                        }
                    }
                    Text(
                        "${game.meetings} 次",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${game.date.monthValue}/${game.date.dayOfMonth}",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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

@Composable
internal fun YearReportContent(
    stats:CareerStats,
    year:Int,
    years:List<Int>,
    onYear:(Int)->Unit,
    factionByName:Map<String,String>,
    onShareLong:()->Unit,
    onShareShort:()->Unit,
) {
    val accent=Color(GooseArt.accent(stats.favoriteRole?.roleId))
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("选择年份",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                years.forEach {y->
                    FilterChip(selected=year==y,onClick={onYear(y)},label={Text("$y 年")},
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Color(GooseArt.GOLD).copy(alpha=.16f),selectedLabelColor=Color(GooseArt.GOLD)))
                }
            }
        }
        ShareStrip(onLong=onShareLong,onShort=onShareShort,label="年度报告")
        ArtBanner(stats.favoriteRole?.roleId,"ANNUAL REPORT · 年度报告","$year · 我的鹅鸭杀",
            "有 ${stats.months.count {it>0}} 个月留下了对局，${stats.activeDays} 天回到鹅鸭杀的岛上。",accent=accent,seed=5) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ArtPill("归档 ${stats.total} 局",Color(GooseArt.GOLD))
                ArtPill("开会 ${stats.meetings} 次",Color(GooseArt.LAVENDER))
                ArtPill("胜率 ${stats.winRateText}",Color(GooseArt.TEAL))
            }
        }
        if(stats.total==0) {
            ArtCard {
                Column(Modifier.fillMaxWidth().padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Detective(78)
                    Text("$year 年还没有已结束的对局",style=MaterialTheme.typography.titleMedium)
                    Text("换一年看看，或者结束一局后让年度手账自动长出来。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            StatTilesGrid(listOf("归档对局" to "${stats.total}","活跃天数" to "${stats.activeDays}",
                "最长连玩" to "${stats.longestStreak} 天","结算胜率" to stats.winRateText),
                listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.LAVENDER,GooseArt.ROSE))
            ArtCard(dark=true,accent=accent) {
                SectionTitle("年度日历",eyebrow="YEAR IN PIXELS",trailing={ArtPill(stats.bestDay?.let {"最活跃 ${it.monthValue}/${it.dayOfMonth}"} ?: "—",Color(GooseArt.GOLD))})
                Box(Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha=.72f)).padding(10.dp)) {
                    CareerHeatmap(stats.days,accent=Color(GooseArt.TEAL),dark=true)
                }
            }
            AdaptivePair(first = {
                ArtCard {
                    SectionTitle("十二个月",eyebrow="TWELVE MONTHS",trailing={ArtPill("${stats.months.count {it>0}} 个月有记录",Color(GooseArt.GOLD))})
                    CareerColumns(stats.months,(1..12).map {"$it"} + emptyList(),Modifier.fillMaxWidth(),Color(GooseArt.VIOLET),height=150.dp)
                }
            }, second = {
                ArtCard {
                    SectionTitle("开局时钟",eyebrow="OPENING CLOCK")
                    CareerPolarHours(stats.hours,Modifier.fillMaxWidth())
                }
            })
            AdaptivePair(first = {
                ArtCard {
                    SectionTitle("年度角色图鉴",eyebrow="ROLE HALL",trailing={ArtPill("${stats.roles.size} 种角色",Color(GooseArt.VIOLET))})
                    if(stats.roles.isEmpty()) Text("还没有识别到职业",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else stats.roles.take(6).forEach {role->RoleShowcaseRow(role,stats.roles.first().count){ }}
                }
            }, second = {
                ArtCard {
                    SectionTitle("年度玩家 DNA",eyebrow="YEARLY DNA")
                    val known=stats.knownRoleGames
                    Text("已识别角色 $known / ${stats.total} 局")
                    if(known>0) {
                        stats.roles.take(3).forEach {role->
                            Text("${role.name} · ${role.count} 局 · ${role.count*100/known}%")
                            LinearProgressIndicator(progress={role.count.toFloat()/known},modifier=Modifier.fillMaxWidth())
                        }
                    } else Text("角色样本不足，暂不判断偏好")
                    Text("本命：${stats.favoriteRole?.name ?: "—"}  ·  最常出没：${stats.maps.firstOrNull()?.name ?: "—"}",
                        style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
                }
            })
            AdaptivePair(first = {
                ArtCard {
                    SectionTitle("阵营与胜负",eyebrow="FACTIONS & RESULTS")
                    val factionSlices=listOf(GooseArt.TEAL to (stats.factions["goose"] ?: 0),GooseArt.DUCK_RED to (stats.factions["duck"] ?: 0),GooseArt.GOLD to (stats.factions["neutral"] ?: 0))
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        CareerDonut(factionSlices,Modifier.weight(1f).aspectRatio(1f),"${stats.knownRoleGames}","身份出场")
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            FactionLegend(stats.factions)
                            CareerDonut(listOf(GooseArt.TEAL to stats.wins,GooseArt.ROSE to stats.losses,0xFF5A4D7E to stats.unknownResults),
                                Modifier.fillMaxWidth().aspectRatio(1f),stats.winRateText,"公开结算胜率")
                        }
                    }
                }
            }, second = {
                ArtCard {
                    SectionTitle("年度之最",eyebrow="HIGHLIGHTS")
                    val bestDay=stats.bestDay?.let {"${it.monthValue}月${it.dayOfMonth}日"} ?: "—"
                    val bestMonth=stats.months.indices.maxByOrNull {stats.months[it]}?.takeIf {stats.months[it]>0}?.let {"${it+1} 月 · ${stats.months[it]} 局"} ?: "—"
                    val topWinner=stats.winners.firstOrNull()?.let {"${it.name} · ${it.count} 次"} ?: "—"
                    listOf("最活跃的一天" to "$bestDay${if(stats.bestDay!=null) " · ${stats.bestDayCount} 局" else ""}",
                        "最活跃的月份" to bestMonth,
                        "最常开局时段" to (stats.favoriteHour?.let {"%02d:00".format(it)} ?: "—"),
                        "读到的胜方" to topWinner,
                        "最长连续出勤" to "${stats.longestStreak} 天",
                        "地图探索" to "${stats.uniqueMaps} / 7 张").forEachIndexed {i,(label,value)->
                        Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).clip(RoundedCornerShape(9.dp)).background(listOf(GooseArt.GOLD,GooseArt.TEAL,GooseArt.LAVENDER,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT)[i%6].let {Color(it).copy(alpha=.18f)}),contentAlignment=Alignment.Center) {
                                Text("${i+1}",color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Black)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(label,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.weight(1f))
                            Text(value,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Bold,textAlign=TextAlign.End)
                        }
                    }
                }
            })
            MapFootprintCard(stats, factionByName)
        }
    }
}
