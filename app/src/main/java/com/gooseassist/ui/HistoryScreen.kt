package com.gooseassist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.repo.GameRepository
import com.gooseassist.data.repo.PlayerMark
import com.gooseassist.util.TimeFmt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpenGame: (Long) -> Unit = {}) {
    val repo = ServiceLocator.gameRepository
    val roles = ServiceLocator.rolesRepository
    val games by repo.games().collectAsStateWithLifecycle(initialValue = emptyList())
    val dateFormat = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var expandedGameId by remember { mutableStateOf<Long?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("历史对局", "复盘与数据导出", onBack)
            }
        }

        if (games.isEmpty()) {
            item {
                Text("还没有对局记录", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            items(games, key = { it.id }) { game ->
                val expanded = expandedGameId == game.id
                val durationMs = (game.endedAt ?: System.currentTimeMillis()) - game.startedAt
                val role = roles.byId(game.myRole)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedGameId = if (expanded) null else game.id }
                            .padding(14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(dateFormat.format(Date(game.startedAt)), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (game.endedAt == null) "进行中" else "时长 ${TimeFmt.mmss(durationMs)}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(if (expanded) "收起 ▲" else "详情 ▼", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            buildString {
                                append("玩家 ${game.playerCount} 人")
                                role?.let { append(" · 我的角色：${it.name}") }
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (expanded) {
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { onOpenGame(game.id) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                            ) { Text("打开完整对局详情 →", fontSize = 12.sp) }
                            Spacer(Modifier.height(10.dp))
                            GameDetail(gameId = game.id, repo = repo, onDeleted = { expandedGameId = null })
                        }
                    }
                }
            }
        }
    }
}

/** 展开的对局详情：玩家标记 + 事件时间轴 + 删除（两步确认） */
@Composable
private fun GameDetail(gameId: Long, repo: GameRepository, onDeleted: () -> Unit) {
    val scope = rememberCoroutineScope()
    val playerRows by remember(repo, gameId) { repo.playersOf(gameId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val eventRows by remember(repo, gameId) { repo.eventsOf(gameId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val players = playerRows.filter { it.gameId == gameId }
    val events = eventRows.filter { it.gameId == gameId }
    var confirmDelete by remember(gameId) { mutableStateOf(false) }

    Text("玩家（${players.size}）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
    if (players.isEmpty()) {
        Text("无玩家记录", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        players.forEach { player ->
            val mark = PlayerMark.entries.getOrElse(player.mark) { PlayerMark.NONE }
            Text(
                "• ${player.name}${if (player.isAlive) "" else " 💀"} · ${mark.label}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Spacer(Modifier.height(8.dp))
    Text("事件（${events.size}）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
    if (events.isEmpty()) {
        Text("无事件记录", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        events.asReversed().forEach { event ->
            val type = runCatching { EventType.valueOf(event.type) }.getOrDefault(EventType.MANUAL_NOTE)
            Text(
                buildString {
                    append(TimeFmt.mmss(event.offsetMs))
                    append("  #${event.roundIndex}  ${historyEventLabel(type)}")
                    if (event.note.isNotBlank()) append(" · ${com.gooseassist.assist.SpatialEvidence.text(event.note)}")
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Spacer(Modifier.height(10.dp))
    OutlinedButton(
        onClick = {
            if (confirmDelete) {
                scope.launch {
                    repo.deleteGame(gameId)
                    onDeleted()
                }
            } else {
                confirmDelete = true
            }
        },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(
            if (confirmDelete) "再次点击确认删除（不可恢复）" else "删除这场对局",
            fontSize = 12.sp,
        )
    }
}

private fun historyEventLabel(type: EventType): String = when (type) {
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
