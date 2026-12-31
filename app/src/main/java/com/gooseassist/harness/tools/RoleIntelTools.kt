package com.gooseassist.harness.tools

import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt
import org.json.JSONArray
import org.json.JSONObject

/** Each tool reads the same durable records used by the role notebook and archive UI. */
class QueryRoleIntelTool(private val session: AgentSessionProvider) : GameTool {
    override val spec = roleToolSpec("query_role_intel", "查询技能情报与扫描快照：查验、验尸、人数、破坏范围、追踪、特殊感知、行动和进度。保留来源、轮次、证据与规则版本；不把匿名点识别成玩家。")
    override suspend fun execute(arguments: JSONObject): ToolResult {
        val context = session.context()
        val round = selectedRound(arguments, context.latestRound)
        val target = arguments.optInt("player", 0).takeIf { it in 1..15 }
        val kind = arguments.optString("kind").takeIf { it.isNotBlank() }
        val rawEvents = session.events(null)
        val ledger = session.reviewCorrections()
        val corrections = CorrectionIndex.build(ledger, rawEvents)
        val suppressed = corrections.suppressedEventIds
        val allEvents = rawEvents.filter { it.id !in suppressed }
        val role = arguments.optString("roleId").takeIf { it.isNotBlank() }
        val rows = RoleIntelAnalysis.entries(rawEvents).filter {
            (round == null || it.event.round == round) && (target == null || it.intel.target == target || it.intel.localScan?.points?.any {p->p.number==target}==true) &&
                (kind == null || it.intel.kind.name == kind) && (role == null || it.intel.roleId == role)
        }
        val before = arguments.optString("beforeEventId").takeIf { it.isNotBlank() }
        val end = if (before == null) rows.size else rows.indexOfFirst { it.event.id == before }
        if (end < 0) return ToolResult(spec.name, false, "分页起点不在当前筛选结果中，请保持筛选条件或重新查询第一页",
            JSONObject().put("tool",spec.name).put("error","invalid_record_cursor").toString(),error="invalid_record_cursor")
        val limit = arguments.optInt("limit",100).coerceIn(1,100)
        val shown = rows.subList((end-limit).coerceAtLeast(0),end)
        val hasEarlier = end > shown.size
        val stateRole = role ?: context.roleId ?: rows.map { it.intel.roleId }.filter { it != "self" }.distinct().singleOrNull()
        val stateRound = round ?: context.latestRound
        val state = if (target == null && stateRole != null && stateRound != null && kind in setOf(null, "ACTION", "PROGRESS")) SkillStateReducer.build(stateRole, stateRound, allEvents) else null
        val rounds = round?.let {listOf(it)} ?: allEvents.map {it.round}.filter {it>0}.distinct().sorted()
        val rowIds = rows.map {it.event.id}.toSet()
        val hasIntelFilter = role != null || kind != null
        val allLinks = rounds.flatMap {r ->
            (RoleEvidenceLinks.findings(allEvents,r) + RoleIntelAnalysis.findings(allEvents.filter {it.round==r},emptyMap()))
                .filter {(target==null || target in it.players) && (!hasIntelFilter || it.evidenceIds.any {id->id in rowIds})}
                .map {r to it}
        }
        val links = allLinks.takeLast(100)
        val allWindows = rounds.flatMap {RoleEvidenceLinks.deaths(allEvents,it)}.filter {w ->
            (target==null || w.player==target) && (!hasIntelFilter || w.evidenceIds.any {it in rowIds})
        }
        val windows = allWindows.takeLast(100)
        val metricCount = state?.metrics?.size ?: 0
        val effectCount = state?.effects?.size ?: 0
        val specialty = RoleSpecialtyTimeline.build(allEvents, stateRole)
        val suppressedRows = rows.count { corrections.forEvent(it.event.id)?.suppressed == true }
        val payload = JSONObject().put("round", round).put("recordCount", rows.size)
            .put("reviewRevision", context.reviewRevision ?: ledger.revision)
            .put("suppressedRecordCount", suppressedRows).put("suppressedEvidenceCount", suppressed.size)
            .put("analyzedRounds",JSONArray(rounds)).put("skillStateRound",state?.round ?: JSONObject.NULL)
            .put("returnedRecordCount",shown.size).put("nextBeforeEventId",if(hasEarlier)shown.first().event.id else JSONObject.NULL)
            .put("skillState", state?.json() ?: JSONObject.NULL).put("metricCount", metricCount).put("effectCount", effectCount)
            .put("specialty", specialty.json())
            .put("evidenceLinkCount", allLinks.size).put("deathWindowCount", allWindows.size)
            .put("returnedEvidenceLinkCount",links.size).put("returnedDeathWindowCount",windows.size)
            .put("analysisTruncated",allLinks.size>links.size || allWindows.size>windows.size)
            .put("evidenceLinks", JSONArray().apply { links.forEach { (r,f) ->
                put(JSONObject().put("round",r).put("title",f.title).put("detail",f.detail).put("players",JSONArray(f.players.sorted()))
                    .put("evidenceIds",JSONArray(f.evidenceIds)).put("source","INFERRED").put("disputed",f.disputed))
            } })
            .put("deathWindows", JSONArray().apply { windows.forEach {put(it.json())} })
            .put("records", JSONArray().apply { shown.forEach { e ->
                // Evidence stays local; only structured text is sent to the configured model.
                val review = corrections.forEvent(e.event.id)?.json()
                put(e.intel.json().apply { remove("image") }.put("eventId", e.event.id)
                    .put("round", e.event.round).put("offsetMs", e.event.offsetMs)
                    .put("review", review ?: JSONObject.NULL))
            } }).put("truncated",hasEarlier)
            .put("limits", "画面识别也可能有误；补记/语音是玩家陈述。匿名点减少不等于死亡，红刀不等于鸭子。未确认版本不得套用精确CD和特殊规则。记录按nextBeforeEventId向前分页；关联分析独立于记录分页，超过100条时按具体轮次查询。skillState是所示轮次的状态，不随记录分页回退。人工标误报的原记录仍显示在records中，但已从关联分析、死亡窗口和技能状态中排除；修正值只作为事后PLAYER_CLAIM附注。")
        val facts = shown.takeLast(25).map {
            val disputed = corrections.forEvent(it.event.id)?.suppressed == true
            Fact("第${it.event.round}轮 ${TimeFmt.mmss(it.event.offsetMs)} ${it.intel.target?.let {n->"${n}号 "}.orEmpty()}${it.intel.result}" +
                if (disputed) "（原记录已标误报）" else "",
                if (disputed) FactSource.PLAYER_CLAIM else when (it.intel.origin) { IntelOrigin.SCREEN -> FactSource.OBSERVED; IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED -> FactSource.INFERRED; else -> FactSource.PLAYER_CLAIM })
        } + state?.metrics.orEmpty().map { Fact("第${it.event.round}轮 ${it.metric.label}读数${it.metric.value}（${if(it.currentRound)"本轮观测值" else "历史读数，当前未知"}）",
            if(it.origin==IntelOrigin.SCREEN)FactSource.OBSERVED else FactSource.PLAYER_CLAIM) } + links.map {(r,f)-> Fact("第${r}轮 ${f.detail}", FactSource.INFERRED) }
        return intelResult(spec.name, "${rows.size} 条技能情报（本页${shown.size}条），$metricCount 个读数，${allLinks.size} 条关联", payload,
            rows.isEmpty() && metricCount == 0 && effectCount == 0 && allLinks.isEmpty() && allWindows.isEmpty(), facts)
    }
}

class QueryPlayerClaimsTool(private val session: AgentSessionProvider, private val roles: Map<String, String>) : GameTool {
    override val spec = roleToolSpec("query_player_claims", "查询语音中的明确角色、位置、未出刀声明与技能证据的待核对点。保留原话和事件ID；声纹或矛盾不等于说谎定论。")
    override suspend fun execute(arguments: JSONObject): ToolResult {
        val round = selectedRound(arguments, session.context().latestRound)
        // Keep history for role changes; filter returned claims/findings to requested round/player.
        val events = session.events(null).filter {round==null || it.round<=round}
        val player = arguments.optInt("player", 0).takeIf { it in 1..15 }
        val claims = RoleIntelAnalysis.claims(events, roles).filter { (round == null || it.event.round == round) && (player == null || it.player == player) }
        val ids = claims.map { it.event.id }.toSet()
        val findings = RoleIntelAnalysis.findings(events, roles).filter { f -> f.evidenceIds.any { it in ids } }
        val payload = JSONObject().put("claimCount", claims.size).put("findingCount", findings.size)
            .put("claims", JSONArray().apply { claims.takeLast(100).forEach { c -> put(JSONObject().put("player", c.player)
                .put("kind", c.kind.name).put("value", roles[c.value] ?: c.value).put("text", c.text)
                .put("target", c.target).put("scope", c.scope.name)
                .put("round", c.event.round).put("offsetMs", c.event.offsetMs).put("eventId", c.event.id).put("source", "PLAYER_CLAIM")) } })
            .put("findings", JSONArray().apply { findings.forEach { put(JSONObject().put("title", it.title).put("detail", it.detail).put("evidenceIds", JSONArray(it.evidenceIds))) } })
            .put("limits", "只提取已确定发言号码的第一人称明确陈述；未识别说话人不强行归号，位置陈述没有时间范围时不与瞬时目击硬判冲突。")
        return intelResult(spec.name, "${claims.size} 条声明，${findings.size} 条待核对", payload, claims.isEmpty(),
            claims.takeLast(20).map { Fact("${it.player}号：${it.text}", FactSource.PLAYER_CLAIM) })
    }
}

class QuerySkillOpportunitiesTool(private val session: AgentSessionProvider) : GameTool {
    override val spec = roleToolSpec("query_skill_opportunities", "结合当前角色、尸体、相遇和已有技能记录，找出可补充的技能情报。建议不代表技能已就绪，不自动操作游戏。")
    override suspend fun execute(arguments: JSONObject): ToolResult {
        val context = session.context()
        val round = selectedRound(arguments, context.latestRound) ?: context.latestRound ?: 0
        val role = arguments.optString("roleId").takeIf { it.isNotBlank() } ?: context.roleId
        val opportunities = RoleIntelAnalysis.opportunities(role, round, session.events(null))
        val payload = JSONObject().put("roleId", role).put("round", round).put("opportunityCount", opportunities.size)
            .put("opportunities", JSONArray().apply { opportunities.forEach { put(JSONObject().put("title", it.title).put("reason", it.reason).put("evidenceIds", JSONArray(it.evidenceIds))) } })
            .put("limits", "先核对游戏显示的技能状态/次数与当前模式。这里只提示可获取的信息，不证明CD就绪、目标身份或行动安全。")
        return intelResult(spec.name, "${opportunities.size} 条技能情报建议", payload, opportunities.isEmpty(),
            opportunities.map { Fact("${it.title}：${it.reason}", FactSource.INFERRED) })
    }
}

data class RoleKnowledge(val id: String, val name: String, val faction: String, val attrs: Map<String, String>)
class QueryRoleKnowledgeTool(private val knowledge: List<RoleKnowledge>) : GameTool {
    override val spec = roleToolSpec("query_role_knowledge", "查本地手游角色机制库，覆盖三个阵营。资料未与当前客户端核验的数值和特殊判定需要复核，不能充当本局已发生事实。")
    override suspend fun execute(arguments: JSONObject): ToolResult {
        val id = arguments.optString("roleId")
        val rows = knowledge.filter { it.id == id || it.name == id }
        val payload = JSONObject().put("roleCount", rows.size).put("roles", JSONArray().apply { rows.forEach { r ->
            put(JSONObject().put("id", r.id).put("name", r.name).put("faction", r.faction).put("attrs", JSONObject(r.attrs)))
        } }).put("verification", "本地资料，版本/模式适用性需核对当前游戏说明；不是本局观测。")
        return intelResult(spec.name, if (rows.isEmpty()) "请提供有效角色ID或角色名称" else "查询角色 ${rows.first().name}", payload, rows.isEmpty(),
            rows.map { Fact("${it.name}：${it.attrs.entries.joinToString { a -> "${a.key}=${a.value}" }}", FactSource.RULE) })
    }
}

private fun selectedRound(args: JSONObject, latestRound: Int?): Int? =
    if (args.optBoolean("allRounds")) null else args.optInt("round", 0).takeIf { it > 0 } ?: latestRound

private fun roleToolSpec(name: String, description: String): ToolSpec {
    val available = JSONObject()
        .put("round", JSONObject().put("type", "integer").put("minimum", 1))
        .put("allRounds", JSONObject().put("type", "boolean").put("description", "查询所有轮次；默认最近一轮"))
        .put("limit",JSONObject().put("type","integer").put("minimum",1).put("maximum",100).put("description","技能记录每页条数，默认100；仅query_role_intel使用"))
        .put("beforeEventId",JSONObject().put("type","string").put("description","仅query_role_intel使用：保持相同筛选条件，传入上一页nextBeforeEventId读取更早记录"))
        .put("player", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 15))
        .put("roleId", JSONObject().put("type", "string").put("description","角色ID；角色知识查询也接受中文角色名称"))
        .put("kind", JSONObject().put("type", "string").put("enum", JSONArray(IntelKind.entries.map { it.name })))
    val names = when(name) {
        "query_role_intel" -> listOf("round","allRounds","player","roleId","kind","limit","beforeEventId")
        "query_player_claims" -> listOf("round","allRounds","player")
        "query_skill_opportunities" -> listOf("round","roleId")
        "query_role_knowledge" -> listOf("roleId")
        else -> emptyList()
    }
    val properties=JSONObject().apply {names.forEach {put(it,available.get(it))}}
    return ToolSpec(name,description,JSONObject().put("type","object").put("properties",properties)
        .put("required",JSONArray(if(name=="query_role_knowledge")listOf("roleId") else emptyList<String>())))
}

private fun intelResult(name: String, summary: String, json: JSONObject, empty: Boolean, facts: List<Fact>) =
    ToolResult(name, true, summary, json.put("tool", name).put("empty", empty).toString(), facts, empty)
