package com.gooseassist.ui

import com.gooseassist.assist.recallForSeat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.RoundEvent
import com.gooseassist.assist.SelfLifeResolver
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.Phase
import com.gooseassist.data.repo.projectGameHistory
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.tools.PlayerEvidenceQuery
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.review.ReviewLedger
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Native whole-game player archive. It reuses the deterministic rows returned to the Agent,
 * so the screen and the model cannot disagree about what was observed, claimed or inferred.
 */
@Composable
fun PlayerArchiveScreen(gameId: Long, onBack: () -> Unit, initialPlayer: Int = 1,
                        onOpenRoleIntel: () -> Unit = {}) {
    val repo = ServiceLocator.gameRepository
    val eventFlow = remember(repo, gameId) { repo.eventsOf(gameId) }
    val stored by eventFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val liveId by repo.currentGameId.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val liveEvents by AssistRuntime.events.collectAsStateWithLifecycle()
    val isLive = gameId == liveId && timer.serviceRunning && timer.phase in setOf(Phase.ROUND, Phase.MEETING)
    val selfNumber by AssistRuntime.selfNumber.collectAsStateWithLifecycle()
    val recallContext=androidx.compose.ui.platform.LocalContext.current
    val recallSeat=remember(gameId,isLive,selfNumber) {
        if(isLive)selfNumber?.toIntOrNull() else recallContext.getSharedPreferences("confirmed_game_seats",0)
            .getInt(gameId.toString(),0).takeIf { it in 1..15 }
    }
    val raw = remember(gameId, stored, liveEvents, isLive,recallSeat) {
        projectGameHistory(gameId, stored, if (isLive) liveEvents else emptyList()).recallForSeat(recallSeat)
    }
    val events = remember(raw, gameId) { raw.map { GooseAdapter.toGameEvent(it, gameId) } }
    val originals = remember(events, raw) { events.zip(raw).associate { it.first.id to it.second } }
    var evidenceEvent by remember(gameId) { mutableStateOf<RoundEvent?>(null) }
    val roles = ServiceLocator.rolesRepository.all()
    val names = remember(roles) { roles.associate { it.id to it.name } }
    val selfLife = remember(events, selfNumber) {
        SelfLifeResolver.resolveGameEvents(events, selfNumber?.toIntOrNull())
    }

    val reviewChange by ServiceLocator.reviewCorrections.changes.collectAsStateWithLifecycle()
    var ledger by remember(gameId) { mutableStateOf<ReviewLedger?>(null) }
    LaunchedEffect(gameId, reviewChange) {
        ledger = withContext(Dispatchers.IO) { ServiceLocator.reviewCorrections.read(gameId) }
    }
    val corrections = remember(events, ledger) {
        CorrectionIndex.build(ledger ?: ReviewLedger(emptyList()), events)
    }
    var evidence by remember(gameId, events, names, corrections) {
        mutableStateOf<Map<Int, List<JSONObject>>>(emptyMap())
    }
    var rowsReady by remember(gameId, events, names, corrections) { mutableStateOf(false) }
    LaunchedEffect(gameId, events, names, corrections) {
        evidence = withContext(Dispatchers.Default) {
            val job = kotlinx.coroutines.currentCoroutineContext()
            val ordered = events.sortedWith(compareBy<GameEvent> { it.round }.thenBy { it.offsetMs }
                .thenBy { it.wallClock }.thenBy { it.id })
            PlayerEvidenceQuery.index(ordered, names, corrections, check = { job.ensureActive() })
        }
        rowsReady = true
    }
    var selected by remember(gameId, initialPlayer) {
        mutableIntStateOf(initialPlayer.coerceIn(1, 15))
    }
    val rows = evidence[selected].orEmpty()
    val pictures=remember(raw,selected) {
        raw.mapNotNull { event ->
            val card=com.gooseassist.assist.RecallCard.read(event.note) ?: return@mapNotNull null
            if(selected in card.seats || selected in card.nearby || selected==card.target) event to card else null
        }.sortedBy { it.second.kind.ordinal }
    }
    val summaries = remember(evidence) {
        (1..15).map { number -> number to evidence[number].orEmpty().count { row ->
            row.optString("source") == "OBSERVED" &&
                row.optJSONObject("review")?.optBoolean("suppressed") != true &&
                row.optString("kind") in SIGHTING_KINDS
        } }
    }
    val observed = rows.filter {
        it.optString("source") == "OBSERVED" && it.optString("kind") in SIGHTING_KINDS &&
            it.optJSONObject("review")?.optBoolean("suppressed") != true
    }
    val playerChips = summaries.ifEmpty { (1..15).map { it to 0 } }
    val roleClaims = rows.filter { it.optString("kind") == "STATEMENT" && it.optInt("speaker") == selected }
        .flatMap { row ->
            val claims = row.optJSONArray("claims") ?: return@flatMap emptyList()
            (0 until claims.length()).mapNotNull { index ->
                claims.optJSONObject(index)?.takeIf { it.optString("kind") == "ROLE" }?.optString("value")
                    ?.takeIf { it.isNotBlank() }
            }
        }.distinct()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GooseScreenHeader("玩家档案",
                "第 $gameId 局 · ${if (isLive) "当前对局" else "已保存记录"} · 观测、玩家发言、技能与推断分开",
                onBack)
            if (selfLife.isDead) Text("已出局 · 本页包含出局后的观战/事后记录；Agent 实时查询已隔离在出局时刻。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        item {
            TextButton(onClick = onOpenRoleIntel, modifier = Modifier.padding(vertical = 4.dp)) {
                Text("查看技能记录")
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                playerChips.forEach { (number, count) ->
                    FilterChip(selected == number, { selected = number },
                        label = { Text("${number}号 · ${if (rowsReady) count else "…"}") })
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("$selected 号", style = MaterialTheme.typography.headlineSmall)
                if (!rowsReady) {
                    Text("正在后台整理整局记录…", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("整局已归属目击 ${observed.size} 次 · 相关记录 ${rows.size} 条",
                        style = MaterialTheme.typography.titleSmall)
                    val first = observed.firstOrNull()
                    val last = observed.lastOrNull()
                    Text(if (first == null) "尚无已确认的号码目击。" else
                        "首次：第${first.optInt("round")}轮 ${TimeFmt.mmss(first.optLong("offsetMs"))} · ${first.optString("summary")}",
                        style = MaterialTheme.typography.bodySmall)
                    if (last != null && last.optString("eventId") != first?.optString("eventId")) {
                        Text("最近：第${last.optInt("round")}轮 ${TimeFmt.mmss(last.optLong("offsetMs"))} · ${last.optString("summary")}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (roleClaims.isNotEmpty()) Text("角色自述：${roleClaims.joinToString("、")}（PLAYER_CLAIM，不是真实身份）",
                        style = MaterialTheme.typography.bodySmall)
                    Text("最后目击不是实时位置；扫描候选、技能目标、尸体候选和自述不会自动变成目击或存活结论。",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if(pictures.isNotEmpty())item {
            Text("相关画面 · 候选号码待核",style=MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                pictures.forEach { (event,card) ->
                    TextButton(onClick={evidenceEvent=event}) {
                        val relation=if(selected in card.seats)"本帧" else "邻近帧"
                        Text("第${event.roundIndex}轮 ${TimeFmt.mmss(event.offsetMs)} · ${card.kind.label} · $relation")
                    }
                }
            }
        }
        item { HorizontalDivider() }
        if (!rowsReady) {
            item { Text("正在整理第 $selected 号证据…") }
        } else if (rows.isEmpty()) {
            item { Text("该号码在当前记录中没有可归属证据。记录缺失不证明玩家不在场。") }
        } else {
            items(rows, key = { it.getString("eventId") }) { row ->
                PlayerEvidenceRow(row, originals[row.getString("eventId")]?.let { original -> { evidenceEvent = original } })
                HorizontalDivider()
            }
        }
        item {
            Text("原识别和人工修订分别保存；标为误报的记录仍显示在这里，但不计入目击统计。截图仅保留本地引用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    evidenceEvent?.let { EvidenceDialog(it) { evidenceEvent = null } }
}

@Composable
private fun PlayerEvidenceRow(row: JSONObject, onEvidence: (() -> Unit)? = null) {
    val review = row.optJSONObject("review")
    val suppressed = review?.optBoolean("suppressed") == true
    val active = review?.optJSONObject("active")
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("第${row.optInt("round")}轮 ${TimeFmt.mmss(row.optLong("offsetMs"))} · ${kindLabel(row.optString("kind"))}",
            fontWeight = FontWeight.Bold)
        Text(row.optString("summary"), style = MaterialTheme.typography.bodyMedium)
        Text(sourceLabel(row.optString("source")), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (row.optString("recordedSource") == "PLAYER_RECORDED")
            Text("投票结果由玩家从游戏画面录入，不是自动投票监控。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (suppressed) {
            Text("人工复核：原识别已标误报；原记录保留，不计入目击档案或正面证据。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else if (active != null) {
            Text("人工复核：${findingLabel(active.optString("finding"))}；修正值仅作事后 PLAYER_CLAIM，不改写原识别。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (row.has("evidenceImage") && !row.isNull("evidenceImage")) {
            Text("有本地保存的截图引用；不上传图像或路径。", style = MaterialTheme.typography.bodySmall)
            if (onEvidence != null) TextButton(onClick = onEvidence) {
                Text(if (row.optString("kind") == "PUBLIC_VOTE_COUNT") "查看公布原图" else "查看原图")
            }
        }
    }
}

private val SIGHTING_KINDS = setOf("SIGHTING", "SPECIAL_SIGHTING", "SIGHTING_MODE_UNKNOWN")

private fun sourceLabel(source: String): String = when (source) {
    "OBSERVED" -> "来源：画面观测"
    "PLAYER_CLAIM" -> "来源：玩家发言"
    "INFERRED" -> "来源：本地推断"
    else -> "来源：未知（不当作正面目击）"
}

private fun kindLabel(kind: String): String = when (kind) {
    "SIGHTING" -> "普通目击"
    "SPECIAL_SIGHTING" -> "特殊视野目击"
    "SIGHTING_MODE_UNKNOWN" -> "视野未记录的旧目击"
    "DEPARTURE" -> "离开记录"
    "SCAN_PIN" -> "号码扫描候选"
    "SKILL_RESULT" -> "技能结果"
    "BODY" -> "尸体观察"
    "OWN_KILL" -> "本人出刀"
    "STATEMENT" -> "发言归属"
    "MEETING_RESULT" -> "会议投票结果"
    "PLAYER_MARK" -> "会议标注（本人判断）"
    "PUBLIC_VOTE_COUNT" -> "公开票数（画面读取）"
    else -> kind
}

private fun findingLabel(finding: String): String = when (finding) {
    "WRONG_NUMBER" -> "号码修正"
    "WRONG_POSITION" -> "位置修正"
    "FALSE_POSITIVE" -> "误报"
    "PATH_GAP" -> "路线断点"
    "SKILL_RESULT" -> "技能结果修正"
    else -> "其他复核"
}
