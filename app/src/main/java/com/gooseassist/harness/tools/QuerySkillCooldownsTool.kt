package com.gooseassist.harness.tools

import com.gooseassist.detect.CooldownChannel
import com.gooseassist.harness.session.AgentSessionProvider
import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt
import org.json.JSONArray
import org.json.JSONObject

/** Reads durable observations, never estimates another player's hidden cooldown. */
class QuerySkillCooldownsTool(private val session: AgentSessionProvider) : GameTool {
    override val spec = ToolSpec("query_skill_cooldowns",
        "查询自己已观测的技能CD、首轮/散会后/读数重启周期及提醒记录。刀、破坏、拉铃和其他技能独立；按记录时间解释，不保证当前已就绪，不推算别人的隐藏CD。",
        JSONObject().put("type", "object").put("additionalProperties", false).put("properties", JSONObject()
            .put("round", JSONObject().put("type", "integer").put("minimum", 1))
            .put("allRounds", JSONObject().put("type", "boolean"))
            .put("roleId", JSONObject().put("type", "string"))
            .put("channel", JSONObject().put("type", "string").put("enum", JSONArray(CooldownChannel.entries.map { it.name })))
            .put("throughMs", JSONObject().put("type", "integer").put("minimum", 0).put("description", "单轮回看截止毫秒；与allRounds互斥")))
            .put("required", JSONArray()))

    override suspend fun execute(arguments: JSONObject): ToolResult {
        if (arguments.keys().asSequence().any { it !in setOf("round", "allRounds", "roleId", "channel", "throughMs") }) return invalid("存在不支持的参数")
        if (arguments.has("allRounds") && arguments.opt("allRounds") !is Boolean) return invalid("allRounds必须是布尔值")
        val all = arguments.optBoolean("allRounds", false)
        if (all && (arguments.has("round") || arguments.has("throughMs"))) return invalid("整局查询不能同时指定round或throughMs")
        val requestedRound = if (arguments.has("round")) whole(arguments, "round", 1, Int.MAX_VALUE.toLong())?.toInt()
            ?: return invalid("round必须是正整数") else null
        val round = if (all) null else requestedRound ?: session.context().latestRound
        val through = if (arguments.has("throughMs")) whole(arguments, "throughMs", 0, Long.MAX_VALUE)
            ?: return invalid("throughMs必须是非负整数毫秒数") else Long.MAX_VALUE
        if (listOf("channel", "roleId").any { arguments.has(it) && (arguments.opt(it) !is String || arguments.getString(it).isBlank()) })
            return invalid("roleId和channel必须是非空字符串")
        val channel = arguments.optString("channel").takeIf { it.isNotBlank() }
        if (channel != null && CooldownChannel.entries.none { it.name == channel }) return invalid("未知的技能通道")
        val role = arguments.optString("roleId").takeIf { it.isNotBlank() }
        val rows = RoleIntelAnalysis.entries(session.events(null)).filter { row ->
            row.intel.kind == IntelKind.COOLDOWN && row.intel.cooldown != null && row.intel.target == null &&
                (all || row.event.round == round && row.event.offsetMs <= through) &&
                (role == null || row.intel.roleId == role) && (channel == null || row.intel.cooldown!!.channel.name == channel)
        }
        val states = rows.filter { it.intel.origin != IntelOrigin.VISION_MODEL }
            .groupBy { Triple(it.event.round, it.intel.roleId, it.intel.cooldown!!.label) }.values.map { it.last() }
        fun json(row: IntelEntry) = row.intel.cooldown!!.json().put("roleId", row.intel.roleId).put("round", row.event.round)
            .put("recordedOffsetMs", row.event.offsetMs).put("eventId", row.event.id).put("origin", row.intel.origin.name)
            .put("source", source(row.intel.origin).name)
            .put("hasEvidenceImage", row.intel.image != null)
        val shown = rows.takeLast(100)
        val payload = JSONObject().put("tool", spec.name).put("empty", rows.isEmpty()).put("round", round ?: JSONObject.NULL)
            .put("recordCount", rows.size).put("returnedRecordCount", shown.size).put("truncated", shown.size < rows.size)
            .put("stateCount", states.size).put("latestStates", JSONArray(states.map(::json)))
            .put("records", JSONArray(shown.map(::json)))
            .put("limits", "状态及读数属于记录所示时刻。小数读数见observedRemainingMs；observedSeconds保留兼容的向上取整值，不能把0.6秒说成已读到0或真实1秒。数值换算为毫秒不代表毫秒级识别精度或延迟。END_ESTIMATED是从可见倒计时推算结束，ZERO_OBSERVED只证明读到0，不证明目标距离、技能次数或可使用资格。UNKNOWN保持未知；cycle只编号已观察到的重启，不等于真实施放次数，遮挡可能漏掉整个周期。读数重启不证明成功使用技能。时间为所在轮的相对毫秒，不跨轮沿用。超过100条明细时按具体轮次补查。")
        return ToolResult(spec.name, true, "${rows.size}条技能CD记录，${states.size}个分轮技能状态", payload.toString(), states.map { row ->
            Fact("第${row.event.round}轮 ${TimeFmt.mmss(row.event.offsetMs)} ${row.intel.result}",
                source(row.intel.origin))
        }, rows.isEmpty())
    }
    private fun invalid(detail: String) = ToolResult(spec.name, false, detail,
        JSONObject().put("error", "invalid_arguments").put("detail", detail).toString(), error = "invalid_arguments")
    private fun source(origin: IntelOrigin) = when (origin) {
        IntelOrigin.SCREEN -> FactSource.OBSERVED
        IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED -> FactSource.INFERRED
        else -> FactSource.PLAYER_CLAIM
    }
    private fun whole(j: JSONObject, key: String, min: Long, max: Long): Long? {
        val number = j.opt(key) as? Number ?: return null
        return runCatching { number.toString().toBigDecimal().longValueExact() }.getOrNull()?.takeIf { it in min..max }
    }
}
