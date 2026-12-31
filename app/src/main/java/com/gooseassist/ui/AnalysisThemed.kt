package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.GameMapBitmaps
import com.gooseassist.assist.GameMaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class FactionInsight(
    val key: String,
    val games: Int,
    val wins: Int,
    val known: Int,
)

internal data class MapInsight(
    val mapId: String,
    val name: String,
    val games: Int,
    val wins: Int,
    val known: Int,
)

internal data class RoleInsightRow(
    val tally: RoleTally,
    val wins: Int,
    val known: Int,
)

private fun rateText(wins: Int, known: Int): String =
    if (known > 0) "${wins * 100 / known}%" else "—"

internal fun factionInsights(stats: CareerStats, factionByName: Map<String, String>): List<FactionInsight> =
    listOf("goose", "duck", "neutral").map { key ->
        val list = stats.games.filter { canonicalFaction(it.faction) == key }
        val outcomes = list.map { outcomeOf(it, factionByName) }
        FactionInsight(
            key = key,
            games = list.size,
            wins = outcomes.count { it == true },
            known = outcomes.count { it != null },
        )
    }

internal fun mapInsights(stats: CareerStats, factionByName: Map<String, String>): List<MapInsight> =
    GameMaps.all.map { map ->
        val list = stats.games.filter { it.map == map.name }
        val outcomes = list.map { outcomeOf(it, factionByName) }
        MapInsight(
            mapId = map.id,
            name = map.name,
            games = list.size,
            wins = outcomes.count { it == true },
            known = outcomes.count { it != null },
        )
    }

internal fun roleInsights(
    roles: List<RoleTally>,
    games: List<ReportGame>,
    factionByName: Map<String, String>,
): List<RoleInsightRow> = roles.map { role ->
    val list = games.filter {
        if (role.roleId != null) it.roleId == role.roleId else it.role == role.name
    }
    val outcomes = list.map { outcomeOf(it, factionByName) }
    RoleInsightRow(
        tally = role,
        wins = outcomes.count { it == true },
        known = outcomes.count { it != null },
    )
}

/** 鹅 / 鸭 / 中立：官方鹅鸭形象 + 场次 + 公开胜率，代替通用的阵营饼图。 */
@Composable
internal fun AnalysisFactionCard(
    stats: CareerStats,
    factionByName: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val insights = remember(stats.games, factionByName) { factionInsights(stats, factionByName) }
    val goose = insights.first { it.key == "goose" }
    val duck = insights.first { it.key == "duck" }
    val neutral = insights.first { it.key == "neutral" }
    AppleCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FactionSide(
                artId = "goose",
                label = "鹅阵营",
                insight = goose,
                accent = Color(GooseArt.TEAL),
                modifier = Modifier.weight(1f),
            )
            Column(Modifier.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "VS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    color = Apple.Tertiary,
                    letterSpacing = 1.2.sp,
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "${goose.games + duck.games + neutral.games} 局",
                    fontSize = 11.sp,
                    color = Apple.Tertiary,
                )
            }
            FactionSide(
                artId = "duck",
                label = "鸭阵营",
                insight = duck,
                accent = Color(GooseArt.GOLD),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(GooseArt.VIOLET)))
            Text(
                "中立 ${neutral.games} 局 · 公开胜率 ${rateText(neutral.wins, neutral.known)}",
                fontSize = 12.sp,
                color = Apple.Secondary,
            )
        }
    }
}

@Composable
private fun FactionSide(
    artId: String,
    label: String,
    insight: FactionInsight,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(86.dp).clip(CircleShape).background(accent.copy(alpha = .12f)),
            contentAlignment = Alignment.Center,
        ) {
            RoleArtImage(
                id = artId,
                modifier = Modifier.size(66.dp),
                contentScale = ContentScale.Fit,
                settle = true,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
        Spacer(Modifier.height(2.dp))
        Text("${insight.games} 局", fontSize = 12.sp, color = Apple.Secondary)
        Spacer(Modifier.height(1.dp))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                rateText(insight.wins, insight.known),
                fontSize = 22.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Black,
                color = accent,
            )
            Text("胜率", fontSize = 10.sp, color = Apple.Secondary, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

/** 常用角色：角色标记卡横滑，点按进入角色高光。 */
@Composable
internal fun AnalysisRoleGallery(
    roles: List<RoleTally>,
    games: List<ReportGame>,
    factionByName: Map<String, String>,
    onOpenRole: (RoleTally) -> Unit,
) {
    if (roles.isEmpty()) {
        AppleCard {
            Text("还没有识别到明确的角色。完成几局真实对局后，这里会出现你的角色图鉴。", fontSize = 13.sp, color = Apple.Secondary)
        }
        return
    }
    val rows = remember(roles, games, factionByName) { roleInsights(roles.take(8), games, factionByName) }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { info ->
            val role = info.tally
            val accent = Color(GooseArt.factionColor(role.faction))
            Surface(
                onClick = { onOpenRole(role) },
                shape = RoundedCornerShape(22.dp),
                color = Apple.Card,
                shadowElevation = 2.dp,
                border = BorderStroke(0.5.dp, Apple.Border),
                modifier = Modifier.width(148.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(104.dp).background(accent.copy(alpha = .14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        RoleLabelBadge(
                            id = role.roleId ?: "goose",
                            size = 82.dp,
                            elevated = true,
                        )
                        Surface(
                            shape = RoundedCornerShape(50.dp),
                            color = Apple.Card.copy(alpha = .92f),
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                        ) {
                            Text(
                                factionShort(role.faction),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Text(
                            role.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Apple.Label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "${role.count} 局 · 公开胜率 ${rateText(info.wins, info.known)}",
                            fontSize = 11.sp,
                            color = Apple.Secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

private fun factionShort(faction: String?): String = when (faction) {
    "goose" -> "鹅"
    "duck" -> "鸭"
    "neutral" -> "中立"
    else -> "角色"
}

/** 地图图鉴：官方地图缩略图 + 场次/胜率；未探索的地图降透明度。 */
@Composable
internal fun AnalysisMapAtlas(
    stats: CareerStats,
    factionByName: Map<String, String>,
    onOpenMaps: () -> Unit,
) {
    val insights = remember(stats.games, factionByName) { mapInsights(stats, factionByName) }
    val context = LocalContext.current.applicationContext
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        insights.forEach { insight ->
            val image by produceState(
                initialValue = null as ImageBitmap?,
                key1 = insight.mapId,
            ) {
                value = withContext(Dispatchers.IO) {
                    runCatching { GameMapBitmaps.loadDisplay(context, insight.mapId)?.asImageBitmap() }.getOrNull()
                }
            }
            Surface(
                onClick = onOpenMaps,
                shape = RoundedCornerShape(22.dp),
                color = Apple.Card,
                shadowElevation = 1.dp,
                border = BorderStroke(0.5.dp, Apple.Border),
                modifier = Modifier.width(172.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(100.dp)
                            .background(Color(0xFFEAF3FF)),
                    ) {
                        if (image != null) {
                            Image(
                                image!!,
                                contentDescription = insight.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                                alpha = if (insight.games > 0) 1f else .34f,
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(insight.name, fontSize = 12.sp, color = Apple.Secondary)
                            }
                        }
                    }
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Text(
                            insight.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Apple.Label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            if (insight.games > 0) {
                                "${insight.games} 局 · 公开胜率 ${rateText(insight.wins, insight.known)}"
                            } else {
                                "未探索"
                            },
                            fontSize = 11.sp,
                            color = if (insight.games > 0) Apple.Secondary else Apple.Tertiary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
