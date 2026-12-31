@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.R
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.ServiceLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/* ============================================================
 * 方向 03 · 日光俱乐部 / Sunny Club
 * 高保真复刻自 docs/design/directions-20261221/03-sunnyclub.html
 * ============================================================ */

internal object Sunny {
    val Bg = Color(0xFFF1F4FB)
    val Card = Color(0xFFFFFFFF)
    val Ink = Color(0xFF121620)
    val Muted = Color(0xFF7A8398)
    val Blue = Color(0xFF315BFF)
    val BlueSoft = Color(0xFFDCE5FF)
    val Sky = Color(0xFFB8CCFF)
    val Lilac = Color(0xFFE8D9FF)
    val Apricot = Color(0xFFFFC58B)
    val Lemon = Color(0xFFFFE27E)
    val Mint = Color(0xFFC5F2DF)
    val Coral = Color(0xFFFF7D6B)
    val Violet = Color(0xFF241C4D)
    val Line = Color(0x1A121620)

    val Sans = FontFamily.SansSerif
    val Grotesk = FontFamily.SansSerif
    val SerifItalic = FontFamily.Serif
    val SerifCn = FontFamily.Serif
}

private val sunnyDate = DateTimeFormatter.ofPattern("M.d", Locale.CHINA)
private val sunnyMinute = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val sunnyWeek = listOf("一", "二", "三", "四", "五", "六", "日")

internal data class SunnyRow(val row: SingleGameRow, val winner: String?)

/** All time / meetings / settled counts come from the local DB, never from OCR guesses. */
@Composable
internal fun rememberSunnyRows(): List<SunnyRow> {
    val archive = LocalNotebook.current
    val totals by remember { ServiceLocator.gameRepository.cardTotals() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    return remember(archive, totals) {
        val meetings = totals.associate { it.gameId to it.meetings }
        val rows = archive?.rows.orEmpty()
        rows.mapIndexed { index, row ->
            SunnyRow(row.copy(meetings = meetings[row.game.id] ?: row.meetings), archive?.reports?.getOrNull(index)?.winner)
        }
    }
}

internal data class SunnyTotals(val games: Int, val settled: Int, val wins: Int, val meetings: Int, val days: Int, val totalMs: Long)

internal fun sunnyTotals(rows: List<SunnyRow>): SunnyTotals {
    val real = rows.filter { !it.row.game.training && !it.row.game.sample && it.row.game.endedAt != null }
    return SunnyTotals(
        games = real.size,
        settled = real.count { it.row.result != null },
        wins = real.count { it.row.result == true },
        meetings = real.sumOf { it.row.meetings },
        days = real.map { it.row.game.startedAt }.map { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }.distinct().size,
        totalMs = real.sumOf { (it.row.game.endedAt ?: it.row.game.startedAt) - it.row.game.startedAt },
    )
}

internal fun sunnyDurationCn(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "${s / 3600} 小时 ${(s % 3600) / 60} 分" else "${s / 60} 分 ${(s % 60).toString().padStart(2, '0')} 秒"
}

internal fun sunnyDurationShort(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "${s / 3600}:${((s % 3600) / 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}" else "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

internal fun sunnyTime(ts: Long): String = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDateTime().format(sunnyMinute)

internal fun sunnyWinnerText(winner: String?): String? = winner?.trim()?.takeIf { it.isNotBlank() }?.let {
    if (it.endsWith("获胜")) it else "${it}获胜"
}

internal fun sunnyWinnerRoleId(winner: String?): String? {
    if (winner.isNullOrBlank()) return null
    val name = winner.removeSuffix("获胜")
    return ServiceLocator.rolesRepository.all().firstOrNull { it.name == name }?.id
}

internal fun sunnyWinnerSub(row: SunnyRow): String? = row.row.seat?.let { "本人 $it 号" }

internal fun sunnyResultShort(row: SunnyRow): String = row.winner?.let { "${it.removeSuffix("获胜")}胜" } ?: "未判胜负"

internal fun sunnyFactionName(faction: String?): String = when (faction) {
    "duck" -> "鸭阵营"; "neutral" -> "中立阵营"; else -> "鹅阵营"
}

internal fun sunnyRoleFaction(roleId: String?): String? =
    roleId?.let { id -> ServiceLocator.rolesRepository.all().firstOrNull { it.id == id }?.faction }

internal fun sunnyDateLabel(row: SunnyRow): String = row.row.date.format(sunnyDate)

private fun sunnyMapAsset(mapName: String?): String? {
    val map = GameMaps.all.firstOrNull { it.name == mapName } ?: return null
    return if (map.id == GameMaps.SHIP) "vision/mother_goose_display.png" else map.referenceAsset
}

@Composable
internal fun SunnyMapImage(mapName: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current.applicationContext
    val art by produceState<ImageBitmap?>(null, mapName) {
        val asset = sunnyMapAsset(mapName) ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open(asset).use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
        }
    }
    val bitmap = art
    if (bitmap != null) Image(bitmap, null, modifier, contentScale = contentScale)
    else Box(modifier.background(Sunny.Sky))
}

@Composable
internal fun SunnyRoleImage(
    roleId: String?, modifier: Modifier = Modifier, hero: Boolean = false,
    contentScale: ContentScale = ContentScale.Fit, alignment: Alignment = Alignment.Center,
) {
    val art = CareerArt(roleId, hero)
    if (art != null) Image(art, null, modifier, contentScale = contentScale, alignment = alignment)
    else Box(modifier, contentAlignment = Alignment.Center) { RoleLabelBadge(roleId ?: "goose", 34.dp, framed = false) }
}

@Composable
internal fun SunnyBackdrop(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Sunny.Bg).drawBehind {
            drawCircle(
                Brush.radialGradient(listOf(Color(0xCCB8CCFF), Color(0x33E8D9FF), Color.Transparent), center = Offset(size.width * 0.86f, size.height * 0.08f), radius = size.width * 0.78f),
                radius = size.width * 0.80f, center = Offset(size.width * 0.90f, size.height * 0.04f),
            )
            drawCircle(
                Brush.radialGradient(listOf(Color(0x99C5F2DF), Color(0x22C5F2DF), Color.Transparent), center = Offset(size.width * 0.04f, size.height * 0.94f), radius = size.width * 0.74f),
                radius = size.width * 0.76f, center = Offset(size.width * 0.02f, size.height * 0.94f),
            )
        },
    ) { content() }
}

private fun Modifier.sunnyCard(shape: RoundedCornerShape, elevation: Dp = 10.dp): Modifier =
    this.shadow(elevation, shape, clip = false)

/* ============================== HOME ============================== */

@Composable
internal fun SunnyHomeScreen(
    running: Boolean, name: String?, status: String,
    onToggle: () -> Unit, onTab: (Int) -> Unit, onMe: () -> Unit, onGame: (Long) -> Unit,
    onImport: () -> Unit, stage:com.gooseassist.review.RecordStage,
) {
    val context = LocalContext.current
    val rows = rememberSunnyRows()
    val totals = remember(rows) { sunnyTotals(rows) }
    val latest = rows.firstOrNull()
    val today = remember { LocalDate.now() }
    var poster by remember { mutableStateOf<SharePoster?>(null) }
    poster?.let { SharePreview(it) { poster = null } }

    val displayName = name?.takeIf { it.isNotBlank() } ?: "我的复盘"
    val initial = displayName.trim().take(1).uppercase(Locale.ROOT).ifBlank { "R" }
    val runningLine = if (running) "正在记录这一局" else "打完了，"
    val heroSub = if (running) status.ifBlank { "正在记录 · 本地保存" } else "导入录像或截图，自动整理 身份、相遇与会议。"

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                val scroll = rememberScrollState()
                Column(
                    Modifier.widthIn(max = if (wide) 1060.dp else 480.dp).fillMaxSize().verticalScroll(scroll)
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 10.dp else 2.dp, bottom = 26.dp),
                ) {
                    // top bar
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        if (!wide) Surface(onClick = onMe, shape = RoundedCornerShape(16.dp), color = Sunny.Card, shadowElevation = 3.dp) {
                            Row(Modifier.height(28.dp).padding(start = 5.dp, end = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Box(Modifier.size(19.dp).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                    SunnyRoleImage("goose", Modifier.size(14.dp))
                                }
                                Text("GOOSE CLUB", fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = .7.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                            }
                        } else { Spacer(Modifier.width(1.dp)) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("${today.monthValue}.${today.dayOfMonth} · 周${sunnyWeek[today.dayOfWeek.value - 1]}", fontSize = 9.sp, color = Sunny.Muted, fontWeight = FontWeight.SemiBold)
                            Surface(onClick = onMe, shape = CircleShape, color = Sunny.Blue, shadowElevation = 4.dp, modifier = Modifier.size(30.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(initial, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk)
                                }
                            }
                        }
                    }

                    @Composable fun head() {
                        Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                            Text("${displayName.uppercase(Locale.ROOT)} · 晚上好", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp, color = Sunny.Muted)
                            if (running) {
                                Text("这一局，", fontSize = 38.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.8).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 5.dp))
                                Row(Modifier.padding(top = 0.dp)) {
                                    Text("我替你", fontSize = 38.sp, lineHeight = 41.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.8).sp, color = Sunny.Ink, modifier = Modifier.alignByBaseline())
                                    Text("记着。", fontSize = 42.sp, lineHeight = 41.sp, fontFamily = Sunny.SerifCn, fontStyle = FontStyle.Italic, color = Sunny.Blue, modifier = Modifier.alignByBaseline())
                                }
                            } else {
                                Text("这一局，", fontSize = 38.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.8).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 5.dp))
                                Row {
                                    Text("一起", fontSize = 38.sp, lineHeight = 41.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.8).sp, color = Sunny.Ink, modifier = Modifier.alignByBaseline())
                                    Text("复盘吧。", fontSize = 42.sp, lineHeight = 41.sp, fontFamily = Sunny.SerifCn, fontStyle = FontStyle.Italic, color = Sunny.Blue, modifier = Modifier.alignByBaseline())
                                }
                            }
                            Text(
                                buildAnnotatedString {
                                    append(if (running) heroSub else "开局前启动记录，赛后回看")
                                    if (!running) withStyle(SpanStyle(color = Sunny.Ink, fontWeight = FontWeight.Bold)) { append("身份、相遇与会议") }
                                    if (!running) append("。")
                                },
                                fontSize = 11.sp, lineHeight = 15.sp, color = Sunny.Muted, fontWeight = FontWeight.Medium, letterSpacing = 0.sp,
                                modifier = Modifier.padding(top = 5.dp),
                            )
                        }
                    }

                    @Composable fun assist() {
                        Box(
                            Modifier.fillMaxWidth().padding(top = 8.dp).height(208.dp).sunnyCard(RoundedCornerShape(32.dp), 14.dp)
                                .clip(RoundedCornerShape(32.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF3B63FF), Color(0xFF2A50EF), Color(0xFF1E3DD0)))),
                        ) {
                            Box(Modifier.align(Alignment.TopEnd).offset(x = 46.dp, y = (-64).dp).size(190.dp).background(Sunny.Lemon, CircleShape))
                            Box(Modifier.align(Alignment.TopStart).offset(x = 230.dp, y = 17.dp).size(17.dp).background(Sunny.Coral, CircleShape))
                            // arch art
                            val arch = RoundedCornerShape(topStart = 93.dp, topEnd = 93.dp)
                            Box(
                                Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 10.dp).width(186.dp).height(176.dp)
                                    .clip(arch).border(2.dp, Color.White.copy(alpha = .55f), arch).background(Color(0xFFE9BE55)),
                            ) {
                                SunnyRoleImage("detective", Modifier.fillMaxSize(), hero = true, contentScale = ContentScale.Crop, alignment = BiasAlignment(0.30f, 0.04f))
                            }
                            Column(Modifier.align(Alignment.TopStart).padding(start = 17.dp, top = 15.dp).width(212.dp)) {
                                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .16f)).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(6.dp).background(if (running) Sunny.Mint else Sunny.Lemon, CircleShape))
                                    Text(if (running) "正在记录 · LOCAL" else "赛后复盘 · LOCAL", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                                Text(if (running) "这一局\n交给我。" else "回看这局\n的细节。", fontSize = 31.sp, lineHeight = 35.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.0).sp, color = Color.White, modifier = Modifier.padding(top = 14.dp))
                                val action=when(stage) {
                                    com.gooseassist.review.RecordStage.STARTING -> "正在启动"
                                    com.gooseassist.review.RecordStage.SAVING -> "正在保存"
                                    com.gooseassist.review.RecordStage.ACTIVE -> "结束记录"
                                    else -> "启动记录"
                                }
                                Row(Modifier.padding(top=12.dp).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                                    Surface(onClick=onToggle,shape=RoundedCornerShape(24.dp),
                                        enabled=stage==com.gooseassist.review.RecordStage.ACTIVE || !running,
                                        color=if(running) Sunny.Lemon else Sunny.Ink) {
                                        Row(Modifier.heightIn(min=48.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,
                                            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                            Text(action,fontSize=13.sp,fontWeight=FontWeight.ExtraBold,
                                                color=if(running)Sunny.Ink else Color.White)
                                            if(!running)GlyphIcon(LineGlyph.ARROW,tint=Sunny.Lemon,modifier=Modifier.size(13.dp))
                                        }
                                    }
                                    if(!running)Surface(onClick=onImport,color=Color.White,shape=RoundedCornerShape(24.dp)) {
                                        Box(Modifier.heightIn(min=48.dp).padding(horizontal=12.dp),contentAlignment=Alignment.Center) {
                                            Text("导入对局",color=Sunny.Ink,fontSize=12.sp,fontWeight=FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            // AUTO sticker
                            Box(Modifier.align(Alignment.TopEnd).padding(top = 11.dp, end = 14.dp).rotate(8f).size(48.dp).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (running) "REC" else "AUTO", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, lineHeight = 9.sp)
                                    Text(if (running) "识别" else "识别", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, lineHeight = 10.sp)
                                }
                            }
                            Row(
                                Modifier.align(Alignment.BottomEnd).padding(end = 15.dp, bottom = 14.dp).rotate(-3f)
                                    .background(Color.White, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
                            ) { Text("身份 · 同场 · 会议", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink) }
                        }
                        if(stage==com.gooseassist.review.RecordStage.ACTIVE) {
                            Surface(modifier=Modifier.fillMaxWidth().padding(top=10.dp),color=Sunny.Card,shape=RoundedCornerShape(18.dp)) {
                                Box(Modifier.padding(horizontal=14.dp)) { MeetingSpeechControls() }
                            }
                        }
                    }

                    @Composable fun tiles() {
                        Row(Modifier.fillMaxWidth().padding(top = 9.dp).height(78.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            SunnyStatTile(
                                Modifier.weight(1.25f), label = "真实对局", value = totals.games.toString().padStart(2, '0'), unit = "局",
                                foot = "${totals.days} 天 · ${sunnyDurationCn(totals.totalMs)}", bg = Sunny.Card, mark = "",
                            )
                            SunnyStatTile(
                                Modifier.weight(1f), label = "已判胜负", value = totals.settled.toString().padStart(2, '0'), unit = "次",
                                foot = "${totals.wins} 胜 · ${totals.settled - totals.wins} 负", bg = Sunny.Lilac, mark = totals.settled.toString().padStart(2, '0'),
                            )
                            SunnyStatTile(
                                Modifier.weight(1f), label = "会议", value = totals.meetings.toString().padStart(2, '0'), unit = "次",
                                foot = "${totals.days} 个对局日", bg = Sunny.Apricot, mark = totals.meetings.toString().padStart(2, '0'),
                            )
                        }
                    }

                    @Composable fun recent() {
                        if (latest == null) return
                        Column(Modifier.fillMaxWidth().padding(top = 9.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text("最近一局", fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp, color = Sunny.Ink)
                                    Text("LAST CASE", fontSize = 8.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                                }
                                Text("全部战绩 →", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Sunny.Blue, modifier = Modifier.clickable { onTab(1) }.padding(bottom = 1.dp))
                            }
                            Surface(onClick = { onGame(latest.row.game.id) }, shape = RoundedCornerShape(25.dp), color = Sunny.Card, shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                Row(Modifier.fillMaxWidth().height(108.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${sunnyDateLabel(latest)} · ${sunnyTime(latest.row.game.startedAt)} · ${latest.row.mapName ?: "地图"}", fontSize = 8.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
                                        Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(Modifier.size(31.dp).background(Sunny.BlueSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                                SunnyRoleImage(latest.row.game.myRole, Modifier.size(24.dp))
                                            }
                                            Text(latest.row.roleName ?: "本局身份", fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp, color = Sunny.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(
                                            listOfNotNull(
                                                latest.row.seat?.let { "${it}号 $displayName" } ?: latest.row.game.playerCount.takeIf { it > 0 }?.let { "经典-$it 人" },
                                                "${latest.row.rounds} 轮", sunnyWinnerText(latest.winner),
                                            ).joinToString(" · "),
                                            fontSize = 9.sp, lineHeight = 12.sp, color = Sunny.Muted, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Box(Modifier.size(47.dp).background(Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                            SunnyRoleImage(sunnyWinnerRoleId(latest.winner), Modifier.size(32.dp))
                                        }
                                        Text(sunnyWinnerText(latest.winner) ?: "结算待补", fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.padding(top = 4.dp), maxLines = 1)
                                        Text(sunnyWinnerSub(latest) ?: "本局", fontSize = 7.5.sp, color = Sunny.Muted, modifier = Modifier.padding(top = 1.dp), maxLines = 1)
                                    }
                                    Box(Modifier.width(74.dp).height(92.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1242)).border(1.dp, Color.White.copy(alpha = .35f), RoundedCornerShape(16.dp))) {
                                        SunnyMapImage(latest.row.mapName, Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }

                    @Composable fun week(expanded: Boolean) {
                        val activeDates = remember(rows, today) {
                            rows.filter { !it.row.game.training && !it.row.game.sample && it.row.game.endedAt != null }
                                .map { Instant.ofEpochMilli(it.row.game.startedAt).atZone(ZoneId.systemDefault()).toLocalDate() }
                                .toSet()
                        }
                        val days = remember(activeDates, today) { (29 downTo 0).map { today.minusDays(it.toLong()) } }
                        val activeCount = remember(days, activeDates) { days.count { it in activeDates } }
                        if (!expanded) {
                            Row(Modifier.fillMaxWidth().padding(top = 9.dp).height(56.dp).sunnyCard(RoundedCornerShape(21.dp), 8.dp).clip(RoundedCornerShape(21.dp)).background(Sunny.Card).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.width(50.dp)) {
                                    Text("近30天", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                                    Text("LAST 30D", fontSize = 6.5.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, letterSpacing = .2.sp, modifier = Modifier.padding(top = 1.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    for (r in 0 until 2) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            for (c in 0 until 15) {
                                                val date = days[r * 15 + c]
                                                val active = date in activeDates
                                                val isToday = date == today
                                                Box(
                                                    Modifier.size(10.dp)
                                                        .background(if (active) Sunny.Blue else Color(0xFFE4EAF7), CircleShape)
                                                        .then(if (isToday) Modifier.border(1.2.dp, Sunny.Ink, CircleShape) else Modifier),
                                                )
                                            }
                                        }
                                        if (r == 0) Spacer(Modifier.height(3.dp))
                                    }
                                    Text(
                                        "${sunnyDate.format(days.first())}–${sunnyDate.format(today)} · $activeCount 个对局日",
                                        fontSize = 6.5.sp, lineHeight = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxWidth().padding(top = 9.dp).height(216.dp).sunnyCard(RoundedCornerShape(24.dp), 8.dp).clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text("近30天", fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                                        Text("LAST 30D", fontSize = 7.sp, fontFamily = Sunny.Grotesk, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, letterSpacing = .3.sp, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                                    }
                                    Text("$activeCount 个对局日", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue)
                                }
                                Column(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                                    for (r in 0 until 5) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            for (c in 0 until 6) {
                                                val date = days[r * 6 + c]
                                                val active = date in activeDates
                                                val isToday = date == today
                                                Column(Modifier.width(38.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                    Box(
                                                        Modifier.size(10.dp)
                                                            .background(if (active) Sunny.Blue else Color(0xFFE4EAF7), CircleShape)
                                                            .then(if (isToday) Modifier.border(1.2.dp, Sunny.Ink, CircleShape) else Modifier),
                                                    )
                                                    Text(sunnyDate.format(date), fontSize = 6.5.sp, lineHeight = 9.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, color = if (active) Sunny.Ink else Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${sunnyDate.format(days.first())}–${sunnyDate.format(today)}", fontSize = 7.sp, fontWeight = FontWeight.SemiBold, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
                                    Text("蓝 = 对局日 · 黑环 = 今天", fontSize = 7.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                                }
                            }
                        }
                    }

                    if (wide) {
                        Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            Column(Modifier.weight(1.05f)) { head(); assist(); tiles() }
                            Column(Modifier.weight(1f)) { recent(); week(true) }
                        }
                    } else {
                        head(); assist(); tiles(); recent(); week(false)
                    }
                }
            }
        }
    }
}

@Composable
private fun SunnyStatTile(modifier: Modifier, label: String, value: String, unit: String, foot: String, bg: Color, mark: String) {
    Box(
        modifier.height(78.dp).sunnyCard(RoundedCornerShape(22.dp), 6.dp).clip(RoundedCornerShape(22.dp)).background(bg),
    ) {
        if (mark.isNotBlank()) {
            Box(Modifier.align(Alignment.BottomEnd).offset(x = 14.dp, y = 14.dp).size(56.dp).background(Color.White.copy(alpha = .42f), CircleShape), contentAlignment = Alignment.Center) {
                Text(mark, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Color(0x66121620), modifier = Modifier.offset(x = (-7).dp, y = (-7).dp))
            }
        }
        Column(Modifier.padding(start = 12.dp, top = 8.dp, end = 8.dp)) {
            Text(label, fontSize = 8.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, color = if (bg == Sunny.Card) Sunny.Muted else Color(0x99121620))
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 27.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, letterSpacing = (-1).sp, color = Sunny.Ink)
                Text(unit, fontSize = 8.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, color = if (bg == Sunny.Card) Sunny.Muted else Color(0x99121620), modifier = Modifier.padding(start = 3.dp, bottom = 3.dp))
            }
            Text(foot, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.Medium, color = if (bg == Sunny.Card) Sunny.Muted else Color(0x99121620), modifier = Modifier.padding(top = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
