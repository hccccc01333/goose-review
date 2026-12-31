package com.gooseassist.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.*
import com.gooseassist.data.repo.GameKind
import com.gooseassist.data.repo.gameKind
import com.gooseassist.detect.Phase
import com.gooseassist.util.TimeFmt
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

private data class RouteLoad(val stored: StoredRoute?,val error: Boolean=false)

@Composable
fun RouteLibraryScreen(onBack:()->Unit,onOpenGame:(Long)->Unit,onOpenMaps:()->Unit={}) {
    CareerHubScreen(onOpenGame,onOpenMaps)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GameRouteScreen(gameId: Long,onBack: ()->Unit,reviewNotice: String?=null,onOpenRoleIntel: ()->Unit={},onOpenReview: (() -> Unit)?=null,onOpenEngineer: () -> Unit = {},onOpenPlayerArchive: ()->Unit={},onOpenMeeting: ()->Unit={},initialLook:SeenPlayer?=null,initialTab:String="analysis",initialPlayer:Int?=null) {
    val context=LocalContext.current;val repo=ServiceLocator.gameRepository
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val runtimeEvents by AssistRuntime.events.collectAsStateWithLifecycle()
    val currentGame by repo.currentGameId.collectAsStateWithLifecycle()
    val currentScale by AssistRuntime.projectionScale.collectAsStateWithLifecycle()
    val liveSightings by AssistRuntime.sightings.collectAsStateWithLifecycle()
    val selfNumber by AssistRuntime.selfNumber.collectAsStateWithLifecycle()
    val clipboard=LocalClipboardManager.current
    val allGames by remember(repo) {repo.games()}.collectAsStateWithLifecycle(emptyList())
    val roleDefs=remember {ServiceLocator.rolesRepository.all()}
    var workspaceTab by rememberSaveable(gameId,initialTab) {mutableStateOf(when(initialTab) {
        "role" -> "analysis"
        in setOf("analysis","route","review","players","skills","meetings") -> initialTab
        else -> "analysis"
    })}
    val savedEvents by remember(repo,gameId) {repo.eventsOf(gameId)}.collectAsStateWithLifecycle(initialValue=emptyList())
    var loaded by remember(gameId) {mutableStateOf<RouteLoad?>(null)}
    LaunchedEffect(gameId) {
        loaded=withContext(Dispatchers.IO) {
            runCatching {
                ServiceLocator.routeArchiveStore.linkLegacy(repo.games().first().map {RouteArchiveGame(it.id,it.startedAt)})
                val route=ServiceLocator.routeArchiveStore.load(gameId)
                RouteLoad(route)
            }.getOrElse {RouteLoad(null,true)}
        }
    }
    if(timer.phase==Phase.ROUND) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            GooseScreenHeader("每轮路线","行动阶段暂不打开地图",onBack)
            Text("进入会议后可以选择本局各轮；赛后也可以从路线档案回看。")
        }
        return
    }
    val live=currentGame==gameId && timer.serviceRunning && timer.phase==Phase.MEETING
    val rawPoints=if(live)AssistRuntime.continuousRoute.allPoints().ifEmpty {loaded?.stored?.points.orEmpty()} else loaded?.stored?.points.orEmpty()
    val recallSeat=remember(gameId,live,selfNumber) {
        if(live)selfNumber?.toIntOrNull() else context.getSharedPreferences("confirmed_game_seats",0)
            .getInt(gameId.toString(),0).takeIf { it in 1..15 }
    }
    val originalEvents=remember(gameId,savedEvents,runtimeEvents,live,recallSeat) {
        com.gooseassist.data.repo.projectGameHistory(gameId,savedEvents,if(live)runtimeEvents else emptyList()).recallForSeat(recallSeat)
    }
    val correctionVersion by ServiceLocator.reviewCorrections.changes.collectAsStateWithLifecycle()
    val rejected by produceState<List<RoundEvent>>(emptyList(),gameId,originalEvents,correctionVersion,live) {
        value=if(live)emptyList() else withContext(Dispatchers.IO) {
            val converted=originalEvents.map {com.gooseassist.game.goose.GooseAdapter.toGameEvent(it,gameId)}
            val hidden=com.gooseassist.review.CorrectionIndex.build(ServiceLocator.reviewCorrections.read(gameId),converted).suppressedEventIds
            originalEvents.filterIndexed {i,_->converted[i].id in hidden}
        }
    }
    val sourceEvents=remember(originalEvents,rejected){originalEvents-rejected.toSet()}
    val life=remember(sourceEvents,live,selfNumber) {SelfLifeResolver.resolveRoundEvents(sourceEvents,if(live)selfNumber?.toIntOrNull() else null)}
    val allPoints=remember(rawPoints,life) {SelfLifePolicy.ownRoute(rawPoints,life)}
    val events=remember(gameId,sourceEvents,savedEvents,loaded,allPoints) {
        val eligible=com.gooseassist.data.repo.projectGameHistory(gameId,savedEvents).recallForSeat(recallSeat).toSet()
        EncounterPlaces.enrich(ReviewInsights.enrich(sourceEvents,loaded?.stored?.recovered.orEmpty(),eligible),allPoints)
    }
    val ownEvents=remember(events,life) {SelfLifePolicy.ownObservations(events,life)}
    val rawSightings=if(live)loaded?.stored?.sightings.orEmpty()+liveSightings else loaded?.stored?.sightings.orEmpty()
    val sightings=remember(rawSightings,life,rejected) {SelfLifePolicy.ownSightings(rawSightings,life).withoutRejected(rejected)}
    val rounds=(allPoints.map {it.round}+events.map {it.roundIndex}).filter {it>0}.distinct().sorted()
    var chosen by rememberSaveable(gameId,initialLook) {mutableStateOf(initialLook?.round)}
    val selected=chosen?.takeIf {it in rounds} ?: rounds.lastOrNull() ?: 1
    val points=remember(allPoints,selected) {allPoints.filter {it.round==selected}}
    val mapId=GameMaps.forRound(points)?.id
    var mapImage by remember(mapId) {mutableStateOf<Pair<String?,Bitmap?>?>(null)}
    LaunchedEffect(mapId) {
        mapImage=withContext(Dispatchers.IO) {mapId to runCatching {GameMapBitmaps.load(context,mapId)}.getOrNull()}
    }
    val roundEvents=remember(ownEvents,selected) {ownEvents.filter {it.roundIndex==selected}}
    val finding=remember(roundEvents,sightings,selected,live) {
        if(live)null else roundFinding(moments(PreparedRecords.build(roundEvents),roundEvents,sightings.filter {it.round==selected}))
    }
    val duration=remember(points,roundEvents) {RoutePlayback.duration(points,roundEvents)}
    var chosenTime by rememberSaveable(gameId,selected,initialLook) {mutableStateOf(initialLook?.takeIf { it.round==selected }?.offsetMs)}
    val playhead=(chosenTime ?: duration).coerceIn(0,duration)
    val pictures=remember(roundEvents) {
        roundEvents.mapNotNull { event ->
            RecallCard.read(event.note)?.let { card -> event to card }
        }.sortedBy { it.first.offsetMs }
    }
    val frame=remember(points,roundEvents,playhead) {RoutePlayback.at(points,roundEvents,playhead)}
    var filter by remember(gameId) {mutableStateOf(ReviewFilter(number=initialLook?.number))}
    var mode by remember(gameId) {mutableStateOf(if(initialLook==null) "记录" else "最后目击")}
    var showRouteNotice by remember(gameId) {mutableStateOf(false)}
    var evidenceEvent by remember(gameId) {mutableStateOf<RoundEvent?>(null)}
    val scale=if(live)currentScale else loaded?.stored?.projectionScale
    val inferenceState=remember(mapId,selected,playhead,roundEvents,points,sightings,scale,filter.number) {mutableStateOf<TrackerInference?>(null)}
    val inference by inferenceState
    LaunchedEffect(inferenceState) {
        val computed=withContext(Dispatchers.Default) {
            val job=kotlinx.coroutines.currentCoroutineContext()
            mapId?.let {ServiceLocator.navigationMaps.graph(it)}?.let {graph->
                TrackerInferenceBuilder.build(graph,selected,roundEvents,points,sightings,scale,playhead,filter.number,check={job.ensureActive()})
            }
        }
        inferenceState.value=computed
    }
    val markerEvents=remember(frame.events,playhead) {ReviewInsights.markerEvents(frame.events).filter {it.offsetMs<=playhead}}
    val allCombat=remember(markerEvents,points,scale) {CombatMarkers.project(markerEvents,points,scale)}
    val filteredEvents=remember(frame.events,filter,allCombat) {frame.events.filter {
        EncounterNote.parse(it.note)==null && CombatNote.parse(it.note)==null || filter.accepts(it,allCombat)}}
    val route=remember(filteredEvents) {RoundRoutes.build(filteredEvents).firstOrNull {it.round==selected}}
    val filteredMarkers=remember(markerEvents,filter,allCombat) {markerEvents.filter {filter.accepts(it,allCombat)}}
    val projection=remember(filteredMarkers,points,scale) {RouteMarkers.project(filteredMarkers,points,scale)}
    val combat=remember(filteredMarkers,allCombat) {val ids=filteredMarkers.map {it.id}.toSet();allCombat.filter {it.eventId in ids}}
    val lastSeen=remember(ownEvents,sightings,allPoints,scale,selected,playhead) {ReviewInsights.lastSeen(ownEvents,sightings,allPoints,scale,selected,playhead)}
    val focusMarker=remember(lastSeen,selected,playhead,filter,mode,points,scale) {
        val seat=lastSeen.singleOrNull { it.round==selected && it.offsetMs==playhead && it.number==filter.number }
        if(mode!="最后目击" || seat==null || !filter.encounters) null else seat.spatial?.let { spatial ->
            val event=RoundEvent(-seat.number.toLong(),EventType.OBSERVE,selected,playhead,0,"")
            CombatMarkers.point(spatial,event,points,scale)?.let { q ->
                RouteSeatMarker("look:${seat.number}:$playhead",event.id,seat.number,null,null,q.x,q.y,playhead,q.area,
                    spatial.sourceAgeMs,q.approximate,q.mapId)
            }
        }
    }
    val deaths=remember(ownEvents,sightings,allPoints,scale,selected,playhead) {ReviewInsights.deaths(ownEvents,sightings,allPoints,scale,selected,playhead)}
    val roundNumbers=remember(ownEvents,sightings,allPoints,scale,selected) {ReviewInsights.roundNumbers(ownEvents,sightings,allPoints,scale,selected)}
    // The archive and Room emit independently. An empty first emission is not a missing seat.
    LaunchedEffect(selected,roundNumbers,loaded!=null) {
        if(loaded!=null && filter.number!=null && filter.number !in roundNumbers &&
            !(selected==initialLook?.round && filter.number==initialLook.number)) {
            filter=filter.copy(number=null)
        }
    }
    val briefEvents=remember(ownEvents,gameId) {ownEvents.map {com.gooseassist.game.goose.GooseAdapter.toGameEvent(it,gameId)}}
    val summary=remember(briefEvents,allPoints,selected,chosenTime,playhead) {RoundEvidenceBriefBuilder.build(gameId,selected,briefEvents,allPoints,if(chosenTime==null)Long.MAX_VALUE else playhead)}
    var selectedMarker by remember(gameId,selected) {mutableStateOf<String?>(null)}
    val workspaceSession=LocalNotebook.current?.sessions?.firstOrNull {it.game.id==gameId} ?: remember(allGames,gameId,roleDefs) {
        allGames.firstOrNull {it.id==gameId}?.let {g->
            Session(g, java.time.Instant.ofEpochMilli(g.startedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime(),
                roleDefs.firstOrNull {it.id==g.myRole}?.name,0,false)
        }
    }
    val needsDigest=!live
    val rosterRevision by LocalRoster.revision.collectAsStateWithLifecycle()
    var digestAttempt by remember(gameId){mutableIntStateOf(0)}
    val workspaceState by produceState<DigestLoad>(DigestLoad.Loading,gameId,needsDigest,workspaceSession,rosterRevision,correctionVersion,digestAttempt) {
        val session=workspaceSession
        value=if(!needsDigest) DigestLoad.Loading
        else if(session==null) DigestLoad.Empty
        else withContext(Dispatchers.IO) {
            try {DigestLoad.Ready(buildMatchDigest(context.applicationContext,session))}
            catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){DigestLoad.Failed("这一局的路线、结算或玩家记录暂时读不出来。")}
        }
    }
    val appContext=context.applicationContext
    val scope=rememberCoroutineScope()
    var poster by remember{mutableStateOf<SharePoster?>(null)}
    var shareLoading by remember{mutableStateOf(false)}
    var shareError by remember{mutableStateOf("")}
    fun share(type:CardType,long:Boolean) {
        if(shareLoading)return
        val session=workspaceSession
        if(session==null){shareError="这局暂时无法生成分享卡";return}
        shareLoading=true;shareError=""
        scope.launch {
            try {
                val currentDigest=(workspaceState as? DigestLoad.Ready)?.digest
                val result=withContext(Dispatchers.IO){
                    if(currentDigest!=null && currentDigest.session.game.id==gameId)
                        posterForDigest(currentDigest,type,long) else matchPoster(appContext,session,type,long)
                }
                if(result==null)shareError="这局记录还不够制作分享卡" else poster=result
            } catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){shareError="分享卡生成失败，请重试"}
            finally {shareLoading=false}
        }
    }
    val moduleScroll=rememberScrollState()
    LaunchedEffect(workspaceTab){moduleScroll.scrollTo(0)}
    BackHandler {if(!live && workspaceTab!="analysis")workspaceTab="analysis" else onBack()}
    val headerDigest = (workspaceState as? DigestLoad.Ready)?.digest
    val headerRoleId = workspaceSession?.game?.myRole?.takeIf { it.isNotBlank() } ?: headerDigest?.roleId
    val headerRoleName = workspaceSession?.role ?: headerDigest?.roleName
    val headerMap = headerDigest?.mapName ?: GameMaps.find(loaded?.stored?.mapId)?.name
    val headerDate = workspaceSession?.date?.toLocalDate()?.format(DateTimeFormatter.ofPattern("yyyy.M.d"))
    val headerSubtitle = listOfNotNull(
        headerMap,
        headerDate,
        headerDigest?.rounds?.size?.takeIf { it > 0 }?.let { "$it 轮" },
        workspaceSession?.meetings?.takeIf { it > 0 }?.let { "$it 次会议" },
    ).joinToString(" · ").ifBlank { "已归档" }
    BoxWithConstraints(Modifier.fillMaxSize().background(Apple.Background)) {
    val shallow=maxHeight<460.dp
    val tight=maxWidth<400.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale>1.35f
    val mapTab=live || workspaceTab=="route"
    val sideControls=shallow && maxWidth>=480.dp
    val compactHeader=shallow || maxHeight<550.dp || (tight && maxHeight<630.dp)
    Column(Modifier.fillMaxSize().padding(horizontal=if(tight || shallow)8.dp else 16.dp,vertical=if(shallow)0.dp else 6.dp)) {
        if(!live && !(mapTab && sideControls)) {
            if(!compactHeader && !mapTab) AppleGameHeader(
                roleId = headerRoleId,
                roleName = listOfNotNull(headerRoleName,LocalNotebook.current?.rows?.firstOrNull {it.game.id==gameId}?.seat?.let {"${it}号"}).joinToString("  ·  ").ifBlank {null},
                subtitle = headerSubtitle,
                winner = headerDigest?.winner,
                onShareCard = if (workspaceSession != null) ({ share(CardType.MATCH, false) }) else null,
                onShareLong = if (workspaceSession != null) ({ share(CardType.MATCH, true) }) else null,
            )
            if(!compactHeader && !mapTab)Spacer(Modifier.height(8.dp))
            val tabs=if(compactHeader || mapTab) workspaceEntries+listOf("shareCard" to "分享卡片","shareLong" to "分享长图") else workspaceEntries
            AppleScrollTabs(tabs, workspaceTab) {tab->when(tab){
                "shareCard","shareLong"->if(workspaceSession!=null)share(CardType.MATCH,tab=="shareLong")
                else->workspaceTab=tab
            }}
            Spacer(Modifier.height(6.dp))
        }
        if(shareLoading)LinearProgressIndicator(Modifier.fillMaxWidth(),color=Color(GooseArt.GOLD))
        if(shareError.isNotEmpty())Text(shareError,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        if(!live && workspaceTab!="route") {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when(workspaceTab) {
                    "skills" -> PreparedRecordsScreen(RecordPage.SKILLS,initialGameId=gameId,embedded=true)
                    "meetings" -> PreparedRecordsScreen(RecordPage.MEETINGS,initialGameId=gameId,embedded=true)
                    "players" -> Column(Modifier.fillMaxSize().verticalScroll(moduleScroll).padding(top=8.dp,bottom=20.dp)) {
                        when(val state=workspaceState) {
                            is DigestLoad.Ready -> SingleGamePlayersContent(state.digest,focusSeat=initialPlayer,onOpenSettlement={})
                            DigestLoad.Empty -> WorkspaceMessage("这局还没有可整理的结算名单或相遇记录")
                            is DigestLoad.Failed -> WorkspaceMessage(state.message){digestAttempt++}
                            DigestLoad.Loading -> WorkspaceLoading("正在读取结算名单与相遇记录…")
                        }
                    }
                    "review" -> Column(Modifier.fillMaxSize().verticalScroll(moduleScroll).padding(top=8.dp,bottom=20.dp)) {
                        when(val state=workspaceState) {
                            is DigestLoad.Ready -> MatchReviewContent(state.digest,onOpenPlayers={workspaceTab="players"})
                            DigestLoad.Empty -> WorkspaceMessage("这局还没有可复盘的已保存记录")
                            is DigestLoad.Failed -> WorkspaceMessage(state.message){digestAttempt++}
                            DigestLoad.Loading -> WorkspaceLoading("正在整理路线、时间线和赛后身份…")
                        }
                    }
                    else -> Column(Modifier.fillMaxSize().verticalScroll(moduleScroll).padding(top=8.dp,bottom=20.dp)) {
                        when(val state=workspaceState) {
                            is DigestLoad.Ready -> {
                                MatchHighlights(state.digest){ workspaceTab=it }
                                Spacer(Modifier.height(18.dp))
                                Headline("逐轮回顾",size=20)
                                Spacer(Modifier.height(10.dp))
                                SingleGameAnalysisContent(state.digest)
                            }
                            DigestLoad.Empty -> WorkspaceMessage("这局还没有可分析的数据")
                            is DigestLoad.Failed -> WorkspaceMessage(state.message){digestAttempt++}
                            DigestLoad.Loading -> WorkspaceLoading("正在把这一局拆成逐轮分析…")
                        }
                    }
                }
            }
            return@Column
        }
        if (live) {
            Text(
                "本局路线 · 实时",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = Apple.Label,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        reviewNotice?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
        var expandedMap by rememberSaveable(gameId) {mutableStateOf(true)}
        @Composable fun controls() {
            ApplePillButton(if(expandedMap)"看记录" else "看地图",onClick={expandedMap=!expandedMap})
            rounds.forEach {round -> ApplePillButton("第${round}轮",selected=selected==round){chosen=round}}
            ApplePillButton("相遇 ${frame.events.count {EncounterNote.parse(it.note)!=null}}",selected=filter.encounters){filter=filter.copy(encounters=!filter.encounters)}
            ApplePillButton("出刀 ${frame.events.count {CombatNote.parse(it.note)?.kind=="出刀"}}",selected=filter.kills){filter=filter.copy(kills=!filter.kills)}
            ApplePillButton("尸体 ${frame.events.count {CombatNote.parse(it.note)?.kind=="尸体"}}",selected=filter.bodies){filter=filter.copy(bodies=!filter.bodies)}
            if(headerRoleId=="engineer")ApplePillButton("工程师红圈",onClick=onOpenEngineer)
            if(loaded?.stored?.reviewNote!=null)ApplePillButton("记录说明",onClick={showRouteNotice=true})
        }
        if(!sideControls)Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
            controls()
        }
        if(loaded?.error==true)Text("保存的路线暂时无法读取，请返回后重试。",color=MaterialTheme.colorScheme.error)
        else if(loaded==null && points.isEmpty())Text("正在读取路线…")
        else if(points.isEmpty())Text("本轮还没有路线，已记录的相遇可在下方查看。")
        if(!shallow) Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(GameMaps.find(mapId)?.name ?: "地图待核对",style=MaterialTheme.typography.labelMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.weight(1f))
            Text("黄色：本人路线 · ≈：位置大约",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        inference?.takeIf {it.round==selected && it.throughMs<=playhead && it.graph.grid.mapId==mapId}?.let {
            Text(it.caption,style=MaterialTheme.typography.bodySmall)
        }

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val wide=maxWidth>=660.dp && maxHeight>=210.dp
            val shortPane=maxHeight<300.dp
            @Composable fun playback() {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                if(shortPane || sideControls)Text(TimeFmt.mmss(playhead),style=MaterialTheme.typography.labelMedium,modifier=Modifier.padding(start=8.dp))
                Slider(value=playhead.toFloat(),onValueChange={chosenTime=it.toLong()},valueRange=0f..duration.coerceAtLeast(1).toFloat(),
                    enabled=duration>0,modifier=Modifier.weight(1f).heightIn(min=48.dp).padding(horizontal=8.dp).semantics {contentDescription="第${selected}轮回放进度"})
                if(shortPane || sideControls)TextButton(onClick={chosenTime=null}){Text("整轮")}
                pictures.lastOrNull { (_,card) -> card.frames.all { it.offsetMs<=playhead } }?.let { (event,card) ->
                    TextButton(onClick={evidenceEvent=event}) {
                        Text("回看 "+TimeFmt.mmss(card.primary.offsetMs))
                    }
                }
                }
            }
            @Composable fun mapPane(modifier: Modifier) {
                Column(modifier.clip(RoundedCornerShape(20.dp)).background(Apple.Card)) {
                AndroidView(factory={RouteMapView(it)},modifier=Modifier.fillMaxWidth().weight(1f),update={view ->
                    view.onEventSelected={id->
                        if(id==focusMarker?.eventId) lastSeen.firstOrNull { it.number==filter.number }?.let { evidenceEvent=LastLook(it,emptyList(),null).picture() }
                        else events.firstOrNull {it.id==id}?.let {evidenceEvent=it}
                    }
                    // In a focused last-look snapshot the earlier encounter is not a second player.
                    val markers=if(focusMarker==null) projection.markers else listOf(focusMarker)
                    view.setRoute(selected,if(points.isEmpty())null else mapImage?.takeIf {it.first==mapId}?.second,frame.points,markers,combat,playhead<duration,frame.hasPositionGap,TrackerMapRecords.rays(frame.events,points,scale),mapId ?: GameMaps.UNKNOWN)
                    view.setInference(inference?.takeIf {it.round==selected && it.throughMs<=playhead && it.graph.grid.mapId==mapId})
                    (focusMarker?.id ?: selectedMarker)?.let {view.select(it)}
                })
                if(!shortPane && !sideControls)Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("${TimeFmt.mmss(playhead)} / ${TimeFmt.mmss(duration)}",style=MaterialTheme.typography.labelLarge,modifier=Modifier.weight(1f))
                    if(!tight && frame.hasPositionGap && playhead>0)Text("这段没有定位",style=MaterialTheme.typography.bodySmall)

                    TextButton(onClick={chosenTime=null},enabled=playhead<duration) {Text("看整轮")}
                }
                if(!sideControls)playback()
                }
            }
            @Composable fun details(modifier: Modifier) {
                LazyColumn(modifier.clip(RoundedCornerShape(20.dp)).background(Apple.Card),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(12.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            listOf("记录","最后目击","死亡范围","路线摘要").forEach { name ->
                                ApplePillButton(name, selected = mode == name) { mode = name }
                            }
                        }
                        if(mode!="路线摘要")Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            ApplePillButton("全部号码", selected = filter.number == null) { filter = filter.copy(number = null) }
                            roundNumbers.forEach { number ->
                                ApplePillButton(headerDigest.playerLabel(number), selected = filter.number == number) { filter = filter.copy(number = number) }
                            }
                        }
                    }
                    if(mode=="记录" && finding!=null && filter.number==null && filter.encounters) {
                        item(key="analysis-$selected") {
                            RoundAnalysis(finding.copy(headline=headerDigest.namedText(finding.headline),moments=finding.moments.map {it.copy(text=headerDigest.namedText(it.text))}),duration,playhead) {ms->
                                chosenTime=ms.coerceIn(0,duration)
                                selectedMarker=null
                            }
                        }
                    }
                    if(mode=="最后目击") {
                        val shown=lastSeen.filter {filter.number==null || it.number==filter.number}
                        if(shown.isEmpty())item {Text("此进度之前没有该号码的目击记录。")}
                        items(shown,key={it.number}) {seen->
                            val look=LastLook(seen,sightings.firstOrNull { it.number==seen.number && it.round==seen.round && it.offsetMs==seen.offsetMs }?.sameFrame.orEmpty(),null)
                            Column(Modifier.fillMaxWidth().padding(vertical=8.dp)) {
                                Text("${headerDigest.playerLabel(seen.number)} · ${ReviewInsights.moment(seen.round,seen.offsetMs)}",style=MaterialTheme.typography.titleSmall)
                                if(look.detail.isNotEmpty()) Text(look.detail)
                                if(seen.round==selected && seen.offsetMs<=duration) TextButton(onClick={filter=filter.copy(number=seen.number,encounters=true);chosenTime=seen.offsetMs}) { Text("定位到这一秒") }
                                look.picture()?.let { photo -> TextButton(onClick={evidenceEvent=photo}) { Text("查看当时画面") } }
                            }
                        }
                    } else if(mode=="死亡范围") {
                        val shown=deaths.filter {filter.number==null || it.number==filter.number}
                        if(shown.isEmpty())item {Text("还没有死亡时间记录。")}
                        items(shown) {death->Text(death.text,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.padding(vertical=8.dp))}
                    } else if(mode=="路线摘要") {
                        item {RoundBriefView(summary) {id->events.firstOrNull {"$gameId:${it.id}"==id}?.let {evidenceEvent=it}}}
                    } else {
                    if(!filter.encounters && !filter.kills && !filter.bodies)item {Text("已隐藏全部记录，可在上方重新选择。")}
                    if(!route?.combat.isNullOrEmpty()) {
                        item {Text("尸体与出刀",style=MaterialTheme.typography.titleSmall)}
                        items(route?.combat.orEmpty(),key={"combat:${it.id}"}) {event ->
                            val note=CombatNote.parse(event.note)!!
                            val mark=combat.firstOrNull {it.eventId==event.id}
                            Column(Modifier.fillMaxWidth().clickable {chosenTime=maxOf(event.offsetMs,SpatialEvidence.read(event.note)?.offsetMs ?: event.offsetMs);selectedMarker=mark?.id;evidenceEvent=event}.padding(vertical=6.dp)) {
                                Text("${TimeFmt.mmss(event.offsetMs)} · ${note.kind} · ${mark?.area ?: if(note.kind=="尸体")"尸体位置待核对" else note.area}",style=MaterialTheme.typography.bodyMedium)
                                Text(mark?.label ?: note.subject,style=MaterialTheme.typography.bodyMedium)
                                EvidenceCaption.positionTime(event)?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
                                Text(if(note.kind=="尸体" && mark?.confirmed==true)"出刀目标与倒地位置相符" else note.evidence,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                        item {HorizontalDivider()}
                    }
                    item {Text("第${selected}轮 · 沿途相遇",style=MaterialTheme.typography.titleSmall)}
                    if(route?.encounters.isNullOrEmpty())item {Text("这轮还没有相遇记录",style=MaterialTheme.typography.bodyMedium)}
                    items(route?.encounters.orEmpty(),key={it.id}) {event ->
                        val note=EncounterNote.parse(event.note)!!
                        val marker=projection.markers.firstOrNull {it.eventId==event.id}
                        val shownArea=marker?.area ?: note.area.takeUnless {EncounterPlaces.isUnknown(it) }
                            ?: EncounterPlaces.areaAt(allPoints,event.roundIndex,event.offsetMs,4000) ?: note.area
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable {chosenTime=maxOf(event.offsetMs,SpatialEvidence.read(event.note)?.offsetMs ?: event.offsetMs);selectedMarker=marker?.id;evidenceEvent=event},verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            if(marker!=null)Box(Modifier.size(30.dp).background(Color(RouteMapView.badgeColor(marker.color)),CircleShape),contentAlignment=Alignment.Center) {
                                Text(marker.number.toString(),color=if(marker.color in listOf("白","黄","粉","青","绿","浅绿","浅蓝","米黄","灰"))Color.Black else Color.White)
                            }
                            Column {
                                Text("${TimeFmt.mmss(event.offsetMs)} · $shownArea",style=MaterialTheme.typography.bodyMedium)
                                Text(headerDigest.namedText(note.players.joinToString("、")),style=MaterialTheme.typography.bodySmall)
                                EvidenceCaption.positionTime(event)?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
                                if(marker==null)Text(if(EncounterPlaces.isUnknown(shownArea))"路线中暂未找到这个时刻的定位点" else "具体地点已按本局路线归位",style=MaterialTheme.typography.bodySmall)
                                else if(marker.approximate)Text("大致位置",style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    val roleRecords=frame.events.mapNotNull {event->com.gooseassist.roleintel.RoleIntel.read(event.note)?.takeIf {
                        it.roleId in setOf("tracker","detective") && (filter.number==null || it.target==filter.number)
                    }?.let {event to it}}
                    if(roleRecords.isNotEmpty()) {
                        item {HorizontalDivider();Text("跟踪与查验",style=MaterialTheme.typography.titleSmall)}
                        items(roleRecords,key={it.first.id}) { (event,intel)->
                            Column(Modifier.fillMaxWidth().clickable {evidenceEvent=event}.heightIn(min=48.dp).padding(vertical=8.dp)) {
                                Text("${TimeFmt.mmss(event.offsetMs)} · ${intel.target?.let {"${it}号 · "}.orEmpty()}${intel.result}",style=MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    item {HorizontalDivider();Spacer(Modifier.height(8.dp));Text("途经区域",style=MaterialTheme.typography.titleSmall)}
                    items(route?.visits.orEmpty()) {visit ->Text("${TimeFmt.mmss(visit.offsetMs)} · ${visit.area}",style=MaterialTheme.typography.bodyMedium)}
                    if(projection.unplacedEvents>0)item {Text("${projection.unplacedEvents}条相遇只记录了时间和画面，暂时无法标在地图上。",style=MaterialTheme.typography.bodySmall)}
                    }
                }
            }
            if(sideControls) {
                Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    val pane=Modifier.weight(1f).fillMaxHeight()
                    if(expandedMap)mapPane(pane) else details(pane)
                    Column(Modifier.fillMaxWidth(.38f).widthIn(max=300.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        if(!live) TextButton(onClick={workspaceTab="analysis"}) {
                            Text("返回单局总览")
                        }
                        Text("${GameMaps.find(mapId)?.name ?: "地图待核对"} · 第${selected}轮",style=MaterialTheme.typography.titleSmall)
                        playback()
                        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            controls()
                        }
                    }
                }
            } else if(expandedMap)mapPane(Modifier.fillMaxSize())
            else if(!wide) details(Modifier.fillMaxSize())
            else Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {mapPane(Modifier.weight(.58f).fillMaxHeight());details(Modifier.weight(.42f).fillMaxHeight())}

        }
    }
    }
    if(showRouteNotice) AlertDialog(onDismissRequest={showRouteNotice=false},title={Text("记录说明")},
        text={Text(loaded?.stored?.reviewNote.orEmpty())},confirmButton={TextButton(onClick={showRouteNotice=false}) {Text("知道了")}})
    evidenceEvent?.let {event->
        val image=com.gooseassist.roleintel.RoleIntel.read(event.note)?.image
        val seat=EncounterNote.parse(event.note)?.players?.singleOrNull()?.substringBefore('号')?.toIntOrNull()
        val nearby by produceState<EvidenceImage?>(null,event,sightings) {
            value=null
            if(seat!=null) value=withContext(Dispatchers.IO) {
                fun usable(ref:EvidenceImage)=ServiceLocator.evidenceStore.resolve(ref)?.length()?.let {it>0}==true
                if(EvidenceCaption.image(event)?.let(::usable)==true)null else sightings.asSequence()
                    .filter {it.round==event.roundIndex && it.number==seat}
                    .mapNotNull {it.spatial.image}
                    .filter {it.round==event.roundIndex && kotlin.math.abs(it.offsetMs-event.offsetMs)<=2000}
                    .sortedBy {kotlin.math.abs(it.offsetMs-event.offsetMs)}.firstOrNull(::usable)
            }
        }
        val note=nearby?.let {ref->
            SpatialEvidence.attach(SpatialEvidence.text(event.note),(SpatialEvidence.read(event.note) ?: SpatialEvidence(null,null)).copy(image=ref))
        } ?: if(image==null)event.note else SpatialEvidence.attach(event.note,SpatialEvidence(null,null,image=image))
        key(event,nearby) {EvidenceDialog(event.copy(note=note)) {evidenceEvent=null}}
    }
    poster?.let {SharePreview(it){poster=null}}
}

private val workspaceEntries = listOf(
    "analysis" to "总览", "route" to "路线", "players" to "结算",
    "skills" to "技能", "meetings" to "会议", "review" to "复盘",
)

@Composable
private fun WorkspaceLoading(text:String) {
    AppleCard {
        Row(Modifier.fillMaxWidth().padding(vertical=18.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.5.dp,color=Apple.Blue)
            Text(text,style=MaterialTheme.typography.bodyMedium,color=Apple.Secondary)
        }
    }
}

@Composable
private fun WorkspaceMessage(text:String,onRetry:(()->Unit)?=null) {
    AppleCard {
        Row(Modifier.fillMaxWidth().padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(text,style=MaterialTheme.typography.bodyMedium,color=Apple.Secondary,modifier=Modifier.weight(1f))
            if(onRetry!=null) ApplePillButton("重试", onClick = onRetry)
        }
    }
}
