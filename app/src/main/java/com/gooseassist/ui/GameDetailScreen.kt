package com.gooseassist.ui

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.util.TimeFmt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 三级页面：从历史对局下钻的单局详情 */
@Composable
fun GameDetailScreen(gameId: Long, onBack: () -> Unit) {
    val repo = ServiceLocator.gameRepository
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var confirmDelete by remember(gameId) { mutableStateOf(false) }
    val gameRow by remember(repo, gameId) { repo.gameById(gameId) }.collectAsStateWithLifecycle(initialValue = null)
    val playerRows by remember(repo, gameId) { repo.playersOf(gameId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val eventRows by remember(repo, gameId) { repo.eventsOf(gameId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val game = gameRow?.takeIf { it.id == gameId }
    val players = playerRows.filter { it.gameId == gameId }
    val events = eventRows.filter { it.gameId == gameId }
    val roles = ServiceLocator.rolesRepository
    val dateFormat = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val accent = MaterialTheme.colorScheme.primary
    val roleSummary = buildString {
        val duration = game?.let { (it.endedAt ?: System.currentTimeMillis()) - it.startedAt } ?: 0L
        append(if (game?.endedAt == null) "进行中" else "时长 ${TimeFmt.mmss(duration)}")
        game?.myRole?.takeIf { it.isNotBlank() }?.let {
            append(" · 我的角色：${roles.byId(it)?.name ?: it}")
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { GooseScreenHeader("对局详情", "单局完整记录", onBack) }

        item {
            GlassCard {
                Text(
                    game?.let { dateFormat.format(Date(it.startedAt)) } ?: "对局 #$gameId",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                Spacer(Modifier.height(4.dp))
                val duration = game?.let { (it.endedAt ?: System.currentTimeMillis()) - it.startedAt } ?: 0L
                Text(
                    buildString {
                        append(if (game?.endedAt == null) "进行中" else "时长 ${TimeFmt.mmss(duration)}")
                        game?.myRole?.takeIf { it.isNotBlank() }?.let {
                            append(" · 我的角色：${roles.byId(it)?.name ?: it}")
                        }
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        val text = buildString {
                            appendLine("对局 #$gameId")
                            appendLine(roleSummary)
                            appendLine("玩家：${players.joinToString("、") { it.name }}")
                            events.asReversed().forEach {
                                appendLine("${TimeFmt.mmss(it.offsetMs)} #${it.roundIndex} ${com.gooseassist.assist.SpatialEvidence.text(it.note)}")
                            }
                        }
                        clipboard.setText(AnnotatedString(text))
                        Toast.makeText(context, "对局记录已复制", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("导出记录", fontSize = 12.sp) }
                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        if (confirmDelete) {
                            scope.launch {
                                repo.deleteGame(gameId)
                                onBack()
                            }
                        } else {
                            confirmDelete = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        if (confirmDelete) "再次点击确认删除" else "删除对局",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        item { GooseSectionTitle("👥 玩家（${players.size}）") }
        if (players.isEmpty()) {
            item { Text("无玩家记录", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(players, key = { it.id }) { p ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Row(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text("${p.name}${if (p.isAlive) "" else " 💀"}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text(markLabel(p.mark), fontSize = 11.sp, color = accent)
                    }
                }
            }
        }

        item { GooseSectionTitle("⏱ 事件（${events.size}）") }
        if (events.isEmpty()) {
            item { Text("无事件记录", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(events.asReversed(), key = { it.id }) { e ->
                val label = runCatching { EventType.valueOf(e.type) }
                    .getOrDefault(EventType.MANUAL_NOTE)
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row {
                            Text(typeLabel(label), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text("#${e.roundIndex}", fontSize = 10.sp, color = accent)
                            Spacer(Modifier.width(8.dp))
                            Text(TimeFmt.mmss(e.offsetMs), fontSize = 11.sp)
                        }
                        if (e.note.isNotBlank()) {
                            Text(com.gooseassist.assist.SpatialEvidence.text(e.note), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

private fun markLabel(mark: Int): String = when (mark) {
    1 -> "互证"
    2 -> "怀疑"
    3 -> "查杀"
    4 -> "出局"
    else -> "未知"
}

private fun typeLabel(type: EventType): String = when (type) {
    EventType.GAME_START -> "开局"
    EventType.MEETING_START -> "会议开始"
    EventType.MEETING_END -> "散会"
    EventType.BODY_FOUND -> "发现尸体"
    EventType.GAME_END -> "对局结束"
    EventType.MANUAL_NOTE -> "备注"
    EventType.OBSERVE -> "目击"
    EventType.SPEECH -> "发言"
    EventType.TRANSCRIPT -> "转写"
}
