package com.gooseassist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 二级页面：工具箱，把主页的入口按层级分组 */
@Composable
fun ToolsHubScreen(
    onBack: () -> Unit,
    onOpenCopilot: () -> Unit,
    onOpenRoster: () -> Unit,
    onOpenTimeline: () -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenSkillManual: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val gold = MaterialTheme.colorScheme.secondary

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
    .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            GooseScreenHeader("工具箱", "全部功能按用途分组", onBack)
        }

        item { GooseSectionTitle("🎮 对局中") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HubCard("🦆", "角色 Copilot", "自动识别角色的专属工具", onOpenCopilot, Modifier.weight(1f), accent)
                HubCard("⏱", "本局时间轴", "事件与角色快捷记录", onOpenTimeline, Modifier.weight(1f), gold)
            }
        }
        item {
            HubCard("👥", "玩家记本", "颜色、存活与互证/怀疑/查杀标记", onOpenRoster, Modifier.fillMaxWidth(), accent)
        }

        item { GooseSectionTitle("📚 知识与校准") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HubCard("🕵️", "技能手册", "角色 → 详情逐级查看", onOpenSkillManual, Modifier.weight(1f), accent)
                HubCard("🎯", "模板校准", "截屏识别测试", onOpenTemplates, Modifier.weight(1f), gold)
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Text(
                    "提示：主页还有「AI 复盘」「历史对局」「发言档案」「AI 接口」四个顶层入口。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

@Composable
private fun HubCard(
    emoji: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(Color.White, tint.copy(alpha = 0.10f))))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBubble(emoji, tint, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("›", fontSize = 22.sp, color = tint)
            }
        }
    }
}
