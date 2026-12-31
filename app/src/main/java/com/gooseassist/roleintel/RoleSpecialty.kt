package com.gooseassist.roleintel

import com.gooseassist.assist.CombatNote
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import org.json.JSONArray
import org.json.JSONObject

/** One structured 通灵者 reading. Deltas are derived only between two explicit readings. */
data class MediumReadingPoint(
    val evidenceId: String,
    val round: Int,
    val offsetMs: Long,
    val alive: Int?,
    val dead: Int?,
    val delta: Int?,
    val origin: String,
    val candidate: Boolean,
)

/** One structured 验尸 result, optionally linked to nearby corpse observations. */
data class MorticianResultPoint(
    val evidenceId: String,
    val round: Int,
    val offsetMs: Long,
    val area: String?,
    val identity: String,
    val origin: String,
    val nearbyBodyIds: List<String>,
    val candidate: Boolean,
)

/**
 * Role-specific timeline built from the same durable RoleIntel records used by the Agent.
 * It never converts a reading into a death identity, and never fills missing readings.
 */
data class RoleSpecialtyTimeline(
    val roleId: String?,
    val mediumReadings: List<MediumReadingPoint> = emptyList(),
    val morticianResults: List<MorticianResultPoint> = emptyList(),
    val suppressedEvidenceIds: Set<String> = emptySet(),
) {
    val hasData: Boolean get() = mediumReadings.isNotEmpty() || morticianResults.isNotEmpty()

    fun json(): JSONObject = JSONObject()
        .put("roleId", roleId ?: JSONObject.NULL)
        .put("hasData", hasData)
        .put("mediumReadingCount", mediumReadings.size)
        .put("morticianResultCount", morticianResults.size)
        .put("mediumReadings", JSONArray().apply { mediumReadings.forEach { point ->
            put(JSONObject().put("evidenceId", point.evidenceId).put("round", point.round)
                .put("offsetMs", point.offsetMs).put("alive", point.alive ?: JSONObject.NULL)
                .put("dead", point.dead ?: JSONObject.NULL).put("delta", point.delta ?: JSONObject.NULL)
                .put("origin", point.origin).put("candidate", point.candidate).put("source", "OBSERVED_OR_CANDIDATE"))
        } })
        .put("morticianResults", JSONArray().apply { morticianResults.forEach { point ->
            put(JSONObject().put("evidenceId", point.evidenceId).put("round", point.round)
                .put("offsetMs", point.offsetMs).put("area", point.area ?: JSONObject.NULL)
                .put("identity", point.identity).put("origin", point.origin)
                .put("nearbyBodyIds", JSONArray(point.nearbyBodyIds))
                .put("linkedBodyCount", point.nearbyBodyIds.size).put("candidate", point.candidate))
        } })
        .put("suppressedEvidenceCount", suppressedEvidenceIds.size)
        .put("limits", "通灵读数只说明技能显示的人数；两次读数之差是区间内新增死亡，不能指认死者。" +
            "验尸身份来自原技能画面/补记；附近尸体关联只按时间和区域给出待核对线索。" +
            "候选来源不当作已确认观测，误报记录不进入时间轴。")

    companion object {
        fun build(events: List<GameEvent>, roleId: String?, suppressedEvidenceIds: Set<String> = emptySet()):
            RoleSpecialtyTimeline {
            if (roleId != "medium" && roleId != "mortician") {
                return RoleSpecialtyTimeline(roleId, suppressedEvidenceIds = suppressedEvidenceIds)
            }
            val entries = RoleIntelAnalysis.entries(events).filter {
                it.intel.roleId == roleId && it.event.id !in suppressedEvidenceIds
            }
            val bodies = if (roleId == "mortician") {
                events.filter { it.kind == GameEventKind.BODY_FOUND }
            } else emptyList()
            fun nearbyBodies(round: Int, offsetMs: Long, area: String?): List<String> = bodies.filter { body ->
                body.round == round &&
                    kotlin.math.abs(body.offsetMs - offsetMs) <= 10_000L &&
                    (area == null || CombatNote.parse(body.note)?.area == area)
            }.sortedBy { it.offsetMs }.map { it.id }
            val medium = if (roleId == "medium") {
                val structured = entries.filter { it.intel.kind == IntelKind.COUNT }.map { entry ->
                    MediumReadingPoint(entry.event.id, entry.event.round, entry.event.offsetMs,
                        entry.intel.alive, entry.intel.dead, null, entry.intel.origin.label,
                        entry.intel.origin in setOf(IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED))
                }
                // Older journals stored generated text notes; keep them readable without rewriting.
                val legacy = events.filter { it.note.substringBefore('\n').startsWith("【通灵者】") &&
                    it.id !in suppressedEvidenceIds }.mapNotNull { event ->
                    val text = event.note.substringBefore('\n')
                    val change = Regex("阵亡\\s*(\\d+)\\s*→\\s*(\\d+)").find(text)
                    val dead = change?.groupValues?.get(2)?.toIntOrNull()
                        ?: Regex("阵亡\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
                    val alive = Regex("存活\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
                    if (dead == null && alive == null) null else MediumReadingPoint(event.id, event.round,
                        event.offsetMs, alive, dead, null, "旧版文字记录", false)
                }
                val raw = (structured + legacy).sortedWith(
                    compareBy<MediumReadingPoint> { it.round }.thenBy { it.offsetMs })
                raw.mapIndexed { index, point ->
                    val previous = raw.getOrNull(index - 1)
                    point.copy(delta = if (previous?.dead != null && point.dead != null)
                        point.dead - previous.dead else null)
                }
            } else emptyList()
            val mortician = if (roleId == "mortician") {
                val structured = entries.filter { it.intel.kind == IntelKind.BODY_CHECK }.map { entry ->
                    MorticianResultPoint(entry.event.id, entry.event.round, entry.event.offsetMs,
                        entry.intel.area, entry.intel.result, entry.intel.origin.label,
                        nearbyBodies(entry.event.round, entry.event.offsetMs, entry.intel.area),
                        entry.intel.origin in setOf(IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED))
                }
                val legacy = events.filter { it.note.substringBefore('\n').startsWith("【殡仪员·验尸】") &&
                    it.id !in suppressedEvidenceIds }.mapNotNull { event ->
                    val text = event.note.substringBefore('\n').removePrefix("【殡仪员·验尸】")
                    val split = text.indexOfFirst { it == '：' || it == ':' }
                    if (split <= 0) return@mapNotNull null
                    val area = text.substring(0, split).trim().takeIf { it.isNotEmpty() }
                    val identity = text.substring(split + 1).trim().takeIf { it.isNotEmpty() }
                        ?: return@mapNotNull null
                    MorticianResultPoint(event.id, event.round, event.offsetMs, area, identity,
                        "旧版文字记录", nearbyBodies(event.round, event.offsetMs, area), false)
                }
                (structured + legacy).sortedWith(
                    compareBy<MorticianResultPoint> { it.round }.thenBy { it.offsetMs })
            } else emptyList()
            return RoleSpecialtyTimeline(roleId, medium, mortician, suppressedEvidenceIds)
        }
    }
}
