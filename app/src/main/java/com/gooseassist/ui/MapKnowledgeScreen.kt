package com.gooseassist.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.AreaAtlas
import com.gooseassist.assist.GameMapBitmaps
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.MapKnowledgeCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Static map knowledge; unverified maps deliberately do not get coordinate rooms. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapKnowledgeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val maps = remember { MapKnowledgeCatalog.all() }
    var selected by remember { mutableStateOf(GameMaps.SHIP) }
    val knowledge = maps.first { it.mapId == selected }
    val displayAreas = AreaAtlas.anchors(knowledge.mapId).isNotEmpty()
    var bitmap by remember(selected) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(selected) {
        bitmap = withContext(Dispatchers.IO) { runCatching { GameMapBitmaps.loadDisplay(context, selected) }.getOrNull() }
    }
    val boundaryText = when {
        knowledge.boundaryVerified -> "房间边界已核定 · ${knowledge.verifiedRooms.size} 个房间"
        displayAreas -> "展示地点已接入 · 精确边界待核对"
        else -> "房间边界待核对 · 仅有公开名称参考"
    }
    val roomTitle = when {
        knowledge.boundaryVerified -> "已核定房间"
        displayAreas -> "展示区域名"
        else -> "公开名称参考"
    }
    val names = knowledge.verifiedRooms.ifEmpty {
        if (displayAreas) AreaAtlas.names(knowledge.mapId) else knowledge.referenceOnlyRooms
    }

    Box(Modifier.fillMaxSize().background(Apple.Background), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 940.dp).fillMaxSize()) {
            val pad = if (maxWidth >= 600.dp) 28.dp else 18.dp
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = pad, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    maps.forEach { map ->
                        ApplePillButton(map.name, selected = selected == map.mapId) { selected = map.mapId }
                    }
                }

                AppleCard(padding = PaddingValues(0.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                knowledge.name,
                                fontSize = 24.sp,
                                lineHeight = 29.sp,
                                fontWeight = FontWeight.Bold,
                                color = Apple.Label,
                                letterSpacing = (-0.5).sp,
                            )
                            Text(boundaryText, fontSize = 13.sp, color = Apple.Secondary)
                        }
                        val image = bitmap
                        if (image != null) {
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                                val aspect = image.width.toFloat() / image.height
                                val displayWidth = maxWidth
                                val displayHeight = displayWidth / aspect
                                Box(
                                    Modifier.fillMaxWidth().aspectRatio(aspect)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color(0xFFF4F8FF)),
                                ) {
                                    Image(
                                        image.asImageBitmap(),
                                        contentDescription = "${knowledge.name}参考底图",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit,
                                    )
                                    if (knowledge.labels.isNotEmpty()) {
                                        knowledge.labels.forEach { (label, position) ->
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Apple.Card.copy(alpha = .92f),
                                                border = androidx.compose.foundation.BorderStroke(0.5.dp, Apple.Border),
                                                modifier = Modifier.offset(
                                                    x = displayWidth * position.first,
                                                    y = displayHeight * position.second,
                                                ),
                                            ) {
                                                Text(
                                                    label,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Apple.Label,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        } else {
                            Text(
                                "正在读取参考底图…",
                                fontSize = 13.sp,
                                color = Apple.Secondary,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
                            )
                        }
                        Text(
                            knowledge.referenceAsset,
                            fontSize = 11.sp,
                            color = Apple.Tertiary,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        )
                    }
                }

                AppleCard {
                    Text(roomTitle, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                    Spacer(Modifier.height(10.dp))
                    if (names.isEmpty()) {
                        Text("暂无可用名称，以游戏内地图为准。", fontSize = 13.sp, color = Apple.Secondary)
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            names.forEach { name ->
                                Surface(
                                    shape = RoundedCornerShape(50.dp),
                                    color = Apple.Fill,
                                ) {
                                    Text(
                                        name,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Apple.Label,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (!knowledge.boundaryVerified) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (displayAreas) "展示页已按公开客户端区域中心给出具体地点名；精确房间边界、任务点和机关仍未核定，定位可靠性与锚点判断不会用这些近似名称放宽。"
                            else "这些名称来自公开地图资料，边界、任务点和机关尚未核定；不能按坐标反查房间。",
                            fontSize = 12.sp,
                            color = Apple.Secondary,
                            lineHeight = 17.sp,
                        )
                    }
                    if (knowledge.notes.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(knowledge.notes, fontSize = 12.sp, color = Apple.Secondary, lineHeight = 17.sp)
                    }
                }

                AppleCard {
                    Text("已接入", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("参考底图与步行格网", fontSize = 14.sp, color = Apple.Label)
                        Spacer(Modifier.weight(1f))
                        Text(knowledge.walkGridAsset, fontSize = 12.sp, color = Apple.Secondary)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "待核对：任务点、公共报警点、地图机关、楼层/楼梯连接和地图环境变化。这里不生成推测坐标，也不把公开名称当成已核定房间。",
                        fontSize = 12.sp,
                        color = Apple.Secondary,
                        lineHeight = 17.sp,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
