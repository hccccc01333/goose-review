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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EncounterNote
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.db.EventEntity
import com.gooseassist.detect.Phase
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.flow.flowOf

@Composable
fun EncounterScreen(onBack: () -> Unit) {
    val repo = ServiceLocator.gameRepository
    val gameId by repo.currentGameId.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    if(timer.phase==Phase.MEETING && gameId!=null) {
        GameRouteScreen(gameId!!,onBack);return
    }
    if (timer.phase != Phase.MEETING) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            GooseScreenHeader("每轮记录", "会议中开放查看", onBack)
            Text("识别到进入会议后，可以查看本轮及之前各轮的路线和相遇记录。", modifier = Modifier.padding(top = 16.dp))
        }
        return
    }
    val recording by AssistRuntime.realTimeRecordEnabled.collectAsStateWithLifecycle()
    val events: List<EventEntity> by (gameId?.let { repo.eventsOf(it) }
        ?: flowOf(emptyList())).collectAsStateWithLifecycle(initialValue = emptyList())

    val records = events.sortedWith(compareBy<EventEntity> {it.roundIndex}.thenBy {it.offsetMs}.thenBy {it.id})
        .mapNotNull { event -> EncounterNote.parse(event.note)?.let { event to it } }
    val grouped = records.groupBy { it.first.roundIndex }.toSortedMap()

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { GooseScreenHeader("遭遇记录", "时间 · 地点 · 几号/名字", onBack) }
        item { EncounterStatus(timer.phase, recording, records.size) }

        if (records.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(
                        "还没有遭遇记录。开始辅助并进入对局后，遇到玩家或地点变化会自动记录。",
                        modifier = Modifier.padding(16.dp),
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            grouped.forEach { (round, roundRecords) ->
                item {
                    Text(
                        "第 $round 回合 · ${roundRecords.size} 条",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                items(roundRecords.asReversed(), key = { it.first.id }) { (event, note) ->
                    EncounterCard(event, note)
                }
            }
        }
    }
}

@Composable
private fun EncounterStatus(phase: Phase, recording: Boolean, count: Int) {
    val status = when {
        phase == Phase.IDLE -> "待机 · 进入对局后开始记录"
        phase == Phase.MEETING -> "会议中 · 回合遭遇记录暂停"
        phase == Phase.ENDED -> "对局结束"
        recording -> "正在自动记录"
        else -> "自动记录已暂停"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(status, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text("本局共 $count 条遭遇记录", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("🪿", fontSize = 26.sp)
        }
    }
}

@Composable
private fun EncounterCard(event: EventEntity, note: EncounterNote) {
    val scale by AssistRuntime.projectionScale.collectAsStateWithLifecycle()
    val spatial = com.gooseassist.assist.SpatialEvidence.read(event.note)
    val area = spatial?.project(null, scale)?.displayArea
        ?: if (!com.gooseassist.assist.EncounterPlaces.isUnknown(note.area)) note.area
        else if (spatial == null) "观察地点：${note.area}" else "目标位置待确认"
    val tint = when (note.kind) {
        com.gooseassist.assist.EncounterEventKind.MET -> MaterialTheme.colorScheme.primary
        com.gooseassist.assist.EncounterEventKind.ARRIVED -> MaterialTheme.colorScheme.secondary
        com.gooseassist.assist.EncounterEventKind.LEFT -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(note.kind.label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = tint)
                Spacer(Modifier.width(8.dp))
                Text(area, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(TimeFmt.mmss(event.offsetMs), fontSize = 13.sp, color = tint)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                note.players.joinToString("、").ifBlank { "未识别到玩家" },
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                TimeFmt.wallClock(event.wallClock),
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
