package com.gooseassist.harness.tools

import com.gooseassist.harness.events.GameEvent
import com.gooseassist.assist.RoundEvidenceWindow
import com.gooseassist.assist.MeetingMarkRecord
import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

/** Joins existing evidence by an explicit number, never by a colour or a loose text mention. */
class QueryPlayerEvidenceTool(
    private val session: AgentSessionProvider,
    private val roles: Map<String, String>,
) : GameTool {
    override val spec = ToolSpec(
        "query_player_evidence",
        "按号码合查普通目击、技能结果、号码扫描候选、尸体、本人出刀及已归属发言。区分说话人和技能目标；保留来源、原话及本地截图事件引用，不将扫描冒充普通目击或补画玩家路线。",
        JSONObject().put("type", "object").put("additionalProperties", false)
            .put("properties", JSONObject()
                .put("player", integer(1, 15).put("description", "要查询的玩家号码"))
                .put("round", integer(1).put("description", "默认最近一轮；与allRounds=true互斥"))
                .put("allRounds", JSONObject().put("type", "boolean").put("description", "整局查询，默认false"))
                .put("throughMs", integer(0).put("description", "单轮回看截止时间，毫秒；不能与allRounds=true同用"))
                .put("limit", integer(1, 100).put("description", "每页最多记录数，默认50；最新一页按发生顺序返回"))
                .put("beforeEventId", JSONObject().put("type", "string").put("description", "保持其他筛选不变，传入nextBeforeEventId向前翻页")))
            .put("required", JSONArray(listOf("player"))),
    )

    override suspend fun execute(arguments: JSONObject): ToolResult {
        if (arguments.keys().asSequence().any { it !in setOf("player", "round", "allRounds", "throughMs", "limit", "beforeEventId") })
            return invalid("存在不支持的参数，请按工具参数表查询")
        val player = wholeNumber(arguments, "player", 1, 15)?.toInt() ?: return invalid("player必须是1–15的整数")
        if (arguments.has("allRounds") && arguments.opt("allRounds") !is Boolean) return invalid("allRounds必须是布尔值")
        val allRounds = arguments.optBoolean("allRounds", false)
        val context = session.context()
        val round = if (arguments.has("round")) {
            wholeNumber(arguments, "round", 1, Int.MAX_VALUE.toLong())?.toInt() ?: return invalid("round必须是正整数")
        } else context.latestRound
        if (allRounds && (arguments.has("round") || arguments.has("throughMs"))) return invalid("整局查询不能同时指定round或throughMs")
        val through = if (arguments.has("throughMs")) wholeNumber(arguments, "throughMs", 0, Long.MAX_VALUE)
            ?: return invalid("throughMs必须是非负整数") else Long.MAX_VALUE
        val limit = if (arguments.has("limit")) wholeNumber(arguments, "limit", 1, 100)?.toInt()
            ?: return invalid("limit必须是1–100的整数") else 50
        val before = if (arguments.has("beforeEventId")) (arguments.opt("beforeEventId") as? String)
            ?.takeIf { it.isNotBlank() } ?: return invalid("beforeEventId必须是非空事件ID") else null
        val allEvents = session.events(null)
        val selectedEvents = if (!allRounds && round != null)
            RoundEvidenceWindow(allEvents, context.gameId, round).through(through) else allEvents
        val events = selectedEvents.filter { e -> e.gameId == context.gameId && e.round > 0 &&
            (allRounds || e.round == round && e.offsetMs <= through) }
            .distinctBy { it.id }
            .sortedWith(compareBy<GameEvent> { it.round }.thenBy { it.offsetMs }.thenBy { it.wallClock }.thenBy { it.id })
        val ledger = session.reviewCorrections()
        val corrections = CorrectionIndex.build(ledger, events)
        val job = kotlinx.coroutines.currentCoroutineContext()
        val rows = PlayerEvidenceQuery.records(events, roles, player, corrections, check = { job.ensureActive() })
        fun JSONObject.suppressed(): Boolean = optJSONObject("review")?.optBoolean("suppressed") == true
        val end = before?.let { id -> rows.indexOfFirst { it.getString("eventId") == id } } ?: rows.size
        if (end < 0) return invalid("分页起点不在当前筛选结果中，请保持号码、轮次和截止时间或重新查询第一页", "invalid_record_cursor")
        val start = (end - limit).coerceAtLeast(0)
        val shown = rows.subList(start, end)
        fun last(kind: String): Any = rows.lastOrNull {
            it.getString("kind") == kind && it.getString("source") == FactSource.OBSERVED.name && !it.suppressed()
        } ?: JSONObject.NULL
        val counts = rows.groupingBy { it.getString("kind") }.eachCount()
        val suppressedRows = rows.filter { it.suppressed() }
        val suppressedByKind = suppressedRows.groupingBy { it.getString("kind") }.eachCount()
        val sightings = rows.filter { it.getString("source") == FactSource.OBSERVED.name && !it.suppressed() &&
            it.getString("kind") in setOf("SIGHTING", "SPECIAL_SIGHTING", "SIGHTING_MODE_UNKNOWN") }
        val lastMarkId = MeetingMarkRecord.history(events).lastOrNull {it.record.number==player}?.event?.id
        fun sightingRef(row: JSONObject?) = row?.let {
            JSONObject().put("evidenceId", it.getString("eventId")).put("round", it.getInt("round"))
                .put("offsetMs", it.getLong("offsetMs")).put("kind", it.getString("kind"))
                .put("reportedArea", it.opt("reportedArea")).put("source", it.getString("source"))
        } ?: JSONObject.NULL
        val profile = JSONObject().put("gameId", context.gameId ?: JSONObject.NULL).put("playerNumber", player)
            .put("scope", if (allRounds) "SESSION" else "ROUND").put("observedSightingCount", sightings.size)
            .put("sightingsByRound", JSONObject(sightings.groupingBy { it.getInt("round").toString() }.eachCount()))
            .put("firstObservedSighting", sightingRef(sightings.firstOrNull()))
            .put("lastObservedSighting", sightingRef(sightings.lastOrNull()))
            .put("latestPlayerMarkInScope", rows.lastOrNull {it.getString("eventId")==lastMarkId} ?: JSONObject.NULL)
            .put("latestObservedPublicVoteInScope", rows.lastOrNull {it.getString("kind")=="PUBLIC_VOTE_COUNT"} ?: JSONObject.NULL)
            .put("latestPlayerRecordedPublicResultInScope", rows.lastOrNull {it.getString("kind")=="MEETING_RESULT"} ?: JSONObject.NULL)
            .put("roleClaims", JSONArray(rows.filter { it.getString("kind") == "STATEMENT" && it.optInt("speaker") == player }
                .flatMap { row -> row.getJSONArray("claims").let { claimsArray ->
                    (0 until claimsArray.length()).map { claimsArray.getJSONObject(it) }
                        .filter { it.getString("kind") == "ROLE" }.map { claim ->
                            JSONObject().put("evidenceId", row.getString("eventId")).put("round", row.getInt("round"))
                                .put("value", claim.getString("value")).put("source", FactSource.PLAYER_CLAIM.name)
                        }
                } }))
            .put("limits", "档案只覆盖当前筛选范围，统计不随明细分页改变。reportedArea是原记录区域标签，不是实时或已确认地图位置；角色自述不是真实身份，目击次数不证明当前存活。")
        val payload = JSONObject().put("tool", spec.name).put("empty", rows.isEmpty())
            .put("gameId", context.gameId ?: JSONObject.NULL).put("worldRevision", context.worldRevision ?: JSONObject.NULL)
            .put("reviewRevision", context.reviewRevision ?: ledger.revision)
            .put("profile", profile)
            .put("player", player).put("round", if (allRounds) JSONObject.NULL else round ?: JSONObject.NULL)
            .put("allRounds", allRounds).put("throughMs", if (through == Long.MAX_VALUE) JSONObject.NULL else through)
            .put("availableRounds", JSONArray(context.rounds)).put("recordCount", rows.size)
            .put("returnedRecordCount", shown.size).put("countsByKind", JSONObject(counts))
            .put("suppressedRecordCount", suppressedRows.size).put("suppressedByKind", JSONObject(suppressedByKind))
            .put("truncated", start > 0).put("nextBeforeEventId", if (start > 0) shown.first().getString("eventId") else JSONObject.NULL)
            .put("lastOrdinarySighting", last("SIGHTING"))
            .put("lastSpecialSighting", last("SPECIAL_SIGHTING"))
            .put("lastUnclassifiedSighting", last("SIGHTING_MODE_UNKNOWN"))
            .put("lastNumberedScan", rows.lastOrNull { it.getString("kind") == "SCAN_PIN" && !it.suppressed() } ?: JSONObject.NULL)
            .put("lastBodyObservation", last("BODY"))
            .put("lastOwnKill", last("OWN_KILL"))
            .put("records", JSONArray(shown))
            .put("limits", "只合并明确号码关联的既有记录，不是全场监控。普通目击、特殊视野、视野未记录的旧目击、号码扫描候选、尸体观察、玩家自述分别保留；疑似尸体不证明死亡，出刀地点不是受害者或尸体位置。连续两次点位不补画成完整路线，记录缺失不证明玩家不在场。截图只返回本地事件引用及来源时间，不上传图像或本地路径。各last字段和countsByKind覆盖整个筛选范围，不随明细分页回退。人工标误报的原记录仍保留在records中并带review，但不计入目击档案、last字段或正面证据；numbers修正只作为事后PLAYER_CLAIM附注，不改写原识别。")
        val facts = shown.takeLast(25).map { row ->
            val suppressed = row.suppressed()
            Fact(
                "第${row.getInt("round")}轮 ${TimeFmt.mmss(row.getLong("offsetMs"))} ${row.getString("summary")}" +
                    if (suppressed) "（原记录已标误报，仅保留原识别）" else "",
                if (suppressed) FactSource.PLAYER_CLAIM else FactSource.valueOf(row.getString("source")),
            )
        }
        return ToolResult(spec.name, true, "${player}号有${rows.size}条相关记录（本页${shown.size}条" +
            (if (suppressedRows.isNotEmpty()) "，其中${suppressedRows.size}条原识别已标误报" else "") + "）",
            payload.toString(), facts, rows.isEmpty())
    }

    private fun invalid(message: String, code: String = "invalid_arguments") = ToolResult(spec.name, false, message,
        JSONObject().put("tool", spec.name).put("error", code).put("detail", message).toString(), error = code)

    companion object {
        private fun integer(min: Long, max: Long? = null) = JSONObject().put("type", "integer").put("minimum", min)
            .apply { if (max != null) put("maximum", max) }
        private fun wholeNumber(json: JSONObject, key: String, min: Long, max: Long): Long? {
            val number = json.opt(key) as? Number ?: return null
            val value = runCatching { number.toString().toBigDecimal().longValueExact() }.getOrNull() ?: return null
            return value.takeIf { it in min..max }
        }
    }
}
