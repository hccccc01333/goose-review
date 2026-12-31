package com.gooseassist.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.analysis.LieModel
import com.gooseassist.analysis.SpeechStyleModel
import com.gooseassist.data.LieModelStore
import com.gooseassist.data.SpeechStyleStore
import com.gooseassist.data.db.EventEntity
import com.gooseassist.data.llm.LlmClient
import com.gooseassist.data.llm.LlmSettings
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 发言档案：持续收集会议发言时长，赛后用揭示的身份牌做对照，
 * 生成可用于训练说谎鉴别模型的结构化样本，并可交给 LLM 做规则化分析。
 */
@Composable
fun SpeechArchiveScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val repo = ServiceLocator.gameRepository
    val llmConfig by LlmSettings.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var analysisJob by remember { mutableStateOf<Job?>(null) }
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val events = if (gameId != null) {
        repo.eventsOf(gameId!!).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else emptyList()
    val speeches = events.filter { it.type == EventType.SPEECH.name }
    val revealed by AssistRuntime.revealedRoles.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    var llmResult by remember { mutableStateOf("") }
    LaunchedEffect(gameId) { analysisJob?.cancel(); analysisJob=null; llmResult="" }
    var modelResult by remember { mutableStateOf("") }
    var styleResult by remember { mutableStateOf("") }

    val grouped: Map<String, List<EventEntity>> = speeches.groupBy { parseSpeaker(it.note) }
    val dataset = grouped.map { (speaker, list) ->
        mapOf(
            "player" to speaker,
            "total_speech_seconds" to list.sumOf { parseSeconds(it.note) },
            "speech_count" to list.size,
            "revealed_role" to (revealed[speaker] ?: "未揭示"),
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("发言档案", "发言时长 ↔ 揭示身份样本", onBack)
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("会议发言持续收集", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "主页打开「发言记录」后，工具按静音切分每段发言，自动记下是谁（编号/声纹）以及持续多久。" +
                            "赛后在下面输入揭示的身份，即可形成「发言—身份」样本。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Text("揭示身份（格式：玩家名 空格 角色名）", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    val parts = draft.trim().split(Regex("\\s+"), limit = 2)
                    if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        com.gooseassist.data.RevealedRolesStore.save(revealed + (parts[0] to parts[1]))
                        draft = ""
                    } else {
                        Toast.makeText(context, "格式不对", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("记录") }
            }
        }

        if (grouped.isEmpty()) {
            item {
                Text("还没有发言记录", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            items(grouped.keys.toList()) { speaker ->
                val list = grouped[speaker] ?: emptyList()
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "$speaker · 共 ${list.sumOf { parseSeconds(it.note) }} 秒 · ${list.size} 段",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "揭示身份：${revealed[speaker] ?: "未揭示"}",
                            fontSize = 11.sp,
                            color = if (revealed.containsKey(speaker)) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        list.takeLast(3).forEach {
                            Text(it.note, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = {
                    val nonGoose = ServiceLocator.rolesRepository.all()
                        .filter { it.faction != "goose" }
                        .map { it.name }
                        .toSet()
                    val samples = LieModel.buildSamples(events, revealed, nonGoose)
                    if (samples.isEmpty()) {
                        modelResult = "样本不足：先开启发言记录，并揭示至少一名玩家身份。"
                    } else {
                        val model = LieModelStore.load()
                        model.train(samples)
                        LieModelStore.save(model)
                        modelResult = buildString {
                            appendLine("本地训练完成：${samples.size} 个样本，训练集准确率 ${(model.accuracy(samples) * 100).toInt()}%")
                            samples.forEach {
                                appendLine("${it.player}：怀疑度 ${(model.score(it.features) * 100).toInt()}%（实际 ${if (it.label) "非鹅" else "鹅"}）")
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) { Text("训练本地怀疑度模型（只用本机样本）", fontSize = 12.sp) }
        }

        item {
            OutlinedButton(
                onClick = {
                    val roleRepo = ServiceLocator.rolesRepository
                    val samples = SpeechStyleModel.buildSamples(events, revealed) { name ->
                        roleRepo.all().firstOrNull { it.name == name }?.faction
                    }
                    if (samples.isEmpty()) {
                        styleResult = "样本不足：先开启「发言转写」，并在赛后揭示玩家身份。"
                    } else {
                        val model = SpeechStyleStore.load()
                        model.train(samples)
                        SpeechStyleStore.save(model)
                        styleResult = buildString {
                            appendLine("训练完成：${samples.size} 条转写样本，类别 ${model.trainedFactions()}")
                            model.trainedFactions().forEach { faction ->
                                val words = model.topWords(faction).joinToString("、") { it.first }
                                appendLine("$faction 高频说法：$words")
                            }
                            appendLine("—— 逐人风格倾向 ——")
                            samples.groupBy { it.player }.forEach { (player, list) ->
                                val scores = model.predict(list.joinToString(" ") { it.text })
                                val best = scores.maxByOrNull { it.value }
                                if (best != null) {
                                    appendLine("$player → ${best.key}（实际 ${list.first().faction}）")
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) { Text("训练说话风格模型（转写文字 ↔ 阵营）", fontSize = 12.sp) }
        }

        if (styleResult.isNotBlank()) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(styleResult, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(14.dp))
                }
            }
        }

        if (modelResult.isNotBlank()) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(modelResult, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(14.dp))
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(dataset.toString()))
                        Toast.makeText(context, "样本已复制", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = dataset.isNotEmpty(),
                ) { Text("导出样本", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = {
                        val cfg = LlmSettings.config.value
                        llmResult = "分析中…"
                        val system = "你是鹅鸭杀行为分析助手。只根据给定的发言时长与揭示身份做保守推断，" +
                            "不要断言身份。输出：1)说话最多的人 2)身份与话语量是否反常 3)需复核的对象。"
                        val user = dataset.toString()
                        analysisJob = scope.launch {
                            try { llmResult = LlmClient.chat(cfg, system, user) }
                            catch (cancel: CancellationException) { throw cancel }
                            catch (failure: Exception) { llmResult = "失败：${failure.message}" }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = dataset.isNotEmpty() && llmConfig.enabled && analysisJob?.isActive != true,
                ) { Text("LLM 分析", fontSize = 12.sp) }
            }
        }

        if (llmResult.isNotBlank()) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(llmResult, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(14.dp))
                }
            }
        }
    }
}

private fun parseSpeaker(note: String): String = note.substringBefore(" 发言").ifBlank { "未知" }

private fun parseSeconds(note: String): Int =
    Regex("(\\d+)\\s*秒").find(note)?.groupValues?.get(1)?.toIntOrNull() ?: 0
