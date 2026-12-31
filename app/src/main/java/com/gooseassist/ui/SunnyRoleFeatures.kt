@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.CooldownKind
import com.gooseassist.assist.CooldownSpec
import com.gooseassist.assist.RoleCooldownRuleBook
import com.gooseassist.assist.ServiceLocator

private data class RoleFeature(
    val id: String, val tag: String, val title: String, val body: String,
    val detail: String, val accent: Color, val isEngineer: Boolean = false,
    val status: String = "已接入",
)

@Composable
internal fun SunnyRoleFeaturesScreen(onOpenEngineer: () -> Unit) {
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val map by produceState<ImageBitmap?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("vision/mother_goose_display.png").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            }.getOrNull()
        }
    }
    val features = remember {
        listOf(
            RoleFeature("tracker", "跟", "跟踪者路径预测", "按箭头目标与移动方向预测去路，给出可达落点候选；真实走位仍以目击为准。", "在浮窗与单局详情的技能记录里回看。路径是推断，不补造未观察到的移动。", Sunny.BlueSoft),
            RoleFeature("cooldown", "CD", "局内角色 CD 提醒", "数值表仍有冲突，当前版本暂停浮窗倒计时与就绪提醒。", "已暂停：观鸟者会后的 0 与“和开局相同”的实测口径冲突，其他待补项也未全部核验；先关闭该功能的 HUD 输出，避免拿冲突数据提醒。", Sunny.Lilac, status = "已暂停"),
            RoleFeature("mortician", "殡", "殡仪记录", "验尸读到的区域与身份自动保存，按回合回看。", "记录保存在单局详情的技能记录与玩家档案中。", Sunny.Apricot),
            RoleFeature("medium", "通", "通灵记录", "保存每次通灵的存活 / 死亡人数变化，能看到两次读数之间的增量。", "两次读数之差只说明区间内新增死亡，不指认死者。", Sunny.Mint),
            RoleFeature("task", "任", "任务数提醒", "根据会议前任务进度读数提示剩余任务，保留区间，不冒充官方总数。", "比例尺或界面缩放改变时只给区间。", Sunny.Lemon),
            RoleFeature("engineer", "圈", "工程师红圈", "开图时保存红圈范围与时间，按回合查看。", "先确认开图完整，再在「工程师红圈」页按轮回看。", Sunny.Coral, isEngineer = true),
            RoleFeature("detective", "侦", "侦探查验", "保存查验的目标与结果，按时间回看；红刀 / 白刀文字都能记录。", "红刀 / 白刀查验文字自动入库并归入侦探与玩家档案；白色鹅头像标记可自动绑定号码，其他图样只保留文字结果，不猜号码。", Sunny.BlueSoft),
            RoleFeature("birdwatch", "鸟", "观鸟记录", "保存特殊视野里看到的技能与方位线索，按回合整理。", "特殊视野与普通目击分开保留。", Sunny.Lilac),
            RoleFeature("scan", "探", "探测快照", "保存探测员扫描到的清晰图样、号码与区域变化。", "只比较同分辨率、同标记风格的连续稳定画面；候选不代表全部玩家。", Sunny.Sky),
        )
    }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = features.firstOrNull { it.id == selectedId }

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(
                    Modifier.widthIn(max = if (wide) 780.dp else 480.dp).fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (wide) 30.dp else 24.dp).padding(top = if (wide) 14.dp else 8.dp, bottom = 24.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("CLUB ROLE TOOLS", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp).background(if (timer.serviceRunning) Sunny.Mint else Sunny.Card, RoundedCornerShape(50)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.size(6.dp).background(if (timer.serviceRunning) Color(0xFF176B52) else Sunny.Muted, CircleShape))
                            Text(if (timer.serviceRunning) "记录中" else "辅助待命", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Sunny.Ink)
                        }
                    }
                    Text("角色功能", fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))
                    Text("浮动窗的通用记录与角色专项在同一层；已接入、部分接入和待核实项分别标注，不单独做成某个角色的教程页。", fontSize = 9.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 6.dp))

                    features.chunked(2).forEachIndexed { rowIdx, row ->
                        Row(Modifier.fillMaxWidth().padding(top = if (rowIdx == 0) 12.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { f ->
                                val selectedNow = selectedId == f.id
                                Column(
                                    Modifier.weight(1f).height(164.dp).shadow(5.dp, RoundedCornerShape(22.dp), clip = false).clip(RoundedCornerShape(22.dp))
                                        .background(Sunny.Card).clickable { selectedId = if (selectedNow) null else f.id }
                                        .then(if (selectedNow) Modifier.border(2.dp, Sunny.Blue, RoundedCornerShape(22.dp)) else Modifier)
                                        .padding(9.dp),
                                ) {
                                    RoleFeatureDiagram(f.id, map, Modifier.fillMaxWidth().height(54.dp), large = false)
                                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Box(Modifier.size(25.dp).background(f.accent, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                            Text(f.tag, fontSize = if (f.tag.length > 1) 7.5.sp else 10.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                                        }
                                        Text(f.status, fontSize = 7.sp, fontWeight = FontWeight.Bold, color = if (f.status == "已接入") Sunny.Muted else Sunny.Coral)
                                    }
                                    Text(f.title, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Black, color = Sunny.Ink, modifier = Modifier.padding(top = 5.dp), maxLines = 1)
                                    Text(f.body, fontSize = 7.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 1.dp), maxLines = 2)
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    if (selected != null) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp).shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                        RoleFeatureDiagram(selected.id, map, Modifier.fillMaxWidth().height(142.dp), large = true)
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Box(Modifier.size(24.dp).background(selected.accent, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                Text(selected.tag, fontSize = if (selected.tag.length > 1) 7.sp else 9.5.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                            }
                            Text(selected.title, fontSize = 13.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                        }
                        Text(selected.detail, fontSize = 9.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 7.dp))
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${selected.status} · 记录随对局保存", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = if (selected.status == "已接入") Sunny.Blue else Sunny.Coral)
                            if (selected.isEngineer) {
                                Surface(onClick = onOpenEngineer, shape = RoundedCornerShape(16.dp), color = Sunny.Ink) {
                                    Row(Modifier.padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("打开工程师红圈", fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Lemon)
                                        GlyphIcon(LineGlyph.ARROW, tint = Sunny.Lemon, modifier = Modifier.size(10.dp))
                                    }
                                }
                            }
                        }
                    }

                    if (selected.id == "cooldown" && com.gooseassist.assist.RoleCooldownFeature.HUD_ENABLED) {
                        val demoIds = listOf("sheriff", "medium", "duck", "invisible")
                        val demoRows = demoIds.map { id ->
                            val name = ServiceLocator.rolesRepository.byId(id)?.name ?: id
                            name to RoleCooldownRuleBook.rules(id)
                        }
                        Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(22.dp)).background(Sunny.Card).padding(12.dp)) {
                            Text("两段窗口，分开计时", fontSize = 11.sp, fontWeight = FontWeight.Black, color = Sunny.Ink)
                            Text("同一技能：开局CD → 第一次会议；会议结束后改用会议后CD；技能使用后的循环CD另算。", fontSize = 8.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 3.dp))
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("角色 / 技能", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.weight(1.35f))
                                Text("开局", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.weight(.75f))
                                Text("会后", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.weight(.75f))
                                Text("循环", fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Sunny.Muted, modifier = Modifier.weight(.75f))
                            }
                            demoRows.forEach { (name, rules) ->
                                rules.forEach { rule ->
                                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("$name · ${rule.label}", fontSize = 8.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink, modifier = Modifier.weight(1.35f), maxLines = 1)
                                        Text(cdSpecLabel(rule.initial), fontSize = 8.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.weight(.75f))
                                        Text(cdSpecLabel(rule.afterMeeting), fontSize = 8.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.weight(.75f))
                                        Text(cdSpecLabel(rule.loop), fontSize = 8.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Ink, modifier = Modifier.weight(.75f))
                                    }
                                }
                            }
                            Text("未知 / 条件触发：不建立倒计时；画面读数：以实际读到的剩余秒数为准。", fontSize = 7.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 7.dp))
                        }
                    }
                    }
                    Text("工程师红圈、殡仪、通灵、任务数等读数都来自本机对局记录；不会把推断当成实际观测。", fontSize = 8.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }
}

private fun cdSpecLabel(spec: CooldownSpec?): String = when (spec?.kind) {
    CooldownKind.SECONDS -> (if (spec.minSeconds != spec.maxSeconds) "${spec.minSeconds}–${spec.maxSeconds}s" else "${spec.seconds}s") + if (spec.confidence == com.gooseassist.assist.CooldownConfidence.OFFICIAL) "" else "*"
    CooldownKind.NONE -> "无"
    CooldownKind.CONDITIONAL -> when {
        spec.note.contains("未解锁") -> "未解锁"
        spec.note.contains("动态") -> "动态"
        spec.note.contains("保留") -> "保留"
        else -> "条件"
    }
    CooldownKind.UNKNOWN -> "待测"
    null -> "—"
}

private val HUD_GREEN = Color(0xF0203A2D)
private val HUD_GREEN_SOFT = Color(0xE6203A2D)
private val HUD_CREAM = Color(0xFFF8F6EE)
private val HUD_LIME = Color(0xFFE4EF92)
private val HUD_MINT = Color(0xFFB8D8C8)
private val HUD_TIMER = Color(0xE61E9E72)

@Composable
private fun RoleFeatureDiagram(id: String, map: ImageBitmap?, modifier: Modifier, large: Boolean) {
    Box(modifier.clip(RoundedCornerShape(if (large) 16.dp else 12.dp)).background(Color(0xFF14202E))) {
        if (map != null) Image(map, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Color(0xB8152030)))
        DiagramTag("浮窗示意", if (large) 7.sp else 5.5.sp, Modifier.align(Alignment.TopStart).padding(if (large) 8.dp else 4.dp))
        when (id) {
            "tracker" -> TrackerDiagram(map, large)
            "cooldown" -> CooldownDiagram(large)
            "mortician" -> MorticianDiagram(large)
            "medium" -> MediumDiagram(large)
            "task" -> TaskDiagram(large)
            "engineer" -> EngineerDiagram(large)
            "detective" -> DetectiveDiagram(large)
            "scan" -> ScanDiagram(large)
            else -> BirdwatchDiagram(large)
        }
    }
}

@Composable
private fun DiagramTag(text: String, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier, bg: Color = Color(0x66000000), fg: Color = Color.White) {
    Text(text, fontSize = size, lineHeight = size, fontWeight = FontWeight.Bold, color = fg, modifier = modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = (size.value * .6f).dp, vertical = (size.value * .25f).dp), maxLines = 1)
}

@Composable
private fun BoxScope.HudTimer(text: String, large: Boolean) {
    Box(Modifier.align(Alignment.TopCenter).padding(top = if (large) 8.dp else 3.dp).clip(RoundedCornerShape(if (large) 10.dp else 6.dp)).background(HUD_TIMER).padding(horizontal = if (large) 10.dp else 5.dp, vertical = if (large) 5.dp else 2.dp)) {
        Text(text, fontSize = if (large) 7.5.sp else 5.sp, lineHeight = if (large) 9.sp else 6.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun BoxScope.HudClue(title: String, lines: List<String>, large: Boolean, fill: Float = .40f) {
    Column(
        Modifier.align(Alignment.TopEnd).padding(top = if (large) 10.dp else 3.dp, end = if (large) 10.dp else 3.dp).fillMaxWidth(fill)
            .clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN_SOFT).padding(horizontal = if (large) 8.dp else 4.dp, vertical = if (large) 7.dp else 3.dp),
    ) {
        Text(title, fontSize = if (large) 9.sp else 6.sp, lineHeight = if (large) 11.sp else 7.sp, fontWeight = FontWeight.ExtraBold, color = HUD_CREAM, maxLines = 1)
        lines.forEach { line ->
            Text(line, fontSize = if (large) 7.5.sp else 5.sp, lineHeight = if (large) 10.sp else 6.5.sp, fontWeight = FontWeight.SemiBold, color = HUD_MINT, modifier = Modifier.padding(top = if (large) 2.dp else 1.dp), maxLines = 2)
        }
    }
}

@Composable
private fun BoxScope.HudBadge(text: String, large: Boolean, top: Boolean = false) {
    Box(Modifier.align(if (top) Alignment.TopStart else Alignment.TopEnd).padding(top = if (large) 28.dp else 15.dp, start = if (large) 10.dp else 4.dp, end = if (large) 10.dp else 4.dp).clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN).padding(horizontal = if (large) 8.dp else 4.dp, vertical = if (large) 4.dp else 1.5.dp)) {
        Text(text, fontSize = if (large) 7.5.sp else 5.sp, lineHeight = if (large) 9.sp else 6.sp, fontWeight = FontWeight.Bold, color = HUD_MINT, maxLines = 1)
    }
}

@Composable
private fun BoxScope.TrackerDiagram(map: ImageBitmap?, large: Boolean) {
    val panelHeight = if (large) 112.dp else 44.dp
    Box(Modifier.align(Alignment.TopEnd).padding(top = if (large) 8.dp else 3.dp, end = if (large) 8.dp else 3.dp).fillMaxWidth(.41f).height(panelHeight).clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN_SOFT)) {
        if (map != null) Image(map, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Color(0x99121A27)))
        Column(Modifier.fillMaxSize().padding(if (large) 6.dp else 3.dp)) {
            Text("跟踪 14号 · 00:12", fontSize = if (large) 8.sp else 5.sp, lineHeight = if (large) 10.sp else 6.sp, fontWeight = FontWeight.Bold, color = HUD_CREAM, maxLines = 1)
            Box(Modifier.fillMaxWidth().weight(1f).padding(top = if (large) 4.dp else 1.dp)) {
                Canvas(Modifier.fillMaxSize()) {
                    val start = Offset(size.width * .20f, size.height * .68f)
                    val p1 = Offset(size.width * .42f, size.height * .32f)
                    val p2 = Offset(size.width * .66f, size.height * .50f)
                    val end = Offset(size.width * .82f, size.height * .28f)
                    val path = Path().apply { moveTo(start.x, start.y); lineTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(end.x, end.y) }
                    drawCircle(Color(0x55B69CFF), radius = size.minDimension * .34f, center = end)
                    drawCircle(Color(0x99B69CFF), radius = size.minDimension * .34f, center = end, style = Stroke(size.minDimension * .035f))
                    drawPath(path, color = Color(0xFF7FE7EE), style = Stroke(width = size.minDimension * .055f, cap = StrokeCap.Round))
                    drawCircle(Color(0xFF7FE7EE), radius = size.minDimension * .07f, center = start)
                    drawCircle(Color(0xFF7FE7EE), radius = size.minDimension * .07f, center = end)
                }
            }
            if (large) Text("可行示例 / 可能范围 · 速度为假设", fontSize = 5.5.sp, fontWeight = FontWeight.SemiBold, color = HUD_LIME, maxLines = 1)
        }
    }
}

@Composable
private fun BoxScope.CooldownDiagram(large: Boolean) {
    HudTimer("回合 00:12", large)
    Column(Modifier.align(Alignment.TopEnd).padding(top = if (large) 28.dp else 14.dp, end = if (large) 10.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(if (large) 4.dp else 2.dp)) {
        listOf("击倒 12s", "扫描 45s").let { if (large) it else it.take(1) }.forEach { text ->
            Text(text, fontSize = if (large) 8.sp else 5.sp, lineHeight = if (large) 10.sp else 6.sp, fontWeight = FontWeight.Bold, color = HUD_MINT, modifier = Modifier.clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN).padding(horizontal = if (large) 8.dp else 4.dp, vertical = if (large) 4.dp else 1.5.dp), maxLines = 1)
        }
    }
}

@Composable
private fun BoxScope.MorticianDiagram(large: Boolean) {
    HudTimer("回合 00:47", large)
    HudClue("验尸结果", if (large) listOf("4号 · 警长", "第2轮 01:12 · 验尸地点 食堂") else listOf("4号 · 警长"), large)
}

@Composable
private fun BoxScope.MediumDiagram(large: Boolean) {
    HudTimer("回合 00:42", large)
    HudClue("通灵人数", if (large) listOf("阵亡 2 人 · 本轮记录 1 次", "最近 第1轮 00:42", "新增 1 人") else listOf("阵亡 2 人 · 本轮 1 次"), large)
}

@Composable
private fun BoxScope.TaskDiagram(large: Boolean) {
    HudTimer("会议中 00:00", large)
    Column(Modifier.align(Alignment.BottomStart).padding(start = if (large) 10.dp else 4.dp, bottom = if (large) 10.dp else 4.dp).fillMaxWidth(.56f).clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN_SOFT).padding(horizontal = if (large) 8.dp else 4.dp, vertical = if (large) 5.dp else 2.dp)) {
        Text("任务约 2–4 个", fontSize = if (large) 8.sp else 5.5.sp, lineHeight = if (large) 11.sp else 7.sp, fontWeight = FontWeight.Bold, color = HUD_CREAM, maxLines = 1)
        Text("按画面填充比例估算", fontSize = if (large) 7.sp else 5.sp, lineHeight = if (large) 9.sp else 6.sp, fontWeight = FontWeight.SemiBold, color = HUD_MINT, modifier = Modifier.padding(top = if (large) 2.dp else 1.dp), maxLines = 1)
    }
}

@Composable
private fun BoxScope.EngineerDiagram(large: Boolean) {
    Canvas(Modifier.matchParentSize()) {
        val center = Offset(size.width * .32f, size.height * .60f)
        val radius = size.minDimension * .27f
        drawCircle(Color(0x66FF6B5E), radius = radius, center = center)
        drawCircle(Color(0xFFFF7D6B), radius = radius, center = center, style = Stroke(width = size.minDimension * .035f))
        drawCircle(Color(0xFFFF7D6B), radius = size.minDimension * .05f, center = center)
    }
    HudTimer("回合 00:33", large)
    if (large) {
        Box(Modifier.align(Alignment.TopEnd).padding(top = 28.dp, end = 10.dp).clip(RoundedCornerShape(8.dp)).background(HUD_GREEN).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text("工程师红圈已保存 · 本轮可回看", fontSize = 7.sp, fontWeight = FontWeight.SemiBold, color = HUD_LIME, maxLines = 1)
        }
    }
    HudClue("工程师红圈", if (large) listOf("第1轮 00:33", "红圈已保存") else listOf("第1轮 · 已保存"), large, .40f)
}

@Composable
private fun BoxScope.DetectiveDiagram(large: Boolean) {
    HudTimer("回合 00:35", large)
    HudClue("侦探查验", if (large) listOf("第1轮 00:35 · 3号 · 好人", "查验结果已归档") else listOf("3号 · 好人"), large)
}

@Composable
private fun BoxScope.BirdwatchDiagram(large: Boolean) {
    HudTimer("回合 00:35", large)
    Box(Modifier.align(Alignment.TopEnd).padding(top = if (large) 28.dp else 14.dp, end = if (large) 10.dp else 4.dp).fillMaxWidth(.46f).clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN).padding(horizontal = if (large) 8.dp else 4.dp, vertical = if (large) 4.dp else 1.5.dp)) {
        Text("观察视野 · 目击不代表同室", fontSize = if (large) 7.5.sp else 5.sp, lineHeight = if (large) 10.sp else 6.sp, fontWeight = FontWeight.Bold, color = HUD_MINT, maxLines = 2)
    }
}

@Composable
private fun BoxScope.ScanDiagram(large: Boolean) {
    HudTimer("回合 00:21", large)
    Canvas(Modifier.matchParentSize()) {
        val w = size.width; val h = size.height
        val prev = listOf(Offset(w * .34f, h * .42f), Offset(w * .52f, h * .66f), Offset(w * .72f, h * .44f))
        val cur = listOf(Offset(w * .38f, h * .34f), Offset(w * .56f, h * .56f), Offset(w * .76f, h * .34f), Offset(w * .48f, h * .78f))
        for (i in 0 until minOf(prev.size, cur.size)) drawLine(Color(0xFFE4EF92), prev[i], cur[i], strokeWidth = size.minDimension * .028f, cap = StrokeCap.Round)
        prev.forEach { drawCircle(Color(0xFFF8F6EE), radius = size.minDimension * .055f, center = it, style = Stroke(width = size.minDimension * .035f)) }
        cur.forEach { drawCircle(Color(0xFFFF6868), radius = size.minDimension * .055f, center = it) }
    }
    Column(
        Modifier.align(Alignment.BottomStart).padding(start = if (large) 10.dp else 4.dp, bottom = if (large) 10.dp else 4.dp)
            .clip(RoundedCornerShape(if (large) 8.dp else 5.dp)).background(HUD_GREEN_SOFT)
            .padding(horizontal = if (large) 8.dp else 4.dp, vertical = if (large) 5.dp else 2.dp),
    ) {
        Text("探测快照 · 00:21", fontSize = if (large) 8.sp else 5.5.sp, lineHeight = if (large) 10.sp else 7.sp, fontWeight = FontWeight.Bold, color = HUD_CREAM, maxLines = 1)
        Text("6 个清晰图样 · 红点变化", fontSize = if (large) 7.sp else 5.sp, lineHeight = if (large) 9.sp else 6.sp, fontWeight = FontWeight.SemiBold, color = HUD_MINT, modifier = Modifier.padding(top = if (large) 2.dp else 1.dp), maxLines = 1)
    }
}
