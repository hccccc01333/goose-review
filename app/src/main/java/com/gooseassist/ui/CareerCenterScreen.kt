@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.RouteArchiveGame
import com.gooseassist.meeting.MeetingCareerFilter
import com.gooseassist.meeting.MeetingGameMeta
import com.gooseassist.meeting.MeetingSessionRecord
import com.gooseassist.meeting.MeetingSessionStore
import com.gooseassist.meeting.buildMeetingCareerStats
import com.gooseassist.meeting.buildMyMeetingStats
import com.gooseassist.meeting.buildMeetingPlayerProfiles
import com.gooseassist.meeting.filterMeetingRecords
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface RoleCenterLoad {
    data object Loading : RoleCenterLoad
    data object Empty : RoleCenterLoad
    data class Ready(val summary: RoleSummary,val heat:List<MapHeatLayer>) : RoleCenterLoad
    data class Failed(val message: String) : RoleCenterLoad
}

private sealed interface MultiCenterLoad {
    data object Loading : MultiCenterLoad
    data object Empty : MultiCenterLoad
    data class Ready(val summary: MultiSummary) : MultiCenterLoad
    data class Failed(val message: String) : MultiCenterLoad
}

@Composable
internal fun CareerHubScreen(onOpenGame:(Long)->Unit,onOpenMaps:()->Unit={},roleBook:Boolean=false,onManual:(String)->Unit={}) {
    val context = LocalContext.current.applicationContext
    val snapshot=LocalNotebook.current
    val archive=snapshot?.sessions
    val reportGames=snapshot?.reports
    val roles = remember { com.gooseassist.assist.ServiceLocator.rolesRepository.all() }
    val factionByName = remember(roles) { roles.associate { it.name to it.faction } }

    val pageStates=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var analysisView by rememberSaveable { mutableStateOf("overview") }
    var period by rememberSaveable { mutableIntStateOf(0) }
    var yearChoice by rememberSaveable { mutableStateOf<Int?>(null) }
    var roleChoice by rememberSaveable { mutableStateOf<String?>(null) }
    var multiLimit by rememberSaveable { mutableIntStateOf(20) }
    var roleAttempt by rememberSaveable { mutableIntStateOf(0) }
    var multiAttempt by rememberSaveable { mutableIntStateOf(0) }
    val digestCache = remember(snapshot) { mutableMapOf<Long, MatchDigest>() }
    suspend fun loadDigests(list: List<Session>): List<MatchDigest> {
        val missing = list.filter { it.game.id !in digestCache }
        for (chunk in missing.chunked(8)) {
            val loaded = coroutineScope {
                chunk.map { s ->
                    async(Dispatchers.IO) {
                        s.game.id to runCatching { buildMatchDigest(context, s, withRoster = true) }.getOrNull()
                    }
                }.awaitAll()
            }
            loaded.forEach { (id, digest) -> if (digest != null) digestCache[id] = digest }
        }
        return list.mapNotNull { digestCache[it.game.id] }
    }

    val sessions = archive.orEmpty()
    val allGames = reportGames.orEmpty()
    val today = remember { LocalDate.now() }
    val (start, end) = remember(sessions, period, today) { personalRange(period, today, sessions) }
    val personal = remember(allGames, start, end, factionByName) {
        buildCareerStats(allGames, start, end, factionByName, skills = sessions.count { it.skills && it.date.toLocalDate() in start..end })
    }
    val years = remember(sessions) { sessions.map { it.date.year }.distinct().sortedDescending() }
    val year = yearChoice?.takeIf { it in years } ?: years.firstOrNull() ?: today.year
    val yearStats = remember(allGames, year, factionByName) {
        buildCareerStats(allGames.filter { it.date.year == year }, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), factionByName)
    }
    val favorite = personal.favoriteRole ?: yearStats.favoriteRole
    val roleOptions = remember(allGames, factionByName) {
        if (allGames.isEmpty()) emptyList() else {
            val from = allGames.minOf { it.date.toLocalDate() }
            val to = allGames.maxOf { it.date.toLocalDate() }
            buildCareerStats(allGames, from, to, factionByName).roles
        }
    }
    val activeRoleId = roleChoice?.takeIf { id -> roleOptions.any { it.roleId == id } } ?: roleOptions.firstOrNull()?.roleId
    val activeRoleName = roleOptions.firstOrNull { it.roleId == activeRoleId }?.name ?: "角色未识别"
    val roleSessions = remember(sessions, activeRoleId) {
        sessions.filter { it.game.myRole == activeRoleId && it.game.endedAt != null }
    }
    val multiSessions = remember(sessions, multiLimit) { if (multiLimit <= 0) sessions else sessions.take(multiLimit).filter { it.game.endedAt != null } }

    val roleDetailActive = analysisView == "role"
    val multiDetailActive = analysisView == "multi"
    val roleLoad by produceState<RoleCenterLoad>(RoleCenterLoad.Loading, roleDetailActive, activeRoleId, roleSessions, roleAttempt,snapshot) {
        value = if (!roleDetailActive) RoleCenterLoad.Loading
        else if (roleSessions.isEmpty()) RoleCenterLoad.Empty
        else withContext(Dispatchers.IO) {
            val loaded = loadDigests(roleSessions)
            if (loaded.isEmpty()) RoleCenterLoad.Failed("这些对局暂时读不出来，可以重试或换一个角色。")
            else try { RoleCenterLoad.Ready(buildRoleSummary(activeRoleId, activeRoleName, loaded),buildMultiSummary(loaded).mapHeat) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { RoleCenterLoad.Failed("角色高光汇总失败，可以重试。") }
        }
    }
    val multiLoad by produceState<MultiCenterLoad>(MultiCenterLoad.Loading, multiDetailActive, multiLimit, multiSessions, multiAttempt,snapshot) {
        value = if (!multiDetailActive) MultiCenterLoad.Loading
        else if (multiSessions.isEmpty()) MultiCenterLoad.Empty
        else withContext(Dispatchers.IO) {
            val loaded = loadDigests(multiSessions)
            if (loaded.isEmpty()) MultiCenterLoad.Failed("这些对局暂时读不出来，可以重试或换一个范围。")
            else try { MultiCenterLoad.Ready(buildMultiSummary(loaded)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { MultiCenterLoad.Failed("多局复盘汇总失败，可以重试。") }
        }
    }

    val scope = rememberCoroutineScope()
    var shareLoading by remember { mutableStateOf(false) }
    var shareMessage by remember { mutableStateOf("") }
    var poster by remember { mutableStateOf<SharePoster?>(null) }
    fun share(request: ShareRequest) {
        if (shareLoading) return
        shareLoading = true
        shareMessage = ""
        val roleReady = (roleLoad as? RoleCenterLoad.Ready)?.summary
        val multiReady = (multiLoad as? MultiCenterLoad.Ready)?.summary
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    when (request.type) {
                        CardType.ROLE -> if (request.roleId != null) {
                            roleReady?.let { SummaryCardPoster(roleSummaryPosterData(it), request.longForm, "角色高光") }
                        } else createSharePoster(context, request, archive.orEmpty(), reportGames.orEmpty())
                        CardType.MULTI -> multiReady?.let {
                            SummaryCardPoster(multiSummaryPosterData(it), request.longForm, "多局复盘")
                        }
                        else -> createSharePoster(context, request, archive.orEmpty(), reportGames.orEmpty())
                    }
                }
                if (result == null) shareMessage = when (request.type) {
                CardType.STATS -> "当前时间范围内还没有可分享的个人分析"
                    CardType.YEAR -> "这一年还没有可分享的年度记录"
                    CardType.ROLE -> "角色高光还在汇总，请稍后再试"
                    CardType.MULTI -> "多局复盘还在汇总，请稍后再试"
                    else -> "还没有足够的记录来制作分享卡"
                } else poster = result
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { shareMessage = "暂时无法读取这页的分享素材，请稍后再试" }
            finally { shareLoading = false }
        }
    }

    androidx.activity.compose.BackHandler(analysisView!="overview"){analysisView="overview"}
    if(roleBook && analysisView=="overview"){
        pageStates.SaveableStateProvider("gallery"){NotebookRoles(snapshot?.rows,onManual){roleChoice=it;analysisView="role"}}
        return
    }
    val scroll = rememberScrollState()
    LaunchedEffect(analysisView) { scroll.scrollTo(0) }
    poster?.let { SharePreview(it) { poster = null } }
    val archiveReady = archive != null && reportGames != null
    val subPage = analysisView != "overview"

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 1120.dp).fillMaxSize()
            .verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (subPage) {
                AppleAnalysisSubpageHeader(
                    title = when (analysisView) {
                        "personal" -> "个人分析"
                        "year" -> "年度报告"
                        "role" -> "角色高光"
                        "multi" -> "多局复盘"
                        else -> "整体数据"
                    },
                    onBack = { analysisView = "overview" },
                )
            } else {
                Headline("数据",size=30)
            }
            if (shareLoading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(GooseArt.GOLD))
            if (shareMessage.isNotEmpty()) Text(shareMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (!archiveReady) {
                ModulePlaceholder("正在翻阅已保存的分析与结算…", null, loading = true)
            } else if (analysisView == "overview") {
                pageStates.SaveableStateProvider("summary") {
                    NotebookData(snapshot?.rows.orEmpty(),{analysisView=it},onOpenMaps,onOpenGame){startDate,endDate->
                        share(ShareRequest(CardType.STATS,longForm=false,dates=startDate to endDate))
                    }
                }
            } else {
                when (analysisView) {
                    "personal" -> PersonalStatsContent(
                        stats = personal, period = period, onPeriod = { period = it }, factionByName = factionByName,
                        onOpenRole = { role -> roleChoice = role.roleId; analysisView = "role" },
                        onShareLong = { share(ShareRequest(CardType.STATS, longForm = true, period = period)) },
                        onShareShort = { share(ShareRequest(CardType.STATS, longForm = false, period = period)) },
                    )
                    "year" -> YearReportContent(
                        stats = yearStats, year = year, years = years.ifEmpty { listOf(today.year) }, onYear = { yearChoice = it },
                        factionByName = factionByName,
                        onShareLong = { share(ShareRequest(CardType.YEAR, year = year, longForm = true)) },
                        onShareShort = { share(ShareRequest(CardType.YEAR, year = year, longForm = false)) },
                    )
                    "role" -> {
                        when (val state = roleLoad) {
                            is RoleCenterLoad.Ready -> { RoleCenterContent(
                                summary = state.summary, heat=state.heat, roleOptions = roleOptions, selectedRoleId = activeRoleId,
                                onSelectRole = { roleChoice = it },
                                onShareLong = { share(ShareRequest(CardType.ROLE, roleId = activeRoleId, longForm = true)) },
                                onShareShort = { share(ShareRequest(CardType.ROLE, roleId = activeRoleId, longForm = false)) },
                                onOpenGame = onOpenGame,
                            )
                            }
                            RoleCenterLoad.Empty -> {
                                if (roleOptions.isNotEmpty()) RolePicker(roleOptions, activeRoleId) { roleChoice = it }
                                ModulePlaceholder("还没有角色高光可汇总的对局", null)
                            }
                            is RoleCenterLoad.Failed -> {
                                if (roleOptions.isNotEmpty()) RolePicker(roleOptions, activeRoleId) { roleChoice = it }
                                ModulePlaceholder(state.message, onRetry = { roleAttempt++ })
                            }
                            RoleCenterLoad.Loading -> {
                                if (roleOptions.isNotEmpty()) RolePicker(roleOptions, activeRoleId) { roleChoice = it }
                                ModulePlaceholder("正在把 ${activeRoleName} 的多局高光收在一起…", null, loading = true)
                            }
                        }
                    }
                    "multi" -> {
                        MultiLimitRow(multiLimit) { multiLimit = it }
                        when (val state = multiLoad) {
                            is MultiCenterLoad.Ready -> MultiReviewContent(state.summary,
                                onShareLong = { share(ShareRequest(CardType.MULTI, multiLimit = multiLimit, longForm = true)) },
                                onShareShort = { share(ShareRequest(CardType.MULTI, multiLimit = multiLimit, longForm = false)) })
                            MultiCenterLoad.Empty -> ModulePlaceholder("还没有已结束的对局可做多局复盘", null)
                            is MultiCenterLoad.Failed -> ModulePlaceholder(state.message, onRetry = { multiAttempt++ })
                            MultiCenterLoad.Loading -> ModulePlaceholder("正在把 ${multiSessions.size} 局放在一起复盘…", null, loading = true)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private val recordDayFormat = DateTimeFormatter.ofPattern("MM.dd")

@Composable
private fun RecordsOverview(
    personal: CareerStats,
    favorite: RoleTally?,
    gameRows: List<SingleGameRow>?,
    onOpenGame: (Long) -> Unit,
    onOpenAnalysis: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (favorite?.roleId != null) {
            FavoriteRoleCard(favorite, personal)
        } else {
            StatStrip(
                listOf(
                    EditorialMetric("总对局", personal.total.toString()),
                    EditorialMetric("公开胜率", personal.winRateText, Color(GooseArt.GOLD)),
                    EditorialMetric("本命角色", favorite?.name ?: "待识别"),
                    EditorialMetric("活跃天数", personal.activeDays.toString()),
                ),
            )
        }
        if (personal.total > 0) {
            val badges = remember(personal, favorite) { buildAchievementBadges(personal, favorite) }
            SectionHeading("成就徽章")
            AchievementShowcase(badges)
        }
        SectionHeading("更多分析")
        SoftCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
            IndexRow("01", "个人分析", "按时间范围看胜率、角色与地图", onClick = { onOpenAnalysis("personal") })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            IndexRow("02", "年度报告", "按年份回看这一年的记录", onClick = { onOpenAnalysis("year") })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            IndexRow("03", "角色高光", "某个角色的多局高光", onClick = { onOpenAnalysis("role") })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            IndexRow("04", "多局复盘", "把最近多局放在一起复盘", onClick = { onOpenAnalysis("multi") })
        }
        if (!gameRows.isNullOrEmpty()) {
            SectionHeading("最近对局")
            val recent = gameRows.take(3)
            SoftCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
                recent.forEachIndexed { index, row ->
                    LedgerRow(
                        dateLabel = recordDayFormat.format(row.date),
                        title = gameRowTitle(row),
                        subtitle = gameRowSubtitle(row),
                        accent = Color(GooseArt.accent(row.game.myRole)),
                        roleId = row.game.myRole,
                        onClick = { onOpenGame(row.game.id) },
                    )
                    if (index < recent.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteRoleCard(favorite: RoleTally, personal: CareerStats) {
    SoftCard(contentPadding = PaddingValues(0.dp)) {
        BoxWithConstraints {
            val compact = maxWidth < 520.dp
            if (compact) {
                Column {
                    Box(Modifier.fillMaxWidth().height(160.dp)) {
                        RoleArtImage(favorite.roleId, Modifier.matchParentSize(), settle = true)
                    }
                    FavoriteRoleCopy(favorite, personal, Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    FavoriteRoleCopy(favorite, personal, Modifier.weight(1f))
                    Box(Modifier.width(300.dp).fillMaxHeight()) {
                        RoleArtImage(favorite.roleId, Modifier.matchParentSize(), settle = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteRoleCopy(favorite: RoleTally, personal: CareerStats, modifier: Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "本命角色",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                favorite.name,
                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 34.sp, lineHeight = 42.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${favorite.count} 局",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 7.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            FavoriteMetric("总对局", personal.total.toString())
            FavoriteMetric("公开胜率", personal.winRateText)
            FavoriteMetric("活跃天数", personal.activeDays.toString())
        }
    }
}

@Composable
private fun FavoriteMetric(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AnimatedCountText(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun RecordsGames(
    rows: List<SingleGameRow>?,
    onOpenGame: (Long) -> Unit,
    emptyText: String = "还没有已结束的对局",
) {
    when {
        rows == null -> ModulePlaceholder("正在整理已结束的对局…", null, loading = true)
        rows.isEmpty() -> ModulePlaceholder(emptyText, null)
        else -> SoftCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
            rows.forEachIndexed { index, row ->
                LedgerRow(
                    dateLabel = recordDayFormat.format(row.date),
                    title = gameRowTitle(row),
                    subtitle = gameRowSubtitle(row),
                    accent = Color(GooseArt.accent(row.game.myRole)),
                    roleId = row.game.myRole,
                    onClick = { onOpenGame(row.game.id) },
                )
                if (index < rows.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

private fun gameRowTitle(row: SingleGameRow): String =
    listOfNotNull(row.mapName ?: "地图未识别", row.roleName ?: "角色未识别").joinToString(" · ")

private fun gameRowSubtitle(row: SingleGameRow): String =
    "${row.rounds} 轮 · ${row.meetings} 次会议" + if (row.hasSkills) " · 有技能记录" else ""

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun CareerTabs(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple("个人分析", Icons.Default.Person, GooseArt.TEAL),
        Triple("年度报告", Icons.Default.DateRange, GooseArt.GOLD),
        Triple("角色高光", Icons.Default.Star, GooseArt.ROSE),
        Triple("多局复盘", Icons.Default.LocationOn, GooseArt.LAVENDER),
        Triple("会议统计", Icons.Default.List, GooseArt.TEAL),
        Triple("玩家画像", Icons.Default.Person, GooseArt.ROSE),
    )
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, (label, icon, color) ->
            val active = i == selected
            Surface(onClick = { onSelect(i) }, shape = RoundedCornerShape(16.dp),
                color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                contentColor = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null) {
                Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(icon, null, tint = if (active) Color(GooseArt.GOLD) else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun MultiLimitRow(selected: Int, onSelect: (Int) -> Unit) {
    val options = listOf(10 to "最近 10 局", 20 to "最近 20 局", 30 to "最近 30 局")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("复盘范围", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
        options.forEach { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(GooseArt.GOLD).copy(alpha = .16f), selectedLabelColor = Color(GooseArt.GOLD)))
        }
    }
}

@Composable
private fun ModulePlaceholder(text: String, onRetry: (() -> Unit)?, loading: Boolean = false) {
    ArtCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = Color(GooseArt.GOLD))
            else Detective(34)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (onRetry != null) OutlinedButton(onClick = onRetry) { Text("重试") }
        }
    }
}
