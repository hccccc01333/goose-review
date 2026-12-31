package com.gooseassist.roleintel

import com.gooseassist.assist.EvidenceImage
import org.json.JSONArray
import org.json.JSONObject

enum class IntelKind(val label: String) {
    CHECK("查验"), BODY_CHECK("验尸"), COUNT("人数读数"), SCAN("扫描快照"),
    SABOTAGE("破坏范围"), TRACK("追踪提示"), MODE("特殊感知"),
    ACTION("技能行动"), PROGRESS("目标进度"), PASSIVE("被动触发"), COOLDOWN("技能冷却"),
}

enum class IntelOrigin(val label: String) { SCREEN("画面识别"), MANUAL("玩家补记"), VOICE("语音陈述"), VISION_MODEL("视觉模型候选"), DERIVED("本地推算") }

/** Stored inside the existing event journal: live/Room/archive all retain the same evidence. */
data class RoleIntel(
    val roleId: String,
    val kind: IntelKind,
    val result: String,
    val target: Int? = null,
    val area: String? = null,
    val dead: Int? = null,
    val alive: Int? = null,
    val counts: Map<String, Int> = emptyMap(),
    val origin: IntelOrigin = IntelOrigin.MANUAL,
    val image: EvidenceImage? = null,
    val mode: String = "未确认",
    val rulesVersion: String = "未确认",
    /** Coordinates refer ONLY to the captured screen, never an invented world position. */
    val dots: List<Pair<Float, Float>> = emptyList(),
    val visionMode: VisionMode? = null,
    val metric: SkillMetric? = null,
    val effect: SkillEffect? = null,
    val localScan: LocalScanSnapshot? = null,
    val cooldown: SkillCooldown? = null,
    val engineer: EngineerEvidence? = null,
    val scanCapture: ScanCapture? = null,
    val bearing: TrackerBearing? = null,
    val trackerGap: TrackerGap? = null,
) {
    init {
        require(roleId.isNotBlank() && result.isNotBlank())
        require(target == null || target in 1..15)
        require(dead == null || dead in 0..15)
        require(alive == null || alive in 0..15)
        require(counts.values.all { it in 0..15 } && counts.values.sum() <= 15)
        require(dots.size <= 15 && dots.all { it.first in 0f..1f && it.second in 0f..1f })
        require(bearing == null || roleId == "tracker" && kind == IntelKind.TRACK && origin == IntelOrigin.SCREEN)
        require(trackerGap == null || roleId == "tracker" && kind == IntelKind.TRACK && origin == IntelOrigin.SCREEN && bearing == null)
    }

    fun json(): JSONObject = JSONObject().put("v", 1).put("roleId", roleId).put("kind", kind.name)
        .put("result", result).put("target", target).put("area", area).put("dead", dead).put("alive", alive)
        .put("origin", origin.name).put("mode", mode).put("rulesVersion", rulesVersion)
        .put("dotSpace", "model_map_normalized_unverified")
        .put("visionMode", visionMode?.name)
        .put("metric", metric?.json()).put("effect", effect?.json())
        .put("localScan",localScan?.json())
        .put("cooldown",cooldown?.json())
        .put("engineer",engineer?.json())
        .put("scanCapture",scanCapture?.json())
        .put("bearing",bearing?.json())
        .put("trackerGap",trackerGap?.json())
        .put("counts", JSONObject(counts)).put("image", image?.json())
        .put("dots", JSONArray().apply { dots.forEach { put(JSONArray(listOf(it.first, it.second))) } })

    fun note(): String = "【技能情报·${kind.label}】${target?.let { "${it}号 · " }.orEmpty()}$result" +
        (area?.let { " · $it" }.orEmpty()) + PREFIX + json()

    companion object {
        private const val PREFIX = "\n@role-intel:"
        fun read(note: String): RoleIntel? = runCatching {
            if (!note.contains(PREFIX)) return null
            val j = JSONObject(note.substringAfter(PREFIX).substringBefore('\n'))
            if (j.optInt("v") != 1) return null
            val counts = j.optJSONObject("counts") ?: JSONObject()
            val dots = j.optJSONArray("dots") ?: JSONArray()
            RoleIntel(j.getString("roleId"), IntelKind.valueOf(j.getString("kind")), j.getString("result"),
                if (j.isNull("target")) null else j.getInt("target"), j.optString("area").takeIf { it.isNotBlank() },
                if (j.isNull("dead")) null else j.getInt("dead"), if (j.isNull("alive")) null else j.getInt("alive"),
                counts.keys().asSequence().associateWith { counts.getInt(it) },
                IntelOrigin.valueOf(j.getString("origin")), EvidenceImage.read(j.optJSONObject("image")),
                j.optString("mode", "未确认"), j.optString("rulesVersion", "未确认"),
                (0 until dots.length()).map { dots.getJSONArray(it).let { p -> p.getDouble(0).toFloat() to p.getDouble(1).toFloat() } },
                j.optString("visionMode").takeIf { it.isNotBlank() }?.let { VisionMode.valueOf(it) },
                SkillMetric.read(j.optJSONObject("metric")), SkillEffect.read(j.optJSONObject("effect")),LocalScanSnapshot.read(j.optJSONObject("localScan")),SkillCooldown.read(j.optJSONObject("cooldown")),EngineerEvidence.read(j.optJSONObject("engineer")),ScanCapture.read(j.optJSONObject("scanCapture")),TrackerBearing.read(j.optJSONObject("bearing")),TrackerGap.read(j.optJSONObject("trackerGap")))
        }.getOrNull()
    }
}

/** No per-frame I/O; repeated result panels produce one record, but later rounds remain independent. */
class IntelDeduplicator {
    private var game: Long? = null
    private val last = mutableMapOf<String, Long>()
    private val modes = mutableMapOf<String, Pair<VisionMode, Long>>()
    @Synchronized fun accept(gameId: Long, round: Int, at: Long, intel: RoleIntel): Boolean {
        if (game != gameId) { game = gameId; last.clear(); modes.clear() }
        intel.visionMode?.let { mode ->
            val key = "$round:${intel.roleId}:${intel.origin}"
            val previous = modes[key]
            if (previous != null && (at < previous.second || previous.first == mode)) return false
            modes[key] = mode to at
            return true
        }
        val key = "$round:${intel.copy(image = null).json()}"
        val previous = last[key]
        last[key] = at
        // A new local scan frame is a new observation even if the distribution stays still.
        // It must not inherit the long "same result panel" window used for text OCR.
        val window=if(intel.kind==IntelKind.SCAN && intel.localScan!=null)400L else 8_000L
        if (previous != null && at - previous in 0..window) return false
        if (last.size > 500) last.entries.removeAll { at - it.value > 60_000L }
        return true
    }
}
