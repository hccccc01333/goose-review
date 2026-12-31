@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.roles.RoleInfo

/* ============================== ROLES ============================== */

@Composable
internal fun SunnyRolesScreen(onOpenRole: (String) -> Unit) {
    val rows = rememberSunnyRows()
    val all = remember { ServiceLocator.rolesRepository.all().distinctBy { it.id } }
    val plays = remember(rows) { rows.filter { it.row.game.myRole != null }.groupBy { it.row.game.myRole!! } }
    var filter by remember { mutableStateOf("全部") }
    val shown = remember(all, filter, plays) {
        when (filter) {
            "鹅" -> all.filter { it.faction == "goose" }
            "鸭" -> all.filter { it.faction == "duck" }
            "中立" -> all.filter { it.faction == "neutral" }
            "玩过" -> all.filter { it.id in plays }
            else -> all
        }.sortedByDescending { plays[it.id]?.size ?: 0 }
    }
    val played = all.filter { it.id in plays }.sortedByDescending { plays[it.id]?.size ?: 0 }.take(2)
    val specialId = emptySet<String>()

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 860.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 8.dp, bottom = 24.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CLUB ARCHIVE", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Text("${all.size} 位角色 · 按阵营和名称查找", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                    }
                    Text("角色图鉴", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))

                    if (played.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text("你抽到过的", fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp, color = Sunny.Ink)
                                Text("YOUR CARDS", fontSize = 8.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                            }
                            Text("${played.size} 种身份 · ${rows.size} 局", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            played.forEachIndexed { index, role ->
                                val games = plays[role.id].orEmpty()
                                val wins = games.count { it.row.result == true }
                                val settled = games.count { it.row.result != null }
                                val duck = role.faction == "duck"
                                Box(
                                    Modifier.weight(1f).height(108.dp).shadow(9.dp, RoundedCornerShape(23.dp), clip = false).clip(RoundedCornerShape(23.dp))
                                        .background(if (duck) Sunny.Coral else Color(0xFF141A44)).clickable { onOpenRole(role.id) },
                                ) {
                                    if (duck) {
                                        SunnyRoleImage(role.id, Modifier.align(Alignment.TopEnd).padding(end = 14.dp, top = 10.dp).size(64.dp).rotate(-10f), hero = false)
                                    } else {
                                        SunnyRoleImage(role.id, Modifier.matchParentSize(), hero = true, contentScale = ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(0.30f, 0.0f))
                                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, .48f to Color.Transparent, 1f to Color(0xE6080A24))))
                                    }
                                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                        Text("×${games.size}", fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                                    }
                                    Column(Modifier.align(Alignment.BottomStart).padding(start = 11.dp, bottom = 10.dp)) {
                                        Text(role.name, fontSize = if (index == 0) 21.sp else 20.sp, fontWeight = FontWeight.Black, color = if (duck) Sunny.Ink else Color.White, maxLines = 1)
                                        Text("${sunnyFactionName(role.faction)} · $wins 胜 $settled 负", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = if (duck) Color(0xA6121620) else Color.White.copy(alpha = .72f), modifier = Modifier.padding(top = 3.dp), maxLines = 1)
                                    }
                                }
                            }
                            if (played.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    Row(Modifier.fillMaxWidth().padding(top = 13.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("全部" to all.size, "鹅" to all.count { it.faction == "goose" }, "鸭" to all.count { it.faction == "duck" }, "中立" to all.count { it.faction == "neutral" }, "玩过" to played.size).forEach { (label, count) ->
                            val active = filter == label
                            Surface(onClick = { filter = label }, shape = RoundedCornerShape(18.dp), color = if (active) Sunny.Blue else Sunny.Card, shadowElevation = if (active) 4.dp else 2.dp, modifier = Modifier.weight(1f)) {
                                Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (label == "全部") "全部" else label, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = if (active) Color.White else Sunny.Ink, maxLines = 1)
                                    Text(count.toString(), fontSize = 9.sp, lineHeight = 10.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, color = if (active) Color.White.copy(alpha = .74f) else Sunny.Muted)
                                }
                            }
                        }
                    }

                    if (shown.isEmpty()) {
                        Text("这个筛选下还没有角色", color = Sunny.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 24.dp))
                    }
                    shown.chunked(3).forEachIndexed { rowIndex, rowRoles ->
                        Row(Modifier.fillMaxWidth().padding(top = if (rowIndex == 0) 12.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowRoles.forEach { role -> RoleTile(role, Modifier.weight(1f), plays[role.id]?.size ?: 0, specialId.contains(role.id)) { onOpenRole(role.id) } }
                            repeat(3 - rowRoles.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    Text("猎鹅模式是独立玩法，专属角色另册记录，不混入推理角色名册。", fontSize = 8.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                }
            }
        }
    }
}


internal fun sunnyRoleMode(id: String?): String? = when (id) {
    "lover" -> "恋人场"
    "grandpa" -> "葫芦兄弟联动 · 限时"
    "jinji" -> "S1 锦羽迎春 · 限时"
    else -> null
}

@Composable
private fun RoleTile(role: RoleInfo, modifier: Modifier, played: Int, special: Boolean, onClick: () -> Unit) {
    val tint = when (role.faction) { "duck" -> Sunny.Lilac; "neutral" -> Sunny.Apricot; else -> Sunny.Sky }
    Column(modifier.shadow(6.dp, RoundedCornerShape(21.dp), clip = false).clip(RoundedCornerShape(21.dp)).background(Sunny.Card).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().height(80.dp).background(tint)) {
            val art = CareerArt(role.id, false)
            if (special) {
                Box(Modifier.align(Alignment.Center).size(52.dp).background(Color.White.copy(alpha = .52f), CircleShape).border(2.dp, Sunny.Ink, CircleShape), contentAlignment = Alignment.Center) {
                    Text(when (role.id) { "lover" -> "恋"; "grandpa" -> "爷"; else -> "锦" }, fontSize = 22.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                }
            } else if (art != null) {
                androidx.compose.foundation.Image(art, null, Modifier.align(Alignment.Center).size(53.dp), contentScale = ContentScale.Fit)
            } else {
                Box(Modifier.align(Alignment.Center).size(50.dp).background(Color.White.copy(alpha = .45f), CircleShape), contentAlignment = Alignment.Center) { SunnyRoleImage(role.id, Modifier.size(36.dp)) }
            }
            Text(when (role.faction) { "duck" -> "鸭"; "neutral" -> "中立"; else -> "鹅" }, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(tint.copy(alpha = .92f), CircleShape).padding(horizontal = 7.dp, vertical = 3.dp))
            if (played > 0) Text("×$played", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Sunny.Lemon, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Column(Modifier.padding(start = 10.dp, end = 8.dp, top = 7.dp, bottom = 8.dp)) {
            Text(role.name, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subline = sunnyRoleMode(role.id) ?: if (played > 0) "$played 场 · 已出场" else sunnyFactionName(role.faction)
            Text(subline, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/* ============================== DATA ============================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SunnyDataScreen(
    onOpenGame: (Long) -> Unit,
    onMore: () -> Unit = {},
    onOpenDetail: (String, Int) -> Unit = { _, _ -> },
) {
    val allRows = rememberSunnyRows()
    val facts = rememberSunnyFacts(allRows)
    var period by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(1) }
    val report = SunnyReports.periods(allRows, facts)[period]
    val rows = remember(allRows, report.gameIds) { report.select(allRows) }
    val totals = remember(rows) { sunnyTotals(rows) }
    val periodFacts = rows.mapNotNull { facts[it.row.game.id] }
    val votes = periodFacts.flatMap { it.ballots.asReversed() }

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 900.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 8.dp, bottom = 24.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CLUB ANALYTICS", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Text("全部战绩 →", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Sunny.Blue, modifier = Modifier.clickable(onClick = onMore).padding(4.dp))
                    }
                    Text("数据", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))

                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DataStat(Modifier.weight(1f), totals.games.toString().padStart(2, '0'), "真实对局", Sunny.Card)
                        DataStat(Modifier.weight(1f), totals.settled.toString().padStart(2, '0'), "已知胜负", Sunny.Lilac)
                        DataStat(Modifier.weight(1f), totals.wins.toString().padStart(2, '0'), "胜局", Sunny.Apricot)
                        DataStat(Modifier.weight(1f), totals.meetings.toString().padStart(2, '0'), "会议", Sunny.Mint)
                    }

                    // 01 · 周期报告
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("周期报告", fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp, color = Sunny.Ink)
                            Text("period report", fontSize = 15.sp, fontFamily = Sunny.SerifItalic, fontStyle = FontStyle.Italic, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 1.dp))
                        }
                        Text("点开读本期", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SunnyPeriodKind.entries.forEachIndexed { index, kind ->
                            val chosen = index == period
                            Text(kind.label, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = if (chosen) Color.White else Sunny.Ink,
                                modifier = Modifier.clickable { period = index }.clip(RoundedCornerShape(18.dp)).background(if (chosen) Sunny.Ink else Sunny.Card).padding(horizontal = 14.dp, vertical = 7.dp))
                        }
                    }
                    report.let { r ->
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp).shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).clickable { onOpenDetail("report", period) }.padding(13.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text("${r.kind.label} · ${r.rangeLabel}", fontSize = 12.5.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                                    Text(r.subline, fontSize = 8.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
                                }
                                Text("展开本期 →", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Blue)
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                fun pct(part: Int, total: Int) = if (total > 0) "${Math.round(part * 100f / total)}%" else "—"
                                ReportMini("场均时长", if (r.games > 0) sunnyDurationShort(r.totalMs / r.games) else "—", "", Modifier.weight(1f))
                                ReportMini("已知胜率", pct(r.wins, r.settled), "", Modifier.weight(1f))
                                ReportMini("未放逐占比", if (r.voteOutcomeKnown) pct(r.voteSafe, r.voteResults) else "—", "", Modifier.weight(1f))
                                ReportMini("已读弃票", r.abstainVotes.toString(), "", Modifier.weight(1.15f))
                            }
                            ResultsTrend(rows)
                            FactsStatus(rows, facts)
                            Text("${r.days} 个活跃日 · ${r.voteResults} 次投票 · ${r.encounters} 个相遇座次", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 8.dp))
                        }
                    }

                    // 02 · 四个分析入口
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.Bottom) {
                        Text("往下看", fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp, color = Sunny.Ink)
                        Text("deeper cuts", fontSize = 15.sp, fontFamily = Sunny.SerifItalic, fontStyle = FontStyle.Italic, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 1.dp))
                    }
                    val entries = listOf(
                        DataEntry("votes", "票", "投票分析", votes.size.toString(), "次记录",
                            "${report.voteOut} 次放逐 · ${report.voteSafe} 次无人出局", Sunny.Lilac),
                        DataEntry("roles", "身", "身份轨迹", rows.mapNotNull { it.row.game.myRole }.distinct().size.toString(), "种角色",
                            "阵营分布 · 出场排行", Sunny.Sky),
                        DataEntry("maps", "图", "地图足迹", rows.mapNotNull { it.row.mapName }.distinct().size.toString(), "张地图",
                            "活动 · 相遇 · 出局热力图", Sunny.Mint),
                        DataEntry("encounters", "遇", "相遇记录", report.encounters.toString(), "个座次",
                            "${periodFacts.count { it.encounterNumbers.isNotEmpty() }} 局有号码 · 局内去重", Sunny.Apricot),
                    )
                    entries.chunked(2).forEachIndexed { rowIdx, pair ->
                        Row(Modifier.fillMaxWidth().padding(top = if (rowIdx == 0) 8.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { e -> DataEntryCard(e, Modifier.weight(1f)) { onOpenDetail(e.kind, period) } }
                        }
                    }

                    // 03 · 投票点阵预览
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("近期票型", fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp, color = Sunny.Ink)
                            Text("recent votes", fontSize = 15.sp, fontFamily = Sunny.SerifItalic, fontStyle = FontStyle.Italic, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 1.dp))
                        }
                        Text("投票分析 →", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Blue, modifier = Modifier.clickable { onOpenDetail("votes", period) })
                    }
                    BallotGrid(votes.take(4), onOpenGame)

                    // 04 · 三局索引（点一局直接进单局复盘）
                    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text("最近三局", fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp, color = Sunny.Ink)
                                Text("the three cases", fontSize = 15.sp, fontFamily = Sunny.SerifItalic, fontStyle = FontStyle.Italic, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 1.dp))
                            }
                            Text("点一局进入复盘", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(4.dp))
                        }
                        Column(Modifier.fillMaxWidth().padding(top = 6.dp).shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(horizontal = 11.dp, vertical = 4.dp)) {
                            rows.take(3).forEachIndexed { index, sr ->
                                Row(Modifier.fillMaxWidth().height(40.dp).clickable { onOpenGame(sr.row.game.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(sunnyDateLabel(sr), fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, color = Sunny.Muted, modifier = Modifier.width(36.dp))
                                    Box(Modifier.size(23.dp).background(Sunny.Bg, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) { SunnyRoleImage(sr.row.game.myRole, Modifier.size(18.dp)) }
                                    Text(sr.row.roleName ?: "本局", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, maxLines = 1)
                                    Text("${sr.row.mapName ?: "地图"} · ${sr.row.rounds} 轮", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(resultLabel(sr), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (sr.winner == null) Sunny.Muted else Sunny.Blue)
                                    GlyphIcon(LineGlyph.ARROW, tint = Sunny.Muted, modifier = Modifier.size(11.dp))
                                }
                                if (index < minOf(2, rows.lastIndex)) Box(Modifier.fillMaxWidth().height(1.dp).background(Sunny.Line))
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class DataEntry(val kind: String, val tag: String, val title: String, val value: String, val unit: String, val sub: String, val bg: Color)

@Composable
private fun ReportMini(label: String, value: String, unit: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Sunny.Bg).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(value + if (unit.isNotBlank()) " $unit" else "", fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, maxLines = 1)
        Text(label, fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp), maxLines = 1)
    }
}

@Composable
private fun DataEntryCard(entry: DataEntry, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(142.dp).shadow(6.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).clickable(onClick = onClick).padding(11.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(26.dp).background(entry.bg, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Text(entry.tag, fontSize = 10.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
            }
            Text("VIEW →", fontSize = 7.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, letterSpacing = .5.sp, color = Sunny.Muted)
        }
        Text(entry.title, fontSize = 12.5.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, modifier = Modifier.padding(top = 6.dp))
        Column {
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.Bottom) {
                Text(entry.value, fontSize = 21.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                Text(" ${entry.unit}", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(start = 2.dp, bottom = 2.dp))
            }
        }
        Text(entry.sub, fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DataStat(modifier: Modifier, value: String, label: String, bg: Color) {
    Column(modifier.height(62.dp).shadow(6.dp, RoundedCornerShape(18.dp), clip = false).clip(RoundedCornerShape(18.dp)).background(bg).padding(horizontal = 9.dp, vertical = 8.dp)) {
        Text(value, fontSize = 21.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, letterSpacing = (-.8).sp, color = Sunny.Ink)
        Text(label, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = if (bg == Sunny.Card) Sunny.Muted else Color(0xA6121620), modifier = Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
