@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.*
import com.gooseassist.meeting.MeetingHistory
import com.gooseassist.meeting.MeetingSessionRecord
import com.gooseassist.data.repo.projectGameHistory
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RecordPage(val title: String) { SKILLS("技能记录"), MEETINGS("会议记录"), PLAYERS("玩家记录") }
private data class PreparedBundle(val gameId: Long?, val rows: List<PreparedRecord>, val events: List<GameEvent>, val recaps: Map<Int,RoundRecap>)

/** Reading a record never asks the player to fill a form or repair recognition. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun PreparedRecordsScreen(page: RecordPage, initialGameId: Long? = null, initialPlayer: Int? = null, embedded: Boolean = false) {
    val repo = ServiceLocator.gameRepository
    val games by remember(repo) { repo.games() }.collectAsStateWithLifecycle(emptyList())
    val restoredId by repo.currentGameId.collectAsStateWithLifecycle()
    // The repository restores unfinished sessions even after the capture service has stopped.
    val liveTimer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val running=liveTimer.serviceRunning
    val liveId=restoredId.takeIf { running }
    val runtime by AssistRuntime.events.collectAsStateWithLifecycle()
    var selectedGame by remember(initialGameId) { mutableStateOf(initialGameId) }
    val withMeetings by remember(repo,page) {
        if(page==RecordPage.MEETINGS) repo.meetingGameIds() else kotlinx.coroutines.flow.flowOf(emptyList<Long>())
    }.collectAsStateWithLifecycle(emptyList())
    val meetingIds=remember(withMeetings) { withMeetings.toSet() }
    val gameId = selectedGame ?: liveId ?: games.firstOrNull { it.id in meetingIds }?.id ?: games.firstOrNull()?.id
    val rosterContext=LocalContext.current.applicationContext
    val revision by LocalRoster.revision.collectAsStateWithLifecycle()
    val roster by produceState<List<ResultPlayer>>(emptyList(),gameId,revision,liveId) {
        value=withContext(Dispatchers.IO) {gameId?.takeUnless {it==liveId}?.let {LocalRoster.read(rosterContext,it)}.orEmpty()}
    }
    val names=roster.filter {it.gameId==gameId}.associateBy {it.seat}
    val flow = remember(gameId) { gameId?.let { repo.eventsOf(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val stored by key(gameId) { flow.collectAsStateWithLifecycle(emptyList()) }
    val changes by ServiceLocator.reviewCorrections.changes.collectAsStateWithLifecycle()
    var snapshot by remember { mutableStateOf<PreparedBundle?>(null) }
    var focus by remember(gameId) { mutableStateOf<SeenPlayer?>(null) }
    val archive by produceState<StoredRoute?>(null,gameId,liveId,page) {
        value=null
        if(gameId!=null && gameId!=liveId) {
            val loaded=withContext(Dispatchers.IO) {
                runCatching { ServiceLocator.routeArchiveStore.load(gameId) }.getOrNull()
            }
            value=loaded
        }
    }
    val route=archive?.takeIf { it.gameId==gameId }
    LaunchedEffect(gameId, stored, runtime, changes, route, liveId, page) {
        snapshot = withContext(Dispatchers.Default) {
            val raw = gameId?.let { projectGameHistory(it, stored, if (it == liveId) runtime else emptyList()) }.orEmpty()
            val events = raw.map { GooseAdapter.toGameEvent(it, gameId) }
            val ledger = withContext(Dispatchers.IO) { gameId?.let { ServiceLocator.reviewCorrections.read(it) } }
            val suppressed = ledger?.let { CorrectionIndex.build(it, events).suppressedEventIds }.orEmpty()
            val visible = raw.filterIndexed { index, _ -> events[index].id !in suppressed }
            val live=gameId!=null && gameId==liveId
            val self=if(live) AssistRuntime.selfNumber.value?.toIntOrNull() else null
            val points=if(live) AssistRuntime.continuousRoute.allPoints() else route?.points.orEmpty()
            val located=EncounterPlaces.enrich(visible,points)
            val life=SelfLifeResolver.resolveRoundEvents(located,self)
            val own=SelfLifePolicy.ownObservations(located,life)
            val recaps=if(page==RecordPage.SKILLS) emptyMap() else {
                val frames=if(live) AssistRuntime.sightings.value else route?.sightings.orEmpty()
                val scale=if(live) AssistRuntime.projectionScale.value else route?.projectionScale
                own.filter { it.type==EventType.MEETING_START }.map { it.roundIndex }.distinct().associateWith { r ->
                    RoundRecap.own(r,own,frames.withoutRejected(raw-visible.toSet()),points,scale,self)
                }
            }
            PreparedBundle(gameId, PreparedRecords.build(own), events.filter { it.id !in suppressed },recaps)
        }
    }
    val bundle = snapshot?.takeIf { it.gameId == gameId }
    var round by remember(gameId) { mutableStateOf<Int?>(null) }
    var player by remember(gameId, initialPlayer) { mutableStateOf(initialPlayer) }
    var picker by remember { mutableStateOf(false) }
    if (picker) ModalBottomSheet(onDismissRequest = { picker = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("选择对局", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(games, key = { it.id }) { g ->
                ListItem(headlineContent = { Text(SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date(g.startedAt))) },
                    supportingContent = { Text(g.myRole?.let { id -> ServiceLocator.rolesRepository.all().firstOrNull { it.id == id }?.name ?: id } ?: "角色未知") },
                    trailingContent = { if(g.id in meetingIds) GooseChip("有会议",MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable { selectedGame = g.id; picker = false })
            }
        }
    }
    val rows = bundle?.rows.orEmpty()
    val events = bundle?.events.orEmpty()
    val recaps=bundle?.recaps.orEmpty()
    val looks=recaps.values.flatMap { it.looks }
    if(gameId!=null && focus!=null) {
        GameRouteScreen(gameId,onBack={focus=null},initialLook=focus)
        return
    }
    val votesByRound=remember(events) { PublicVoteRecord.history(events).groupBy { it.event.round }
        .mapValues { (_,v) -> PublicVoteRecord.latestCounts(v) } }
    val statements=remember(events) { events.filter { it.kind==GameEventKind.TRANSCRIPT && it.data["statementSpeaker"]!=null } }
    val numbers = remember(rows, events,recaps) { (votesByRound.values.flatMap { it.keys } +
        statements.mapNotNull { it.data["statementSpeaker"]?.toIntOrNull() } + looks.map { it.seen.number } + rows.flatMap { it.players } + MeetingMarkRecord.history(events).map { it.record.number }).distinct().sorted() }
    val chosenPlayer = player?.takeIf { it in numbers } ?: numbers.firstOrNull()
    val selectedRows = rows.filter { (round == null || it.event.roundIndex == round) && when(page) {
        RecordPage.SKILLS -> it.category in setOf("skills","kill","body")
        RecordPage.PLAYERS -> chosenPlayer in it.players
        RecordPage.MEETINGS -> false
    } }.asReversed()
    val roleNames = remember { ServiceLocator.rolesRepository.all().associate { it.id to it.name } }
    val game = games.firstOrNull { it.id == gameId }
    val sessions by produceState<List<MeetingSessionRecord>>(emptyList(),game,page,liveId) {
        value=emptyList()
        if(page==RecordPage.MEETINGS && game!=null && game.id!=liveId) value=withContext(Dispatchers.IO) {
            MeetingHistory.load(rosterContext.filesDir,game.id,game.startedAt,game.endedAt)
        }
    }
    val recorded=sessions.filter {it.scope.gameId==gameId}.associateBy {it.scope.meetingIndex}
    val rounds = (events.map { it.round } + recorded.keys).filter { it > 0 }.distinct().sorted()
    val date = game?.startedAt?.let { SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA).format(Date(it)) } ?: "当前对局"
    LazyColumn(Modifier.fillMaxSize(), contentPadding = if(embedded) PaddingValues(horizontal = 2.dp, vertical = 8.dp) else PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if(!embedded) item {
            GooseScreenHeader(page.title, when(page) {
                RecordPage.SKILLS -> "跟踪、查验、通灵和验尸结果，按时间整理。"
                RecordPage.MEETINGS -> "按轮回看最后目击、同屏时间和任务进度。"
                RecordPage.PLAYERS -> "按号码查看相遇、技能、发言和公开票数。"
            })
            Box {
                TextButton(onClick = { picker = true }, contentPadding = PaddingValues(vertical = 12.dp)) {
                    Text("$date${game?.myRole?.let { " · ${roleNames[it] ?: it}" }.orEmpty()} · 选择对局")
                }
            }
            if (rounds.size>1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(round == null, { round = null }, { Text("全部轮次") })
                rounds.forEach { r -> FilterChip(round == r, { round = r }, { Text("第${r}轮") }) }
            }
        }
        else if(rounds.size>1) item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(round == null, { round = null }, { Text("全部轮次") })
                rounds.forEach { r -> FilterChip(round == r, { round = r }, { Text("第${r}轮") }) }
            }
        }
        if (bundle == null && gameId != null) item { Text("正在整理记录…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else if (page == RecordPage.MEETINGS) {
            val meetings = (recorded.keys + recaps.keys + MeetingTaskRecord.history(events).map { it.event.round } +
                MeetingMarkRecord.history(events).map { it.event.round } + PublicVoteRecord.history(events).map { it.event.round } +
                events.filter { it.note.startsWith("【会议") || it.kind==GameEventKind.TRANSCRIPT || it.kind == com.gooseassist.harness.events.GameEventKind.MEETING_START }.map { it.round })
                .filter { it > 0 && (round == null || it == round) }.distinct().sortedDescending()
            if (meetings.isEmpty()) item { EmptyRecords("还没有会议记录", "会议开始后，会自动整理画面中的任务进度、标注和票数。") }
            meetings.forEach { r -> item(key = "meeting$r") {
                key(gameId,r) { MeetingResults(r, events, recaps[r],names,recorded[r]) { focus=it } }
            } }
        } else {
            if (page == RecordPage.PLAYERS && numbers.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    numbers.forEach { n -> FilterChip(chosenPlayer == n, { player = n }, { Text("${n}号 ${names[n]?.displayName.orEmpty()}") }) }
                }
                val mark = MeetingMarkRecord.history(events.filter { round == null || it.round <= round!! })
                    .lastOrNull { it.record.number == chosenPlayer }?.record?.label
                if (mark != null) Text("游戏内标注：$mark", modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val personal=looks.filter { page==RecordPage.PLAYERS && it.seen.number==chosenPlayer && (round==null || round==it.seen.round) }.sortedByDescending { it.seen.round }
            items(personal) { look -> GooseInfoCard {
                GooseSectionTitle("第${look.seen.round}轮")
                LookRow(look,names[look.seen.number]) { focus=it }
            } }
            val playerRounds=if(page!=RecordPage.PLAYERS || chosenPlayer==null) emptyList() else rounds.filter { r ->
                (round==null || r==round) && (votesByRound[r]?.containsKey(chosenPlayer)==true ||
                    statements.any { it.round==r && it.data["statementSpeaker"]==chosenPlayer.toString() })
            }.asReversed()
            items(playerRounds) { r -> GooseInfoCard {
                GooseSectionTitle("第${r}轮 · 发言与票数")
                votesByRound[r]?.get(chosenPlayer)?.record?.voteCounts?.get(chosenPlayer)?.let { Text("公开得票 $it 票") }
                statements.filter { it.round==r && it.data["statementSpeaker"]==chosenPlayer.toString() }.forEach {
                    Text(SpatialEvidence.text(it.note),modifier=Modifier.padding(top=6.dp))
                }
            } }
            if (selectedRows.isEmpty() && personal.isEmpty() && playerRounds.isEmpty()) item { EmptyRecords(if(page == RecordPage.SKILLS) "还没有技能结果" else "还没有这位玩家的经过",
                if(page == RecordPage.SKILLS) "使用技能后，画面中读到的结果会自动保存在这里。" else "遇到玩家或记录到查验、跟踪结果后，会按号码整理。") }
            itemsIndexed(selectedRows) { _, row -> ResultRow(row,names) }
        }
    }
}

@Composable
private fun EmptyRecords(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical=24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Detective(86)
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(detail, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ResultRow(row: PreparedRecord,names:Map<Int,ResultPlayer>) {
    fun label(text:String)=Regex("""(?<![0-9])(1[0-5]|[1-9]) *号""").replace(text) { hit->
        val seat=hit.groupValues[1].toInt()
        val player=names[seat]?.takeIf {seat in row.players}
        listOfNotNull(hit.value,player?.nickname,player?.role).joinToString(" ")
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.widthIn(min=56.dp).padding(top=12.dp),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(TimeFmt.mmss(row.event.offsetMs),style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
            Text("第${row.event.roundIndex}轮",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GooseInfoCard(modifier=Modifier.weight(1f)) {
        Text(label(row.title),style=MaterialTheme.typography.titleMedium)
        if(row.detail.isNotBlank())Text(label(row.detail),modifier=Modifier.padding(top=6.dp),
            style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        val fit = row.intel?.engineer?.range?.mapFit ?: row.intel?.localScan?.mapFit
        if (fit != null) {
            val context = LocalContext.current
            var bitmap by remember(fit.mapId) { mutableStateOf<android.graphics.Bitmap?>(null) }
            LaunchedEffect(fit.mapId) { bitmap = withContext(Dispatchers.IO) { GameMapBitmaps.loadDisplay(context, fit.mapId) } }
            Text(GameMaps.find(fit.mapId)?.name.orEmpty(), style = MaterialTheme.typography.labelMedium)
            AndroidView(factory = { SkillResultMapView(it) }, update = { it.setResult(row.intel, bitmap) },
                modifier = Modifier.fillMaxWidth().height(260.dp).clipToBounds())
        }
        }
    }
}

@Composable
private fun LookRow(look:LastLook, player:ResultPlayer?, open:(SeenPlayer)->Unit) {
    var photo by remember(look) { mutableStateOf<RoundEvent?>(null) }
    photo?.let { EvidenceDialog(it) { photo=null } }
    val ink=if(look.deathBy!=null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp).background(ink.copy(alpha=.065f),MaterialTheme.shapes.medium)
        .padding(start=12.dp,top=12.dp,end=10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(40.dp).background(ink,CircleShape),contentAlignment=Alignment.Center) {
            Text("${look.seen.number}号",color=MaterialTheme.colorScheme.surface,fontWeight=FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            player?.displayName?.let {Text(listOfNotNull(it,player.role).joinToString(" · "),fontWeight=FontWeight.Bold)}
            Text("最后目击  ·  ${TimeFmt.mmss(look.seen.offsetMs)}",style=MaterialTheme.typography.titleMedium,color=ink)
            if(look.detail.isNotBlank()) Text(look.detail,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.padding(top=4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick={open(look.seen)}) { Text("查看路线") }
                val exact=look.picture()
                val earlier=look.earlier
                if(exact!=null) TextButton(onClick={photo=exact}) { Text("查看当时画面") }
                else if(earlier!=null) TextButton(onClick={photo=LastLook(earlier,emptyList(),null).picture()}) {
                    Text("较早画面 · ${TimeFmt.mmss(earlier.offsetMs)}")
                }
            }
        }
    }
}

@Composable
private fun MeetingResults(round: Int, events: List<GameEvent>, recap:RoundRecap?, names:Map<Int,ResultPlayer>, session:MeetingSessionRecord?, open:(SeenPlayer)->Unit) {
    val thisRound = events.filter { it.round == round }
    val task = MeetingTaskRecord.history(thisRound).lastOrNull()?.record?.sample?.count
    val votes = PublicVoteRecord.history(thisRound)
    val counts = PublicVoteRecord.latestCounts(votes).toSortedMap()
    val abstain = votes.lastOrNull { it.record.abstainCount != null }?.record?.abstainCount
    val marks = MeetingMarkRecord.history(thisRound).associateBy { it.record.number }.values.filter { it.record.label != null }
    GooseInfoCard {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("第${round}轮会议",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
            task?.let { GooseChip(it.text(),MaterialTheme.colorScheme.primary) }
            if(task==null) thisRound.firstOrNull { it.kind==GameEventKind.MEETING_START }?.let {
                GooseChip("${TimeFmt.mmss(it.offsetMs)} 开会",MaterialTheme.colorScheme.primary)
            }
        }
        if(!recap?.looks.isNullOrEmpty() || counts.isNotEmpty() || abstain!=null) {
            MeetingCardButton(round,recap,task,counts.mapNotNull { (n,e) ->
                e.record.voteCounts[n]?.let { n to it }
            }.toMap(),abstain,thisRound.firstOrNull { it.kind==GameEventKind.MEETING_START }?.offsetMs)
        }
        Spacer(Modifier.height(12.dp))
        MeetingSpeechPanel(thisRound,names.mapNotNull {(n,p)->p.nickname?.let {n to it}}.toMap())
        session?.let {record->RecordedTurns(record,record.observedSeatNames+names.mapNotNull {(n,p)->p.nickname?.let {n to it}}.toMap())}
        val seen=recap?.looks.orEmpty().map {it.seen.number}.toSet()
        names.values.filter {it.seat !in seen && round in it.firstSeenMs}.forEach {p->
            Text("${p.seat}号 ${p.nickname.orEmpty()} · 首次目击 ${TimeFmt.mmss(p.firstSeenMs.getValue(round))}（昵称匹配）",
                modifier=Modifier.padding(vertical=6.dp))
        }
        val previous=MeetingTaskRecord.history(events.filter { it.round==round-1 }).lastOrNull()?.record?.sample?.count
        task?.increaseFrom(previous)?.let { Text(it,style=MaterialTheme.typography.bodyMedium) }
        @Composable fun sightings() {
            val data=recap ?: return
            var expanded by remember { mutableStateOf(false) }
            val preview=data.highlights
            val shown=if(expanded) data.looks else preview
            shown.forEach { look -> key(look.seen.number) { LookRow(look,names[look.seen.number],open) } }
            if(data.looks.size>preview.size) TextButton(onClick={expanded=!expanded}) {
                Text(if(expanded) "收起" else "查看全部 ${data.looks.size} 人")
            }
            if(data.pairs.isNotEmpty()) {
                GooseSectionTitle("本轮同屏")
                data.pairs.forEach { Text(it,modifier=Modifier.padding(vertical=4.dp)) }
            }
        }
        val votesByName=counts.mapNotNull { (n,e)->e.record.voteCounts[n]?.let {"${n}号 ${names[n]?.displayName.orEmpty()}" to it} }+
            listOfNotNull(abstain?.let {"弃票" to it})
        @Composable fun votePanel() {
            if(votesByName.isEmpty()) return
            GooseSectionTitle("公开票数")
            val palette=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.VIOLET,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT,GooseArt.AMBER)
            CareerRanking(
                rows=votesByName.map { (who,count)-> RankRow(who,count.toString(),"票") },
                colors=votesByName.mapIndexed { index,(who,_)-> if(who=="弃票") GooseArt.MUTED else palette[index%palette.size] },
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if(maxWidth>=640.dp && !recap?.looks.isNullOrEmpty() && votesByName.isNotEmpty()) {
                Row(horizontalArrangement=Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1.25f)) { sightings() }
                    Column(Modifier.weight(1f).padding(top=6.dp)) { votePanel() }
                }
            } else Column(verticalArrangement=Arrangement.spacedBy(12.dp)) { sightings(); votePanel() }
        }
        if(marks.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            GooseSectionTitle("玩家标注")
        }
        marks.forEach {entry->
            Row(Modifier.padding(vertical=5.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                GooseChip("${entry.record.number}号", MaterialTheme.colorScheme.primary)
                Text(entry.record.label.orEmpty(),style=MaterialTheme.typography.bodyMedium)
            }
        }
        val speeches = thisRound.filter { it.kind == com.gooseassist.harness.events.GameEventKind.SPEECH && (session==null || !it.note.endsWith("（画面提示）")) }
        if (speeches.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text("会议发言", style = MaterialTheme.typography.titleSmall)
            speeches.forEach { speech -> Text(SpatialEvidence.text(speech.note).replaceFirst(Regex("""^([0-9]{1,2})号"""),"$1号 "+names[speech.note.substringBefore('号').toIntOrNull()]?.nickname.orEmpty()), modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
