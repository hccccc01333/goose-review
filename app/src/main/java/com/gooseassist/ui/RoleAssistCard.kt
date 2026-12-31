package com.gooseassist.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.analysis.ClueAnalyzer
import com.gooseassist.assist.AssistRuntime

import com.gooseassist.data.db.EventEntity
import com.gooseassist.data.roles.RoleAssistConfig
import com.gooseassist.data.roles.RoleInfo
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 角色专属辅助面板：按 roles.json 的 assists 配置渲染，
 * 记录格式沿用【角色名·动作名】详情，历史与时间轴可直接复用。
 */
@Composable
fun RoleAssistCard(
    role: RoleInfo,
    events: List<EventEntity>,
    onRecord: (label: String, detail: String) -> Unit,
) {
    if (role.assists.isEmpty()) return
    val ocrNames by AssistRuntime.ocrNames.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text("角色辅助 · ${role.name}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            role.assists.forEachIndexed { index, config ->
                if (index > 0) Spacer(Modifier.height(12.dp))
                AssistItem(role, config, events, ocrNames, onRecord)
            }
            if (role.id in setOf("detector", "awaken_detector")) {
                Spacer(Modifier.height(12.dp))
                DetectorPanel()
            }
            if (role.id in setOf(
                    "medium", "mortician", "detective", "tracker", "engineer", "canadian",
                    "avenger", "vigilante", "sheriff",
                    "coroner", "soldier", "birdwatcher",
                )
            ) {
                Spacer(Modifier.height(12.dp))
                RoleResultPanel(role.id)
            }
            Spacer(Modifier.height(12.dp))
            WitnessCard(ocrNames, onRecord)
        }
    }
}

/** 探测员专用：VLM 读到的匿名红点快照与相邻扫描对比结果 */
@Composable
private fun DetectorPanel() {
    val scans by AssistRuntime.detectorScans.collectAsStateWithLifecycle()
    val analysis by AssistRuntime.detectorAnalysis.collectAsStateWithLifecycle()
    val paths by AssistRuntime.dotPaths.collectAsStateWithLifecycle()
    val candidates by AssistRuntime.identityCandidates.collectAsStateWithLifecycle()
    val issues by AssistRuntime.claimIssues.collectAsStateWithLifecycle()
    val companions by AssistRuntime.companionAlerts.collectAsStateWithLifecycle()
    val windows by AssistRuntime.deathWindows.collectAsStateWithLifecycle()
    val confirmed by AssistRuntime.confirmedIdentities.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text("红点自动比对（${scans.size} 次扫描）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(
                "红点是匿名位置点，只按区域统计；下面只推断流动与消失位置，不指认身份。",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            scans.lastOrNull()?.let { snapshot ->
                Spacer(Modifier.height(6.dp))
                val dots = snapshot.counts.entries.sortedByDescending { it.value }
                    .joinToString("、") { "${it.key} ${it.value}" }
                Text("最近快照：${snapshot.total} 个 · $dots", fontSize = 11.sp)
            }
            analysis?.let { a ->
                a.suspicious.take(3).forEach {
                    Text("⚠ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
                a.flows.take(4).forEach { Text("→ $it", fontSize = 11.sp) }
            }
            if (paths.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("红点轨迹：", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                paths.entries.take(4).forEach { (id, path) ->
                    val route = path.joinToString(" → ") { it.area }
                    Text("$id：$route", fontSize = 11.sp)
                }
            }
            val guesses = candidates.values.flatMap { it }.filter { it.confidence >= 0.5 }
            if (guesses.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("身份推测（结合目击，非定论）：", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                guesses.take(3).forEach {
                    Text("${it.dotId} 疑似 ${it.name}（${(it.confidence * 100).toInt()}%）", fontSize = 11.sp)
                }
            }
            if (companions.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("同行可疑：", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                companions.takeLast(3).forEach {
                    Text("${it.goneId} 消失，同行者 ${it.partnerId}（${it.area}）", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                }
            }
            if (windows.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("扫描变化窗口（非死亡证明）：", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                windows.takeLast(2).forEach {
                    val seen = it.witnesses.joinToString("、").ifBlank { "无人" }
                    Text("${it.area} 少 ${it.dropped} 个点 · 期间见过：$seen", fontSize = 11.sp)
                }
            }
            val strongGuesses = confirmed.values.flatMap { it }
            if (strongGuesses.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("身份累积（≥70%）：", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                strongGuesses.take(3).forEach {
                    Text("${it.dotId} 疑似 ${it.name}（${(it.confidence * 100).toInt()}%）", fontSize = 11.sp)
                }
            }
            if (issues.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("会议矛盾点（需复核）：", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                issues.take(3).forEach { Text("⚠ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun AssistItem(
    role: RoleInfo,
    config: RoleAssistConfig,
    events: List<EventEntity>,
    ocrNames: List<String>,
    onRecord: (label: String, detail: String) -> Unit,
) {
    val prefix = "【${role.name}·${config.label}】"
    val mine = remember(events, prefix) { events.filter { it.note.startsWith(prefix) } }
    var target by remember { mutableStateOf("") }

    Text(config.label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    if (config.hint.isNotBlank()) {
        Text(config.hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    when (config.kind) {
        "counter" -> {
            val count = remember(mine) {
                mine.sumOf { it.note.removePrefix(prefix).trim().toIntOrNull() ?: 0 }
            }
            Text(
                "当前 $count${if (config.max > 0) " / 目标 ${config.max}" else ""}",
                fontSize = 13.sp,
                color = if (config.max > 0 && count >= config.max) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onRecord(config.label, "1") }) { Text("+1") }
                OutlinedButton(
                    onClick = { onRecord(config.label, "-1") },
                    enabled = count > 0,
                ) { Text("-1 撤销") }
            }
        }

        "choice" -> {
            TargetField(config.targetLabel, target) { target = it }
            OcrNameChips(ocrNames) { target = it }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                config.options.forEach { option ->
                    OutlinedButton(onClick = {
                        val t = target.trim()
                        onRecord(config.label, if (t.isEmpty()) option else "$t · $option")
                        target = ""
                    }) { Text(option, fontSize = 12.sp) }
                }
            }
            LastEvent(mine, prefix)
        }

        "toggle" -> {
            val used = mine.lastOrNull()?.note?.removePrefix(prefix)?.trim() == "已用"
            Button(onClick = { onRecord(config.label, if (used) "恢复" else "已用") }) {
                Text(if (used) "恢复状态" else "标记已用")
            }
            Text(
                if (used) "状态：已用" else "状态：可用",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        "trackpoint" -> {
            TargetField(config.targetLabel, target) { target = it }
            OcrNameChips(ocrNames) { target = it }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                config.options.forEach { area ->
                    OutlinedButton(onClick = {
                        val t = target.trim()
                        // 保留目标名字：连续探测同一人时一点即记，不必重复输入
                        onRecord(config.label, if (t.isEmpty()) area else "$t · $area")
                    }) { Text(area, fontSize = 12.sp) }
                }
            }
            val points = mine.takeLast(4).map { it.note.removePrefix(prefix).trim() }
            if (points.isNotEmpty()) {
                Text(
                    "最近点：${points.joinToString(" → ")}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        "cooldown" -> {
            val endsAt by AssistRuntime.cooldownEndsAt.collectAsStateWithLifecycle()
            var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(endsAt) {
                while (endsAt != null && endsAt!! > SystemClock.elapsedRealtime()) {
                    now = SystemClock.elapsedRealtime()
                    delay(500)
                }
            }
            val remain = if (endsAt == null) 0L else ((endsAt!! - now) / 1000).coerceAtLeast(0)
            Button(
                onClick = { AssistRuntime.startCooldown(config.seconds) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (remain > 0) "重新计时 ${config.seconds}s（剩余 ${remain}s）" else "出刀 · 开始 ${config.seconds}s CD")
            }
            Text(
                if (remain > 0) "冷却中：${remain}s" else "CD 已就绪",
                fontSize = 12.sp,
                color = if (remain > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }

        "summary" -> {
            val report = remember(events) { ClueAnalyzer.analyze(events) }
            Text(report.overview, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            report.suspicions.take(3).forEach {
                Text("⚠ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
            report.trajectories.take(3).forEach { Text(it, fontSize = 11.sp) }
            report.claims.take(3).forEach { Text(it, fontSize = 11.sp) }
        }

        "voiceprint" -> {
            Text("此版本不采集语音")
        }

        else -> {
            // timestamp：一键记录当前回合时间
            TargetField(config.targetLabel, target) { target = it }
            OcrNameChips(ocrNames) { target = it }
            Button(
                onClick = {
                    val t = target.trim()
                    onRecord(config.label, if (t.isEmpty()) "已记录" else t)
                    target = ""
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("记录此刻") }
            LastEvent(mine, prefix)
        }
    }
}

@Composable
private fun TargetField(label: String?, value: String, onChange: (String) -> Unit) {
    if (label != null) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(Modifier.height(6.dp))
    }
}

/** 截屏 OCR 识别到的名字：点一下填进输入框，不用手打 */
@Composable
private fun OcrNameChips(names: List<String>, onPick: (String) -> Unit) {
    if (names.isEmpty()) {
        Text(
            "OCR 未识别到名字 · 保持游戏画面在前台稍等",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text("画面识别到（点一下填入）：", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        names.forEach { name ->
            OutlinedButton(onClick = { onPick(name) }) { Text(name, fontSize = 12.sp) }
        }
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun LastEvent(mine: List<EventEntity>, prefix: String) {
    val last = mine.lastOrNull() ?: return
    Text(
        "最近：${last.note.removePrefix(prefix).trim()} · ${TimeFmt.wallClock(last.wallClock)}",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 通灵者 / 殡仪员 / 侦探的自动识别结果 */
@Composable
private fun RoleResultPanel(roleId: String) {
    val visualRecords by remember(roleId) {
        AssistRuntime.events.map {events->events.mapNotNull {event->
            com.gooseassist.roleintel.RoleIntel.read(event.note)?.takeIf {intel->intel.roleId==roleId &&
                (intel.bearing!=null || intel.result.startsWith("可见查验标记"))}?.let {event to it}
        }}.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue=emptyList())
    val readings by AssistRuntime.mediumReadings.collectAsStateWithLifecycle()
    val bodies by AssistRuntime.bodyChecks.collectAsStateWithLifecycle()
    val checks by AssistRuntime.detectiveChecks.collectAsStateWithLifecycle()
    val windows by AssistRuntime.deathWindows.collectAsStateWithLifecycle()
    val tracks by AssistRuntime.trackPoints.collectAsStateWithLifecycle()
    val sabotages by AssistRuntime.sabotages.collectAsStateWithLifecycle()
    val vents by AssistRuntime.vents.collectAsStateWithLifecycle()
    val reports by AssistRuntime.autoReports.collectAsStateWithLifecycle()
    val suspect by AssistRuntime.canadianSuspect.collectAsStateWithLifecycle()
    val witnessed by AssistRuntime.witnessedKills.collectAsStateWithLifecycle()
    val gooseKills by AssistRuntime.gooseKills.collectAsStateWithLifecycle()
    val misfires by AssistRuntime.sheriffMisfires.collectAsStateWithLifecycle()
    val extraVote by AssistRuntime.coronerExtraVote.collectAsStateWithLifecycle()
    val soldier by AssistRuntime.soldierStatus.collectAsStateWithLifecycle()
    val sightings by AssistRuntime.wallSights.collectAsStateWithLifecycle()
    val observedSightings by AssistRuntime.sightings.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            when (roleId) {
                "medium" -> {
                    Text("通灵人数（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    if (readings.isEmpty()) Text("等待画面识别通灵结果…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    readings.takeLast(5).forEach {
                        Text("存活 ${it.alive} · 阵亡 ${it.dead}", fontSize = 11.sp)
                    }
                }
                "mortician" -> {
                    Text("验尸记录（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    bodies.takeLast(4).forEach { body ->
                        val linked = windows.firstOrNull { w ->
                            w.area == body.area && body.atMs in w.fromMs - 30_000L..w.toMs + 30_000L
                        }
                        val tag = if (linked != null) " · 落在死亡窗口" else ""
                        Text("${body.area}：${body.role}$tag", fontSize = 11.sp)
                    }
                }
                "detective" -> {
                    Text("侦探查验（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    visualRecords.takeLast(5).forEach { (event,intel)->
                        Text("第${event.roundIndex}轮 · ${com.gooseassist.util.TimeFmt.mmss(event.offsetMs)} · ${intel.target}号 · 白色查验标记",fontSize=12.sp)
                    }
                    if(visualRecords.isEmpty())Text("等待支持的查验标记；当前覆盖白色鹅头像图样。",fontSize=12.sp)
                    if(checks.isNotEmpty())Text("模型查验候选（需核对原图）",fontSize=12.sp)
                    checks.takeLast(5).forEach {
                        val label = if (it.result == com.gooseassist.detect.CheckResult.RED) "红刀" else "白刀"
                        Text("${it.target} · $label", fontSize = 11.sp)
                    }
                    val red = checks.filter { it.result == com.gooseassist.detect.CheckResult.RED }
                        .map { it.target }.distinct()
                    if (red.isNotEmpty()) {
                        Text("红刀名单：${red.joinToString("、")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
                "tracker" -> {
                    Text("跟踪方位（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("已保存${visualRecords.size}条方位观察；会议地图与赛后可按时间回看。",fontSize=12.sp)
                    Text("方位线距离未知，不是被跟踪者的真实路线。",fontSize=12.sp)
                    if(visualRecords.lastOrNull()?.second?.bearing?.ray==null)Text("尚无可靠地图投影时，保留箭头原图。",fontSize=12.sp)
                    tracks.groupBy { it.target }.forEach { (target, points) ->
                        val route = points.distinctBy { it.area }.joinToString("、") { it.area }
                        Text("$target · 模型区域候选：$route", fontSize = 12.sp)
                    }
                }
                "engineer" -> {
                    Text("破坏红圈 / 管道（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    sabotages.takeLast(3).forEach { Text("⚠ 红圈：${it.area}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error) }
                    vents.takeLast(5).joinToString(" → ") { it.area }
                        .takeIf { it.isNotBlank() }?.let { Text("管道：$it", fontSize = 11.sp) }
                }
                "canadian" -> {
                    Text("自动报告（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    reports.takeLast(3).forEach { Text("${it.reporter} 发起报告", fontSize = 11.sp) }
                    suspect?.let {
                        Text("首要怀疑：$it（被刀后首个报告人）", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
                "avenger" -> {
                    Text("目击与反击窗口（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    witnessed.takeLast(3).forEach {
                        Text("${it.killer} 在 ${it.area} 出刀", fontSize = 11.sp)
                    }
                }
                "vigilante" -> {
                    Text("开枪记录（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    gooseKills.takeLast(2).forEach { Text("${it.target} · ${it.area}", fontSize = 11.sp) }
                    Text(
                        if (gooseKills.isEmpty()) "本局尚未开枪" else "本局已开枪，注意误伤风险",
                        fontSize = 11.sp,
                        color = if (gooseKills.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                "sheriff" -> {
                    Text("击倒与赛后核对（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    gooseKills.takeLast(3).forEach { Text("${it.target} · ${it.area}", fontSize = 11.sp) }
                    misfires.takeLast(2).forEach {
                        Text("⚠ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
                "coroner" -> {
                    Text("额外投票权（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (extraVote) "已报告尸体：本次会议记得用额外票" else "尚未报告尸体",
                        fontSize = 11.sp,
                        color = if (extraVote) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                "soldier" -> {
                    Text("任务与击倒次数（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(soldier, fontSize = 11.sp)
                }
                "birdwatcher" -> {
                    Text("观察视野目击（自动）", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    val visible=observedSightings.filter {it.spatial.perceptionMode=="BIRDWATCH"}.groupBy {it.round to it.number}
                        .map {it.value.maxBy {s->s.offsetMs}}.sortedWith(compareBy({it.round},{it.offsetMs}))
                    if (visible.isEmpty()) {
                        Text("等待观察视野里的号码；不把隔墙目击当同室相遇。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    visible.takeLast(5).forEach {Text("第${it.round}轮 · ${com.gooseassist.util.TimeFmt.mmss(it.offsetMs)} · ${it.number}号 · 观察视野",fontSize=12.sp)}
                    sightings.takeLast(4).forEach { Text("模型区域候选：${it.target} · ${it.area}", fontSize = 12.sp) }
                }
            }
        }
    }
}

private val WITNESS_AREAS = com.gooseassist.data.GameAreas.ALL

/** 所有角色通用：路过/目击的人，点 OCR 名字 + 地点即可 */
@Composable
private fun WitnessCard(ocrNames: List<String>, onRecord: (String, String) -> Unit) {
    var target by remember { mutableStateOf("") }
    Text("路人 / 目击记录", fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Text("看到谁路过就点名字 + 地点，会进入轨迹与破绽分析", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TargetField("路过的人", target) { target = it }
    OcrNameChips(ocrNames) { target = it }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WITNESS_AREAS.forEach { area ->
            OutlinedButton(onClick = {
                val t = target.trim()
                onRecord("路人", if (t.isEmpty()) area else "$t · $area")
                target = ""
            }) { Text(area, fontSize = 12.sp) }
        }
    }
}

/** 灵魂出窍：麦克风录音 → 声纹特征 → 聚类归档，可录长一点，手动停止 */
