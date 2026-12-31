package com.gooseassist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.BuildConfig
import com.gooseassist.assist.AssistRuntime

@Composable
internal fun ToolsTabScreen(
    onOpenAgent: () -> Unit,
    onOpenMapKnowledge: () -> Unit,
    onOpenEngineer: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 22.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 920.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            PageHeadline("工具", "AI、地图资料和工程师识别工具")
            FeatureCard(
                title = "AI 问答",
                subtitle = "问相遇、技能、身份推断和赛后复盘",
                glyph = LineGlyph.AI,
                onClick = onOpenAgent,
                artId = "detective",
            )
            SectionHeading("更多工具")
            SoftCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
                ToolRow(
                    glyph = LineGlyph.MAP,
                    title = "地图资料",
                    subtitle = "查看地图和房间",
                    onClick = onOpenMapKnowledge,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToolRow(
                    glyph = LineGlyph.ENGINEER,
                    title = "工程师红圈",
                    subtitle = "记录红圈位置与时间",
                    onClick = onOpenEngineer,
                )
            }
        }
    }
}

@Composable
internal fun MeTabScreen(onOpenAiSettings: () -> Unit) {
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val capture by AssistRuntime.captureActive.collectAsStateWithLifecycle()
    Box(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 22.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 920.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            PageHeadline("我的", "辅助状态、设置和应用信息")
            SoftCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    RoleLabelBadge("goose", 42.dp, elevated = true)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            if (timer.serviceRunning) "辅助正在运行" else "辅助未开启",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (capture) "正在采集游戏画面" else "从「记录」页开启辅助",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GooseChip(
                        if (timer.serviceRunning) "运行中" else "未开启",
                        if (timer.serviceRunning) Color(GooseArt.TEAL) else Color(GooseArt.MUTED),
                    )
                }
            }
            SectionHeading("设置")
            SoftCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
                ToolRow(
                    glyph = LineGlyph.AI,
                    title = "AI 设置",
                    subtitle = "模型、接口与识别参数",
                    onClick = onOpenAiSettings,
                )
            }
            SoftCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp)) {
                Text("关于", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "GooseAssist ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "自动记录路线、会议和相遇，把对局整理成可回看的手账。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
