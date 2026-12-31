@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.PanelResultGuard
import com.gooseassist.assist.PanelResultScope
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.llm.LlmSettings
import com.gooseassist.detect.Phase
import com.gooseassist.game.goose.GooseInteractions
import com.gooseassist.game.goose.GooseTools
import com.gooseassist.harness.runtime.AgentAnswer
import com.gooseassist.harness.runtime.AgentRuntime
import com.gooseassist.harness.runtime.AgentStage
import com.gooseassist.harness.runtime.OpenAiToolCallingModel
import com.gooseassist.harness.runtime.ToolCallingModel
import com.gooseassist.harness.session.AgentSessionContext
import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.harness.session.GooseAgentSessionProvider
import com.gooseassist.harness.session.SessionSnapshot
import com.gooseassist.harness.trace.FileAgentTraceSink
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SunnyAgentMessage(val id: Long, val fromUser: Boolean, val text: String, val answer: AgentAnswer? = null)

@Composable
internal fun SunnyAgentScreen(
    onBack: () -> Unit,
    onOpenAiSettings: () -> Unit,
    providerOverride: AgentSessionProvider? = null,
    modelOverride: ToolCallingModel? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val llmConfig by LlmSettings.config.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val llmReady = modelOverride != null || (llmConfig.enabled && llmConfig.apiKey.isNotBlank() && llmConfig.endpoint.isNotBlank())
    val provider = remember(providerOverride) { providerOverride ?: GooseAgentSessionProvider() }
    var session by remember { mutableStateOf<AgentSessionContext?>(null) }
    var messages by remember { mutableStateOf<List<SunnyAgentMessage>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val gameId by ServiceLocator.gameRepository.currentGameId.collectAsStateWithLifecycle()
    val guard = remember { PanelResultGuard() }
    var requestJob by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf("正在准备查询…") }

    fun lease(): PanelResultScope {
        val current = AssistRuntime.timer.value
        return PanelResultScope(ServiceLocator.gameRepository.currentGameId.value, current.phase, current.meetingCount, current.serviceRunning)
    }
    LaunchedEffect(gameId, timer.phase, timer.meetingCount, timer.serviceRunning) {
        if (guard.invalidateIfChanged(lease())) {
            requestJob?.cancel(); busy = false; messages = emptyList(); error = null; notice = "对局或阶段已变化，旧查询已清除。"
        }
        session = withContext(Dispatchers.IO) { runCatching { provider.context() }.getOrNull() }
    }

    fun send(raw: String) {
        val question = raw.trim()
        if (question.isBlank() || busy) return
        if (!llmReady) { error = "请先配置并启用 AI 接口，或使用上方的本地查询。"; return }
        val request = guard.begin(lease())
        messages = messages + SunnyAgentMessage(System.nanoTime(), fromUser = true, text = question)
        input = ""; error = null; notice = null; busy = true; progress = "正在读取对局上下文…"
        requestJob = scope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { SessionSnapshot.capture(provider) }
                val bound = snapshot.context()
                if (request.scope.serviceRunning) require(bound.source == "live" && bound.gameId == request.scope.gameId) { "当前对局尚未同步，未使用旧存档。" }
                if (!guard.isCurrent(request, lease())) return@launch
                session = bound
                val runtime = withContext(Dispatchers.IO) {
                    AgentRuntime(
                        model = modelOverride ?: OpenAiToolCallingModel { LlmSettings.config.value },
                        tools = GooseTools.create(snapshot),
                        trace = FileAgentTraceSink(File(context.filesDir, "agent_traces")),
                    )
                }
                val answer = runtime.ask(question, bound,
                    onProgress = { value -> if (guard.isCurrent(request, lease())) progress =
                        if (value.stage == AgentStage.TOOL) "正在查询${GooseInteractions.toolLabel(value.tool.orEmpty())}…"
                        else if (value.step == 1) "正在理解问题…" else "正在核对工具结果…" },
                    isCurrent = { guard.isCurrent(request, lease()) })
                if (guard.isCurrent(request, lease())) messages = messages + SunnyAgentMessage(System.nanoTime(), false, answer.text, answer)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { if (guard.isCurrent(request, lease())) error = failure.message ?: "请求失败，请重试。" }
            finally { if (guard.isCurrent(request, lease())) busy = false }
        }
    }

    SunnyBackdrop {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 760.dp
                Column(Modifier.widthIn(max = if (wide) 860.dp else 480.dp).fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = if (wide) 30.dp else 24.dp, vertical = if (wide) 14.dp else 8.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        item {
                            Column(Modifier.fillMaxWidth()) {
                                Text("CLUB AI · ASK THE FILE", fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp, fontFamily = Sunny.Grotesk, color = Sunny.Ink)
                                Text("AI 问答", fontSize = 42.sp, lineHeight = 46.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.4).sp, color = Sunny.Ink, modifier = Modifier.padding(top = 3.dp))
                                Text("只回答本局记录；查不到就直说记录不足。", fontSize = 9.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                        item { SunnyAgentSessionCard(session, llmReady, llmConfig.agentModel, onOpenAiSettings) }
                        item {
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))) {
                                LocalQueryPanel(
                                    GooseInteractions.queries(if (!timer.serviceRunning) Phase.ENDED else timer.phase, session?.roleId),
                                    providerOverride = providerOverride,
                                )
                            }
                        }
                        if (!llmReady) item { SunnyAgentSetupCard(onOpenAiSettings) }
                        else if (messages.isEmpty() && !busy) item { SunnyAgentExamples { send(it) } }
                        items(messages, key = { it.id }) { message ->
                            if (message.fromUser) SunnyUserBubble(message.text)
                            else SunnyAnswerCard(message.answer ?: AgentAnswer(
                                text = message.text, grounded = false, refused = false, evidence = emptyList(),
                                steps = 0, latencyMs = 0, traceId = "", model = llmConfig.agentModel,
                            ))
                        }
                        error?.let { message ->
                            item {
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
                                    Text("请求失败", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFB3261E))
                                    Text(message, fontSize = 9.5.sp, lineHeight = 14.sp, color = Color(0xFFB3261E), modifier = Modifier.padding(top = 3.dp))
                                }
                            }
                        }
                        item {
                            Text("AI 只接收问题与结构化记录，不发送画面或音频。每次查询均保留本地执行记录。", fontSize = 8.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                        }
                    }
                    Column(Modifier.fillMaxWidth()) {
                        notice?.let { message ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                Box(Modifier.size(6.dp).background(Sunny.Blue, CircleShape))
                                Text(message, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                            }
                        }
                        if (busy) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Sunny.Blue)
                                Text(progress, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted)
                            }
                        }
                        Row(Modifier.fillMaxWidth().imePadding().padding(horizontal = 24.dp, vertical = 9.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Box(Modifier.weight(1f).heightIn(min = 45.dp).clip(RoundedCornerShape(23.dp)).background(Sunny.Card).padding(horizontal = 13.dp, vertical = 11.dp)) {
                                if (input.isEmpty()) Text("问这局的记录…", fontSize = 12.sp, color = Color(0xFF98A2B6))
                                BasicTextField(
                                    value = input,
                                    onValueChange = { if (it.length <= 500) input = it },
                                    modifier = Modifier.fillMaxWidth(), enabled = !busy, maxLines = 3,
                                    textStyle = TextStyle(color = Sunny.Ink, fontSize = 12.sp), cursorBrush = SolidColor(Sunny.Blue),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { send(input) }),
                                )
                            }
                            val canSend = busy || (input.isNotBlank() && llmReady)
                            Surface(
                                onClick = {
                                    if (busy) {
                                        guard.clear(); requestJob?.cancel(); busy = false; error = null; notice = "查询已停止。"
                                    } else send(input)
                                },
                                enabled = canSend,
                                shape = RoundedCornerShape(23.dp),
                                color = if (busy) Sunny.Ink else if (canSend) Sunny.Blue else Sunny.Bg,
                                contentColor = if (busy) Color.White else if (canSend) Color.White else Sunny.Muted,
                                modifier = Modifier.heightIn(min = 45.dp),
                            ) {
                                Box(Modifier.padding(horizontal = 15.dp), contentAlignment = Alignment.Center) {
                                    Text(if (busy) "停止" else "发送", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SunnyAgentSessionCard(session: AgentSessionContext?, llmReady: Boolean, model: String, onOpenAiSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth().shadow(6.dp, RoundedCornerShape(24.dp), clip = false).clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("本局记录", fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    session == null -> "读取中…"
                    session.eventCount == 0 && session.routePointCount == 0 -> "还没有记录"
                    else -> "第 ${session.latestRound ?: "-"} 回合"
                },
                fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink,
            )
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            SunnyChip(if (session?.source == "archive") "存档 #${session.gameId}" else if (session?.gameId != null) "当前对局" else "还没有对局")
            SunnyChip("事件 ${session?.eventCount ?: 0}")
            if ((session?.routePointCount ?: 0) > 0) SunnyChip("已记录路线", Sunny.Mint)
        }
        Text(if (llmReady) "模型 $model" else "AI 待启用 · 可在设置里打开", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 7.dp))
        if (session != null && session.eventCount == 0 && session.routePointCount == 0) {
            Text("开启辅助并进入对局，积累记录后即可查询；赛后也可以回看已保存的内容。", fontSize = 8.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Sunny.Muted, modifier = Modifier.padding(top = 5.dp))
        }
        if (!llmReady) {
            Surface(onClick = onOpenAiSettings, shape = RoundedCornerShape(17.dp), color = Sunny.Ink, modifier = Modifier.padding(top = 9.dp)) {
                Text("配置 AI 接口", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }
    }
}

@Composable
private fun SunnyChip(text: String, bg: Color = Sunny.BlueSoft) {
    Text(text, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = if (bg == Sunny.Mint) Color(0xFF176B52) else Sunny.Blue, modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 4.dp))
}

@Composable
private fun SunnyAgentSetupCard(onOpenAiSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
        Text("AI 搭档还没有启用", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Ink)
        Text("连接 AI 服务后，可以直接问这局发生了什么。不开启也能回看路线和记录。", fontSize = 9.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Sunny.Muted, modifier = Modifier.padding(top = 4.dp))
        Surface(onClick = onOpenAiSettings, shape = RoundedCornerShape(17.dp), color = Sunny.BlueSoft, modifier = Modifier.padding(top = 8.dp)) {
            Text("打开 AI 设置", fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = Sunny.Blue, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
private fun SunnyAgentExamples(onPick: (String) -> Unit) {
    val questions = listOf("这轮我经过了哪些地方？", "我在电机室待了多久？", "这一轮遇到过谁？", "开会前我见过谁？按时间排一下。", "这轮谁的发言和查验结果对不上？", "我的角色还能补充哪些技能信息？")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card)) {
        Text("可以这样问", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .4.sp, fontFamily = Sunny.Grotesk, color = Sunny.Muted, modifier = Modifier.padding(start = 14.dp, top = 11.dp, bottom = 3.dp))
        questions.forEachIndexed { index, question ->
            Row(Modifier.fillMaxWidth().clickable { onPick(question) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(question, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.weight(1f))
                GlyphIcon(LineGlyph.ARROW, tint = Sunny.Muted, modifier = Modifier.size(11.dp))
            }
            if (index < questions.lastIndex) HorizontalDivider(color = Sunny.Line, thickness = .5.dp, modifier = Modifier.padding(horizontal = 14.dp))
        }
    }
}

@Composable
private fun SunnyUserBubble(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Text(text, fontSize = 10.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(18.dp)).background(Sunny.Blue).padding(horizontal = 13.dp, vertical = 9.dp))
    }
}

@Composable
private fun SunnyAnswerCard(answer: AgentAnswer) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Sunny.Card).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(26.dp).background(Sunny.BlueSoft, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                SunnyRoleImage("detective", Modifier.size(20.dp))
            }
            Text("AI 搭档", fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = Sunny.Grotesk, color = Sunny.Muted)
        }
        Text(answer.text, fontSize = 10.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Sunny.Ink, modifier = Modifier.padding(top = 7.dp))
        if (!answer.grounded && !answer.refused && answer.error == null) Text("本局记录不足，暂时不能下结论。", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB3261E), modifier = Modifier.padding(top = 5.dp))
        if (answer.refused) Text("换个问法试试，比如“这一轮遇到过谁？”", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB26A00), modifier = Modifier.padding(top = 5.dp))
    }
}
