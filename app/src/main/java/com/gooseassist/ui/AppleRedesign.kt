package com.gooseassist.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.BuildConfig
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.GooseSessionOverview
import com.gooseassist.assist.GgdLocalDataStore
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.db.GameEntity
import com.gooseassist.detect.Phase
import com.gooseassist.util.TimeFmt
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Apple 风格重设计统一色板；不改旧页面的临时色板。 */
internal object Apple {
    val Background = Sunny.Bg
    val Rail = Sunny.Bg
    val Card = Sunny.Card
    val Label = Sunny.Ink
    val Secondary = Sunny.Muted
    val Tertiary = Color(0xFF98A2B6)
    val Blue = Sunny.Blue
    val BlueTint = Sunny.BlueSoft
    val Green = Color(0xFF26A36B)
    val Orange = Color(0xFFD97B2B)
    val Purple = Color(0xFF785CE0)
    val Teal = Color(0xFF1D9A78)
    val Pink = Sunny.Coral
    val Separator = Sunny.Line
    val Fill = Color(0xFFEBEFF8)
    val Border = Color(0x1A121620)
}

private val recordDateFormatter = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA)
private val todayFormatter = DateTimeFormatter.ofPattern("M月d日 · EEEE", Locale.CHINA)
private val weekdayNames = listOf("日", "一", "二", "三", "四", "五", "六")

private fun dateOf(epochMs: Long): LocalDate =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

/* ---------------- shared Apple components ---------------- */

@Composable
internal fun AppleRail(selected: Int, compact: Boolean, onSelect: (Int) -> Unit) {
    val haptic = rememberSlightHaptic()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val roleId by AssistRuntime.currentRoleId.collectAsStateWithLifecycle()
    val roles = ServiceLocator.rolesRepository
    Surface(
        modifier = Modifier.width(if (compact) 76.dp else 198.dp).fillMaxHeight(),
        color = Sunny.Bg,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = if (compact) 8.dp else 16.dp, vertical = if(compact) 4.dp else 16.dp),
            horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            if(!compact) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoleLabelBadge("goose", if (compact) 42.dp else 38.dp, framed = false)
                if (!compact) {
                    Column {
                        Text("GOOSE CLUB", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, letterSpacing = .4.sp, fontFamily = Sunny.Grotesk)
                        Text("对局手记", fontSize = 11.sp, color = Apple.Secondary)
                    }
                }
            }
            if(!compact)Spacer(Modifier.height(26.dp))
            appNavItems.forEachIndexed { index, item ->
                val active = selected == index
                Surface(
                    onClick = { haptic(); onSelect(index) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (active) Sunny.Blue else Color.Transparent,
                    contentColor = if (active) Color.White else Sunny.Muted,
                    modifier = Modifier.fillMaxWidth().semantics {contentDescription=item.label}.padding(vertical = 1.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = if (compact) 0.dp else 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(12.dp),
                    ) {
                        GlyphIcon(item.glyph, tint = if (active) Color.White else Sunny.Muted, modifier = Modifier.size(21.dp))
                        if (!compact) {
                            Text(item.label, fontSize = 15.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                        }
                    }
                }
            }
            if (!compact) {
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Sunny.Card,
                    shadowElevation = 1.dp,
                    border = BorderStroke(0.5.dp, Apple.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(13.dp)) {
                        Text("智能复盘", fontSize = 10.sp, color = Sunny.Muted, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(4.dp))
                        val capture by com.gooseassist.review.RecordControl.state.collectAsState()
                        Text(if (capture.busy) "记录中" else "本地分析",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=Sunny.Ink)
                        Text(
                            if(capture.busy)"回首页结束记录" else "首页启动或导入对局",
                            fontSize = 11.sp,
                            color = Apple.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("对局手记  "+com.gooseassist.BuildConfig.VERSION_NAME, fontSize = 10.sp, color = Apple.Tertiary)
            }
        }
    }
}

@Composable
internal fun AppleTabBar(selected: Int, onSelect: (Int) -> Unit) {
    val haptic = rememberSlightHaptic()
    Box(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(31.dp),
            color = Sunny.Card,
            shadowElevation = 10.dp,
            border = BorderStroke(0.5.dp, Sunny.Line),
            modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                appNavItems.forEachIndexed { index, item ->
                    val active = selected == index
                    Surface(
                        onClick = { haptic(); onSelect(index) },
                        shape = RoundedCornerShape(23.dp),
                        color = if (active) Sunny.Blue else Color.Transparent,
                        contentColor = if (active) Color.White else Sunny.Muted,
                        modifier = Modifier,
                    ) {
                        Row(
                            modifier = Modifier.height(43.dp).padding(horizontal = if (active) 13.dp else 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            GlyphIcon(item.glyph, tint = if (active) Color.White else Sunny.Muted, modifier = Modifier.size(14.dp))
                            Text(item.label, fontSize = 9.5.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppleRoleBadge(roleId: String?, size: Dp, modifier: Modifier = Modifier, framed: Boolean = true) {
    val art = CareerArt(roleId ?: "goose", hero = false)
    val background = if (framed) Brush.verticalGradient(listOf(Color(0xFFF7FAFF), Color(0xFFE7F0FF))) else SolidColor(Color.Transparent)
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(size * .28f))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(
                bitmap = art,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(if (framed) .78f else .94f),
            )
        } else {
            RoleLabelBadge(roleId ?: "goose", size * .78f, framed = false)
        }
    }
}

@Composable
private fun AppleChevron() {
    GlyphIcon(LineGlyph.ARROW, tint = Apple.Tertiary, modifier = Modifier.size(14.dp))
}

@Composable
internal fun ApplePageHeader(eyebrow: String, title: String, trailing: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(eyebrow, fontSize = 10.sp, color = Apple.Secondary, fontWeight = FontWeight.Bold, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk)
            Text(
                title,
                fontSize = 32.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-1.2).sp,
                color = Apple.Label,
            )
        }
        trailing()
    }
}

@Composable
internal fun AppleSectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Black, color = Apple.Label, letterSpacing = (-0.5).sp)
        if (action != null) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = Apple.Blue),
            ) {
                Text(action, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun AppleSegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val haptic = rememberSlightHaptic()
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Apple.Fill).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val active = selected == index
            Surface(
                onClick = { haptic(); onSelect(index) },
                shape = RoundedCornerShape(12.dp),
                color = if (active) Apple.Blue else Color.Transparent,
                shadowElevation = if (active) 1.dp else 0.dp,
                modifier = Modifier.weight(1f),
            ) {
                Box(Modifier.heightIn(min = 38.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) Apple.Label else Apple.Secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AppleCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(18.dp),
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = Apple.Card,
        shadowElevation = 2.dp,
        border = BorderStroke(0.5.dp, Apple.Border),
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
internal fun AppleInfoRow(
    glyph: LineGlyph,
    tint: Color,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val row: @Composable () -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = .12f)),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(glyph, tint = tint, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Apple.Label)
                if (subtitle != null) {
                    Text(subtitle, fontSize = 13.sp, color = Apple.Secondary, lineHeight = 17.sp)
                }
            }
            if (value != null) Text(value, fontSize = 13.sp, color = Apple.Tertiary)
            if (onClick != null) AppleChevron()
        }
    }
    if (onClick != null) {
        Box(Modifier.clickable(onClick = onClick)) { row() }
    } else {
        row()
    }
}

@Composable
private fun AppleStatStrip(realCount: Int, trainingCount: Int, favoriteRole: String?) {
    AppleCard(padding = PaddingValues(vertical = 14.dp, horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppleStat(" $realCount", "真实对局", Modifier.weight(1f))
            Box(Modifier.width(0.5.dp).height(40.dp).background(Apple.Separator))
            AppleStat(" $trainingCount", "单人训练", Modifier.weight(1f))
            Box(Modifier.width(0.5.dp).height(40.dp).background(Apple.Separator))
            AppleStat(favoriteRole ?: "—", "本命角色", Modifier.weight(1f), isText = true)
        }
    }
}

@Composable
internal fun AppleStat(value: String, label: String, modifier: Modifier = Modifier, isText: Boolean = false) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value.trim(),
            fontSize = if (isText) 16.sp else 26.sp,
            fontWeight = FontWeight.Bold,
            color = Apple.Label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(label, fontSize = 12.sp, color = Apple.Secondary)
    }
}

/* ---------------- Home ---------------- */

@Composable
internal fun AppleGameHeader(
    roleId: String?,
    roleName: String?,
    subtitle: String,
    winner: String?,
    onShareCard: (() -> Unit)? = null,
    onShareLong: (() -> Unit)? = null,
    heading:String="对局回顾",
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0xFF0B1E38),
        shadowElevation = 2.dp,
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = .10f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 132.dp)) {
            RoleArtImage(
                id = roleId ?: "detective",
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                settle = true,
            )
            Box(
                Modifier.matchParentSize().background(
                    Brush.horizontalGradient(
                        listOf(Color(0xB30A1B34), Color(0x800A1B34), Color(0x1A0A1B34)),
                    ),
                ),
            )
            Column(Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if(winner.isNullOrBlank()) Text(heading,Modifier.weight(1f),color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if (!winner.isNullOrBlank()) Text("$winner 获胜",Modifier.weight(1f),color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if (onShareCard != null) AppleGoldSharePill("卡片", onShareCard)
                    if (onShareLong != null) AppleGoldSharePill("长图", onShareLong)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    roleName ?: "角色未识别",
                    fontSize = 25.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    letterSpacing = (-0.6).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = .82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AppleGlassPill(text: String) {
    Surface(shape = RoundedCornerShape(50.dp), color = Color.White.copy(alpha = .16f)) {
        Text(
            text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun AppleGoldSharePill(text: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50.dp),
        color = Color.White.copy(alpha = .18f),
        contentColor = Color.White,
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = .22f)),
        modifier = Modifier.heightIn(min=48.dp),
    ) {
        Box(Modifier.padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun AppleScrollTabs(
    entries: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val haptic = rememberSlightHaptic()
    val scroll=rememberScrollState()
    LaunchedEffect(selected,entries,scroll.maxValue) {
        val index=entries.indexOfFirst {it.first==selected}
        if(index>=0 && scroll.maxValue in 1 until Int.MAX_VALUE) {
            scroll.scrollTo((scroll.maxValue.toLong()*index/entries.lastIndex.coerceAtLeast(1)).toInt())
        }
    }
    Box(
        Modifier.fillMaxWidth().clip(CircleShape).background(Color.Transparent),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { (key, label) ->
                val active = key == selected
                Surface(
                    onClick = { haptic(); onSelect(key) },
                    shape = CircleShape,
                    color = if (active) Ink else Mist,
                    contentColor = if (active) Color.White else Apple.Secondary,
                    shadowElevation = if (active) 1.dp else 0.dp,
                    modifier = Modifier.heightIn(min=48.dp),
                ) {
                    Box(Modifier.padding(horizontal = 17.dp), contentAlignment = Alignment.Center) {
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ApplePillButton(
    text: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50.dp),
        color = if (selected) Apple.Blue else if (enabled) Apple.Card else Apple.Fill,
        contentColor = if (selected) Color.White else if (enabled) Apple.Blue else Apple.Tertiary,
        border = BorderStroke(0.5.dp, if (selected) Color.Transparent else Apple.Border),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Box(Modifier.padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun AppleAnalysisSubpageHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = Apple.Card,
            border = BorderStroke(0.5.dp, Apple.Border),
            shadowElevation = 1.dp,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回分析总览",
                    tint = Apple.Label,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Apple.Label, letterSpacing = (-0.4).sp)
    }
}

@Composable
internal fun AppleHomeScreen(
    onOpenMe: () -> Unit,onOpenTab:(Int)->Unit,onGame:(Long)->Unit,
) {
    ReviewImportHome(onOpenTab, onOpenMe, onGame)
}

@Composable
private fun AppleRecentGames(games: List<GameEntity>, roles: com.gooseassist.data.roles.RolesRepository, selectedDate: LocalDate?, onOpenGame: (Long) -> Unit) {
    if (games.isEmpty()) {
        AppleCard {
            Text(
                if (selectedDate != null) "这一天没有对局记录" else "还没有真实对局",
                fontSize = 15.sp,
                color = Apple.Secondary,
            )
        }
        return
    }
    AppleCard(padding = PaddingValues(0.dp)) {
        games.forEachIndexed { index, game ->
            val role = roles.byId(game.myRole)?.name ?: "角色未识别"
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenGame(game.id) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppleRoleBadge(game.myRole, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(role, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                    Text("${dateOf(game.startedAt).format(recordDateFormatter)} · 真实对局", fontSize = 13.sp, color = Apple.Secondary)
                }
                AppleChevron()
            }
            if (index < games.lastIndex) {
                HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 70.dp))
            }
        }
    }
}

/* ---------------- Career ---------------- */

@Composable
internal fun AppleCareerOverview(
    personal: CareerStats,
    favorite: RoleTally?,
    factionByName: Map<String, String>,
    onOpenAnalysis: (String) -> Unit,
    onOpenRole: (RoleTally) -> Unit,
    onOpenMaps: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (favorite?.roleId != null) {
            Surface(
                onClick = { favorite?.let(onOpenRole) },
                enabled = favorite?.roleId != null,
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF0B1E38),
                shadowElevation = 2.dp,
                border = BorderStroke(0.5.dp, Apple.Border),
                modifier = Modifier.fillMaxWidth().heightIn(min=176.dp),
            ) {
                Box(Modifier.fillMaxWidth().heightIn(min=176.dp)) {
                    RoleArtImage(
                        id = favorite.roleId,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                        settle = true,
                    )
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.horizontalGradient(
                                colors = listOf(Color(0xF00B1E38), Color(0xB30B1E38), Color(0x220B1E38)),
                            ),
                        ),
                    )
                    Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 20.dp, vertical = 16.dp)) {
                        Text("本命角色", fontSize = 13.sp, color = Color.White.copy(alpha = .78f), fontWeight = FontWeight.Medium)
                        Text(favorite.name, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = (-0.8).sp)
                        Text("${favorite.count} 场 · 占已识别角色的 ${favorite.count*100/personal.knownRoleGames.coerceAtLeast(1)}%", fontSize = 13.sp, color = Color.White.copy(alpha = .82f))
                    }
                    Box(
                        modifier = Modifier.align(Alignment.TopEnd).padding(14.dp).size(40.dp).clip(CircleShape)
                            .background(Color.White.copy(alpha = .18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        GlyphIcon(LineGlyph.ARROW, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }
        } else {
            AppleCard {
                Text("本命角色", fontSize = 13.sp, color = Apple.Secondary, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text("待识别", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Apple.Label)
                Text("完成几局真实对局后，这里会出现最常使用的角色", fontSize = 13.sp, color = Apple.Secondary)
            }
        }

        AppleCard(padding = PaddingValues(vertical = 14.dp, horizontal = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppleStat(personal.total.toString(), "对局", Modifier.weight(1f))
                Box(Modifier.width(0.5.dp).height(40.dp).background(Apple.Separator))
                AppleStat(personal.activeDays.toString(), "活跃天数", Modifier.weight(1f))
                Box(Modifier.width(0.5.dp).height(40.dp).background(Apple.Separator))
                AppleStat(personal.winRateText, "公开胜率", Modifier.weight(1f))
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 720.dp
            @Composable fun factionSection() {
                Column {
                    AppleSectionHeader("阵营")
                    AnalysisFactionCard(personal, factionByName)
                }
            }
            @Composable fun roleSection() {
                Column {
                    AppleSectionHeader("常用角色", action = "角色高光", onAction = { onOpenAnalysis("role") })
                    AnalysisRoleGallery(personal.roles, personal.games, factionByName, onOpenRole)
                }
            }
            @Composable fun mapSection() {
                Column {
                    AppleSectionHeader("地图图鉴", action = "地图资料", onAction = onOpenMaps)
                    AnalysisMapAtlas(personal, factionByName, onOpenMaps)
                }
            }
            @Composable fun entriesSection() {
                Column {
                    AppleSectionHeader("细分视图")
                    AppleCard(padding = PaddingValues(0.dp)) {
                        AppleInfoRow(LineGlyph.STATS, Apple.Blue, "个人分析", "按时间范围看胜率、角色与地图", onClick = { onOpenAnalysis("personal") })
                        HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 64.dp))
                        AppleInfoRow(LineGlyph.AI, Apple.Purple, "角色高光", favorite?.let { "${it.name} · ${it.count} 场" } ?: "某个角色的多局高光", onClick = { onOpenAnalysis("role") })
                        HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 64.dp))
                        AppleInfoRow(LineGlyph.TOOLS, Apple.Orange, "多局复盘", "把最近的多局放在一起复盘", onClick = { onOpenAnalysis("multi") })
                        HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 64.dp))
                        AppleInfoRow(LineGlyph.MAP, Apple.Green, "年度报告", "按年份回看这一年的记录", onClick = { onOpenAnalysis("year") })
                    }
                }
            }
            if (sideBySide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        factionSection()
                        roleSection()
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        mapSection()
                        entriesSection()
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    factionSection()
                    roleSection()
                    mapSection()
                    entriesSection()
                }
            }
        }

    }
}

@Composable
internal fun AppleCareerGameList(
    rows: List<SingleGameRow>?,
    onOpenGame: (Long) -> Unit,
    emptyText: String = "还没有已结束的对局",
) {
    when {
        rows == null -> AppleCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Apple.Blue)
                Text("正在整理已结束的对局…", fontSize = 14.sp, color = Apple.Secondary)
            }
        }
        rows.isEmpty() -> AppleCard {
            Text(emptyText, fontSize = 15.sp, color = Apple.Secondary)
        }
        else -> AppleCard(padding = PaddingValues(0.dp)) {
            rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenGame(row.game.id) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppleRoleBadge(row.game.myRole, 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            row.roleName ?: "角色未识别",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Apple.Label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(
                                row.mapName,
                                "${recordDateFormatter.format(row.date)} · ${row.rounds} 轮 · ${row.meetings} 次会议",
                            ).joinToString(" · "),
                            fontSize = 13.sp,
                            color = Apple.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    AppleChevron()
                }
                if (index < rows.lastIndex) {
                    HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 70.dp))
                }
            }
        }
    }
}

/* ---------------- Tools ---------------- */

private data class AppleTool(
    val title: String,
    val subtitle: String,
    val glyph: LineGlyph,
    val tint: Color,
    val onClick: () -> Unit,
)

@Composable
private fun AppleSearchField(query: String, onChange: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = Apple.Fill, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Default.Search, contentDescription = null, tint = Apple.Secondary, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("搜索角色、技能与工具", fontSize = 16.sp, color = Apple.Tertiary)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onChange,
                    singleLine = true,
                    textStyle = TextStyle(color = Apple.Label, fontSize = 16.sp),
                    cursorBrush = SolidColor(Apple.Blue),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AppleToolCard(tool: AppleTool, modifier: Modifier = Modifier) {
    Surface(
        onClick = tool.onClick,
        shape = RoundedCornerShape(24.dp),
        color = Apple.Card,
        shadowElevation = 1.dp,
        border = BorderStroke(0.5.dp, Apple.Border),
        modifier = modifier.fillMaxHeight(),
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Box(
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(tool.tint.copy(alpha = .12f)),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(tool.glyph, tint = tool.tint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(tool.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
            Text(tool.subtitle, fontSize = 12.5.sp, color = Apple.Secondary, lineHeight = 17.sp)
        }
    }
}

/* ---------------- Me ---------------- */

@Composable
internal fun AppleMeScreen(onOpenAiSettings: () -> Unit) {
    val selfName by AssistRuntime.selfName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf(GgdLocalDataStore.load(context)) }

    fun refreshGameData(showToast: Boolean) {
        scope.launch {
            val next = withContext(Dispatchers.IO) { GgdLocalDataStore.syncFromComputer(context) }
            profile = next
            if (showToast) {
                val found = next.accountId != null || next.gameVersion != null
                android.widget.Toast.makeText(
                    context,
                    if (found) "已同步鹅鸭杀本地数据" else "未找到同步文件，请先在电脑运行同步脚本",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    profile = withContext(Dispatchers.IO) { GgdLocalDataStore.syncFromComputer(context) }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        profile = withContext(Dispatchers.IO) { GgdLocalDataStore.syncFromComputer(context) }
    }

    val gameDataSummary = listOfNotNull(
        profile.accountId?.let { "编号 $it" },
        profile.gameVersion?.let { "版本 $it" },
    ).joinToString(" · ")
    val gameDataSubtitle = if (gameDataSummary.isNotBlank()) gameDataSummary else "电脑同步鹅鸭杀账号与版本"

    Box(Modifier.fillMaxSize().background(Apple.Background), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            val pad = if (maxWidth >= 600.dp) 28.dp else 18.dp
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = pad, vertical = 14.dp),
            ) {
                ApplePageHeader("账号与偏好", "我的")
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Apple.Card,
                    shadowElevation = 2.dp,
                    border = BorderStroke(0.5.dp, Apple.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        AppleRoleBadge("goose", 62.dp)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(selfName ?: "本人昵称", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Apple.Label)
                                if (selfName != null) Box(Modifier.size(8.dp).clip(CircleShape).background(Apple.Green))
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                if (selfName != null) "鹅鸭游戏昵称 · 本机保存" else "进入游戏后自动绑定昵称",
                                fontSize = 13.sp,
                                color = Apple.Secondary,
                            )
                            profile.accountId?.let { accountId ->
                                Spacer(Modifier.height(2.dp))
                                Text("角色编号 $accountId", fontSize = 12.sp, color = Apple.Tertiary)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))

                AppleSectionHeader("设置")
                AppleCard(padding = PaddingValues(0.dp)) {
                    AppleInfoRow(LineGlyph.SETTINGS, Apple.Blue, "AI 设置", "模型、接口与识别参数", onClick = onOpenAiSettings)
                    HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp, modifier = Modifier.padding(start = 64.dp))
                    AppleInfoRow(
                        LineGlyph.ME,
                        Apple.Teal,
                        "本人识别",
                        if (selfName != null) "已识别：$selfName" else "等待进入游戏",
                        onClick = null,
                    )
                }
                Spacer(Modifier.height(10.dp))
                AppleSectionHeader("隐私")
                AppleCard(padding = PaddingValues(0.dp)) {
                    AppleInfoRow(
                        LineGlyph.LOCK,
                        Apple.Green,
                        "隐私与数据",
                        "所有对局数据只保存在本机",
                        onClick = null,
                    )
                }
                Spacer(Modifier.height(10.dp))
                AppleSectionHeader("关于")
                AppleCard(padding = PaddingValues(0.dp)) {
                    AppleInfoRow(LineGlyph.INFO, Apple.Orange, "版本", "GooseAssist ${BuildConfig.VERSION_NAME}", value = null, onClick = null)
                }
                Spacer(Modifier.height(16.dp))
                Text("所有对局数据只保存在本机。", fontSize = 12.sp, color = Apple.Tertiary, modifier = Modifier.padding(bottom = 20.dp))
            }
        }
    }
}

/* ---------------- permission helpers ---------------- */
