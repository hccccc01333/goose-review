package com.gooseassist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.ServiceLocator

/** 角色技能机制手册：按阵营分组，展开查看对象/CD/次数/触发/会议影响/特殊判定/实战用途 */
@Composable
fun SkillManualScreen(onBack: () -> Unit, onOpenRole: (String) -> Unit = {}) {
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

    Box(Modifier.fillMaxSize().background(Apple.Background), contentAlignment = Alignment.TopCenter) {
        BoxWithConstraints(Modifier.widthIn(max = 940.dp).fillMaxSize()) {
            val pad = if (maxWidth >= 600.dp) 28.dp else 18.dp
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = pad, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    AppleCard {
                        Text("技能机制手册", fontSize = 13.sp, color = Apple.Secondary, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        Text(manual.version, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                        if (manual.note.isNotBlank()) {
                            Spacer(Modifier.height(5.dp))
                            Text(manual.note, fontSize = 12.sp, color = Apple.Secondary, lineHeight = 17.sp)
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        sectionRows.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                row.forEach { (id, label) ->
                                    ApplePillButton(label, selected = section == id) {
                                        section = id
                                        expandedId = null
                                    }
                                }
                            }
                        }
                    }
                }

                if (section == "角色") {
                    item {
                        AppleSegmentedControl(
                            options = listOf("鹅方", "鸭方", "中立"),
                            selected = listOf("goose", "duck", "neutral").indexOf(faction).coerceAtLeast(0),
                            onSelect = {
                                faction = listOf("goose", "duck", "neutral")[it]
                                expandedId = null
                            },
                        )
                    }
                    items(list, key = { it.id }) { skill ->
                        val expanded = expandedId == skill.id
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Apple.Card,
                            shadowElevation = 2.dp,
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, Apple.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable { expandedId = if (expanded) null else skill.id }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        skill.name,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Apple.Label,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        if (expanded) "收起" else "详情",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Apple.Blue,
                                    )
                                }
                                if (expanded) {
                                    Column(
                                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp)
                                        val attrs = skill.attrs.filter { it.second.isNotBlank() }
                                        if (attrs.isEmpty()) {
                                            Text("暂无详细条目。", fontSize = 13.sp, color = Apple.Secondary)
                                        } else {
                                            attrs.forEach { (key, value) ->
                                                Row(Modifier.fillMaxWidth()) {
                                                    Text(
                                                        key,
                                                        fontSize = 12.sp,
                                                        color = Apple.Secondary,
                                                        modifier = Modifier.width(96.dp),
                                                    )
                                                    Text(
                                                        value,
                                                        fontSize = 13.sp,
                                                        color = Apple.Label,
                                                        lineHeight = 18.sp,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        ApplePillButton("进入完整详情", onClick = { onOpenRole(skill.id) })
                                    }
                                }
                            }
                        }
                    }
                }

                if (section == "基础") {
                    item {
                        PairListCard("基础技能 CD 机制", manual.fundamentals)
                    }
                }
                if (section == "克制") {
                    item {
                        PairListCard("重要克制关系", manual.counters)
                    }
                }
                if (section == "CD计算") {
                    item {
                        AppleCard {
                            Text("鸽子感染 CD", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                            Spacer(Modifier.height(2.dp))
                            Text("存活人数（含鸽子）：${aliveCount.toInt()} 人", fontSize = 13.sp, color = Apple.Secondary)
                            Slider(value = aliveCount, onValueChange = { aliveCount = it }, valueRange = 4f..15f)
                            Text(
                                "参考公式 21－人数：${21 - aliveCount.toInt()} 秒",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Apple.Blue,
                            )
                            Text(
                                "另一资料（减4秒后）：${17 - aliveCount.toInt()} 秒 · 冲突待实测",
                                fontSize = 12.sp,
                                color = Apple.Secondary,
                            )
                            Spacer(Modifier.height(16.dp))
                            HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp)
                            Spacer(Modifier.height(12.dp))
                            Text("鹈鹕吞噬 CD", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
                            Spacer(Modifier.height(2.dp))
                            Text("腹中人数：${eatenCount.toInt()} 人", fontSize = 13.sp, color = Apple.Secondary)
                            Slider(value = eatenCount, onValueChange = { eatenCount = it }, valueRange = 0f..8f)
                            Text(
                                "25 + 5×人数 = ${25 + 5 * eatenCount.toInt()} 秒",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Apple.Blue,
                            )
                            Text(
                                "腹中人数不等于历史累计吞噬数",
                                fontSize = 12.sp,
                                color = Apple.Secondary,
                            )
                        }
                    }
                }
                manual.sections.forEach { (key, pairs) ->
                    if (section == key) {
                        item { PairListCard(sectionTitles[key] ?: key, pairs) }
                    }
                }
            }
        }
    }
}

/** 通用键值对卡片：用于判定表、终局、板子等专题分区 */
@Composable
private fun PairListCard(title: String, pairs: List<Pair<String, String>>) {
    AppleCard {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
        Spacer(Modifier.height(8.dp))
        if (pairs.isEmpty()) {
            Text("暂无条目。", fontSize = 13.sp, color = Apple.Secondary)
        } else {
            pairs.forEach { (key, value) ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(
                        key,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Apple.Secondary,
                        modifier = Modifier.width(120.dp),
                    )
                    Text(
                        value,
                        fontSize = 13.sp,
                        color = Apple.Label,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
