@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.GameMapBitmaps
import com.gooseassist.assist.RoutePoint
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale

/* ============================== SUNNY DEEP REVIEW ============================== */

private val DeepDateFmt = DateTimeFormatter.ofPattern("M.d", Locale.CHINA)
private val DeepTabs = listOf("总览", "停留热区", "结算名单", "技能现场")
private val DeepGreen = Color(0xFF203A2D)
private val DeepDwellAccents = listOf(
    Sunny.Blue, Sunny.Coral, Sunny.Apricot, Sunny.Mint,
    Sunny.Lemon, Sunny.Lilac, Sunny.Sky, Sunny.BlueSoft,
)

/**
 * Sunny 深度复盘：只读本机已保存的路线、停留、结算与技能记录。
 * 不打开旧版 GameRouteScreen / ReviewCorrectionScreen，也不回放会议原话。
 */
@Composable
internal fun SunnyReviewDeepScreen(gameId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val session = LocalNotebook.current?.sessions?.firstOrNull { it.game.id == gameId }
    var attempt by remember(gameId) { mutableIntStateOf(0) }
    val load by produceState<DigestLoad>(DigestLoad.Loading, gameId, session, attempt) {
        val current = session
        value = if (current == null) {
            DigestLoad.Empty
        } else {
            withContext(Dispatchers.IO) {
                try {
                    DigestLoad.Ready(buildMatchDigest(appContext, current))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DigestLoad.Failed(e.message?.takeIf { it.isNotBlank() } ?: "这一局的路线、停留与结算暂时读不出来")
                }
            }
        }
    }
    var tabIndex by rememberSaveable(gameId) { mutableIntStateOf(0) }
    val safeTab = tabIndex.coerceIn(0, DeepTabs.lastIndex)

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 780.dp else 480.dp).fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 22.dp)
                        .padding(top = if (wide) 14.dp else 8.dp, bottom = 26.dp),
                ) {
                    // 顶部 eyebrow + 本机状态
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "CLUB DEEP REVIEW",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = .6.sp,
                            fontFamily = Sunny.Grotesk,
                            color = Sunny.Ink,
                        )
                        Spacer(Modifier.weight(1f))
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Sunny.Card)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.size(6.dp).background(Sunny.Blue, CircleShape))
                            Text("本机记录", fontSize = 8.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = Sunny.Ink)
                        }
                    }

                    // 标题
                    val titleSize = if (wide) 44.sp else 36.sp
                    val titleLine = if (wide) 48.sp else 40.sp
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "深度复盘",
                            fontSize = titleSize,
                            lineHeight = titleLine,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-1.5).sp,
                            color = Sunny.Ink,
                            modifier = Modifier.alignByBaseline(),
                        )
                        Text(
                            text = "deep review",
                            fontSize = if (wide) 17.sp else 15.sp,
                            fontFamily = Sunny.SerifItalic,
                            fontStyle = FontStyle.Italic,
                            color = Sunny.Muted,
                            modifier = Modifier.padding(start = 8.dp).alignByBaseline(),
                        )
                    }
                    val ready = load as? DigestLoad.Ready
                    if (ready != null) {
                        val d = ready.digest
                        Text(
                            "${d.session.date.format(DeepDateFmt)} · ${d.mapName} · ${d.roleLabel} · ${d.rounds.size} 轮 · ${d.meetingRounds.size} 次会议",
                            fontSize = 10.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Sunny.Muted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    } else {
                        Text(
                            "只读本机已保存的这局记录",
                            fontSize = 10.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Sunny.Muted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    // 四个切换 tab
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        DeepTabs.forEachIndexed { index, label ->
                            val selected = safeTab == index
                            Row(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (selected) Sunny.Ink else Sunny.Card)
                                    .then(if (selected) Modifier else Modifier.border(1.dp, Sunny.Line, RoundedCornerShape(50)))
                                    .clickable { tabIndex = index }
                                    .padding(horizontal = 15.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (selected) Box(Modifier.size(5.dp).background(Sunny.Lemon, CircleShape))
                                Text(
                                    text = label,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                                    color = if (selected) Color.White else Sunny.Ink,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // 内容
                    Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        when (val state = load) {
                            DigestLoad.Loading -> SunnyDeepNotice(
                                title = "正在整理这局的路线、停留与结算…",
                                subtitle = "路线点、停留与结算名单正在从本机记录里汇总。",
                                accent = Sunny.Lemon,
                                tag = "读",
                            )
                            DigestLoad.Empty -> SunnyDeepNotice(
                                title = "这局还没有可复盘的已保存记录",
                                subtitle = "打完一局并保存记录后，这里会按轮回看路线、停留与结算。",
                                accent = Sunny.BlueSoft,
                                tag = "空",
                            )
                            is DigestLoad.Failed -> SunnyDeepFailure(state.message) { attempt += 1 }
                            is DigestLoad.Ready -> SunnyDeepReady(state.digest, safeTab, wide)
                        }
                    }

                    // 底部只读口径
                    Text(
                        text = "这里只使用已保存的路线、停留、结算和技能记录；会议原话回放与识别纠错已移除。",
                        fontSize = 8.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Sunny.Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, start = 4.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SunnyDeepReady(digest: MatchDigest, tabIndex: Int, wide: Boolean) {
    val report = remember(digest) { runCatching { buildSingleGameReport(digest) }.getOrNull() }
    val terrainSeries = remember(digest) { buildTerrainSeries(digest) }
    val terrainRounds = remember(report) {
        report?.rounds?.map { it.round }.orEmpty().ifEmpty { digest.rounds.ifEmpty { listOf(1) } }
    }
    when (tabIndex) {
        0 -> SunnyDeepOverviewTab(digest, report, wide)
        1 -> SunnyDeepDwellTab(digest, report, terrainSeries, terrainRounds)
        2 -> SunnyDeepRosterTab(digest)
        else -> SunnyDeepSkillsTab(report)
    }
}

/* ------------------------------ 共用小件 ------------------------------ */

@Composable
private fun SunnyDeepNotice(
    title: String,
    subtitle: String? = null,
    accent: Color = Sunny.BlueSoft,
    tag: String = "·",
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().shadow(8.dp, shape, clip = false).clip(shape).background(Sunny.Card)
            .padding(horizontal = 18.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(46.dp).background(accent, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Text(
                text = tag,
                fontSize = 18.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Black,
                color = Sunny.Ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        Text(
            text = title,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Sunny.Ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontSize = 9.5.sp,
                lineHeight = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Sunny.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

@Composable
private fun SunnyDeepFailure(message: String, onRetry: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().shadow(8.dp, shape, clip = false).clip(shape).background(Sunny.Card)
            .padding(horizontal = 18.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(46.dp).background(Sunny.Coral.copy(alpha = .22f), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Text(
                text = "!",
                fontSize = 20.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Black,
                fontFamily = Sunny.Grotesk,
                color = Sunny.Coral,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            text = "这局的记录暂时没有读出来",
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Sunny.Ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = message,
            fontSize = 9.5.sp,
            lineHeight = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Sunny.Muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 5.dp),
        )
        Box(
            Modifier.padding(top = 14.dp).clip(RoundedCornerShape(50)).background(Sunny.Blue)
                .clickable(onClick = onRetry).padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "重试",
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SunnyDeepSection(title: String, italic: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = title,
                fontSize = 20.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-.6).sp,
                color = Sunny.Ink,
                modifier = Modifier.alignByBaseline(),
            )
            Text(
                text = italic,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                fontFamily = Sunny.SerifItalic,
                fontStyle = FontStyle.Italic,
                color = Sunny.Muted,
                modifier = Modifier.padding(start = 6.dp).alignByBaseline(),
            )
        }
        if (trailing != null) {
            Text(
                text = trailing,
                fontSize = 8.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = Sunny.Grotesk,
                letterSpacing = .6.sp,
                color = Sunny.Blue,
                modifier = Modifier.alignByBaseline(),
            )
        }
    }
}

/* ------------------------------ 总览 ------------------------------ */

private data class SunnyDeepMetric(val label: String, val value: String, val tag: String, val accent: Color)

@Composable
private fun SunnyDeepMetricCard(metric: SunnyDeepMetric, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.shadow(6.dp, shape, clip = false).clip(shape).background(Sunny.Card)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(24.dp).background(metric.accent, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Text(
                    text = metric.tag,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Black,
                    color = Sunny.Ink,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            Box(Modifier.size(6.dp).background(metric.accent, CircleShape))
        }
        Text(
            text = metric.value,
            fontSize = 24.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = Sunny.Grotesk,
            color = Sunny.Ink,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = metric.label,
            fontSize = 9.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Sunny.Muted,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

@Composable
private fun SunnyDeepOverviewTab(digest: MatchDigest, report: SingleGameReport?, wide: Boolean) {
    val rawEncounters = report?.encounterCount ?: 0
    val metrics = listOf(
        SunnyDeepMetric("轮数", digest.rounds.size.toString(), "轮", Sunny.BlueSoft),
        SunnyDeepMetric("会议", digest.meetingRounds.size.toString(), "会", Sunny.Lilac),
        SunnyDeepMetric("原始相遇", rawEncounters.toString(), "遇", Sunny.Apricot),
        SunnyDeepMetric("记录技能数", (report?.skillInfoCount ?: 0).toString(), "技", Sunny.Mint),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                metrics.forEach { m -> SunnyDeepMetricCard(m, Modifier.weight(1f)) }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.take(2).forEach { m -> SunnyDeepMetricCard(m, Modifier.weight(1f)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.drop(2).forEach { m -> SunnyDeepMetricCard(m, Modifier.weight(1f)) }
                }
            }
        }
        Text(
            "原始相遇 $rawEncounters 次。数据页对每局内的号码去重，不同对局的同号分别计入。",
            fontSize = 8.5.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Sunny.Muted,
        )
        val speech = remember(digest) {
            digest.events.map { it.roundIndex }.distinct().sorted().mapNotNull { round ->
                val log = com.gooseassist.assist.MeetingSpeechLog.read(round, digest.events)
                if (log.empty) null else round to log
            }
        }
        if (speech.isNotEmpty()) {
            SunnyDeepSection(title = "会议发言", italic = "speech")
            for ((round, log) in speech) {
                var expanded by remember(digest, round) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().background(Sunny.Card, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("第 ${round} 轮  ·  ${log.phrases.size} 段文字", color = Sunny.Ink, fontWeight = FontWeight.Bold)
                    if (log.order.isNotEmpty()) Text("轮麦  "+log.sequence, color = Sunny.Muted, fontSize = 13.sp)
                    if (log.phrases.isEmpty()) Text("只记录到轮麦提示，没有发言正文", color = Sunny.Muted, fontSize = 13.sp)
                    else {
                        androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "收起正文" else "按时间查看发言")
                        }
                        if (expanded) for (phrase in log.phrases) Text(phrase, color = Sunny.Ink, fontSize = 14.sp)
                    }
                }
            }
        }
        val rounds = report?.rounds.orEmpty()
        if (rounds.isEmpty() || rounds.none { it.areas.isNotEmpty() }) {
            SunnyDeepNotice(
                title = "这局还没有可按轮回看的数据",
                subtitle = "路线采样按轮归类后会出现在这里；当前只有保存到的轮次或会议记录。",
                accent = Sunny.Apricot,
                tag = "路",
            )
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                SunnyDeepSection(title = "路线速览", italic = "route recap", trailing = "${rounds.size} ROUNDS")
                rounds.forEach { round -> SunnyDeepRoundCard(round) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SunnyDeepRoundCard(round: RoundStory) {
    val shape = RoundedCornerShape(23.dp)
    val odd = round.round % 2 == 1
    Column(
        Modifier.fillMaxWidth().shadow(7.dp, shape, clip = false).clip(shape).background(Sunny.Card)
            .padding(start = 13.dp, end = 13.dp, top = 11.dp, bottom = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(34.dp).background(if (odd) Sunny.BlueSoft else Sunny.Lemon, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = round.round.toString().padStart(2, '0'),
                    fontSize = 14.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = Sunny.Grotesk,
                    color = if (odd) Sunny.Blue else Sunny.Ink,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("第${round.round}轮", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                    if (round.hasMeeting) {
                        Box(
                            Modifier.padding(start = 6.dp).clip(RoundedCornerShape(8.dp)).background(Sunny.Lemon)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("召开会议", fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, color = Sunny.Ink, maxLines = 1)
                        }
                    }
                }
                Text(
                    "路线 ${TimeFmt.mmss(round.spanMs)}",
                    fontSize = 8.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = Sunny.Grotesk,
                    color = Sunny.Muted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (round.info.isNotEmpty()) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(Sunny.Bg).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("${round.info.size} 条现场", fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, maxLines = 1)
                }
            }
        }

        Text(
            "路线区域",
            fontSize = 8.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Sunny.Muted,
            letterSpacing = .3.sp,
            modifier = Modifier.padding(top = 11.dp),
        )
        val areasText = if (round.areas.isEmpty()) {
            "路线区域暂无"
        } else {
            round.areas.take(7).joinToString(" → ") + if (round.areas.size > 7) " …" else ""
        }
        Text(
            text = areasText,
            fontSize = 10.sp,
            lineHeight = 15.sp,
            fontWeight = if (round.areas.isEmpty()) FontWeight.SemiBold else FontWeight.Bold,
            color = if (round.areas.isEmpty()) Sunny.Muted else Sunny.Ink,
            modifier = Modifier.padding(top = 3.dp),
        )

        Row(Modifier.padding(top = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("原始相遇", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Muted, letterSpacing = .3.sp)
            if (round.encounters.isNotEmpty()) {
                Text(
                    " · ${round.encounters.size}",
                    fontSize = 8.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = Sunny.Grotesk,
                    color = Sunny.Muted,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
        if (round.encounters.isEmpty()) {
            Text(
                "本轮没有相遇记录",
                fontSize = 8.5.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Sunny.Muted,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                round.encounters.forEach { encounter ->
                    Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(Sunny.Bg).padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            Modifier.size(6.dp).background(if (encounter.fromSettlement) Sunny.Apricot else Sunny.Coral, CircleShape),
                        )
                        Text("${encounter.seat}号", fontSize = 8.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, maxLines = 1)
                        Text(TimeFmt.mmss(encounter.ms), fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Muted, maxLines = 1)
                        Text(
                            encounter.place.ifBlank { "地点暂无" },
                            fontSize = 8.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Sunny.Ink.copy(alpha = .72f),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (round.info.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().padding(top = 11.dp).height(1.dp).background(Sunny.Line))
            Text(
                "技能与现场 · 前 ${minOf(4, round.info.size)} 条",
                fontSize = 8.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Sunny.Muted,
                letterSpacing = .3.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
            round.info.take(4).forEach { item ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        TimeFmt.mmss(item.ms),
                        fontSize = 9.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = Sunny.Grotesk,
                        color = Sunny.Blue,
                        modifier = Modifier.width(36.dp),
                    )
                    Text(
                        item.text,
                        fontSize = 9.5.sp,
                        lineHeight = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Sunny.Ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        item.place?.takeIf { it.isNotBlank() } ?: "地点暂无",
                        fontSize = 8.sp,
                        lineHeight = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Sunny.Muted,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(max = 96.dp),
                    )
                }
            }
            if (round.info.size > 4) {
                Text(
                    "另有 ${round.info.size - 4} 条技能现场，可在「技能现场」查看。",
                    fontSize = 7.5.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Sunny.Muted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        } else {
            Text(
                "本轮没有记录到技能或现场信息",
                fontSize = 8.5.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Sunny.Muted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/* ------------------------------ 停留热区 ------------------------------ */

@Composable
private fun SunnyDeepDwellTab(
    digest: MatchDigest,
    report: SingleGameReport?,
    terrainSeries: List<TerrainSeries>,
    terrainRounds: List<Int>,
) {
    val dwell = report?.dwell.orEmpty()
    var viewMode by rememberSaveable { mutableIntStateOf(0) }
    val darkShape = RoundedCornerShape(24.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth().shadow(10.dp, darkShape, clip = false).clip(darkShape).background(DeepGreen)
                .padding(horizontal = 10.dp, vertical = 12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(Sunny.Lemon, CircleShape))
                    Text("停留地形", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = Modifier.padding(start = 6.dp))
                    Text(
                        "dwell terrain",
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        fontFamily = Sunny.SerifItalic,
                        fontStyle = FontStyle.Italic,
                        color = Sunny.Mint.copy(alpha = .9f),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                if (report != null) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .12f)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text("已记录 ${formatDwell(report.sampledMs)}", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = Sunny.Mint, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                listOf("3D 热区", "2D 路线").forEachIndexed { index, label ->
                    val selected = viewMode == index
                    Text(
                        label,
                        fontSize = 9.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (selected) Sunny.Ink else Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(if (selected) Sunny.Lemon else Color.White.copy(alpha = .12f))
                            .clickable { viewMode = index }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            if (viewMode == 0) {
                DwellTerrain3D(terrainSeries, terrainRounds, digest.map?.id, Modifier.fillMaxWidth().height(300.dp))
            } else {
                SunnyRoute2D(digest, Modifier.fillMaxWidth().height(300.dp))
            }
            Text(
                if (viewMode == 0) "柱高=同一轮同一连续采样段内的停留时长，采样缺口不补成停留。"
                else "彩色折线按轮次区分，圆点标出已记录的相遇号码；没有定位的片段不连线。",
                fontSize = 8.5.sp,
                lineHeight = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = .72f),
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 9.dp),
            )
            if (dwell.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 9.dp).clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = .08f)).padding(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    Text(
                        "这局没有可计算的连续路线采样，停留时间暂不显示。",
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White.copy(alpha = .9f),
                    )
                }
            }
        }

        if (dwell.isNotEmpty()) {
            val whiteShape = RoundedCornerShape(24.dp)
            Column(
                Modifier.fillMaxWidth().shadow(8.dp, whiteShape, clip = false).clip(whiteShape).background(Sunny.Card)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "区域停留",
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-.4).sp,
                            color = Sunny.Ink,
                            modifier = Modifier.alignByBaseline(),
                        )
                        Text(
                            "where you stayed",
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            fontFamily = Sunny.SerifItalic,
                            fontStyle = FontStyle.Italic,
                            color = Sunny.Muted,
                            modifier = Modifier.padding(start = 6.dp).alignByBaseline(),
                        )
                    }
                    Text(
                        "前 ${minOf(8, dwell.size)} 个区域",
                        fontSize = 8.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Sunny.Muted,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                val top = dwell.take(8)
                top.forEachIndexed { index, area ->
                    Column(Modifier.fillMaxWidth().padding(top = if (index == 0) 12.dp else 10.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier.size(24.dp).background(if (index == 0) Sunny.Blue else Sunny.Ink, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    (index + 1).toString(),
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = Sunny.Grotesk,
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                area.area,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Sunny.Ink,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                formatDwell(area.ms),
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = Sunny.Grotesk,
                                color = Sunny.Ink,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Text(
                    "共采样 ${formatDwell(report?.sampledMs ?: dwell.sumOf { it.ms })} · 只统计同一轮同一连续采样段内不超过 5 秒的相邻采样点",
                    fontSize = 8.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Sunny.Muted,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

/* ------------------------------ 2D 行动路线 ------------------------------ */

@Composable
private fun SunnyRoute2D(digest: MatchDigest, modifier: Modifier) {
    val context = LocalContext.current.applicationContext
    val mapId = digest.map?.id
    val bitmap by produceState<Bitmap?>(null, mapId, digest.session.game.id) {
        value = withContext(Dispatchers.IO) {
            mapId?.let { runCatching { GameMapBitmaps.loadDisplay(context, it) }.getOrNull() }
        }
    }
    val palette = listOf(Sunny.Blue, Sunny.Coral, Color(0xFF1D9A78), Sunny.Apricot, Sunny.Violet)
    val rounds = remember(digest) { digest.points.map { it.round }.distinct().sorted().ifEmpty { listOf(1) } }
    Box(modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xFFF7FAFF))) {
        val bmp = bitmap
        if (bmp == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这局没有可用的地图底图", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
            }
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val map = bmp
                val scale = minOf(size.width / map.width, size.height / map.height)
                val ox = (size.width - map.width * scale) / 2f
                val oy = (size.height - map.height * scale) / 2f
                val canvas = drawContext.canvas.nativeCanvas
                val mapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = 228 }
                canvas.drawBitmap(map, null, RectF(ox, oy, ox + map.width * scale, oy + map.height * scale), mapPaint)
                fun px(p: RoutePoint) = ox + p.x * map.width * scale
                fun py(p: RoutePoint) = oy + p.y * map.height * scale
                val byRound = digest.points.groupBy { it.round }
                rounds.forEachIndexed { index, round ->
                    val pts = byRound[round].orEmpty().sortedBy { it.offsetMs }
                    if (pts.isEmpty()) return@forEachIndexed
                    val color = palette[index % palette.size].toArgb()
                    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color
                        style = Paint.Style.STROKE
                        strokeWidth = 2.6.dp.toPx()
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                    }
                    val path = Path()
                    var prev: RoutePoint? = null
                    pts.forEach { p ->
                        val x = px(p); val y = py(p)
                        if (prev == null) path.moveTo(x, y)
                        else if (p.segment == prev?.segment && p.breakBefore != true) path.lineTo(x, y)
                        else path.moveTo(x, y)
                        prev = p
                    }
                    canvas.drawPath(path, line)
                    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
                    canvas.drawCircle(px(pts.first()), py(pts.first()), 4.2.dp.toPx(), dot)
                    canvas.drawCircle(px(pts.last()), py(pts.last()), 3.2.dp.toPx(), dot)
                }
                val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
                val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 1.6.dp.toPx(); color = 0xFF121620.toInt()
                }
                val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFF121620.toInt(); textAlign = Paint.Align.CENTER; textSize = 8.5.sp.toPx()
                    typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                }
                digest.encounterMarks.forEach { mark ->
                    val p = mark.point ?: return@forEach
                    val seat = mark.moment.seat ?: return@forEach
                    val cx = px(p); val cy = py(p); val r = 8.5.dp.toPx()
                    canvas.drawCircle(cx, cy, r, white)
                    canvas.drawCircle(cx, cy, r, stroke)
                    val fm = label.fontMetrics
                    canvas.drawText(seat.toString(), cx, cy - (fm.ascent + fm.descent) / 2f, label)
                }
            }
            Row(
                Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = .90f)).padding(horizontal = 7.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rounds.take(5).forEachIndexed { index, round ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(palette[index % palette.size]))
                        Text("第${round}轮", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Ink)
                    }
                }
            }
        }
    }
}

/* ------------------------------ 结算名单 ------------------------------ */

private data class SunnyDeepSeat(val seat: Int, val name: String, val role: String, val state: Int = 0)

@Composable
private fun SunnyDeepRosterTab(digest: MatchDigest) {
    val gameId = digest.session.game.id
    val fromDigest = digest.roster.sortedBy { it.seat }
    val seats=fromDigest.map { player->
        SunnyDeepSeat(seat=player.seat,name=player.displayName?.takeIf {it.isNotBlank()} ?: "${player.seat} 号玩家",
            role=player.role?.takeIf {it.isNotBlank()} ?: "身份待标注",state=0)
    }
    if (seats.isEmpty()) {
        SunnyDeepNotice(
            title = "这局没有可用的赛后名单",
            subtitle = "赛后结算记录里还没有读到这一局的座位、昵称与身份。",
            accent = Sunny.Apricot,
            tag = "席",
        )
        return
    }
    val winnerSummary=digest.winner?.takeIf {it.isNotBlank()}?.let { sunnyWinnerText(it) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SunnyDeepSection(title = "结算名单", italic = "who was here", trailing = "${seats.size} SEATS")
        val winShape = RoundedCornerShape(22.dp)
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp).shadow(6.dp, winShape, clip = false).clip(winShape).background(Sunny.Card)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(38.dp).background(Sunny.Lemon, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Text(
                    "胜",
                    fontSize = 17.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Black,
                    color = Sunny.Ink,
                    textAlign = TextAlign.Center,
                )
            }
            Column(Modifier.weight(1f)) {
                Text("赢家摘要", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, letterSpacing = .5.sp)
                Text(
                        winnerSummary ?: "胜方暂无",
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Sunny.Ink,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (winnerSummary != null) "WINNER" else "—",
                fontSize = 8.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = Sunny.Grotesk,
                letterSpacing = .6.sp,
                color = Sunny.Blue,
            )
        }
        seats.forEach { seat -> SunnyDeepSeatRow(seat) }
        Row(
            Modifier.fillMaxWidth().padding(top = 3.dp, start = 2.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(5.dp).background(Sunny.Mint, CircleShape))
            Text(
                "名单来自赛后结算记录；‘已离开’不补具体角色名",
                fontSize = 8.5.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Sunny.Muted,
                modifier = Modifier.padding(start = 5.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SunnyDeepSeatRow(s: SunnyDeepSeat) {
    val isSelf = s.state == 1
    val isWinner = s.state == 2
    val isLeft = s.state == 3
    val shape = RoundedCornerShape(20.dp)
    val background = when {
        isSelf -> Sunny.Blue
        isWinner -> Sunny.Lemon.copy(alpha = .36f)
        isLeft -> Sunny.Coral.copy(alpha = .10f)
        else -> Sunny.Card
    }
    val nameColor = if (isSelf) Color.White else Sunny.Ink
    val roleColor = if (isSelf) Color.White.copy(alpha = .8f) else Sunny.Muted
    val ring = when {
        isSelf -> Sunny.Lemon
        isWinner -> Sunny.Blue
        isLeft -> Sunny.Coral
        else -> Sunny.Blue
    }
    val badgeBg = when {
        isSelf -> Sunny.Lemon
        isWinner -> Sunny.Card
        isLeft -> Sunny.Card
        else -> Sunny.BlueSoft
    }
    Row(
        Modifier.fillMaxWidth().shadow(if (isSelf || isWinner) 6.dp else 4.dp, shape, clip = false).clip(shape)
            .background(background).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 圆环座位号：数字/号字都居中
        Box(
            Modifier.size(38.dp).background(badgeBg, CircleShape).border(2.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${s.seat}号",
                fontSize = 10.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = Sunny.Grotesk,
                color = Sunny.Ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
            )
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = s.name,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = nameColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isWinner && !s.role.contains("胜者")) {
                    Box(
                        Modifier.padding(start = 6.dp).clip(RoundedCornerShape(8.dp)).background(Sunny.Lemon)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("胜者", fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, maxLines = 1)
                    }
                }
                if (isSelf) {
                    Box(
                        Modifier.padding(start = 6.dp).clip(RoundedCornerShape(8.dp)).background(Sunny.Lemon)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("你", fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, maxLines = 1)
                    }
                }
            }
            Text(
                text = s.role,
                fontSize = 9.5.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = roleColor,
                modifier = Modifier.padding(top = 2.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/* ------------------------------ 技能现场 ------------------------------ */

@Composable
private fun SunnyDeepSkillsTab(report: SingleGameReport?) {
    val entries = remember(report) {
        report?.rounds?.flatMap { round -> round.info.map { round.round to it } }.orEmpty()
    }
    val shown = entries.take(30)
    if (shown.isEmpty()) {
        SunnyDeepNotice(
            title = "这局还没有可展示的技能现场记录",
            subtitle = "技能、出刀与尸体记录会按回合出现在这里。",
            accent = Sunny.Mint,
            tag = "技",
        )
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SunnyDeepSection(title = "技能现场", italic = "skill scenes", trailing = "${entries.size} 条")
        shown.groupBy({ it.first }, { it.second }).forEach { (round, items) ->
            val shape = RoundedCornerShape(23.dp)
            Column(
                Modifier.fillMaxWidth().shadow(7.dp, shape, clip = false).clip(shape).background(Sunny.Card)
                    .padding(horizontal = 13.dp, vertical = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(26.dp).background(Sunny.BlueSoft, RoundedCornerShape(9.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                round.toString().padStart(2, '0'),
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = Sunny.Grotesk,
                                color = Sunny.Blue,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                        Text("第${round}轮", fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.padding(start = 7.dp))
                    }
                    Text("${items.size} 条", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                }
                items.forEachIndexed { index, item ->
                    if (index > 0) {
                        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(Sunny.Line))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Text(
                            TimeFmt.mmss(item.ms),
                            fontSize = 10.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = Sunny.Grotesk,
                            color = Sunny.Blue,
                            modifier = Modifier.width(38.dp),
                        )
                        val (label, tagBg, tagFg) = when (item.kind) {
                            "kill" -> Triple("出刀", Sunny.Coral, Sunny.Ink)
                            "body" -> Triple("尸体", Sunny.Apricot, Sunny.Ink)
                            "skills" -> Triple("技能", Sunny.BlueSoft, Sunny.Blue)
                            else -> Triple(item.kind.ifBlank { "记录" }, Sunny.Bg, Sunny.Muted)
                        }
                        Box(
                            Modifier.padding(top = 1.dp).clip(RoundedCornerShape(7.dp)).background(tagBg)
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        ) {
                            Text(label, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.ExtraBold, color = tagFg, maxLines = 1)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(item.text, fontSize = 10.5.sp, lineHeight = 14.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Ink)
                            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("第${round}轮", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                                Text(" · ", fontSize = 8.sp, lineHeight = 11.sp, color = Sunny.Muted)
                                Text(
                                    item.place?.takeIf { it.isNotBlank() } ?: "地点暂无",
                                    fontSize = 8.sp,
                                    lineHeight = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Sunny.Muted,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (entries.size > shown.size) {
            Text(
                "共 ${entries.size} 条记录，这里展示前 ${shown.size} 条。",
                fontSize = 8.5.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Sunny.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
        }
    }
}
