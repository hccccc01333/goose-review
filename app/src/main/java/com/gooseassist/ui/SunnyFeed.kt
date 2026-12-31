@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.foundation.Image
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
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.ServiceLocator
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/* ============================== CAREER ============================== */

@Composable
internal fun SunnyCareerScreen(
    onOpenGame: (Long) -> Unit,
    onOpenRoles: () -> Unit = {},
    onOpenRole: (String) -> Unit = {},
    onOpenData: () -> Unit = {},
) {
    val rows = rememberSunnyRows()
    val totals = remember(rows) { sunnyTotals(rows) }
    var poster by remember { mutableStateOf<SharePoster?>(null) }
    poster?.let { SharePreview(it) { poster = null } }
    val rolesRepo = ServiceLocator.rolesRepository
    val rolesById = remember { rolesRepo.all().associateBy { it.id } }

    val groups = remember(rows) {
        rows.filter { it.row.game.myRole != null }.groupBy { it.row.game.myRole!! }
            .entries.sortedByDescending { it.value.size }
    }
    val top = groups.firstOrNull()
    val topId = top?.key
    val topName = top?.value?.firstOrNull()?.row?.roleName ?: "本命角色"
    val topCount = top?.value?.size ?: 0
    val topSettled = top?.value?.count { it.row.result != null } ?: 0
    val topWins = top?.value?.count { it.row.result == true } ?: 0
    val topFaction = rolesById[topId]?.faction
    val skillName = when (topId) { "vigilante" -> "审判之刃"; "duck" -> "干扰"; else -> "本命角色" }
    val settledAsc = rows.filter { it.row.result != null }.sortedBy { it.row.game.startedAt }


    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                val scroll = rememberScrollState()

                @Composable fun header() {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CLUB ARCHIVE", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Text(
                            "查看数据 →", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Sunny.Blue,
                            modifier = Modifier.clickable { onOpenData() }.padding(4.dp),
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("我的", fontSize = 46.sp, lineHeight = 50.sp, fontWeight = FontWeight.Black, letterSpacing = (-2.2).sp, color = Sunny.Ink, modifier = Modifier.alignByBaseline())
                            Text("战绩", fontSize = 50.sp, lineHeight = 52.sp, fontFamily = Sunny.SerifCn, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = Sunny.Blue, modifier = Modifier.alignByBaseline())
                        }
                        Box(Modifier.padding(bottom = 4.dp).size(61.dp).shadow(10.dp, CircleShape, clip = false).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(totals.games.toString().padStart(2, '0'), fontSize = 22.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                                Text("GAMES", fontSize = 7.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, letterSpacing = .5.sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))
                            }
                        }
                    }
                    Text(
                        "${totals.games} 局真实对局  ·  ${totals.days} 天  ·  ${sunnyDurationCn(totals.totalMs)}  ·  ${totals.settled} 次结算",
                        fontSize = 9.5.sp, color = Sunny.Muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 7.dp),
                    )
                }

                @Composable fun favourite() {
                    val artShape = RoundedCornerShape(28.dp)
                    Box(
                        Modifier.fillMaxWidth().padding(top = 8.dp).height(148.dp).shadow(14.dp, artShape, clip = false).clip(artShape).background(Color(0xFF121638)),
                    ) {
                        SunnyRoleImage(topId, Modifier.fillMaxSize(), hero = true, contentScale = ContentScale.Crop, alignment = BiasAlignment(0.25f, 0.0f))
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xEE080A24), .48f to Color(0xAA080A24), .82f to Color(0x08080A24), 1f to Color(0x22080A24))))
                        Column(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 14.dp)) {
                            Text("FAVORITE ROLE · 本命角色", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp, fontFamily = Sunny.Grotesk, color = Color.White.copy(alpha = .62f))
                            Text(topName, fontSize = 34.sp, lineHeight = 36.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.0).sp, color = Color.White, modifier = Modifier.padding(top = 7.dp))
                            Text("$topCount 场 · ${sunnyFactionName(topFaction)} · $skillName", fontSize = 9.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = .75f), modifier = Modifier.padding(top = 7.dp))
                        }
                        Box(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 14.dp).size(58.dp).background(Color.White.copy(alpha = .14f), CircleShape).border(1.dp, Color.White.copy(alpha = .44f), CircleShape), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("$topWins/$topSettled", fontSize = 20.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Lemon)
                                Text("SETTLED", fontSize = 6.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, letterSpacing = .6.sp, color = Color.White.copy(alpha = .65f), modifier = Modifier.padding(top = 3.dp))
                            }
                        }
                        Row(Modifier.align(Alignment.BottomEnd).padding(end = 15.dp, bottom = 12.dp).rotate(-4f).background(Sunny.Lemon, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                            Text("我的本命 · $topCount 场", fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                        }
                    }
                }

                @Composable fun stats() {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(62.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CareerStat(Modifier.weight(1f).clickable { onOpenData() }, totals.games.toString().padStart(2, '0'), "真实对局", Sunny.Card)
                        CareerStat(Modifier.weight(1f).clickable { onOpenData() }, totals.settled.toString().padStart(2, '0'), "进入结算", Sunny.Lilac)
                        CareerStat(Modifier.weight(1f).clickable { onOpenData() }, totals.wins.toString().padStart(2, '0'), "胜局 / ${totals.settled} 局结算", Sunny.Apricot)
                    }
                }

                @Composable fun identities() {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text("身份牌", fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp, color = Sunny.Ink)
                                Text("ROLES DRAWN", fontSize = 8.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                            }
                            Text("全部角色 →", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Sunny.Blue, modifier = Modifier.clickable { onOpenRoles() }.padding(4.dp))
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            val first = groups.getOrNull(0)
                            val second = groups.getOrNull(1)
                            if (first != null) {
                                Box(Modifier.weight(1f).height(88.dp).clip(RoundedCornerShape(21.dp)).background(Color(0xFF1B1F45)).clickable { onOpenRole(first.key) }) {
                                    SunnyRoleImage(first.key, Modifier.matchParentSize(), hero = true, contentScale = ContentScale.Crop, alignment = BiasAlignment(0.3f, 0.0f))
                                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .56f to Color.Transparent, 1f to Color(0xE0080A24))))
                                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                        Text("×${first.value.size}", fontSize = 12.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, textAlign = TextAlign.Center)
                                    }
                                    Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 8.dp)) {
                                        Text(first.value.firstOrNull()?.row?.roleName ?: first.key, fontSize = 16.sp, fontWeight = FontWeight.Black, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val w = first.value.count { it.row.result == true }; val l = first.value.count { it.row.result != null } - w
                                        Text("${sunnyFactionName(rolesById[first.key]?.faction)} · $w 胜 $l 负", fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = .72f), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
                                    }
                                }
                            }
                            if (second != null) {
                                val isDuck = second.key == "duck"
                                Box(Modifier.weight(1f).height(88.dp).clip(RoundedCornerShape(21.dp)).background(if (isDuck) Sunny.Coral else Sunny.Lilac).clickable { onOpenRole(second.key) }) {
                                    if (isDuck) {
                                        SunnyRoleImage("duck", Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(46.dp).rotate(-9f), hero = false)
                                    } else {
                                        Box(Modifier.align(Alignment.TopStart).padding(10.dp).size(50.dp).background(Color.White.copy(alpha = .5f), CircleShape), contentAlignment = Alignment.Center) {
                                            SunnyRoleImage(second.key, Modifier.size(34.dp))
                                        }
                                    }
                                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                        Text("×${second.value.size}", fontSize = 12.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, textAlign = TextAlign.Center)
                                    }
                                    Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 8.dp)) {
                                        Text(second.value.firstOrNull()?.row?.roleName ?: second.key, fontSize = 16.sp, fontWeight = FontWeight.Black, color = if (isDuck) Sunny.Ink else Color.White, maxLines = 1)
                                        Text("${sunnyFactionName(rolesById[second.key]?.faction)} · ${sunnyDateLabel(second.value.first())}", fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, color = if (isDuck) Color(0xA6121620) else Color.White.copy(alpha = .72f), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
                                    }
                                }
                            } else if (first != null) {
                                Box(Modifier.weight(1f))
                            }
                        }
                    }
                }

                @Composable fun receipts() {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("胜者回执", fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp, color = Sunny.Ink)
                            Text("WINNERS", fontSize = 8.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            settledAsc.forEachIndexed { index, sr ->
                                val bg = if (index == 0) Sunny.Lemon else Sunny.Lilac
                                Row(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(17.dp)).background(bg).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.size(29.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                                        SunnyRoleImage(sunnyWinnerRoleId(sr.winner), Modifier.size(22.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(sunnyWinnerText(sr.winner) ?: "结算", fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${sunnyDateLabel(sr)} ${sr.row.mapName ?: "地图"} · ${sunnyDurationCn((sr.row.game.endedAt ?: sr.row.game.startedAt) - sr.row.game.startedAt)}", fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xA6121620), modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                @Composable fun gameList() {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        if (rows.isEmpty()) Text("还没有战绩。请在复盘页导入录像或截图。",color=Sunny.Muted,fontSize=14.sp)
                        rows.forEach { sr ->
                            Row(
                                Modifier.fillMaxWidth().height(32.dp).clickable { onOpenGame(sr.row.game.id) },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(sunnyDateLabel(sr), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, color = Sunny.Muted, modifier = Modifier.width(42.dp))
                                Box(Modifier.size(25.dp).background(Sunny.Card, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                    SunnyRoleImage(sr.row.game.myRole, Modifier.size(20.dp))
                                }
                                Text(sr.row.roleName ?: "本局", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, maxLines = 1)
                                Text("${sr.row.mapName ?: "地图"} · ${sr.row.rounds} 轮", fontSize = 8.5.sp, color = Sunny.Muted, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(sunnyResultShort(sr), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (sr.winner == null) Sunny.Muted else Sunny.Blue)
                                GlyphIcon(LineGlyph.ARROW, tint = Sunny.Muted, modifier = Modifier.size(12.dp))
                            }
                            if (sr.row.game.id != rows.lastOrNull()?.row?.game?.id) {
                                Box(Modifier.fillMaxWidth().height(1.dp).background(Sunny.Line))
                            }
                        }
                    }
                }

                // phone: exact vertical layout ; tablet: two columns
                Column(
                    Modifier.widthIn(max = if (wide) 1060.dp else 480.dp).fillMaxSize().verticalScroll(scroll)
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 6.dp, bottom = 26.dp),
                ) {
                    header()
                    if (wide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(Modifier.weight(1.05f)) { favourite(); stats() }
                            Column(Modifier.weight(1f)) { identities(); receipts(); gameList() }
                        }
                    } else {
                        favourite(); stats(); identities(); receipts(); gameList()
                    }
                }
            }
        }
    }
}

@Composable
private fun CareerStat(modifier: Modifier, value: String, label: String, bg: Color) {
    Column(
        modifier.height(62.dp).shadow(7.dp, RoundedCornerShape(18.dp), clip = false).clip(RoundedCornerShape(18.dp)).background(bg).padding(horizontal = 11.dp, vertical = 8.dp),
    ) {
        Text(value, fontSize = 22.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, letterSpacing = (-.8).sp, color = Sunny.Ink)
        Text(label, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = if (bg == Sunny.Card) Sunny.Muted else Color(0xA6121620), modifier = Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
