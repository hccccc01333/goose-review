package com.gooseassist.assist

import com.gooseassist.harness.events.GameEvent
import org.json.JSONObject

/** Observing the player's annotation is evidence of their belief, never of the player's true identity. */
data class MeetingMarkRecord(val number: Int, val label: String?) {
    init {
        require(number in 1..15)
        require(label == null || label.isNotBlank() && label.length <= 80 && '\n' !in label && '\r' !in label)
    }

    fun summary() = "${number}号：${label ?: "已取消标注"}（本人标注，非身份确认）"
    fun noteText() = "【会议标注】${summary()}$PREFIX${json()}"
    fun json() = JSONObject().put("v", 1).put("number", number)
        .put("label", label ?: JSONObject.NULL).put("source", SOURCE)

    companion object {
        const val SOURCE = "PLAYER_MARK"
        private const val PREFIX = "\n@player-mark:"
        private val legacy = Regex("^【会议标注】(1[0-5]|[1-9])号：(.+)（本人标注，非身份确认）$")

        fun read(note: String): MeetingMarkRecord? = runCatching {
            if (PREFIX in note) {
                val j = JSONObject(note.substringAfter(PREFIX).substringBefore('\n'))
                if ((j.opt("v") as? Number)?.toString()?.toBigDecimal()?.intValueExact() != 1 ||
                    j.optString("source") != SOURCE || !j.has("label")) return null
                val n = (j.opt("number") as? Number)?.toString()?.toBigDecimal()?.intValueExact() ?: return null
                val label = if (j.isNull("label")) null else j.opt("label") as? String ?: return null
                MeetingMarkRecord(n, label)
            } else {
                val m = legacy.matchEntire(note.substringBefore('\n')) ?: return null
                MeetingMarkRecord(m.groupValues[1].toInt(), m.groupValues[2].takeUnless { it == "已取消标注" })
            }
        }.getOrNull()

        fun history(events: List<GameEvent>): List<MeetingMarkEntry> = events.mapNotNull { event ->
            read(event.note)?.let { MeetingMarkEntry(event, it) }
        }.sortedWith(compareBy<MeetingMarkEntry> { it.event.round }
            .thenBy { it.event.wallClock.takeIf { time -> time > 0 } ?: it.event.offsetMs }
            .thenBy { it.event.offsetMs }.thenBy { it.event.id })

        /** Includes explicit cancellations; callers must not fall back to an earlier label after a null. */
        fun latest(events: List<GameEvent>, gameId: Long): Map<Int, MeetingMarkEntry> =
            history(events.filter { it.gameId == gameId }).associateBy { it.record.number }
    }
}

data class MeetingMarkEntry(val event: GameEvent, val record: MeetingMarkRecord)
