package com.gooseassist.ui

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.analysis.ClueAnalyzer
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.SpeechStyleStore
import com.gooseassist.data.db.EventEntity
import com.gooseassist.data.llm.LlmClient
import com.gooseassist.data.llm.LlmSettings
import kotlinx.coroutines.launch

/**
 * 本地 AI 复盘 Agent：
 * 不联网、不上传画面，只基于本局事件 + 32 字段技能库做规则推理，
 * 输出疑点、轨迹、说法汇总与角色机制提示。
 */
@Composable
fun ReportScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val llmConfig by LlmSettings.config.collectAsStateWithLifecycle()
    var llmResult by remember { mutableStateOf("") }
    var llmLoading by remember { mutableStateOf(false) }
    val repo = ServiceLocator.gameRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val game = if (gameId != null) {
        repo.gameById(gameId!!).collectAsStateWithLifecycle(initialValue = null).value
    } else null
    val events: List<EventEntity> = if (gameId != null) {
        repo.eventsOf(gameId!!).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else emptyList()

    val report = remember(events) { ClueAnalyzer.analyze(events) }
    val styleModel = remember { SpeechStyleStore.load() }
    val skill = ServiceLocator.skillManual.byId(game?.myRole)
    val gold = MaterialTheme.colorScheme.secondary
    val accent = MaterialTheme.colorScheme.primary

    val reportText = buildString {
        appendLine("鹅鸭游戏AI · 本局复盘报告")
        appendLine(report.overview)
        if (report.suspicions.isNotEmpty()) {
            appendLine("【疑点】")
            report.suspicions.forEach { appendLine("⚠ $it") }
        }
        if (report.trajectories.isNotEmpty()) {
            appendLine("【轨迹】")
            report.trajectories.forEach { appendLine(it) }
        }
        if (report.claims.isNotEmpty()) {
            appendLine("【说法汇总】")
            report.claims.forEach { appendLine(it) }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("AI 复盘 Agent", "本地推理 + 可选云端增强", onBack)
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("本地推理 · 不联网不上传", fontSize = 11.sp, color = gold)
                    Spacer(Modifier.height(6.dp))
                    Text(report.overview, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "基于本局事件与角色机制库生成；未确认的机制不会当成事实。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            clipboard.setText(AnnotatedString(reportText))
                            Toast.makeText(context, "报告已复制", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("复制复盘报告", fontSize = 12.sp) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            llmLoading = true
                            llmResult = "分析中…"
                            val rolePart = skill?.attrs?.joinToString("；") { "${it.first}=${it.second}" }.orEmpty()
                            scope.launch {
                                val system = "你是鹅鸭杀手游推理助手。只依据给定事实分析，不要编造未给出的数值。" +
                                    "输出四段：1)关键疑点 2)可能原因 3)建议如何验证 4)需要注意的角色机制。中文、简洁。"
                                val user = buildString {
                                    appendLine("本局事实（来自本地记录与分析）：")
                                    appendLine(reportText)
                                    appendLine("当前角色机制：${rolePart}")
                                    appendLine("注意：标注『未确认/参考』的数值不得当作事实。")
                                }
                                val result = runCatching { LlmClient.chat(llmConfig, system, user) }
                                llmResult = result.getOrElse { "调用失败：${it.message}" }
                                llmLoading = false
                            }
                        },
                        enabled = !llmLoading && llmConfig.enabled && llmConfig.apiKey.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            if (llmLoading) "LLM 分析中…" else
                                if (llmConfig.enabled && llmConfig.apiKey.isNotBlank()) "LLM 深度分析"
                                else "LLM 深度分析（请先在 AI 接口设置中开启）",
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        if (styleModel.trainedFactions().isNotEmpty()) {
            item { GooseSectionTitle("🗣 说话风格模型（本机训练）") }
            val transcripts = events.filter { it.type == EventType.TRANSCRIPT.name }
            transcripts.groupBy { it.note.substringBefore("：") }.forEach { (player, list) ->
                val text = list.joinToString(" ") { it.note.substringAfter("：", "") }
                val best = styleModel.predict(text).maxByOrNull { it.value }
                if (best != null) {
                    item {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Text(
                                "$player 说话风格倾向：${best.key}",
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(13.dp),
                            )
                        }
                    }
                }
            }
        }

        if (llmResult.isNotBlank()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("LLM 分析", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = gold)
                        Spacer(Modifier.height(6.dp))
                        Text(llmResult, fontSize = 12.sp)
                    }
                }
            }
        }

        if (report.suspicions.isNotEmpty()) {
            item { AgentSectionTitle("⚠ Agent 疑点（${report.suspicions.size}）") }
            items(report.suspicions) { suspicion ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(suspicion, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(4.dp))
                        Text(agentAdvice(suspicion), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (report.trajectories.isNotEmpty()) {
            item { AgentSectionTitle("🧭 走向分析") }
            items(report.trajectories) { trajectory ->
                InfoRow(trajectory)
            }
        }

        if (report.claims.isNotEmpty()) {
            item { AgentSectionTitle("📋 说法汇总") }
            items(report.claims) { claim ->
                InfoRow(claim)
            }
        }

        if (skill != null) {
            item { AgentSectionTitle("📖 当前角色机制提示 · ${skill.name}") }
            val keys = listOf("特殊判定", "克制关系", "实战用途", "会议影响", "触发条件")
            keys.forEach { key ->
                val value = skill.attrs.firstOrNull { it.first == key }?.second
                if (!value.isNullOrBlank()) {
                    item { InfoRow("$key：$value") }
                }
            }
        }

        if (events.isEmpty()) {
            item {
                Text(
                    "还没有可分析的事件。先在时间轴记录几条信息，Agent 才能推理。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AgentSectionTitle(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.height(1.dp).weight(1f).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

@Composable
private fun InfoRow(text: String) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Text(text, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(13.dp))
    }
}

/** 规则化建议：不是大模型，但每条判断都对应手册里的机制 */
private fun agentAdvice(suspicion: String): String = when {
    suspicion.contains("说法矛盾") -> "核对两人的报信时机；若是殡仪员/通灵师结论冲突，优先确认是否被变形者或假信息误导。"
    suspicion.contains("从") && suspicion.contains("到") -> "短时间内跨区域：查地图是否有管道，并结合观鸟者/探测员的位置记录验证。"
    else -> "结合会议发言顺序与角色机制手册复核，别只凭单一线索下结论。"
}
