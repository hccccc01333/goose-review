package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.gooseassist.data.llm.LlmSettings
import com.gooseassist.game.goose.GooseTools
import com.gooseassist.harness.runtime.AgentAnswer
import com.gooseassist.harness.runtime.AgentRuntime
import com.gooseassist.harness.runtime.OpenAiToolCallingModel
import com.gooseassist.harness.session.AgentSessionContext
import com.gooseassist.harness.session.GooseAgentSessionProvider
import com.gooseassist.harness.trace.FileAgentTraceSink
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import com.gooseassist.assist.PanelResultGuard
import com.gooseassist.assist.PanelResultScope
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.game.goose.GooseInteractions
import com.gooseassist.harness.session.SessionSnapshot
import com.gooseassist.harness.runtime.AgentStage
import com.gooseassist.harness.runtime.ToolCallingModel
import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.detect.Phase
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AgentChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val answer: AgentAnswer? = null,
)

/**
 * AI 搭档：只回答本局记录相关的问题。
 * 一次只跑一个任务；回答必须带工具证据，查不到时明确说记录不足。
 */
@Composable
fun AgentScreen(onBack: () -> Unit, onOpenAiSettings: () -> Unit,
                providerOverride: AgentSessionProvider? = null, modelOverride: ToolCallingModel? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val llmConfig by LlmSettings.config.collectAsStateWithLifecycle()
    val timer by AssistRuntime.timer.collectAsStateWithLifecycle()
    val events by AssistRuntime.events.collectAsStateWithLifecycle()
    val llmReady = modelOverride != null || (llmConfig.enabled && llmConfig.apiKey.isNotBlank() && llmConfig.endpoint.isNotBlank())

    val provider = remember(providerOverride) { providerOverride ?: GooseAgentSessionProvider() }
    var session by remember { mutableStateOf<AgentSessionContext?>(null) }
    var messages by remember { mutableStateOf<List<AgentChatMessage>>(emptyList()) }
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
        messages = messages + AgentChatMessage(System.nanoTime(), fromUser = true, text = question)
        input = ""; error = null; notice = null; busy = true; progress = "正在读取对局上下文…"
        requestJob = scope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { SessionSnapshot.capture(provider) }
                val bound = snapshot.context()
                if (request.scope.serviceRunning) require(bound.source == "live" && bound.gameId == request.scope.gameId) { "当前对局尚未同步，未使用旧存档。" }
                if (!guard.isCurrent(request, lease())) return@launch
                session = bound
                val runtime = withContext(Dispatchers.IO) { AgentRuntime(
                    model = modelOverride ?: OpenAiToolCallingModel { LlmSettings.config.value }, tools = GooseTools.create(snapshot),
                    trace = FileAgentTraceSink(File(context.filesDir, "agent_traces"))) }
                val answer = runtime.ask(question, bound,
                    onProgress = { value -> if (guard.isCurrent(request, lease())) progress =
                        if (value.stage == AgentStage.TOOL) "正在查询${GooseInteractions.toolLabel(value.tool.orEmpty())}…"
                        else if (value.step == 1) "正在理解问题…" else "正在核对工具结果…" },
                    isCurrent = { guard.isCurrent(request, lease()) })
                if (guard.isCurrent(request, lease())) messages = messages + AgentChatMessage(System.nanoTime(), false, answer.text, answer)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { if (guard.isCurrent(request, lease())) error = failure.message ?: "请求失败，请重试。" }
            finally { if (guard.isCurrent(request, lease())) busy = false }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Apple.Background)) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SessionCard(session, llmReady, llmConfig.agentModel, onOpenAiSettings) }
            item {
                LocalQueryPanel(
                    GooseInteractions.queries(if (!timer.serviceRunning) Phase.ENDED else timer.phase, session?.roleId),
                    providerOverride = providerOverride,
                )
            }
            if (!llmReady) {
                item { SetupCard(onOpenAiSettings) }
            } else if (messages.isEmpty() && !busy) {
                item { ExamplesCard { send(it) } }
            }
            items(messages, key = { it.id }) { message ->
                if (message.fromUser) {
                    UserBubble(message.text)
                } else {
                    AnswerCard(
                        message.answer ?: AgentAnswer(
                            text = message.text,
                            grounded = false,
                            refused = false,
                            evidence = emptyList(),
                            steps = 0,
                            latencyMs = 0,
                            traceId = "",
                            model = llmConfig.agentModel,
                        ),
                    )
                }
            }
            error?.let { message ->
                item {
                    AppleCard {
                        Text("请求失败", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB3261E))
                        Spacer(Modifier.height(4.dp))
                        Text(message, fontSize = 13.sp, color = Color(0xFFB3261E), lineHeight = 19.sp)
                    }
                }
            }
            item {
                Text(
                    "AI 只接收问题与结构化记录，不发送画面或音频。每次查询均保留本地执行记录。",
                    fontSize = 12.sp,
                    color = Apple.Secondary,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        Column(Modifier.fillMaxWidth().background(Apple.Background)) {
            notice?.let { message ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp), tint = Apple.Blue)
                    Text(message, fontSize = 13.sp, color = Apple.Secondary)
                }
            }
            if (busy) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Apple.Blue)
                    Text(progress, fontSize = 13.sp, color = Apple.Secondary)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().imePadding().padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Apple.Card,
                    shadowElevation = 2.dp,
                    border = BorderStroke(0.5.dp, Apple.Border),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp)) {
                        if (input.isEmpty()) {
                            Text("问这局的记录…", fontSize = 15.sp, color = Apple.Tertiary)
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = { if (it.length <= 500) input = it },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            maxLines = 3,
                            textStyle = TextStyle(color = Apple.Label, fontSize = 15.sp),
                            cursorBrush = SolidColor(Apple.Blue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send(input) }),
                        )
                    }
                }
                val canSend = busy || (input.isNotBlank() && llmReady)
                Surface(
                    onClick = {
                        if (busy) {
                            guard.clear()
                            requestJob?.cancel()
                            busy = false
                            error = null
                            notice = "查询已停止。"
                        } else send(input)
                    },
                    enabled = canSend,
                    shape = RoundedCornerShape(22.dp),
                    color = if (busy) Apple.Fill else if (canSend) Apple.Blue else Apple.Fill,
                    contentColor = if (busy) Apple.Label else if (canSend) Color.White else Apple.Tertiary,
                    modifier = Modifier.heightIn(min = 46.dp),
                ) {
                    Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(if (busy) "停止" else "发送", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCard(
    session: AgentSessionContext?,
    llmReady: Boolean,
    model: String,
    onOpenAiSettings: () -> Unit,
) {
    AppleCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("本局记录", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Apple.Secondary)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    session == null -> "读取中…"
                    session.eventCount == 0 && session.routePointCount == 0 -> "还没有记录"
                    else -> "第 ${session.latestRound ?: "-"} 回合"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Apple.Label,
            )
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AgentChip(
                if (session?.source == "archive") "存档 #${session.gameId}" else if (session?.gameId != null) "当前对局" else "尚无对局",
            )
            AgentChip("事件 ${session?.eventCount ?: 0}")
            if ((session?.routePointCount ?: 0) > 0) AgentChip("已记录路线", Apple.Teal)
        }
        Spacer(Modifier.height(8.dp))
        Text(if (llmReady) "模型 $model" else "AI 未启用", fontSize = 12.sp, color = Apple.Secondary)
        if (session != null && session.eventCount == 0 && session.routePointCount == 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                "开启辅助并进入对局，积累记录后即可查询；赛后也可以回看已保存的内容。",
                fontSize = 12.sp,
                color = Apple.Secondary,
                lineHeight = 17.sp,
            )
        }
        if (!llmReady) {
            Spacer(Modifier.height(10.dp))
            ApplePillButton("配置 AI 接口", onClick = onOpenAiSettings)
        }
    }
}

@Composable
private fun AgentChip(text: String, tint: Color = Apple.Blue) {
    Surface(shape = RoundedCornerShape(50.dp), color = tint.copy(alpha = .12f), contentColor = tint) {
        Text(
            text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun SetupCard(onOpenAiSettings: () -> Unit) {
    AppleCard {
        Text("AI 搭档还没有启用", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Apple.Label)
        Spacer(Modifier.height(4.dp))
        Text(
            "连接 AI 服务后，可以直接问这局发生了什么。不开启也能回看路线和记录。",
            fontSize = 13.sp,
            color = Apple.Secondary,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        ApplePillButton("打开 AI 设置", onClick = onOpenAiSettings)
    }
}

@Composable
private fun ExamplesCard(onPick: (String) -> Unit) {
    val questions = listOf(
        "这轮我经过了哪些地方？",
        "我在电机室待了多久？",
        "这一轮遇到过谁？",
        "开会前我见过谁？按时间排一下。",
        "这轮谁的发言和查验结果对不上？",
        "我的角色还能补充哪些技能信息？",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppleSectionHeader("可以这样问")
        AppleCard(padding = PaddingValues(0.dp)) {
            questions.forEachIndexed { index, question ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onPick(question) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(question, fontSize = 14.sp, color = Apple.Label, modifier = Modifier.weight(1f))
                    GlyphIcon(LineGlyph.ARROW, tint = Apple.Tertiary, modifier = Modifier.size(14.dp))
                }
                if (index < questions.lastIndex) {
                    androidx.compose.material3.HorizontalDivider(color = Apple.Separator, thickness = 0.5.dp)
                }
            }
        }
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Text(
            text,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = Color.White,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Apple.Blue)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun AnswerCard(answer: AgentAnswer) {
    AppleCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppleRoleBadge("detective", 28.dp)
            Text("AI 搭档", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Apple.Secondary)
        }
        Spacer(Modifier.height(8.dp))
        Text(answer.text, fontSize = 14.sp, lineHeight = 21.sp, color = Apple.Label)
        if (!answer.grounded && !answer.refused && answer.error == null) {
            Spacer(Modifier.height(6.dp))
            Text("本局记录不足，暂时无法确认。", fontSize = 12.sp, color = Color(0xFFB3261E))
        }
        if (answer.refused) {
            Spacer(Modifier.height(6.dp))
            Text("换个问法试试，比如“这一轮遇到过谁？”", fontSize = 12.sp, color = Color(0xFFB26A00))
        }
    }
}
