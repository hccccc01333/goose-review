package com.gooseassist.ui

import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.db.PlayerEntity
import com.gooseassist.data.repo.GameRepository
import com.gooseassist.data.repo.PlayerMark
import kotlinx.coroutines.launch

@Composable
fun RosterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = ServiceLocator.gameRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val ocrNames by AssistRuntime.ocrNames.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var newName by remember { mutableStateOf("") }
    var expandedPlayerId by remember { mutableStateOf<Long?>(null) }

    val currentGameId = gameId
    val players: List<PlayerEntity> = if (currentGameId != null) {
        repo.playersOf(currentGameId).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else {
        emptyList()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("玩家记本", "标记与身份记录", onBack)
            }
        }

        if (currentGameId == null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        "还没有进行中的对局：在主页「开始辅助」后按悬浮窗「开局」，自动创建对局。",
                        modifier = Modifier.padding(14.dp),
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("名字（留空自动编号）") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        scope.launch {
                            val name = newName.ifBlank { "玩家${players.size + 1}" }
                            repo.addPlayer(currentGameId, name)
                            newName = ""
                        }
                    }) { Text("添加") }
                }
            }

            item {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val existing = players.map { it.name }.toSet()
                            var added = 0
                            ocrNames.forEach { name ->
                                if (name !in existing) {
                                    repo.addPlayer(currentGameId, name)
                                    added++
                                }
                            }
                            Toast.makeText(context, "从画面导入 $added 个玩家", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = ocrNames.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (ocrNames.isEmpty()) "画面中暂未识别到玩家名"
                        else "一键导入识别到的玩家（${ocrNames.size}）",
                        fontSize = 13.sp,
                    )
                }
            }

            if (players.isEmpty()) {
                item {
                    Text(
                        "还没有玩家。按颜色/座位把 12~16 人加进来，会议时快速标记。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(players, key = { it.id }) { player ->
                    val mark = PlayerMark.entries.getOrElse(player.mark) { PlayerMark.NONE }
                    val color = Color(GameRepository.PLAYER_COLORS[player.colorIndex % GameRepository.PLAYER_COLORS.size])
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expandedPlayerId = if (expandedPlayerId == player.id) null else player.id
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .background(color, CircleShape),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    if (player.isAlive) player.name else "${player.name} 💀",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    mark.label,
                                    fontSize = 12.sp,
                                    color = mark.color,
                                    modifier = Modifier
                                        .background(mark.color.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            if (expandedPlayerId == player.id) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedButton(onClick = { scope.launch { repo.setMark(player.id, PlayerMark.ALLY) } }) {
                                        Text("互证", fontSize = 12.sp)
                                    }
                                    OutlinedButton(onClick = { scope.launch { repo.setMark(player.id, PlayerMark.SUSPECT) } }) {
                                        Text("怀疑", fontSize = 12.sp)
                                    }
                                    OutlinedButton(onClick = { scope.launch { repo.setMark(player.id, PlayerMark.ACCUSED) } }) {
                                        Text("查杀", fontSize = 12.sp)
                                    }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            repo.setMark(player.id, PlayerMark.OUT)
                                            repo.setAlive(player.id, false)
                                        }
                                    }) { Text("出局", fontSize = 12.sp) }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            repo.setMark(player.id, PlayerMark.NONE)
                                            repo.setAlive(player.id, true)
                                        }
                                    }) { Text("重置", fontSize = 12.sp) }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            repo.deletePlayer(currentGameId, player.id)
                                            expandedPlayerId = null
                                        }
                                    }) { Text("删除", fontSize = 12.sp) }
                                    OutlinedButton(onClick = { expandedPlayerId = null }) { Text("收起", fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "点玩家卡片展开标记按钮：互证（和他对过任务）/ 怀疑 / 查杀（指认鸭子）/ 出局。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
