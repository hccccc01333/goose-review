package com.gooseassist.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.analysis.RoleInsight
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.Phase
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.launch

/**
 * 角色 Copilot：每个角色都有自己的工具、状态、机制提醒和专属分析。
 * 数据来自 roles.json（辅助动作）与 skills.json（32 字段机制库）。
 */
@Composable
fun RoleCopilotScreen(onBack: () -> Unit) {
    val repo = ServiceLocator.gameRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val events = if (gameId != null) {
        repo.eventsOf(gameId!!).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else emptyList()
    val scope = rememberCoroutineScope()
    val roles = ServiceLocator.rolesRepository.all()
    val manual = ServiceLocator.skillManual

    var faction by remember { mutableStateOf("goose") }
    var selectedId by remember { mutableStateOf(roles.firstOrNull { it.faction == "goose" }?.id ?: "") }
    val detected by AssistRuntime.detectedRole.collectAsStateWithLifecycle()

    // 识别到角色牌后自动切到对应角色的 Copilot，用户无需手动选
    LaunchedEffect(detected?.roleId) {
        val d = detected ?: return@LaunchedEffect
        val r = roles.firstOrNull { it.id == d.roleId } ?: return@LaunchedEffect
        faction = r.faction
        selectedId = r.id
    }

    val role = roles.firstOrNull { it.id == selectedId }
    val skill = manual.byId(selectedId)

    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val insights = role?.let { RoleInsight.analyze(it.id, it.name, events, skill?.attrs ?: emptyList()) } ?: emptyList()

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("角色 Copilot", "每角色专属工具与推理", onBack)
            }
        }

        if (detected != null) {
            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Text(
                        "🤖 自动识别到角色牌：${detected!!.name}（${(detected!!.confidence * 100).toInt()}%）· 已自动切换到专属工具",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("goose" to "鹅方", "duck" to "鸭方", "neutral" to "中立").forEach { (id, label) ->
                    if (faction == id) {
                        Button(onClick = {
                            faction = id
                            selectedId = roles.firstOrNull { it.faction == id }?.id ?: ""
                        }) { Text(label, fontSize = 12.sp) }
                    } else {
                        OutlinedButton(onClick = {
                            faction = id
                            selectedId = roles.firstOrNull { it.faction == id }?.id ?: ""
                        }) { Text(label, fontSize = 12.sp) }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                roles.filter { it.faction == faction }.forEach { r ->
                    if (r.id == selectedId) {
                        Button(onClick = { selectedId = r.id }) { Text(r.name, fontSize = 12.sp) }
                    } else {
                        OutlinedButton(onClick = { selectedId = r.id }) { Text(r.name, fontSize = 12.sp) }
                    }
                }
            }
        }

        if (role == null) {
            item { Text("该阵营暂无角色", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(role.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(4.dp))
                        val pos = skill?.attrs?.firstOrNull { it.first == "角色定位" }?.second
                        if (!pos.isNullOrBlank()) Text("定位：$pos", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.height(6.dp))
                        Text(role.tips, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(enabled = timer.serviceRunning && timer.phase in setOf(Phase.ROUND, Phase.MEETING), onClick = {
                            AssistRuntime.currentRoleId.value = role.id
                            ServiceLocator.worldState.setRole(role.id)
                            scope.launch { gameId?.let { repo.setMyRole(it, role.id) } }
                        }) { Text("确认本局使用此角色") }
                    }
                }
            }

            // 角色专属工具（只有存在对局时可记录）
            if (gameId != null && role.assists.isNotEmpty()) {
                item {
                    RoleAssistCard(
                        role = role,
                        events = events,
                        onRecord = { label, detail ->
                            val snapshot = AssistRuntime.timer.value
                            val offset = snapshot.roundElapsedAt(SystemClock.elapsedRealtime())
                            val roundIndex = if (snapshot.phase == Phase.MEETING) {
                                snapshot.meetingCount
                            } else snapshot.meetingCount + 1
                            scope.launch {
                                repo.addEvent(
                                    gameId!!,
                                    com.gooseassist.assist.EventType.MANUAL_NOTE.name,
                                    roundIndex,
                                    offset,
                                    System.currentTimeMillis(),
                                    "【${role.name}·$label】$detail",
                                )
                            }
                        },
                    )
                }
            } else if (gameId == null) {
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Text(
                            "还没有对局：先在主页「开始辅助」并开局，专属工具才能记录到本局。",
                            fontSize = 12.sp,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            // 角色专属分析
            if (insights.isNotEmpty()) {
                item { CopilotTitle("🔍 ${role.name} · 专属分析") }
                insights.forEach { insight ->
                    item {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Text(insight, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(13.dp))
                        }
                    }
                }
            }

            // 机制速查（来自 32 字段库）
            if (skill != null) {
                item { CopilotTitle("📖 机制速查") }
                val keys = listOf("技能名称", "技能对象", "开局CD", "循环CD", "会议后CD", "持续时间", "使用次数", "触发条件", "会议影响", "特殊判定", "克制关系", "实战用途")
                keys.forEach { key ->
                    val value = skill.attrs.firstOrNull { it.first == key }?.second
                    if (!value.isNullOrBlank()) {
                        item {
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(
                                    key,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(76.dp),
                                )
                                Text(value, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CopilotTitle(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.height(1.dp).weight(1f).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}
