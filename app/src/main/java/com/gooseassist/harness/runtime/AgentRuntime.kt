package com.gooseassist.harness.runtime

import com.gooseassist.data.llm.LlmToolCall
import com.gooseassist.data.llm.LlmToolTurn
import com.gooseassist.harness.session.AgentSessionContext
import com.gooseassist.harness.tools.ToolRegistry
import com.gooseassist.harness.tools.ToolResult
import com.gooseassist.harness.trace.AgentTraceSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * 单任务 Gaming Agent Runtime：
 * 用户问题 → 模型选择工具 → 本地执行 → 结果回传 → 最终回答。
 * 硬性约束：没有调用任何工具时拒答，避免把模型印象当成本局事实。
 */
class AgentRuntime(
    private val model: ToolCallingModel,
    private val tools: ToolRegistry,
    private val trace: AgentTraceSink,
    private val maxSteps: Int = 4,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val timeoutMs: Long = 90_000,
    private val maxToolCalls: Int = 12,
) {
    init { require(maxSteps > 0 && timeoutMs > 0 && maxToolCalls > 0) }

    suspend fun ask(question: String, context: AgentSessionContext,
                    onProgress: (AgentProgress) -> Unit = {},
                    isCurrent: suspend () -> Boolean = { true }): AgentAnswer {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException("对局或阶段已变化，已停止旧查询。")
        val startedAt = clock()
        val clean = question.trim().take(MAX_QUESTION_CHARS)
        val traceId = trace.start(clean, context, model.name)
        return try {
            withTimeout(timeoutMs) { askBounded(clean, context, onProgress, isCurrent, startedAt, traceId) }
        } catch (timeout: TimeoutCancellationException) {
            // A parent's timeout/cancellation still belongs to the caller.
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) throw CancellationException("对局或阶段已变化，已停止旧查询。")
            finish(traceId, AgentAnswer("查询超时，已停止。可以缩小到某一轮或某个号码后重试。", false, false,
                emptyList(), 0, clock() - startedAt, traceId, model.name, error = "timeout"))
        } catch (cancel: CancellationException) {
            trace.record(traceId, "cancelled", JSONObject().put("message", cancel.message.orEmpty().take(160)))
            throw cancel
        }
    }

    private suspend fun askBounded(clean: String, context: AgentSessionContext,
                    onProgress: (AgentProgress) -> Unit, isCurrent: suspend () -> Boolean,
                    startedAt: Long, traceId: String): AgentAnswer {
        suspend fun checkScope() {
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) throw CancellationException("对局或阶段已变化，已停止旧查询。")
        }
        checkScope()
        if (clean.isBlank()) {
            return finish(
                traceId,
                AgentAnswer(
                    text = "问题是空的。",
                    grounded = false,
                    refused = true,
                    evidence = emptyList(),
                    steps = 0,
                    latencyMs = clock() - startedAt,
                    traceId = traceId,
                    model = model.name,
                ),
            )
        }

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt(context)))
            .put(JSONObject().put("role", "user").put("content", clean))
        val evidence = mutableListOf<AgentEvidence>()
        var steps = 0

        while (steps < maxSteps) {
            checkScope()
            steps++
            onProgress(AgentProgress(AgentStage.MODEL, steps))
            val turn = try {
                model.complete(messages, tools.specsJson())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.take(160) ?: "未知错误"
                trace.record(
                    traceId,
                    "error",
                    JSONObject().put("step", steps).put("message", message),
                )
                return finish(
                    traceId,
                    AgentAnswer(
                        text = "模型调用失败：$message",
                        grounded = false,
                        refused = false,
                        evidence = evidence,
                        steps = steps,
                        latencyMs = clock() - startedAt,
                        traceId = traceId,
                        model = model.name,
                        error = message,
                    ),
                )
            }

            checkScope()
            trace.record(
                traceId,
                "llm",
                JSONObject()
                    .put("step", steps)
                    .put("toolCalls", JSONArray(turn.toolCalls.map { it.name }))
                    .put("contentChars", turn.content.length)
                    .put("finishReason", turn.finishReason ?: ""),
            )

            if (turn.toolCalls.isEmpty()) {
                if (evidence.isEmpty()) {
                    // 模型跳过了工具：本局事实一律不采信它的草稿。
                    trace.record(
                        traceId,
                        "refused_no_tool",
                        JSONObject().put("draft", turn.content.take(500)),
                    )
                    return finish(
                        traceId,
                        AgentAnswer(
                            text = "这次没有查询对局记录，所以我不会凭印象回答。可以问：这轮经过了哪些地方？",
                            grounded = false,
                            refused = true,
                            evidence = emptyList(),
                            steps = steps,
                            latencyMs = clock() - startedAt,
                            traceId = traceId,
                            model = model.name,
                        ),
                    )
                }
                val grounded = evidence.any { it.ok && !it.empty }
                var text = turn.content.ifBlank { "记录里没有足够的信息来回答这个问题。" }
                if (!grounded) {
                    text += "\n\n（本局没有查到可支持该结论的记录。）"
                }
                return finish(
                    traceId,
                    AgentAnswer(
                        text = text,
                        grounded = grounded,
                        refused = false,
                        evidence = evidence,
                        steps = steps,
                        latencyMs = clock() - startedAt,
                        traceId = traceId,
                        model = model.name,
                    ),
                )
            }

            if (turn.toolCalls.size > maxToolCalls - evidence.size ||
                turn.toolCalls.any { it.arguments.length > MAX_ARGUMENT_CHARS }) {
                return finish(traceId, AgentAnswer(
                    text = "本次工具调用超出执行预算，已停止。请缩小查询范围后重试。",
                    grounded = false, refused = true, evidence = evidence, steps = steps,
                    latencyMs = clock() - startedAt, traceId = traceId, model = model.name, error = "tool_budget_exceeded"))
            }
            messages.put(assistantMessage(turn))
            for (call in turn.toolCalls) {
                checkScope()
                onProgress(AgentProgress(AgentStage.TOOL, steps, call.name))
                val result = withContext(Dispatchers.Default) { executeTool(call) }
                checkScope()
                trace.record(
                    traceId,
                    "tool",
                    JSONObject()
                        .put("name", call.name)
                        .put("args", call.arguments)
                        .put("ok", result.ok)
                        .put("empty", result.empty)
                        .put("facts", result.facts.size)
                        .put("contentChars", result.contentJson.length)
                        .put("error", result.error ?: ""),
                )
                messages.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", call.id)
                        .put("content", result.contentJson),
                )
                evidence += AgentEvidence(
                    tool = result.toolName,
                    summary = result.summary,
                    factCount = result.facts.size,
                    empty = result.empty,
                    ok = result.ok,
                )
            }
        }

        return finish(
            traceId,
            AgentAnswer(
                text = "分析步骤超过上限，我已停止。可以把问题缩小到某一轮或某一类事件。",
                grounded = evidence.any { it.ok && !it.empty },
                refused = false,
                evidence = evidence,
                steps = steps,
                latencyMs = clock() - startedAt,
                traceId = traceId,
                model = model.name,
            ),
        )
    }

    private suspend fun executeTool(call: LlmToolCall): ToolResult {
        val arguments = try {
            JSONObject(call.arguments.ifBlank { "{}" })
        } catch (e: Exception) {
            return ToolResult(
                toolName = call.name,
                ok = false,
                summary = "工具参数不是合法 JSON",
                contentJson = JSONObject()
                    .put("error", "invalid arguments json")
                    .put("detail", e.message?.take(160).orEmpty())
                    .toString(),
                error = "invalid arguments",
            )
        }
        val tool = tools.get(call.name)
            ?: return ToolResult(
                toolName = call.name,
                ok = false,
                summary = "未知工具 ${call.name}",
                contentJson = JSONObject()
                    .put("error", "unknown tool")
                    .put("tool", call.name)
                    .put("available", JSONArray(tools.names()))
                    .toString(),
                error = "unknown tool",
            )
        return try {
            tool.execute(arguments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult(
                toolName = call.name,
                ok = false,
                summary = "工具执行失败",
                contentJson = JSONObject()
                    .put("error", "tool failed")
                    .put("detail", e.message?.take(160).orEmpty())
                    .toString(),
                error = e.message?.take(160),
            )
        }
    }

    private fun assistantMessage(turn: LlmToolTurn): JSONObject {
        val calls = JSONArray()
        turn.toolCalls.forEach { call ->
            calls.put(
                JSONObject()
                    .put("id", call.id)
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", call.name)
                            .put("arguments", call.arguments),
                    ),
            )
        }
        val content: Any = if (turn.content.isBlank()) JSONObject.NULL else turn.content
        return JSONObject()
            .put("role", "assistant")
            .put("content", content)
            .put("tool_calls", calls)
    }

    private fun finish(traceId: String, answer: AgentAnswer): AgentAnswer {
        trace.finish(traceId, answer)
        return answer
    }

    private fun systemPrompt(context: AgentSessionContext): String = buildString {
        appendLine("你是「鹅鸭游戏 AI」的玩家对局搭档，帮助玩家在行动、会议和赛后核对自己视角采集到的记录。")
        appendLine("根据本机记录回答玩家关于自己这一局的问题。")
        appendLine("当前上下文：")
        appendLine("- 对局：${context.gameId?.let { "#$it" } ?: "未开始"}")
        appendLine("- 阶段：${context.phase}${if (context.serviceRunning) "（正在记录）" else ""}")
        appendLine("- 已有回合：${if (context.rounds.isEmpty()) "无" else context.rounds.joinToString("、")}；最近回合：${context.latestRound ?: "无"}")
        appendLine("- 当前角色：${context.roleId ?: "未知"}")
        appendLine("- 我的状态：${context.selfLife.label()}${if (context.selfLife.isDead) "；实时查询已隔离出局后记录" else ""}")
        appendLine("- 记录量：事件 ${context.eventCount} 条，路线点 ${context.routePointCount} 个（来源：${context.source}）")
        appendLine("可用工具：")
        tools.specs.forEach { spec ->
            appendLine("- ${spec.name}：${spec.description}")
        }
        appendLine("硬性规则：")
        appendLine("玩家要‘帮我整理会议发言’时，默认是根据本人本轮路线、目击与技能证据准备自己将要说的话，优先query_meeting_brief；不是要求查已有转写。没有会议转写也能准备发言。只整理用户打算公开的经历，不主动披露自己的身份、出刀或其他私密行动；用户明确要求公开时才纳入。")
        appendLine("1. 涉及本局事实（路线、时间、事件、相遇、停留）时，必须先调用工具，不能凭印象回答。")
        appendLine("2. 只使用工具返回的记录，不得编造不存在的事件、玩家或地点。")
        appendLine("3. 工具返回 empty=true 或记录不足时，直接说“目前的记录不足以判断”，并说明缺少什么证据。")
        appendLine("4. 区分观察与推断；推断必须标注“推测”。")
        appendLine("5. 数量必须直接引用工具返回的计数字段（如 encounterCount）；工具没有计数时不要自行统计，用“多次”或列出具体条目。")
        appendLine("6. 时间用 mm:ss，区域用地图名称；先给结论，再给依据，回答不超过 120 字。")
        appendLine("7. 不推断其他玩家的真实身份，不提供绕过游戏规则或反作弊的建议。")
        appendLine("8. 技能情报用 query_role_intel，角色声明与核对用 query_player_claims，技能建议用 query_skill_opportunities，规则用 query_role_knowledge。")
        appendLine("9. 玩家补记、语音和角色声明是 PLAYER_CLAIM，不得改写为已确认身份；引用轮次和原始证据。红刀不是阵营证明，红点消失不是死亡证明。")
        appendLine("10. 规则未确认版本/模式时，精确CD、次数和特殊判定要提示核对。机会建议不证明技能就绪。")
        appendLine("11. 问整局技能记录时使用allRounds=true；问指定回合时传round。recordCount为筛选后总数，returnedRecordCount仅为当前页，不能把分页条数当整局总数。问题需要更早明细时保持筛选条件，用nextBeforeEventId继续；analysisTruncated=true时按具体轮次补查关联。")
        appendLine("12. 关联中的round是发生轮次；skillStateRound是状态重建轮次，历史读数不是当前值。回看较早回合时，不使用后续轮次的信息判断当时已经知道什么。")
        appendLine("13. 问某个号码的综合证据或最后目击，优先query_player_evidence。普通、特殊视野、视野未记录的旧目击分别见lastOrdinarySighting、lastSpecialSighting、lastUnclassifiedSighting；lastNumberedScan单列技能扫描且保留候选来源。疑似尸体不证明死亡，出刀地点不等于受害者位置。STATEMENT中的speaker是说话人，target是其声称查验的对象，不能颠倒。指定轮内时刻时传throughMs；last字段和countsByKind覆盖筛选范围，不随分页回退。")
        appendLine("14. 自己的技能CD用query_skill_cooldowns，按轮、角色和KILL/SABOTAGE/MEETING/ABILITY通道查。小数读数引用observedRemainingMs，observedSeconds是兼容的向上取整值；0.6秒不是读到0或真实1秒，数值转毫秒不是识别延迟。读数属于所示时刻，END_ESTIMATED是推算结束；ZERO_OBSERVED不证明存在可用目标或剩余次数，UNKNOWN不能说已就绪，不推断他人隐藏CD。mapOpenAtObservation是采样时地图检测标志，可能滞后；readingMethod只说明读取分支，不证明施放或时延。cycle是观察到的重启序号，不把遮挡漏过的周期或实际施放次数补出来。")
        appendLine("15. 工程师破坏/红圈用query_engineer_events，提示观察时间、红圈观察时间与未知的实际触发时间分开。范围来自独立地图配准或原图像素，未知地图/楼层不得补齐；未采到不等于没有红圈。最近提示关联可能漏过其他事件，圈内目击也不能确定破坏者。证据用事件ID回看。")
        appendLine("16. 探测员多次扫描用query_scan_comparison，先查evidenceCards与expansionCandidates；证据卡用contextAnchorMs关联附近CD，读数时刻observedOffsetMs和状态记录时刻recordedOffsetMs分别引用，TEMPORAL_CONTEXT_ONLY不能证明同一次施放；SAME_CAPTURE_TIMESTAMP_AND_SEQUENCE只证明截图采样来源一致，也不证明施放成功或全点显示。空CD不推断就绪。优先其展开后候选snapshotId，再选同一轮2—6个snapshotEventIds对比；早期帧可能尚未显示齐，展开过程仍在snapshots。候选不是所有目标已显示的证明，allTargetsVisible未知时不可宣称完整；训练的7个固定点不作为通用人数规则。可见扫描段不是技能次数，useId仅为玩家标记；匿名点对应多对多，不把最近候选说成同一人，不把点消失判死亡，不把两端点连成已走路线。明确号码标签单独核对原图，不反向给匿名帧补身份。")
        appendLine("19. query_route中的start/end、startMs/endMs只是采样起止，sampledSpanMs及roomSampleTotals不是确定停留或实际进出；单点跨度0不是停留0秒。actualDwellMs和longestDwell未知时必须说明无法确定。分段/时钟/无效点/参考变化不跨接，地道与定位缺口不归到前后房间。segmentCount、distinctRooms、longestSampleSpan与房间合计覆盖完整筛选范围；分页时保持round/throughMs，用nextSegmentOffset继续，不将本页数量当总数。")
        appendLine("18. 会议发言整理和本轮总览优先query_meeting_brief。路线是采样区间，分段缺口不连接、不把采样跨度说成确定停留；目击首末记录不证明连续同处，特殊视野与旧未记录视野分别引用。技能扫描可见段不当技能次数，尸体候选、推算CD和发言陈述保留来源；sections的total/truncated及counts不因各类限量缩小。throughMs是行动回看截止，已知后续会议记录按墙钟排除，会议转写的旧轮内时标不能倒灌为行动时刻。复制路线目击文本不含自己的角色声明；不替玩家自动公布身份或发送发言。")
        appendLine("19. tracker的bearing是按时间保存的箭头方位，双方移动时应保留各时刻不同本人起点的多条射线；ray端点是地图边界，不是目标位置。trackerGap表示来源未确认或缺口，不证明一定被遮挡、目标停下、技能结束或死亡；缺口内不得沿用旧方向、补画射线或连接目标路线。segment变化后独立解释；distanceKnown=false时不得补出距离、确切房间或真实路线。不同时刻移动目标的射线交点不能当静止目标定位。侦探的白色鹅头像查验标记仅按原图记录，未核对其语义前不得改写为红刀、白刀、没出刀或阵营确认。")
        appendLine("20. 用户询问被跟踪者怎么走时调用query_tracker_route，不自行把方位线求交。colourCheckedFor仅表示按已确认目标号码核对颜色，不能凭颜色猜编号。query_tracker_route输出的是静态步行格网、角度容差和速度上限假设下的INFERRED候选；后续目标目击可反向排除历史分支。缺口内可以计算可达范围，但不能补造观测、宣称示例为真实路线或把候选格数转成概率。NO_ORDINARY_PATH表示证据与模型不相容，需要复核识别/速度/门/特殊移动；不等于确定穿墙、瞬移或身份。")
        if(tools.get("query_review_corrections")!=null)appendLine("17. 工具若含reviewAssertions，原记录存在玩家人工纠错，须同时核对原识别摘要、sourceKey、修正内容和依据；用query_review_corrections查版本、撤销和争议。标误报的原记录不能继续作为正面证据，号码/位置修正不可悄悄当成画面已确认。人工复核为事后PLAYER_CLAIM，authoredAt不是来源事件时刻，不声称当时已经知道或系统已学会修正。reviewSuppressedEvidenceIds中的记录已从派生分析排除，原记录仍保留，不得重新当作正面证据。")
        appendLine("21. query_role_intel的specialty是通灵者/殡仪员时间轴：人数差只表示两次明确读数之间新增死亡，不能指认死者；验尸结果附近的尸体只按时间和区域给出待核对关联；candidate来源未核对原图前不得当作已确认观测。")
        appendLine("22. query_meeting_brief的meetingRecords是玩家录入/修订的PLAYER_RECORDED，优先于同轮自动读数；publicVoteObservations是公布画面明确读取的OBSERVED票数。按effectivePublicVoteCounts及每字段来源引用；原始自动读数保留供核对，不拿它覆盖人工修订。弃票数不是玩家号码，未读到的票数不等于0，自动票数不确认最终放逐。不推断谁投了谁，也不据此反推隐藏身份或存活。")
        appendLine("23. 地图、房间和坐标归属用query_map_knowledge。只有boundaryVerified=true的地图能按坐标返回房间；referenceOnlyRooms只是公开名称参考，不生成坐标房间。任务点、公共报警点、地图机关和楼层连接尚未接入，不得虚构。")
        appendLine("24. 上下文的“我的状态”为已出局时，live工具数据已截断在出局时刻；不得把出局后的观战、尸体、技能或发言记录当作当时存活玩家已知信息。赛后档案回看可以显示，但必须标注观战/事后来源。")
    }

    private companion object {
        const val MAX_QUESTION_CHARS = 500
        const val MAX_ARGUMENT_CHARS = 16_000
    }
}
