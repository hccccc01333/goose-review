package com.gooseassist.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.MeetingBrief
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.db.EventEntity
import com.gooseassist.data.db.GameEntity
import com.gooseassist.data.roles.RoleInfo
import com.gooseassist.detect.PlayerPlate
import com.gooseassist.util.TimeFmt
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import com.gooseassist.assist.RoundEvent
import com.gooseassist.assist.RoundEvidenceBriefBuilder
import com.gooseassist.game.goose.GooseAdapter

@Composable
fun TimelineScreen(onBack: () -> Unit) {
    val repo = ServiceLocator.gameRepository
    val rolesRepo = ServiceLocator.rolesRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val roleNotes = remember { mutableStateMapOf<String, String>() }

    val currentGameId = gameId
    val game: GameEntity? = if (currentGameId != null) {
        repo.gameById(currentGameId).collectAsStateWithLifecycle(initialValue = null).value
    } else {
        null
    }
    val events: List<EventEntity> = if (currentGameId != null) {
        repo.eventsOf(currentGameId).collectAsStateWithLifecycle(initialValue = emptyList()).value
    } else {
        emptyList()
    }
    val runtimeEvents by AssistRuntime.events.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val showBrief=!(timer.serviceRunning && timer.phase==com.gooseassist.detect.Phase.ROUND)
    val raw=remember(events,runtimeEvents,timer.serviceRunning,currentGameId) {
        val stored=events.mapNotNull {e->EventType.entries.firstOrNull {it.name==e.type}?.let {RoundEvent(e.id,it,e.roundIndex,e.offsetMs,e.wallClock,e.note,e.sourceEventId)}}
        (stored+if(timer.serviceRunning)runtimeEvents else emptyList()).distinctBy {listOf(it.type,it.roundIndex,it.offsetMs,it.wallClock,it.note,it.sourceEventId)}
    }
    var archived by remember(currentGameId) {mutableStateOf<com.gooseassist.assist.StoredRoute?>(null)}
    LaunchedEffect(currentGameId) {
        archived=currentGameId?.let {id->withContext(Dispatchers.IO) {runCatching {ServiceLocator.routeArchiveStore.load(id)}.getOrNull()}}
    }
    val routePoints=if(!showBrief)emptyList() else if(timer.serviceRunning)AssistRuntime.continuousRoute.allPoints().ifEmpty {archived?.points.orEmpty()} else archived?.points.orEmpty()
    val rounds=(raw.map {it.roundIndex}+routePoints.map {it.round}).filter {it>0}.distinct().sorted()
    var briefRound by remember(currentGameId) {mutableStateOf<Int?>(null)}
    val chosenRound=briefRound?.takeIf {it in rounds} ?: rounds.lastOrNull() ?: 1
    val brief=remember(raw,routePoints,chosenRound,currentGameId,showBrief) {if(showBrief)RoundEvidenceBriefBuilder.build(currentGameId,chosenRound,raw.map {GooseAdapter.toGameEvent(it,currentGameId)},routePoints) else null}
    var evidence by remember(currentGameId) {mutableStateOf<RoundEvent?>(null)}

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GooseScreenHeader("本局时间轴", "角色专属记录与事件", onBack)
            }
        }

        if (currentGameId == null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        "还没有进行中的对局：按悬浮窗「开局」后，自动与手动记录的事件都会出现在这里。",
                        modifier = Modifier.padding(14.dp),
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            item { RoleSection(game?.myRole, rolesRepo.all(), onSelect = { roleId ->
                scope.launch { repo.setMyRole(currentGameId, roleId) }
            }) }

            val role = rolesRepo.byId(game?.myRole)
            if (role != null) {
                if (role.assists.isNotEmpty()) {
                    item {
                        RoleAssistCard(
                            role = role,
                            events = events,
                            onRecord = { label, detail ->
                                val snapshot = AssistRuntime.timer.value
                                val offset = snapshot.roundElapsedAt(SystemClock.elapsedRealtime())
                                val roundIndex = if (snapshot.phase == com.gooseassist.detect.Phase.MEETING) {
                                    snapshot.meetingCount
                                } else {
                                    snapshot.meetingCount + 1
                                }
                                scope.launch {
                                    repo.addEvent(
                                        currentGameId,
                                        EventType.MANUAL_NOTE.name,
                                        roundIndex,
                                        offset,
                                        System.currentTimeMillis(),
                                        "【${role.name}·$label】$detail",
                                    )
                                }
                            },
                        )
                    }
                } else if (role.fields.isNotEmpty()) {
                    // 兼容用户自定义但未配置 assists 的角色：退回通用文本字段
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                                Text("角色快捷记录：${role.name}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                role.fields.forEach { field ->
                                    val key = "${role.id}.${field.key}"
                                    OutlinedTextField(
                                        value = roleNotes[key] ?: "",
                                        onValueChange = { roleNotes[key] = it },
                                        placeholder = { Text(field.label) },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        OutlinedButton(onClick = {
                                            val text = roleNotes[key]?.takeIf { it.isNotBlank() } ?: return@OutlinedButton
                                            val snapshot = AssistRuntime.timer.value
                                            val offset = snapshot.roundElapsedAt(SystemClock.elapsedRealtime())
                                            val roundIndex = if (snapshot.phase == com.gooseassist.detect.Phase.MEETING) {
                                                snapshot.meetingCount
                                            } else snapshot.meetingCount + 1
                                            scope.launch {
                                                repo.addEvent(
                                                    currentGameId,
                                                    EventType.MANUAL_NOTE.name,
                                                    roundIndex,
                                                    offset,
                                                    System.currentTimeMillis(),
                                                    "【${role.name}·${field.label}】$text",
                                                )
                                                roleNotes[key] = ""
                                            }
                                        }) { Text("记录", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                if(!showBrief)Text("进入会议后可查看本轮证据摘要。")
                else {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        rounds.forEach {r->OutlinedButton(onClick={briefRound=r}) {Text(if(r==chosenRound)"第${r}轮 · 当前" else "第${r}轮")}}
                    }
                    brief?.let {RoundBriefView(it) {id->raw.firstOrNull {"$currentGameId:${it.id}"==id}?.let {evidence=it}}}
                }
            }

            item { ClueAnalysisCard(events) }

            item { Text("事件（${events.size}）", fontSize = 16.sp, fontWeight = FontWeight.Bold) }

            if (events.isEmpty()) {
                item {
                    Text("暂无事件", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                items(events.asReversed(), key = { it.id }) { event ->
                    DbEventRow(event)
                }
            }
        }
    }
    evidence?.let {row->
        val image=com.gooseassist.roleintel.RoleIntel.read(row.note)?.image
        val note=if(image==null)row.note else com.gooseassist.assist.SpatialEvidence.attach(row.note,com.gooseassist.assist.SpatialEvidence(null,null,image=image))
        EvidenceDialog(row.copy(note=note)) {evidence=null}
    }
}

@Composable
private fun MeetingBriefCard(notes: List<String>, plates: Map<String, PlayerPlate>, roleName: String?) {
    val clipboard = LocalClipboardManager.current
    val brief = MeetingBrief.build(notes, plates, roleName)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text("会议速记 · 可直接复述", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(brief, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { clipboard.setText(AnnotatedString(brief)) }) {
                Text("复制发言稿", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RoleSection(selectedRoleId: String?, roles: List<RoleInfo>, onSelect: (String?) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text("我的角色", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            listOf("goose" to "鹅方", "duck" to "鸭方", "neutral" to "中立").forEach { (faction, label) ->
                Spacer(Modifier.height(2.dp))
                Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    roles.filter { it.faction == faction }.forEach { role ->
                        val selected = role.id == selectedRoleId
                        if (selected) {
                            Button(onClick = { onSelect(null) }) { Text(role.name, fontSize = 12.sp) }
                        } else {
                            OutlinedButton(onClick = { onSelect(role.id) }) { Text(role.name, fontSize = 12.sp) }
                        }
                    }
                }
            }
            roles.firstOrNull { it.id == selectedRoleId }?.let { role ->
                if (role.tips.isNotBlank()) {
                    Text("提示：${role.tips}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DbEventRow(event: EventEntity) {
    val type = runCatching { EventType.valueOf(event.type) }.getOrDefault(EventType.MANUAL_NOTE)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(eventLabel(type), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text("#${event.roundIndex}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(TimeFmt.mmss(event.offsetMs), fontSize = 14.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    TimeFmt.wallClock(event.wallClock),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (event.note.isNotBlank()) {
                Text(com.gooseassist.assist.SpatialEvidence.text(event.note), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun eventLabel(type: EventType): String = when (type) {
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
