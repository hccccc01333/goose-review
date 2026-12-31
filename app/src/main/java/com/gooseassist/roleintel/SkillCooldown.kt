package com.gooseassist.roleintel

import com.gooseassist.detect.CooldownChannel
import com.gooseassist.detect.VisibleCooldown
import com.gooseassist.detect.VisibleCooldownTracker
import org.json.JSONObject

enum class CooldownStatus { COUNTDOWN, ZERO_OBSERVED, END_ESTIMATED, UNKNOWN }
enum class CooldownStart { FIRST_ROUND, AFTER_MEETING, OBSERVED_RESTART, ROLE_CHANGE }

/** Times are round-relative, so a saved deadline never reuses another process's elapsed clock. */
data class SkillCooldown(
    val label: String, val channel: CooldownChannel, val cycle: Int, val start: CooldownStart,
    val status: CooldownStatus, val observedSeconds: Int, val observedOffsetMs: Long,
    val deadlineOffsetMs: Long, val sourceSequence: Long, val notified: Boolean,
    val observedRemainingMs: Long?=null,
    val mapOpenAtObservation: Boolean?=null, val readingMethod: String?=null,
) {
    init {
        require(label.isNotBlank() && cycle > 0 && observedSeconds in 0..180)
        require(observedOffsetMs >= 0 && deadlineOffsetMs >= 0 && sourceSequence >= 0)
        require(observedRemainingMs==null || observedRemainingMs in 0..180000 && ((observedRemainingMs+999)/1000).toInt()==observedSeconds)
    }
    fun json() = JSONObject().put("label", label).put("channel", channel.name).put("cycle", cycle)
        .put("start", start.name).put("status", status.name).put("observedSeconds", observedSeconds)
        .put("observedOffsetMs", observedOffsetMs).put("deadlineOffsetMs", deadlineOffsetMs)
        .put("sourceSequence", sourceSequence).put("notified", notified).put("evidenceView", "action_controls_roi")
        .put("observedRemainingMs",observedRemainingMs ?: JSONObject.NULL)
        .put("mapOpenAtObservation",mapOpenAtObservation ?: JSONObject.NULL).put("readingMethod",readingMethod ?: JSONObject.NULL)
    fun intel(role: String): RoleIntel {
        val text = when (status) {
            CooldownStatus.COUNTDOWN -> "$label · 画面读数${observedRemainingMs?.let {com.gooseassist.detect.CooldownReading(it).text} ?: observedSeconds}秒"
            CooldownStatus.ZERO_OBSERVED -> "$label · 画面读数0秒；不代表目标在范围内或仍有次数"
            CooldownStatus.END_ESTIMATED -> "$label · CD计时结束（推算）"
            CooldownStatus.UNKNOWN -> "$label · 当前CD待确认"
        }
        return RoleIntel(role, IntelKind.COOLDOWN, text, origin = if (status in setOf(CooldownStatus.UNKNOWN, CooldownStatus.END_ESTIMATED)) IntelOrigin.DERIVED else IntelOrigin.SCREEN,
            cooldown = this)
    }
    companion object {
        fun read(j: JSONObject?): SkillCooldown? = runCatching {
            j ?: return null
            SkillCooldown(j.getString("label"), CooldownChannel.valueOf(j.getString("channel")), j.getInt("cycle"),
                CooldownStart.valueOf(j.getString("start")), CooldownStatus.valueOf(j.getString("status")),
                j.getInt("observedSeconds"), j.getLong("observedOffsetMs"), j.getLong("deadlineOffsetMs"),
                j.getLong("sourceSequence"), j.getBoolean("notified"),if(j.isNull("observedRemainingMs"))null else j.getLong("observedRemainingMs"),
                if(j.isNull("mapOpenAtObservation"))null else j.getBoolean("mapOpenAtObservation"),j.optString("readingMethod").takeIf {it.isNotBlank() && it!="null"})
        }.getOrNull()
    }
}

/** Reduces HUD state and journal deltas from the same tracker; identical OCR frames are not business events. */
class CooldownJournal {
    private val last = mutableMapOf<String, List<Any>>()
    private data class Source(val at: Long,val sequence: Long,val mapOpen: Boolean?,val method: String?)
    private val sequences = mutableMapOf<String, Source>()
    private var start = CooldownStart.FIRST_ROUND
    @Synchronized fun reset(reason: CooldownStart) { last.clear(); sequences.clear(); start = reason }
    @Synchronized fun observed(values: List<VisibleCooldown>, sequence: Long, at: Long,mapOpen: Boolean?=null,method: String?=null) {
        values.filter { it.observedAt == at }.forEach { sequences[it.label] = Source(at,sequence,mapOpen,method) }
    }
    @Synchronized fun changed(tracker: VisibleCooldownTracker, now: Long, anchor: Long): List<SkillCooldown> = tracker.snapshot().mapNotNull { cd ->
        if (cd.observedAt < anchor) return@mapNotNull null
        val source = sequences[cd.label]?.takeIf { it.at == cd.observedAt } ?: return@mapNotNull null
        val sequence = source.sequence
        val fresh = tracker.fresh(cd, now)
        val status = when {
            !fresh -> CooldownStatus.UNKNOWN
            cd.remainingMs == 0L -> CooldownStatus.ZERO_OBSERVED
            now >= cd.endsAt && cd.descending && cd.remainingMs <= 2000 -> CooldownStatus.END_ESTIMATED
            now >= cd.endsAt -> CooldownStatus.UNKNOWN
            else -> CooldownStatus.COUNTDOWN
        }
        val notified = tracker.wasNotified(cd)
        val key = listOf(cd.cycle, status, cd.remainingMs, notified)
        if (last[cd.label] == key) return@mapNotNull null
        last[cd.label] = key
        SkillCooldown(cd.label, cd.channel, cd.cycle, if (cd.cycle > 1) CooldownStart.OBSERVED_RESTART else start,
            status, cd.seconds, (cd.observedAt - anchor).coerceAtLeast(0), (cd.endsAt - anchor).coerceAtLeast(0), sequence, notified,cd.remainingMs,source.mapOpen,source.method)
    }
}
