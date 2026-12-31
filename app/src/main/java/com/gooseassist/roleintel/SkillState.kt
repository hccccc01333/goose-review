package com.gooseassist.roleintel

import com.gooseassist.harness.events.GameEvent
import org.json.JSONArray
import org.json.JSONObject

enum class SkillScope { ROUND, GAME, UNKNOWN }
enum class EffectStatus { APPLIED, ENDED, RELEASED }

/** Absolute readings only. Event counts never stand in for remaining skill charges. */
data class SkillMetric(val key: String, val label: String, val value: Int, val maximum: Int? = null,
    val unit: String = "", val scope: SkillScope = SkillScope.UNKNOWN) {
    init {
        require(key.matches(Regex("[a-z_]{1,40}")) && label.isNotBlank() && value in 0..86_400)
        require(maximum == null || maximum in value..86_400)
    }
    fun json() = JSONObject().put("key", key).put("label", label).put("value", value).put("maximum", maximum).put("unit", unit).put("scope", scope.name)
    companion object {
        fun read(j: JSONObject?): SkillMetric? = runCatching { j ?: return null
            SkillMetric(j.getString("key"), j.getString("label"), j.getInt("value"), if (j.isNull("maximum")) null else j.getInt("maximum"),
                j.optString("unit"), SkillScope.valueOf(j.optString("scope", "UNKNOWN")))
        }.getOrNull()
    }
}

data class SkillEffect(val key: String, val label: String, val status: EffectStatus, val scope: SkillScope = SkillScope.UNKNOWN) {
    init { require(key.matches(Regex("[a-z_]{1,40}")) && label.isNotBlank()) }
    fun json() = JSONObject().put("key", key).put("label", label).put("status", status.name).put("scope", scope.name)
    companion object { fun read(j: JSONObject?): SkillEffect? = runCatching { j ?: return null
        SkillEffect(j.getString("key"), j.getString("label"), EffectStatus.valueOf(j.getString("status")), SkillScope.valueOf(j.optString("scope", "UNKNOWN")))
    }.getOrNull() }
}

data class MetricState(val metric: SkillMetric, val event: GameEvent, val origin: IntelOrigin, val currentRound: Boolean)
data class EffectState(val effect: SkillEffect, val target: Int, val event: GameEvent, val origin: IntelOrigin, val currentRound: Boolean)
data class RoleSkillState(val roleId: String, val round: Int, val metrics: List<MetricState>, val effects: List<EffectState>) {
    fun json() = JSONObject().put("roleId", roleId).put("round", round)
        .put("metrics", JSONArray().apply { metrics.forEach { s -> put(s.metric.json().put("eventId", s.event.id)
            .put("observedRound", s.event.round).put("offsetMs", s.event.offsetMs).put("origin", s.origin.name).put("currentRound", s.currentRound)) } })
        .put("effects", JSONArray().apply { effects.forEach { s -> put(s.effect.json().put("target", s.target).put("eventId", s.event.id)
            .put("observedRound", s.event.round).put("offsetMs", s.event.offsetMs).put("origin", s.origin.name)
            .put("currentRound", s.currentRound).put("currentStatus", if (s.currentRound) s.effect.status.name else "UNKNOWN_AFTER_ROUND")) } })
        .put("limits", "读数为观测时的绝对值，不按动作次数倒推余额；跨轮保留的读数标注历史来源，作用目标没有新反馈时不假定仍然生效。")
}

object SkillStateReducer {
    /** No information from future rounds/time, other roles or unreviewed model candidates. */
    fun build(roleId: String, round: Int, events: List<GameEvent>, throughMs: Long = Long.MAX_VALUE): RoleSkillState {
        val usable = RoleIntelAnalysis.entries(events).filter { it.intel.roleId == roleId && it.event.round <= round &&
            (it.event.round < round || it.event.offsetMs <= throughMs) && it.intel.origin in setOf(IntelOrigin.SCREEN, IntelOrigin.MANUAL) }
        val metrics = usable.filter { it.intel.metric != null }.groupBy { it.intel.metric!!.key }.values.mapNotNull { history ->
            val last = history.last()
            val metric = last.intel.metric!!
            // Per-round readings expire at the boundary. GAME/UNKNOWN readings remain visibly historical.
            if (metric.scope == SkillScope.ROUND && last.event.round < round) null
            else MetricState(metric, last.event, last.intel.origin, last.event.round == round)
        }
        val effects = usable.filter { it.intel.effect != null && it.intel.target != null }
            .groupBy { it.intel.effect!!.key to it.intel.target!! }.values.map { history ->
                val last = history.last()
                EffectState(last.intel.effect!!, last.intel.target!!, last.event, last.intel.origin, last.event.round == round)
            }
        return RoleSkillState(roleId, round, metrics, effects)
    }
}
