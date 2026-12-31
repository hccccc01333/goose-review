package com.gooseassist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.*
import com.gooseassist.game.goose.GooseTools
import com.gooseassist.harness.runtime.*
import com.gooseassist.harness.session.*
import com.gooseassist.harness.trace.FileAgentTraceSink
import kotlinx.coroutines.*
import java.io.File

/** The same local tool contract powers the workspace and the conversation. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun LocalQueryPanel(queries: List<LocalGameQuery>, liveOnly: Boolean = false, autoQuery: LocalGameQuery? = null,
                    providerOverride: AgentSessionProvider? = null) {
    val context = LocalContext.current
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val gameId by ServiceLocator.gameRepository.currentGameId.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val guard = remember { PanelResultGuard() }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf<AgentAnswer?>(null) }
    var source by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val resultLocation = remember { BringIntoViewRequester() }
    fun lease(): PanelResultScope {
        val current = AssistRuntime.timer.value
        return PanelResultScope(ServiceLocator.gameRepository.currentGameId.value, current.phase, current.meetingCount, current.serviceRunning)
    }
    LaunchedEffect(gameId, timer.phase, timer.meetingCount, timer.serviceRunning) {
        if (guard.invalidateIfChanged(lease())) {
            job?.cancel(); busy = null; answer = null; source = ""; error = "阶段已变化，请重新查询。"
        }
    }
    fun run(query: LocalGameQuery) {
        if (busy != null) { guard.clear(); job?.cancel(); busy = null }
        val request = guard.begin(lease())
        busy = query.title; answer = null; error = null
        job = scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val snapshot = SessionSnapshot.capture(providerOverride ?: GooseAgentSessionProvider())
                    val session = snapshot.context()
                    if (liveOnly || request.scope.serviceRunning) require(session.source == "live" && session.gameId == request.scope.gameId) {
                        "当前对局尚未同步，未使用旧存档。"
                    }
                    require(guard.isCurrent(request, lease())) { "阶段已变化，请重新查询。" }
                    val result = LocalGameQueryRunner.run(query, session, GooseTools.create(snapshot),
                        FileAgentTraceSink(File(context.filesDir, "agent_traces")))
                    Triple(session, result, query.roundFor(session))
                }
                if (guard.isCurrent(request, lease())) {
                    val (session, result, queriedRound) = outcome
                    val roundLabel = queriedRound?.let { "第${it}轮" } ?: "轮次未确认"
                    source = if (session.source == "archive") "存档 #${session.gameId} · $roundLabel" else "本局 · $roundLabel"
                    answer = result
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { if (guard.isCurrent(request, lease())) error = failure.message ?: "查询暂不可用，请重试。" }
            finally { if (guard.isCurrent(request, lease())) busy = null }
        }
    }
    LaunchedEffect(autoQuery) { autoQuery?.let { run(it) } }
    LaunchedEffect(answer) { if (answer != null) resultLocation.bringIntoView() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("直接查记录", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
            Spacer(Modifier.weight(1f))
            Text("本机整理，无需 AI 接口", fontSize = 12.sp, color = Apple.Secondary)
        }
        if (queries.isEmpty()) {
            AppleCard {
                Text("进入对局后，这里会出现适合当前阶段的查询。", fontSize = 13.sp, color = Apple.Secondary)
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                queries.forEach { query -> ApplePillButton(query.title, enabled = busy == null) { run(query) } }
            }
        }
        busy?.let { title ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Apple.Blue)
                Text("正在$title…", fontSize = 13.sp, color = Apple.Secondary, modifier = Modifier.weight(1f))
                ApplePillButton("停止查询", onClick = { guard.clear(); job?.cancel(); busy = null; error = "查询已停止。" })
            }
        }
        answer?.let { result ->
            var expanded by remember(result) { mutableStateOf(false) }
            AppleCard(modifier = Modifier.bringIntoViewRequester(resultLocation)) {
                Text(source, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Apple.Blue)
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Text(
                        result.text,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        color = Apple.Label,
                        maxLines = if (expanded) Int.MAX_VALUE else 8,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ApplePillButton(if (expanded) "折叠明细" else "展开完整结果") { expanded = !expanded }
                    ApplePillButton("收起结果") { answer = null; guard.clear() }
                }
            }
        }
        error?.let { Text(it, fontSize = 13.sp, color = Apple.Secondary) }
    }
}
