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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.MeetingOutcome
import com.gooseassist.assist.MeetingRecord
import com.gooseassist.assist.MeetingRecordJournal
import com.gooseassist.assist.MeetingTaskRecord
import com.gooseassist.assist.PublicVoteRecord
import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.RoundEvent
import com.gooseassist.assist.RoundEvidenceBrief
import com.gooseassist.assist.RoundEvidenceBriefBuilder
import com.gooseassist.assist.SelfLifeJournal
import com.gooseassist.assist.SelfLifeResolver
import com.gooseassist.assist.SelfLifeState
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.Phase
import com.gooseassist.data.repo.projectGameHistory
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.tools.NotebookPlayer
import com.gooseassist.harness.tools.PlayerNotebook
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.review.ReviewLedger
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Meeting-phase workspace. Public results are explicitly player-recorded;
 * no vote screen is parsed and no individual ballot is inferred.
 */
@Composable
fun MeetingWorkspaceScreen(
    requestedGameId: Long?,
    onBack: () -> Unit,
    onOpenPlayerArchive: (Long, Int) -> Unit = { _, _ -> },
    onOpenRoleIntel: (Long) -> Unit = {},
    onOpenRoute: (Long) -> Unit = {},
    onOpenReview: (Long) -> Unit = {},
) {
    val repo = ServiceLocator.gameRepository
    val liveId by repo.currentGameId.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val liveEvents by AssistRuntime.events.collectAsStateWithLifecycle()
    val gameId = requestedGameId ?: liveId
    if (gameId == null) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp)) {
            item { GooseScreenHeader("会议记录", "还没有进行中的对局", onBack) }
            item { Text("开始辅助并进入会议后，这里会汇总本轮记录、玩家记事和投票结果。") }
        }
        return
    }
    val eventFlow = remember(repo, gameId) { repo.eventsOf(gameId) }
    val stored by eventFlow.collectAsStateWithLifecycle(initialValue = emptyList())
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
    val roles = ServiceLocator.rolesRepository.all()
    val names = remember(roles) { roles.associate { it.id to it.name } }
    val reviewChange by ServiceLocator.reviewCorrections.changes.collectAsStateWithLifecycle()
    var ledger by remember(gameId) { mutableStateOf<ReviewLedger?>(null) }
    LaunchedEffect(gameId, reviewChange) {
        ledger = withContext(Dispatchers.IO) { ServiceLocator.reviewCorrections.read(gameId) }
    }
    val corrections = remember(events, ledger) {
        CorrectionIndex.build(ledger ?: ReviewLedger(emptyList()), events)
    }
    val marks by AssistRuntime.meetingMarks.collectAsStateWithLifecycle()
    val selfLife = remember(events, selfNumber) {
        SelfLifeResolver.resolveGameEvents(events, selfNumber?.toIntOrNull())
    }
    val meetingLabels = remember(marks, isLive) {
        if (isLive) marks.mapValues { it.value.label } else emptyMap()
    }
    val meetings = remember(events) { MeetingRecord.history(events) }
    val taskHistory = remember(events) { MeetingTaskRecord.history(events) }
    val rounds = remember(events, timer.meetingCount, isLive) {
        (events.map { it.round }.filter { it > 0 } +
            if (isLive) listOfNotNull(timer.meetingCount.takeIf { it > 0 }) else emptyList())
            .distinct().sorted()
    }
    var chosenRound by remember(gameId) { mutableStateOf<Int?>(null) }
    val round = chosenRound?.takeIf { it in rounds } ?: rounds.lastOrNull() ?: 1
    val lifeRecordRound = if (!isLive) round else
        if (timer.phase == Phase.MEETING) timer.meetingCount else timer.meetingCount + 1
    var routePoints by remember(gameId) { mutableStateOf<List<RoutePoint>>(emptyList()) }
    LaunchedEffect(gameId, isLive) {
        routePoints = withContext(Dispatchers.IO) {
            if (isLive) AssistRuntime.continuousRoute.allPoints()
                .ifEmpty { ServiceLocator.routeArchiveStore.load(gameId)?.points.orEmpty() }
            else ServiceLocator.routeArchiveStore.load(gameId)?.points.orEmpty()
        }
    }
    var brief by remember(gameId, round, events, routePoints) { mutableStateOf<RoundEvidenceBrief?>(null) }
    LaunchedEffect(gameId, round, events, routePoints) {
        brief = withContext(Dispatchers.Default) {
            RoundEvidenceBriefBuilder.build(gameId, round, events, routePoints)
        }
    }
    var notebook by remember(events, names, corrections, meetings, meetingLabels) {
        mutableStateOf<List<NotebookPlayer>>(emptyList())
    }
    LaunchedEffect(events, names, corrections, meetings, meetingLabels) {
        notebook = withContext(Dispatchers.Default) {
            val job = kotlinx.coroutines.currentCoroutineContext()
            PlayerNotebook.build(events, names, corrections,
                meetings.map { it.event.round to it.record }, meetingLabels, check = { job.ensureActive() })
        }
    }
    val roundMeetings = meetings.filter { it.event.round == round }
    val latest = roundMeetings.lastOrNull()
    val automaticVotes = remember(events, round) { PublicVoteRecord.history(events).filter { it.event.round == round } }
    val automaticCounts = remember(automaticVotes) {
        PublicVoteRecord.latestCounts(automaticVotes).mapValues { (n, entry) -> entry.record.voteCounts.getValue(n) }
    }
    val automaticAbstain = automaticVotes.lastOrNull { it.record.abstainCount != null }?.record?.abstainCount
    val latestTask = taskHistory.filter { it.event.round == round }.lastOrNull()
    var showForm by remember(gameId, round) { mutableStateOf(false) }
    var outcome by remember(gameId, round) { mutableStateOf(MeetingOutcome.ELIMINATED) }
    var eliminatedText by remember(gameId, round) { mutableStateOf("") }
    var countsText by remember(gameId, round) { mutableStateOf("") }
    var abstainText by remember(gameId, round) { mutableStateOf("") }
    var noteText by remember(gameId, round) { mutableStateOf("") }
    var saving by remember(gameId, round) { mutableStateOf(false) }
    var notice by remember(gameId, round) { mutableStateOf<String?>(null) }
    var evidenceEvent by remember(gameId) { mutableStateOf<RoundEvent?>(null) }
    val scope = rememberCoroutineScope()

    fun openForm() {
        val record = latest?.record
        outcome = record?.outcome ?: if (automaticVotes.isNotEmpty()) MeetingOutcome.UNKNOWN else MeetingOutcome.ELIMINATED
        eliminatedText = record?.eliminated?.sorted()?.joinToString(",").orEmpty()
        countsText = (if (record != null) record.voteCounts else automaticCounts).toSortedMap().entries
            .joinToString(",") { "${it.key}号=${it.value}" }
        abstainText = (if (record != null) record.abstainCount else automaticAbstain)?.toString().orEmpty()
        noteText = ""
        notice = null
        showForm = true
    }

    val recallCards = remember(raw,round) {
        raw.filter { it.roundIndex==round }.mapNotNull { event ->
            com.gooseassist.assist.RecallCard.read(event.note)?.let { event to it }
        }.sortedBy { it.second.kind.ordinal }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if(isLive)item { MeetingSpeechControls() }
        item { MeetingSpeechPanel(events.filter {it.round==round},emptyMap()) }
        item {
            GooseScreenHeader("会议记录",
                "第 $gameId 局 · ${if (isLive) "会议中" else "赛后补录/回看"} · 投票结果为玩家录入，不是自动投票监控",
                onBack)
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rounds.forEach { value ->
                    FilterChip(round == value, { chosenRound = value }, label = { Text("第${value}轮") })
                }
            }
        }
        if(recallCards.isNotEmpty()) {
            item { Text("本轮回忆 · 画面待核",style=MaterialTheme.typography.titleMedium) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    recallCards.forEach { (event,card) ->
                        val own=if(isLive) selfNumber?.toIntOrNull() else null
                        OutlinedButton(onClick={ evidenceEvent=event },shape=RoundedCornerShape(14.dp)) {
                            Column(Modifier.widthIn(max=240.dp)) {
                                Text(com.gooseassist.util.TimeFmt.mmss(event.offsetMs)+"  "+card.title(own)+" · ${card.frames.size} 张")
                                Text(card.detail(own),style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("我的状态 · ${selfLife.label()}", style = MaterialTheme.typography.titleMedium)
                    if (selfLife.isDead) Text("出局后的观战、尸体、技能和发言记录不会进入 Agent 实时查询；赛后档案仍可回看，但保留观战来源。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Text("尚未确认出局。公共结果放逐本人时可自动判定；行动中死亡可手动确认。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!selfLife.isDead) OutlinedButton(onClick = {
                            scope.launch {
                                runCatching { SelfLifeJournal.record(gameId, lifeRecordRound, SelfLifeState.DEAD) }
                                    .onSuccess { notice = "已记录出局状态，实时查询从现在起隔离" }
                                    .onFailure { notice = "记录出局失败：${it.message}" }
                            }
                        }) { Text("我已出局") }
                        else OutlinedButton(onClick = {
                            scope.launch {
                                runCatching {
                                    SelfLifeJournal.record(gameId, lifeRecordRound, SelfLifeState.ALIVE, "误判修正")
                                }.onFailure { notice = "修正失败：${it.message}" }
                            }
                        }) { Text("误判，我仍存活") }
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("本轮投票结果", style = MaterialTheme.typography.titleMedium)
                    if (latest == null) {
                        Text(if (automaticVotes.isEmpty()) "尚未记录。未记录不等于跳过或平票；请以游戏公布画面为准。" else
                            "最终放逐结果尚未确认；下面的自动票数可供核对。",
                            style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(latest.record.summary(), style = MaterialTheme.typography.bodyLarge)
                        Text("来源：本人录入/修订 · 第${latest.event.round}轮 · " +
                            TimeFmt.wallClock(latest.event.wallClock),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (roundMeetings.size > 1) {
                            Text("本轮有${roundMeetings.size}条记录；显示最新一条，历史只追加不覆盖。",
                                style = MaterialTheme.typography.bodySmall)
                            roundMeetings.dropLast(1).asReversed().take(5).forEach { older ->
                                Text("旧记录：${older.record.summary()}",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (automaticVotes.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Text("自动读取的公开票数", style = MaterialTheme.typography.titleSmall)
                        automaticVotes.asReversed().take(3).forEach { entry ->
                            Text("${entry.record.summary()} · ${TimeFmt.wallClock(entry.event.wallClock)}",
                                style = MaterialTheme.typography.bodyMedium)
                            if (entry.record.image != null) TextButton(onClick = {
                                evidenceEvent = toRoundEvent(events, entry.event.id)
                            }) { Text("查看这次公布原图") }
                        }
                        Text("只记录明确读到的数字，未读到不等于0；不推测谁投了谁，也不凭票数确认放逐。本人修订优先，原读数保留供核对。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { openForm() }) {
                            Text(if (latest == null) "记录投票结果" else "追加修订")
                        }
                    }
                }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("本轮任务进度", style = MaterialTheme.typography.titleMedium)
                    if (latestTask == null) {
                        Text("尚未从任务条读到进度。未读到不补 0，也不按局外加时猜测。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(latestTask.record.sample.text(), style = MaterialTheme.typography.bodyLarge)
                        Text("第${latestTask.event.round}轮 · ${TimeFmt.mmss(latestTask.event.offsetMs)} · " +
                            "填充 ${latestTask.record.sample.fillWidth}×${latestTask.record.sample.fillHeight}px",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (latestTask.record.image != null) TextButton(onClick = {
                            evidenceEvent = toRoundEvent(events, latestTask.event.id)
                        }) { Text("查看这次任务条原图") }
                        Text("按示例图的填充宽高比例估算任务数；比例尺/界面缩放变化时只给区间，不冒充官方总数。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (showForm) item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("记录第${round}轮投票结果", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MeetingOutcome.entries.forEach { option ->
                            FilterChip(outcome == option, { outcome = option }, label = { Text(option.label) })
                        }
                    }
                    if (outcome == MeetingOutcome.ELIMINATED) {
                        OutlinedTextField(eliminatedText, { eliminatedText = it.take(60) },
                            label = { Text("被放逐号码，如 3 或 3,7（1—15）") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(countsText, { countsText = it.take(200) },
                        label = { Text("公开票数（选填，如 3号=4,7号=2）") },
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(abstainText, { abstainText = it.take(8) },
                        label = { Text("弃票数（选填，留空表示未知）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(noteText, { noteText = it.take(500) },
                        label = { Text("补充说明（选填，如公布画面上的异常）") },
                        modifier = Modifier.fillMaxWidth())
                    Text("只记录公开画面能看到的结果；没有逐票公开时不要推测谁投了谁。",
                        style = MaterialTheme.typography.bodySmall)
                    notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !saving, onClick = {
                            if (round !in rounds) {
                                notice = "当前没有可记录的轮次"
                                return@Button
                            }
                            val record = runCatching {
                                MeetingRecord.fromInput(outcome, eliminatedText, countsText, noteText, abstainText)
                            }.getOrElse { notice = it.message ?: "请检查投票结果"; return@Button }
                            saving = true
                            scope.launch {
                                runCatching { MeetingRecordJournal.record(gameId, round, record) }
                                    .onSuccess {
                                        notice = "已追加投票结果；原记录保留"
                                        showForm = false
                                    }
                                    .onFailure { notice = "保存失败：${it.message}" }
                                saving = false
                            }
                        }) { Text(if (saving) "正在保存…" else "保存并追加") }
                        TextButton(onClick = { showForm = false }) { Text("取消") }
                    }
                }
            }
        }
        if (!showForm) notice?.let { message -> item { Text(message) } }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { onOpenPlayerArchive(gameId, 1) }) { Text("玩家档案") }
                TextButton(onClick = { onOpenRoleIntel(gameId) }) { Text("技能记录") }
                TextButton(onClick = { onOpenRoute(gameId) }) { Text("路线与证据") }
                TextButton(onClick = { onOpenReview(gameId) }) { Text("识别纠错") }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("玩家记事板", style = MaterialTheme.typography.titleMedium)
                Text("点击号码打开单人整局档案。投票结果和会议标注不是隐藏身份；未记录保持未知。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (notebook.isEmpty()) {
            item { Text("正在整理 1—15 号记录…") }
        } else {
            items(notebook, key = { it.number }) { player ->
                NotebookRow(player) { onOpenPlayerArchive(gameId, player.number) }
            }
        }
        item {
            HorizontalDivider()
            Text("本轮记录摘要", style = MaterialTheme.typography.titleMedium)
        }
        brief?.let { value ->
            item { RoundBriefView(value) { id -> evidenceEvent = toRoundEvent(events, id) } }
        } ?: item { Text("正在整理本轮记录…", style = MaterialTheme.typography.bodySmall) }
        item {
            Text("投票结果为玩家录入，可能漏记或误记；未记录不等于没有发生。会议标注随本局记录保存，表示本人判断，不是身份确认。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    evidenceEvent?.let { event -> EvidenceDialog(event) { evidenceEvent = null } }
}

@Composable
private fun NotebookRow(player: NotebookPlayer, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${player.number}号", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            if (player.eliminatedRounds.isNotEmpty())
                Text("投票结果：第${player.eliminatedRounds.joinToString("、")}轮放逐",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            if (player.publicVoteCount != null)
                Text("第${player.publicVoteRound}轮公开票数 ${player.publicVoteCount}（${if (player.publicVoteSource == PublicVoteRecord.SOURCE) "画面读取" else "本人录入"}）",
                    style = MaterialTheme.typography.labelMedium)
            if (player.meetingLabel != null)
                Text((player.meetingLabelRound?.let { "第${it}轮标注" } ?: "会议标注") +
                    "：${player.meetingLabel}（本人判断）", style = MaterialTheme.typography.labelMedium)
            Text(if (player.sightingCount == 0) "尚无已确认目击" else
                "目击 ${player.sightingCount} 次 · 最近第${player.lastSightingRound}轮 " +
                    TimeFmt.mmss(player.lastSightingOffsetMs ?: 0L) +
                    (player.lastSightingArea?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall)
            Text("相关证据 ${player.evidenceCount} 条" +
                if (player.roleClaims.isNotEmpty()) " · 角色自述：${player.roleClaims.joinToString("、")}" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun toRoundEvent(events: List<GameEvent>, id: String): RoundEvent? {
    val event = events.firstOrNull { it.id == id } ?: return null
    val type = event.data["eventType"]?.let { name -> EventType.entries.firstOrNull { it.name == name } }
        ?: EventType.MANUAL_NOTE
    return RoundEvent(0, type, event.round, event.offsetMs, event.wallClock, event.note,
        event.data["sourceEventId"])
}
