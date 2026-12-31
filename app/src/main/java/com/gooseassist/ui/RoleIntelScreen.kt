package com.gooseassist.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.gooseassist.assist.*
import com.gooseassist.detect.Phase
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.review.ReviewLedger
import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Role evidence uses the same per-game journal as routes, including after process restart. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun RoleIntelScreen(initialGameId: Long? = null, onBack: () -> Unit) {
    val repo = ServiceLocator.gameRepository
    val games by remember(repo) { repo.games() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val liveId by repo.currentGameId.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val liveEvents by AssistRuntime.events.collectAsStateWithLifecycle()
    val currentRole by AssistRuntime.currentRoleId.collectAsStateWithLifecycle()
    val cooldown by AssistRuntime.cooldownText.collectAsStateWithLifecycle()
    val visionPolicy by AssistRuntime.visionPolicy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var chosenGame by remember(initialGameId) { mutableStateOf(initialGameId) }
    val gameId = chosenGame ?: liveId ?: games.firstOrNull()?.id
    val eventFlow = remember(repo, gameId) { gameId?.let { repo.eventsOf(it) }
        ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val stored by eventFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val isLive = gameId != null && gameId == liveId && timer.serviceRunning && timer.phase in setOf(Phase.ROUND, Phase.MEETING)
    val raw = remember(gameId, stored, liveEvents, isLive) {
        gameId?.let { com.gooseassist.data.repo.projectGameHistory(it, stored,
            if (isLive) liveEvents else emptyList()) }.orEmpty()
    }
    val events = remember(raw, gameId) { raw.map { GooseAdapter.toGameEvent(it, gameId) } }
    val reviewChange by ServiceLocator.reviewCorrections.changes.collectAsStateWithLifecycle()
    var ledger by remember(gameId) { mutableStateOf<ReviewLedger?>(null) }
    LaunchedEffect(gameId, reviewChange) {
        ledger = withContext(Dispatchers.IO) {
            gameId?.let { ServiceLocator.reviewCorrections.read(it) } ?: ReviewLedger(emptyList())
        }
    }
    val corrections = remember(events, ledger) { CorrectionIndex.build(ledger ?: ReviewLedger(emptyList()), events) }
    val suppressed = corrections.suppressedEventIds
    val roles = ServiceLocator.rolesRepository.all()
    val names = remember { roles.associate { it.id to it.name } + ("self" to "自己") }
    var selectedRound by remember(gameId) { mutableStateOf<Int?>(null) }
    val rounds = events.map { it.round }.filter { it > 0 }.distinct().sorted()
    val round = selectedRound?.takeIf { it in rounds } ?: rounds.lastOrNull() ?: 1
    val savedRole = games.firstOrNull { it.id == gameId }?.myRole
    val roleId = if (isLive) currentRole else savedRole
    val review = remember(events, round, roleId, names, suppressed) {
        RoleRoundReview.build(events, round, names, roleId, suppressedEvidenceIds = suppressed)
    }
    val specialty = remember(events, roleId, suppressed) {
        RoleSpecialtyTimeline.build(events, roleId, suppressed)
    }
    val rows = review.entries
    val claims = review.claims
    val findings = review.findings
    val skillState = review.skillState
    val opportunities = review.opportunities
    var tab by remember { mutableStateOf("情报") }
    var showForm by remember(gameId) { mutableStateOf(false) }
    var speaker by remember(gameId) { mutableStateOf("") }
    var speech by remember(gameId) { mutableStateOf("") }
    var showSkillState by remember(gameId) { mutableStateOf(false) }
    var showRole by remember(gameId) { mutableStateOf(false) }
    var evidence by remember(gameId) { mutableStateOf<RoundEvent?>(null) }
    var notice by remember(gameId) { mutableStateOf<String?>(null) }
    var selectedScans by remember(gameId,round) {mutableStateOf<Set<String>>(emptySet())}
    var manualScanSelection by remember(gameId,round) {mutableStateOf(false)}
    var showScanExpansion by remember(gameId,round) {mutableStateOf(false)}
    var scanWindow by remember(gameId,round) {mutableStateOf("all")}
    val scanSamples=remember(rows) {rows.filter {it.intel.localScan!=null && it.intel.roleId in setOf("detector","awaken_detector")}.map {ScanSample(it.event,it.intel)}}
    val scanWindows=remember(scanSamples) {scanSamples.groupBy {it.windowId}}
    val scanWindowOptions=listOf("all" to "全部扫描段")+scanWindows.entries.mapIndexed {i,(id,samples)->id to "第${i+1}段 ${scanTimeLabel(samples.first().event.offsetMs)}–${scanTimeLabel(samples.last().event.offsetMs)}"}
    val effectiveWindow=scanWindow.takeIf {it=="all" || it in scanWindows} ?: "all"
    val scanCards=remember(scanSamples,rows) {ScanEvidenceCards.build(scanSamples,rows)}
    val scanChoices=scanCards.map {it.choice}
    val candidateNotes=scanChoices.filter {effectiveWindow=="all" || it.windowId==effectiveWindow}.mapNotNull {it.candidate?.event?.note}.toSet()
    val chosenScanNotes=if(manualScanSelection)selectedScans else candidateNotes.take(6).toSet()
    val scope = rememberCoroutineScope()
    val canRecord = isLive && timer.phase in setOf(Phase.ROUND, Phase.MEETING)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { GooseScreenHeader("技能记录", "按轮次查看技能结果与游戏画面", onBack) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IntelPicker("对局", gameId?.let { "第 $it 局" } ?: "暂无对局", games.map { it.id.toString() to "第 ${it.id} 局" }) { chosenGame = it.toLong(); selectedRound = null }
                IntelPicker("轮次", "第 $round 轮", rounds.map { it.toString() to "第 $it 轮" }) { selectedRound = it.toInt() }
            }
        }
        item {
            Text("我的角色：${names[roleId] ?: "尚未确认"}", style = MaterialTheme.typography.titleMedium)
            if (isLive) {
                Text(cooldown, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { showRole = !showRole }) { Text(if (showRole) "收起角色选择" else "设置当前角色") }
            }
            if (showRole && isLive) {
                IntelPicker("角色", names[roleId] ?: "选择角色", roles.map { it.id to "${it.name} · ${it.faction}" }) { id ->
                    if (id != AssistRuntime.currentRoleId.value) AssistRuntime.setVisionMode(VisionMode.NORMAL)
                    AssistRuntime.currentRoleId.value = id
                    ServiceLocator.worldState.setRole(id)
                    scope.launch { gameId?.let { repo.setMyRole(it, id) } }
                    showRole = false
                }
            }
            if (isLive && timer.phase == Phase.ROUND && roleId in setOf("astral", "birdwatcher")) {
                Text("记录视野：${visionPolicy.mode.label}", style = MaterialTheme.typography.bodyMedium)
                Text("按游戏实际状态确认。出窍期间暂停普通号码目击与本人路线；特殊观察不沿用普通视野的距离标定。", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val special = if (roleId == "astral") VisionMode.ASTRAL else VisionMode.BIRDWATCH
                    OutlinedButton(onClick = { scope.launch {
                        runCatching { RoleIntelJournal.record(RoleIntel(roleId!!, IntelKind.MODE, "玩家确认已进入${special.label}", visionMode = special)) }
                            .onFailure { notice = "状态保存失败：${it.message}" }
                    } }, enabled = visionPolicy.mode != special) { Text("确认已进入${special.label}") }
                    OutlinedButton(onClick = { scope.launch {
                        runCatching { RoleIntelJournal.record(RoleIntel(roleId!!, IntelKind.MODE, "玩家确认已返回普通视野", visionMode = VisionMode.NORMAL)) }
                            .onFailure { notice = "状态保存失败：${it.message}" }
                    } }, enabled = visionPolicy.mode != VisionMode.NORMAL) { Text("确认已返回") }
                }
            }
        }
        if (skillState != null && (skillState.metrics.isNotEmpty() || skillState.effects.isNotEmpty())) item {
            TextButton(onClick={showSkillState=!showSkillState}) {Text(if(showSkillState)"收起技能使用情况" else "技能使用情况")}
            if(showSkillState) {
            Text("技能状态记录", style = MaterialTheme.typography.titleMedium)
            skillState.metrics.forEach { s ->
                Text("${s.metric.label}：${s.metric.value}${s.metric.maximum?.let { "/$it" }.orEmpty()}${s.metric.unit}")
                Text("${s.origin.label} · 第${s.event.round}轮 ${TimeFmt.mmss(s.event.offsetMs)} · ${if(s.currentRound)"本轮记录" else "之前的记录"}", style = MaterialTheme.typography.bodySmall)
            }
            skillState.effects.forEach { s ->
                Text("${s.effect.label} · ${s.target}号：${if(!s.currentRound)"会后状态未确认" else when(s.effect.status) { EffectStatus.APPLIED->"已使用"; EffectStatus.ENDED->"已结束"; EffectStatus.RELEASED->"已释放" }}")
                Text("第${s.event.round}轮 ${TimeFmt.mmss(s.event.offsetMs)} · ${s.origin.label}", style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("情报" to "技能结果", "扫描" to "探测", "声明" to "玩家发言", "核对" to "记录核对", "专项" to "角色详情", "建议" to "玩法提示").forEach { (id,label) ->
                    FilterChip(selected=tab==id,onClick={tab=id},label={Text(label)})
                }
            }
        }
        if (tab == "情报" || tab == "扫描") {
            if(tab=="扫描")item {
                IntelPicker("扫描段",scanWindowOptions.firstOrNull {it.first==effectiveWindow}?.second ?: "全部扫描段",scanWindowOptions) {scanWindow=it}
                Text("按使用技能时看到的画面分组。",style=MaterialTheme.typography.bodySmall)
                Text("优先显示红点展开后的画面，可展开查看全部截图。",style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={showScanExpansion=!showScanExpansion}) {Text(if(showScanExpansion)"收起展开过程" else "查看展开过程与全部原帧")}
                scanCards.filter {effectiveWindow=="all" || it.choice.windowId==effectiveWindow}.forEach {card->
                    ScanEvidenceCardView(card) {row->raw.firstOrNull {it.note==row.event.note}?.let {evidence=it}}
                    HorizontalDivider()
                }
                ScanComparisonPanel(scanSamples.filter {it.event.note in chosenScanNotes},onClear={manualScanSelection=true;selectedScans=emptySet()}) {sample->
                    raw.firstOrNull {it.note==sample.event.note}?.let {evidence=it}
                }
            }
            val visible = rows.filter { tab != "扫描" || it.intel.kind == IntelKind.SCAN &&
                (effectiveWindow=="all" || it.intel.scanCapture?.windowId==effectiveWindow || scanSamples.any {s->s.event.note==it.event.note && s.windowId==effectiveWindow}) &&
                (showScanExpansion || it.intel.localScan==null || it.event.note in candidateNotes) }
            if (visible.isEmpty()) item { Text(if (tab == "扫描" && scanSamples.isNotEmpty())"已保存探测过程，可展开查看全部截图。" else if (tab == "扫描") "这轮还没有探测记录，使用技能后会自动保存画面。" else "这轮还没有技能结果，识别到结果后会自动保存在这里。") }
            items(visible, key = { it.event.id }) { row ->
                Column(Modifier.fillMaxWidth().clickable { raw.firstOrNull { it.note == row.event.note }?.let { evidence = it } }.padding(vertical = 8.dp)) {
                    if(tab=="扫描" && row.intel.localScan!=null)ScanSelectionRow(
                        selected=row.event.note in chosenScanNotes,
                        label="${scanTimeLabel(row.event.offsetMs)} · ${if(ScanComparison.declaredUse(ScanSample(row.event,row.intel),rows)!=null)"玩家标记使用" else "使用次数待核对"}",
                        onSelect={checked->
                            if(!checked) {selectedScans=chosenScanNotes-row.event.note;manualScanSelection=true}
                            else if(chosenScanNotes.size<6) {selectedScans=chosenScanNotes+row.event.note;manualScanSelection=true}
                            else notice="最多选择6张快照，请先取消一张"
                        })
                    Text("${TimeFmt.mmss(row.event.offsetMs)} · ${names[row.intel.roleId] ?: "技能记录"}", fontWeight = FontWeight.Bold)
                    Text(PlayerFacingText.skill(row.intel))
                    if (row.intel.counts.isNotEmpty()) Text(row.intel.counts.entries.joinToString("、") { "${it.key} ${it.value}" })
                    Text(PlayerFacingText.source(row.intel.origin), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    corrections.forEvent(row.event.id)?.let { chain ->
                        Text(if (chain.suppressed) "这条记录已标为误识别，不再用于推测。"
                            else "手动更正：${chain.active?.finding?.label ?: chain.head.finding.label}；原记录保留。",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Text(if (row.intel.image != null) "点击查看游戏截图" else "只有文字记录，未保存截图", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
        if (tab == "声明") {
            if (isLive && timer.serviceRunning) item { MeetingSpeechControls() }
            item { Text("这里记录玩家自己的发言，身份发言不等于真实身份。", style = MaterialTheme.typography.bodySmall) }
            if (claims.isEmpty()) item { Text("这轮还没有记录到带号码的发言。") }
            items(claims) { c ->
                Text("${c.player}号 · ${c.kind.label} · ${TimeFmt.mmss(c.event.offsetMs)}", fontWeight = FontWeight.Bold)
                Text(c.text)
                HorizontalDivider()
            }
            if (canRecord) item {
                OutlinedTextField(speaker, { speaker = it.take(2) }, label = { Text("发言玩家号码（1—15）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(speech, { speech = it.take(500) }, label = { Text("补录原话，如：我是侦探") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { scope.launch {
                    runCatching { RoleIntelJournal.recordSpeech(speaker.toInt(), speech) }.onSuccess { speech = ""; notice = "原话已保存为玩家发言" }
                        .onFailure { notice = "保存失败：${it.message}" }
                } }, enabled = speaker.toIntOrNull() in 1..15 && speech.isNotBlank()) { Text("保存发言原话") }
            }
        }
        if (tab == "核对") {
            if (findings.isEmpty()) item { Text("暂未发现明显矛盾，玩家发言仍需结合实际判断。") }
            items(findings) { f ->
                Text(f.title, fontWeight = FontWeight.Bold)
                Text(f.detail)
                if (f.disputed) Text("该结论引用了已标误报的原记录，已失效；请核对原记录与人工修订后再使用。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                f.evidenceIds.forEach { id -> events.firstOrNull { it.id == id }?.let { e ->
                    Text("第${e.round}轮 ${TimeFmt.mmss(e.offsetMs)} · ${e.note.substringBefore('\n')}", style = MaterialTheme.typography.bodySmall)
                } }
                HorizontalDivider()
            }
        }
        if (tab == "专项") {
            item { Text("按时间查看通灵和验尸结果。",
                style = MaterialTheme.typography.bodySmall) }
            if (!specialty.hasData) item {
                Text(if (roleId == null) "还没有识别到你的角色。"
                    else "还没有这类记录，通灵和验尸结果会自动保存在这里。")
            }
            if (specialty.mediumReadings.isNotEmpty()) {
                item { Text("通灵者 · 死亡人数", fontWeight = FontWeight.Bold) }
                item { MediumReadingChart(specialty.mediumReadings) }
                items(specialty.mediumReadings, key = { it.evidenceId }) { point ->
                    Text("第${point.round}轮 ${TimeFmt.mmss(point.offsetMs)} · 阵亡 ${point.dead ?: "未读出"} / 存活 ${point.alive ?: "未读出"}" +
                        (point.delta?.let { " · 较上次 ${if (it > 0) "+" else ""}$it" } ?: ""))
                    Text("${point.origin}${if (point.candidate) " · 请核对画面" else ""}",
                        style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                }
                item { Text("人数增加，表示这段时间内有人死亡，无法确定是谁。",
                    style = MaterialTheme.typography.bodySmall) }
            }
            if (specialty.morticianResults.isNotEmpty()) {
                item { Text("殡仪员 · 验尸结果", fontWeight = FontWeight.Bold) }
                items(specialty.morticianResults, key = { it.evidenceId }) { point ->
                    Text("第${point.round}轮 ${TimeFmt.mmss(point.offsetMs)} · ${point.area ?: "区域未确认"} · ${point.identity}")
                    Text(listOfNotNull(
                        point.origin + if (point.candidate) "（请核对画面）" else "",
                        if (point.nearbyBodyIds.isEmpty()) "附近没有尸体记录" else "附近有${point.nearbyBodyIds.size}条尸体记录，号码尚未确认",
                    ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                }
                item { Text("未识别到尸体号码时，会保留为号码未知。",
                    style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (tab == "建议") {
            item { Text("建议结合已记录的信息生成；是否可用、剩余次数和实际规则请看游戏界面。", style = MaterialTheme.typography.bodySmall) }
            if (opportunities.isEmpty()) item { Text("识别到你的角色后，这里会显示玩法提示。") }
            items(opportunities) { o -> Text(o.title, fontWeight = FontWeight.Bold); Text(o.reason); HorizontalDivider() }
        }
        if (canRecord) {
            item { OutlinedButton(onClick = { showForm = !showForm }, modifier = Modifier.fillMaxWidth()) { Text(if (showForm) "收起补记" else "补记技能结果 / 行动 / 进度") } }
            if (showForm) item {
                RoleIntelForm(roleId.orEmpty(), roles.map { it.id to it.name }) { intel ->
                    scope.launch {
                        runCatching { RoleIntelJournal.record(intel) }.onSuccess { showForm = false; notice = "已保存到本局记录" }
                            .onFailure { notice = "保存失败：${it.message}" }
                    }
                }
            }
        }
        notice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
    }
    evidence?.let { row ->
        val image = RoleIntel.read(row.note)?.image
        val rendered = if (SpatialEvidence.read(row.note)?.image == null && image != null)
            row.copy(note = SpatialEvidence.attach(row.note, SpatialEvidence(null, null, image = image))) else row
        EvidenceDialog(rendered) { evidence = null }
    }
}

@Composable
private fun IntelPicker(label: String, value: String, options: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = options.isNotEmpty(),colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) { Text("$label：$value") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 350.dp)) {
            options.forEach { (key, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { onSelect(key); open = false }) }
        }
    }
}

@Composable
private fun RoleIntelForm(initialRole: String, roles: List<Pair<String, String>>, onSave: (RoleIntel) -> Unit) {
    var role by remember { mutableStateOf(initialRole) }
    var kind by remember { mutableStateOf(IntelKind.CHECK) }
    var target by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("") }
    var version by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IntelPicker("角色", roles.firstOrNull { it.first == role }?.second ?: "选择", roles) { role = it }
        IntelPicker("类型", kind.label, IntelKind.entries.map { it.name to it.label }) { kind = IntelKind.valueOf(it); result = "" }
        OutlinedTextField(target, { target = it.take(2) }, label = { Text("目标号码（选填，1—15）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (kind == IntelKind.CHECK) IntelPicker("结果", result.ifBlank { "选择" }, listOf("红刀" to "红刀", "白刀" to "白刀")) { result = it }
        else OutlinedTextField(result, { result = it.take(240) }, label = { Text(when (kind) {
            IntelKind.COUNT -> "游戏显示的死亡人数（0—15）"
            IntelKind.SCAN -> "区域与点数，如 食堂=2,电机室=1"
            IntelKind.PROGRESS -> "实际读数，如：本轮感染进度：2/10"
            else -> "实际看到的技能结果"
        }) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(area, { area = it.take(30) }, label = { Text("目标区域 / 提示范围（未知可留空）") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(mode, { mode = it.take(30) }, label = { Text("模式 / 觉醒状态（选填）") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(version, { version = it.take(30) }, label = { Text("规则版本（选填）") }, modifier = Modifier.fillMaxWidth())
        Text("这里保存玩家补记。方位、范围和精确位置请按实际反馈区分；补记不会变成已确认身份。", style = MaterialTheme.typography.bodySmall)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            runCatching {
                require(role.isNotBlank()) { "请选择角色" }
                val number = target.takeIf { it.isNotBlank() }?.let { it.toIntOrNull()?.takeIf { n -> n in 1..15 } ?: error("号码需为1—15") }
                require(kind != IntelKind.CHECK || number != null) { "查验需要目标号码" }
                val count = if (kind == IntelKind.COUNT) result.toIntOrNull()?.takeIf { it in 0..15 } ?: error("人数需为0—15") else null
                val counts = if (kind == IntelKind.SCAN) result.split(',', '，', '；', ';').associate { entry ->
                    val parts = entry.split('=', '＝'); require(parts.size == 2 && parts[0].isNotBlank()) { "请按区域=点数填写" }
                    parts[0].trim() to (parts[1].trim().toIntOrNull() ?: error("点数需为整数"))
                } else emptyMap()
                val parsed = SkillResultReader.read(role, listOf(result), null).singleOrNull()?.takeIf { it.kind == kind }
                require(number == null || parsed?.target == null || number == parsed.target) { "目标号码与原文不一致，请核对" }
                RoleIntel(role, kind, result, number ?: parsed?.target, area.takeIf { it.isNotBlank() }, dead = count, counts = counts,
                    mode = mode.ifBlank { "未确认" }, rulesVersion = version.ifBlank { "未确认" }, metric = parsed?.metric,
                    effect = parsed?.effect, visionMode = parsed?.visionMode)
            }.onSuccess(onSave).onFailure { error = it.message ?: "请检查记录内容" }
        }, enabled = result.isNotBlank()) { Text("保存到当前轮次") }
    }
}

/** Compact step view of explicit readings. No interpolation when a reading is missing. */
@Composable
private fun MediumReadingChart(points: List<MediumReadingPoint>) {
    val readings = points.filter { it.dead != null }
    if (readings.size < 2) {
        Text("有两次人数记录后，可查看期间的变化。",
            style = MaterialTheme.typography.bodySmall)
        return
    }
    val maximum = readings.maxOf { it.dead!! }.coerceAtLeast(1)
    val primary = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val pad = 12.dp.toPx()
            val width = size.width - pad * 2
            val height = size.height - pad * 2
            fun y(value: Int) = pad + height - value.toFloat() / maximum * height
            drawLine(grid, Offset(pad, y(0)), Offset(pad + width, y(0)), 1.dp.toPx())
            drawLine(grid, Offset(pad, y(maximum)), Offset(pad + width, y(maximum)), 1.dp.toPx())
            readings.zipWithNext().forEachIndexed { index, (before, after) ->
                val x1 = pad + width * index / (readings.size - 1)
                val x2 = pad + width * (index + 1) / (readings.size - 1)
                drawLine(primary, Offset(x1, y(before.dead!!)), Offset(x2, y(after.dead!!)), 2.dp.toPx())
            }
            readings.forEachIndexed { index, point ->
                val x = pad + width * index / (readings.size - 1)
                drawCircle(primary, 4.dp.toPx(), Offset(x, y(point.dead!!)))
                drawCircle(primary, 7.dp.toPx(), Offset(x, y(point.dead!!)), style = Stroke(1.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("首次阵亡 ${readings.first().dead}", style = MaterialTheme.typography.bodySmall, color = muted)
            Text("最高 $maximum", style = MaterialTheme.typography.bodySmall, color = muted)
            Text("最近阵亡 ${readings.last().dead}", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        Text("每个点表示一次通灵结果，按记录先后排列。",
            style = MaterialTheme.typography.bodySmall, color = muted)
    }
}
