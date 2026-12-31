@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.gooseassist.R
import com.gooseassist.assist.AreaAtlas
import com.gooseassist.assist.GameMapBitmaps
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.MapKnowledgeCatalog
import com.gooseassist.assist.ServiceLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/* ============================== SKILL MANUAL ============================== */

@Composable
internal fun SunnySkillManualScreen(onBack: () -> Unit, onOpenRole: (String) -> Unit = {}) {
    val manual = ServiceLocator.skillManual
    var faction by remember { mutableStateOf("goose") }
    var section by remember { mutableStateOf("角色") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    val list = manual.byFaction(faction)
    var aliveCount by remember { mutableStateOf(13f) }
    var eatenCount by remember { mutableStateOf(0f) }
    val sectionRows = listOf(
        listOf("角色" to "角色图鉴", "基础" to "基础机制", "克制" to "克制关系", "CD计算" to "CD计算"),
        listOf("endings" to "终局时刻", "judgments" to "判定表", "movement" to "移动能力", "maps" to "地图限制"),
        listOf("meeting" to "会议投票", "modes" to "模式与板子", "corruption" to "腐化模式", "schema" to "32字段", "missing" to "数据缺口"),
    )
    val sectionTitles = mapOf(
        "endings" to "特殊终局时刻", "judgments" to "技能行为与信息判定",
        "movement" to "移动、藏匿与侦查能力", "maps" to "地图适配限制",
        "meeting" to "会议铃、投票与监狱机制", "modes" to "不同板子的角色规则",
        "corruption" to "腐化模式技能体系", "schema" to "角色数据库 32 字段标准",
        "missing" to "待核对的数据缺口",
    )

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                LazyColumn(
                    modifier = Modifier.widthIn(max = if (wide) 880.dp else 480.dp).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = if (wide) 30.dp else 24.dp, vertical = if (wide) 14.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    item {
                        Column(Modifier.fillMaxWidth()) {
                            Text("CLUB MANUAL", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                            Text("技能手册", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))
                            Text(manual.version, fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp), maxLines = 1)
                            if (manual.note.isNotBlank()) Text(manual.note.replace("未确认", "待核对").replace("未知", "待核对"), fontSize = 9.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            sectionRows.forEach { row ->
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    row.forEach { (id, label) ->
                                        SunnyPill(label, selected = section == id) { section = id; expandedId = null }
                                    }
                                }
                            }
                        }
                    }
                    if (section == "角色") {
                        item {
                            Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("鹅方" to "goose", "鸭方" to "duck", "中立" to "neutral").forEach { (label, id) ->
                                    val active = faction == id
                                    Surface(onClick = { faction = id; expandedId = null }, shape = RoundedCornerShape(17.dp), color = if (active) Sunny.Blue else Sunny.Card, shadowElevation = if (active) 5.dp else 2.dp, modifier = Modifier.weight(1f)) {
                                        Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) {
                                            Text(label, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = if (active) Color.White else Sunny.Ink)
                                        }
                                    }
                                }
                            }
                        }
                        items(list, key = { it.id }) { skill ->
                            val expanded = expandedId == skill.id
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card)) {
                                Row(Modifier.fillMaxWidth().clickable { expandedId = if (expanded) null else skill.id }.padding(horizontal = 13.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Box(Modifier.size(34.dp).background(Sunny.BlueSoft, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                                        SunnyRoleImage(skill.id, Modifier.size(25.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(skill.name, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                                        Text(if (expanded) "收起机制" else "查看对象 / CD / 次数 / 触发 / 会议影响", fontSize = 8.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(if (expanded) "收起" else "详情", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue)
                                }
                                if (expanded) {
                                    Column(Modifier.padding(start = 13.dp, end = 13.dp, bottom = 13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        HorizontalDivider(color = Sunny.Line, thickness = .5.dp)
                                        val attrs = skill.attrs.filter { it.second.isNotBlank() }
                                        if (attrs.isEmpty()) Text("暂无详细条目。", fontSize = 9.5.sp, color = Sunny.Muted)
                                        else attrs.forEach { (key, value) ->
                                            Row(Modifier.fillMaxWidth()) {
                                                Text(key, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.width(78.dp))
                                                Text(value, fontSize = 9.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.weight(1f))
                                            }
                                        }
                                        Surface(onClick = { onOpenRole(skill.id) }, shape = RoundedCornerShape(16.dp), color = Sunny.Ink) {
                                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Text("进入完整详情", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                                GlyphIcon(LineGlyph.ARROW, tint = Sunny.Lemon, modifier = Modifier.size(11.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (section == "基础") item { SunnyPairListCard("基础技能 CD 机制", manual.fundamentals) }
                    if (section == "克制") item { SunnyPairListCard("重要克制关系", manual.counters) }
                    if (section == "CD计算") {
                        item {
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                                Text("鸽子感染 CD", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                                Text("存活人数（含鸽子）：${aliveCount.toInt()} 人", fontSize = 9.sp, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp))
                                Slider(value = aliveCount, onValueChange = { aliveCount = it }, valueRange = 4f..15f, colors = SliderDefaults.colors(thumbColor = Sunny.Blue, activeTrackColor = Sunny.Blue, inactiveTrackColor = Sunny.BlueSoft))
                                Text("参考公式 21－人数：${21 - aliveCount.toInt()} 秒", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue)
                                Text("另一资料（减4秒后）：${17 - aliveCount.toInt()} 秒 · 冲突待实测", fontSize = 8.5.sp, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
                                HorizontalDivider(color = Sunny.Line, thickness = .5.dp, modifier = Modifier.padding(vertical = 10.dp))
                                Text("鹈鹕吞噬 CD", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
                                Text("腹中人数：${eatenCount.toInt()} 人", fontSize = 9.sp, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp))
                                Slider(value = eatenCount, onValueChange = { eatenCount = it }, valueRange = 0f..8f, colors = SliderDefaults.colors(thumbColor = Sunny.Blue, activeTrackColor = Sunny.Blue, inactiveTrackColor = Sunny.BlueSoft))
                                Text("25 + 5×人数 = ${25 + 5 * eatenCount.toInt()} 秒", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue)
                                Text("腹中人数不等于历史累计吞噬数", fontSize = 8.5.sp, color = Sunny.Muted, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                    manual.sections.forEach { (key, pairs) ->
                        if (section == key) item { SunnyPairListCard(sectionTitles[key] ?: key, pairs) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SunnyPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(19.dp), color = if (selected) Sunny.Blue else Sunny.Card, shadowElevation = if (selected) 4.dp else 1.dp) {
        Text(label, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.ExtraBold, color = if (selected) Color.White else Sunny.Ink, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), maxLines = 1)
    }
}

@Composable
private fun SunnyPairListCard(title: String, pairs: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
        Text(title, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
        Spacer(Modifier.height(7.dp))
        if (pairs.isEmpty()) Text("暂无条目。", fontSize = 9.5.sp, color = Sunny.Muted)
        else pairs.forEach { (key, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(key, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.width(96.dp))
                Text(value, fontSize = 9.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.weight(1f))
            }
        }
    }
}

/* ============================== MAP KNOWLEDGE ============================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SunnyMapKnowledgeScreen(onBack: () -> Unit) {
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

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 860.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column {
                        Text("CLUB MAPS", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Text("地图资料", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        maps.forEach { map -> SunnyPill(map.name, selected == map.mapId) { selected = map.mapId } }
                    }
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Sunny.Card)) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(knowledge.name, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp, color = Sunny.Ink)
                            Text(boundaryText, fontSize = 9.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                        }
                        val image = bitmap
                        if (image != null) {
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                                val aspect = image.width.toFloat() / image.height
                                val displayWidth = maxWidth
                                val displayHeight = displayWidth / aspect
                                Box(Modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(18.dp)).background(Color(0xFFFFFFFF))) {
                                    Image(image.asImageBitmap(), contentDescription = "${knowledge.name}参考底图", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                    if (knowledge.labels.isNotEmpty()) {
                                        knowledge.labels.forEach { (label, position) ->
                                            Surface(shape = RoundedCornerShape(8.dp), color = Sunny.Card.copy(alpha = .92f), border = androidx.compose.foundation.BorderStroke(.5.dp, Sunny.Line), modifier = Modifier.offset(x = displayWidth * position.first, y = displayHeight * position.second)) {
                                                Text(label, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            Text(knowledge.referenceAsset, fontSize = 8.5.sp, color = Sunny.Muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        } else {
                            Text("正在读取参考底图…", fontSize = 9.5.sp, color = Sunny.Muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp))
                        }
                    }
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                        Text(roomTitle, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                        Spacer(Modifier.height(8.dp))
                        if (names.isEmpty()) Text("暂无可用名称，以游戏内地图为准。", fontSize = 9.5.sp, color = Sunny.Muted)
                        else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            names.forEach { name ->
                                Text(name, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = Sunny.Ink, modifier = Modifier.clip(RoundedCornerShape(50)).background(Sunny.Bg).padding(horizontal = 9.dp, vertical = 4.dp))
                            }
                        }
                        if (!knowledge.boundaryVerified) {
                            Spacer(Modifier.height(9.dp))
                            Text(
                                if (displayAreas) "展示页已按公开客户端区域中心给出具体地点名；精确房间边界、任务点和机关仍待核对，定位可靠性与锚点判断不会用这些近似名称放宽。"
                                else "这些名称来自公开地图资料，边界、任务点和机关待核对；不能按坐标反查房间。",
                                fontSize = 8.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted,
                            )
                        }
                        if (knowledge.notes.isNotBlank()) Text(knowledge.notes, fontSize = 8.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 6.dp))
                    }
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("已接入", fontSize = 13.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                            Spacer(Modifier.weight(1f))
                            Text("参考底图与步行格网", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                        }
                        Text(knowledge.walkGridAsset, fontSize = 8.5.sp, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp))
                        Text("待核对：任务点、公共报警点、地图机关、楼层/楼梯连接和地图环境变化。这里不生成推测坐标，也不把公开名称当成已核定房间。", fontSize = 8.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 7.dp))
                    }
                }
            }
        }
    }
}

/* ============================== ENGINEER SETUP ============================== */

@Composable
internal fun SunnyEngineerSetupScreen(onBack: () -> Unit) {
    val guide = stringResource(R.string.engineer_map_guide)
    val steps = listOf(
        "留意开图提醒" to "开启画面采集和浮窗提示。识别到工程师身份后，遇到紧急任务时，浮窗会提醒你开图。",
        "手动打开地图" to "让红圈完整显示，看到「工程师红圈已保存」就可以关图。画面被遮挡或停留太短时可能漏记。",
        "按轮回看" to "在「工程师红圈」里选择轮次和记录，查看红圈范围。地图定位失败时，无法标出准确位置。",
    )
    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("CLUB ENGINEER", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                Text("工程师红圈", fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.4).sp, color = Sunny.Ink)
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                    Text("什么时候记", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
                    Text(guide, fontSize = 10.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.padding(top = 5.dp))
                }
                steps.forEachIndexed { index, (title, body) ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Box(Modifier.size(30.dp).background(Sunny.BlueSoft, CircleShape), contentAlignment = Alignment.Center) {
                                Text("${index + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Blue)
                            }
                            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                        }
                        Text(body, fontSize = 10.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.padding(top = 8.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
