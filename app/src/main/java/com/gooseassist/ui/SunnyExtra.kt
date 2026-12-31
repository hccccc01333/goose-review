@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.BuildConfig
import com.gooseassist.analysis.RoleInsight
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.roles.RoleInfo
import com.gooseassist.detect.Phase
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.launch

/* ============================== ME ============================== */

@Composable
internal fun SunnyMeScreen(
    onOpenAiSettings: () -> Unit,
    onOpenAgent: () -> Unit,
    onOpenSkillManual: () -> Unit,
    onOpenMapKnowledge: () -> Unit,
    onOpenRoleFeatures: () -> Unit = {},
) {
    var help by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<ReviewHelp?>(null) }
    help?.let { ReviewHelpDialog(it, onClose = { help = null }) }
    val selfName by AssistRuntime.selfName.collectAsStateWithLifecycle()
    val name = selfName ?: "我的复盘"
    val initial = name.take(1).uppercase()
    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 760.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 8.dp, bottom = 24.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CLUB MEMBER", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Text("本机数据 · 只保存在这台设备", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("我的设置", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.weight(1f))
                        Box(Modifier.padding(bottom = 4.dp).size(58.dp).shadow(9.dp, CircleShape, clip = false).background(Sunny.Blue, CircleShape), contentAlignment = Alignment.Center) {
                            Text(initial, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Color.White)
                        }
                    }

                    Row(Modifier.fillMaxWidth().padding(top = 12.dp).shadow(8.dp, RoundedCornerShape(26.dp), clip = false).clip(RoundedCornerShape(26.dp)).background(Sunny.Card).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(56.dp).background(Sunny.BlueSoft, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                            Text(initial, fontSize = 28.sp, lineHeight = 30.sp, fontWeight = FontWeight.Black, fontFamily = Sunny.Grotesk, color = Sunny.Blue)
                        }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(name, fontSize = 21.sp, lineHeight = 24.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Box(Modifier.size(7.dp).background(Sunny.Mint, CircleShape))
                            }
                            Text(if (selfName != null) "鹅鸭游戏昵称 · 本机保存" else "本地识别 · 不连接游戏账号", fontSize = 9.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp))
                        }
                        Text("＃${initial}", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
                    }

                    @Composable fun sectionTitle(title: String, en: String) {
                        Row(Modifier.fillMaxWidth().padding(top = 15.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp, color = Sunny.Ink)
                            Text(en, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp, fontFamily = Sunny.Grotesk, color = Sunny.Muted, modifier = Modifier.padding(start = 6.dp, bottom = 2.dp))
                        }
                    }
                    @Composable fun menuCard(rows: List<@Composable () -> Unit>) {
                        Column(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Card)) {
                            rows.forEachIndexed { i, row ->
                                row()
                                if (i < rows.lastIndex) HorizontalDivider(color = Sunny.Line, thickness = .5.dp, modifier = Modifier.padding(start = 58.dp, end = 14.dp))
                            }
                        }
                    }
                    @Composable fun menuRow(glyph: LineGlyph, tint: Color, title: String, subtitle: String, onClick: (() -> Unit)? = null) {
                        val base = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 11.dp)
                        Row(base, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                            Box(Modifier.size(33.dp).background(tint.copy(alpha = .16f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                GlyphIcon(glyph, tint = tint, modifier = Modifier.size(16.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(title, fontSize = 12.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                                Text(subtitle, fontSize = 8.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (onClick != null) GlyphIcon(LineGlyph.ARROW, tint = Sunny.Muted, modifier = Modifier.size(12.dp))
                        }
                    }

                    sectionTitle("复盘资料", "TOOLS & LIBRARY")
                    menuCard(listOf(
                        { menuRow(LineGlyph.BOOK, Sunny.Blue, "技能手册", "角色机制、判定与克制关系", onOpenSkillManual) },
                        { menuRow(LineGlyph.MAP, Color(0xFF1D9A78), "地图资料", "地图、房间与区域", onOpenMapKnowledge) },
                    ))
                    sectionTitle("使用与反馈", "HELP")
                    menuCard(listOf(
                        { menuRow(LineGlyph.RECORD, Sunny.Blue, "使用指南", "启动记录、导入和查看复盘") { help = ReviewHelp.Guide } },
                        { menuRow(LineGlyph.LOCK, Sunny.Blue, "隐私与数据", "屏幕共享、会议转写和本地存储") { help = ReviewHelp.Privacy } },
                        { menuRow(LineGlyph.TOOLS, Color(0xFF167660), "问题反馈", "整理后复制或分享反馈") { help = ReviewHelp.Feedback } },
                        { menuRow(LineGlyph.INFO, Sunny.Apricot, "版本", "对局手记 ${BuildConfig.VERSION_NAME}") },
                    ))
                    Text("所有对局数据只保存在本机。", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                }
            }
        }
    }
}

/* ============================== ROLE DETAIL ============================== */

@Composable
internal fun SunnyRoleDetailScreen(roleId: String, onBack: () -> Unit) {
    val role = ServiceLocator.rolesRepository.byId(roleId)
    val skill = ServiceLocator.skillManual.byId(roleId)
    val repo = ServiceLocator.gameRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val events = if (gameId != null) {
        repo.eventsOf(gameId!!).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else emptyList()
    val scope = rememberCoroutineScope()
    val position = skill?.attrs?.firstOrNull { it.first == "角色定位" }?.second

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 760.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 12.dp else 6.dp, bottom = 24.dp),
                ) {
                    if (role == null) {
                        Column(Modifier.fillMaxWidth().padding(top = 12.dp).shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(16.dp)) {
                            Text("找不到该角色", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                        }
                        return@Column
                    }
                    val mode = sunnyRoleMode(role.id)
                    val heroShape = RoundedCornerShape(30.dp)
                    val special = role.id in setOf("lover", "grandpa", "jinji") &&
                        CareerArt(role.id, true) == null && CareerArt(role.id, false) == null
                    Box(Modifier.fillMaxWidth().height(184.dp).shadow(14.dp, heroShape, clip = false).clip(heroShape).background(Color(0xFF141A44))) {
                        if (!special) SunnyRoleImage(role.id, Modifier.matchParentSize(), hero = true, contentScale = ContentScale.Crop, alignment = BiasAlignment(.30f, .05f))
                        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color(0xE6080A24), Color(0x99101230), Color(0x22101230)))))
                        if (special) {
                            Box(Modifier.align(Alignment.CenterEnd).padding(end = 24.dp).size(108.dp).background(Sunny.Lilac.copy(alpha = .22f), CircleShape).border(2.dp, Sunny.Lemon, CircleShape), contentAlignment = Alignment.Center) {
                                Text(when (role.id) { "lover" -> "恋"; "grandpa" -> "爷"; else -> "锦" }, fontSize = 46.sp, fontWeight = FontWeight.Black, color = Sunny.Lemon)
                            }
                        }
                        Column(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 14.dp)) {
                            Column(Modifier.background(Color.White.copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                                Text(sunnyFactionName(role.faction), fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                if (mode != null) Text(mode, fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Lemon, modifier = Modifier.padding(top = 2.dp))
                            }
                            Text(role.name, fontSize = 32.sp, lineHeight = 35.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp, color = Color.White, modifier = Modifier.padding(top = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!position.isNullOrBlank()) Text(position, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = .78f), modifier = Modifier.padding(top = 5.dp))
                        }
                        Box(Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp).background(Sunny.Lemon, RoundedCornerShape(15.dp)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                            Text(if (mode != null) "限时/模式角色" else "经典主线", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                        }
                    }

                    Column(Modifier.fillMaxWidth().padding(top = 10.dp).shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                        Text("角色提示", fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
                        Text(role.tips, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.padding(top = 5.dp))
                    }

                    if (gameId != null && role.assists.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(24.dp))) {
                            RoleAssistCard(
                                role = role,
                                events = events,
                                onRecord = { label, detail ->
                                    val snapshot = AssistRuntime.timer.value
                                    val offset = snapshot.roundElapsedAt(SystemClock.elapsedRealtime())
                                    val roundIndex = if (snapshot.phase == Phase.MEETING) snapshot.meetingCount else snapshot.meetingCount + 1
                                    scope.launch {
                                        repo.addEvent(
                                            gameId!!, EventType.MANUAL_NOTE.name, roundIndex, offset, System.currentTimeMillis(),
                                            "【${role.name}·$label】$detail",
                                        )
                                    }
                                },
                            )
                        }
                    }

                    val insights = RoleInsight.analyze(role.id, role.name, events, skill?.attrs ?: emptyList())
                    if (insights.isNotEmpty()) {
                        Text("专属分析", fontSize = 18.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            insights.forEach { insight ->
                                Text(insight, fontSize = 10.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.fillMaxWidth().shadow(5.dp, RoundedCornerShape(20.dp), clip = false).clip(RoundedCornerShape(20.dp)).background(Sunny.Card).padding(12.dp))
                            }
                        }
                    }

                    if (skill != null) {
                        val attrs = skill.attrs.filter { it.second.isNotBlank() }
                        if (attrs.isNotEmpty()) {
                            Text("完整机制", fontSize = 18.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                            Column(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(horizontal = 13.dp, vertical = 5.dp)) {
                                attrs.forEachIndexed { index, (key, value) ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                        Text(key, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.width(76.dp))
                                        Text(value, fontSize = 10.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.weight(1f))
                                    }
                                    if (index < attrs.lastIndex) HorizontalDivider(color = Sunny.Line, thickness = .5.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
