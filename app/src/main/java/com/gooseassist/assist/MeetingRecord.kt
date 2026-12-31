package com.gooseassist.assist

import org.json.JSONArray
import org.json.JSONObject
import com.gooseassist.harness.events.GameEvent

data class MeetingRecordEntry(val event: GameEvent, val record: MeetingRecord)

enum class MeetingOutcome(val label: String) {
    SKIPPED("跳过放逐"),
    ELIMINATED("放逐"),
    TIE("平票，无放逐"),
    UNKNOWN("结果未确认"),
}

/**
 * A public meeting result entered by the player. It is not vote surveillance:
 * no individual ballots are inferred, and missing results stay unknown.
 */
data class MeetingRecord(
    val outcome: MeetingOutcome,
    val eliminated: Set<Int> = emptySet(),
    val voteCounts: Map<Int, Int> = emptyMap(),
    val note: String = "",
    val source: String = SOURCE,
    val abstainCount: Int? = null,
) {
    init {
        require(eliminated.all { it in 1..15 })
        require(voteCounts.keys.all { it in 1..15 } && voteCounts.values.all { it in 0..99 })
        require((outcome == MeetingOutcome.ELIMINATED) == eliminated.isNotEmpty())
        require(note.length <= 1000)
        require(source == SOURCE)
        require(abstainCount == null || abstainCount in 0..99)
    }

    fun summary(): String {
        val head = when (outcome) {
            MeetingOutcome.ELIMINATED -> "放逐 ${eliminated.sorted().joinToString("、") { "${it}号" }}"
            MeetingOutcome.SKIPPED -> "跳过放逐"
            MeetingOutcome.TIE -> "平票，无放逐"
            MeetingOutcome.UNKNOWN -> "结果未确认"
        }
        val counts = voteCounts.takeIf { it.isNotEmpty() }?.entries?.sortedBy { it.key }
            ?.joinToString("、") { "${it.key}号${it.value}票" }?.let { "（公开票数 $it）" }.orEmpty()
        val extra = note.trim().takeIf { it.isNotEmpty() }?.let { " · ${it.replace('\n', ' ').take(160)}" }.orEmpty()
        return "$head$counts${abstainCount?.let { "（弃票 $it 张）" }.orEmpty()}$extra"
    }

    fun json(): JSONObject = JSONObject()
        .put("v", 1)
        .put("outcome", outcome.name)
        .put("eliminated", JSONArray(eliminated.sorted()))
        .put("voteCounts", JSONObject().apply { voteCounts.toSortedMap().forEach { (n, c) -> put(n.toString(), c) } })
        .put("note", note)
        .put("source", source)
        .put("abstainCount", abstainCount ?: JSONObject.NULL)

    /** Human-readable first line plus a machine block, compatible with existing note journals. */
    fun noteText(): String = "【会议记录】${summary()}$PREFIX${json()}"

    companion object {
        const val SOURCE = "PLAYER_RECORDED"
        private const val PREFIX = "\n@meeting:"

        /** A meeting result is revised by real write time, not by an action clock that can be frozen/reset. */
        fun history(events: List<GameEvent>): List<MeetingRecordEntry> = events
            .mapNotNull { event -> read(event.note)?.let { MeetingRecordEntry(event, it) } }
            .sortedWith(compareBy<MeetingRecordEntry> { it.event.round }
                .thenBy { it.event.wallClock.takeIf { time -> time > 0 } ?: it.event.offsetMs }
                .thenBy { it.event.offsetMs }.thenBy { it.event.id })

        fun fromInput(outcome: MeetingOutcome, numbersText: String, countsText: String, note: String,
                      abstainText: String = ""): MeetingRecord {
            // Dormant elimination text must not block changing an outcome to skipped/tied/unknown.
            val numbers = if (outcome != MeetingOutcome.ELIMINATED) emptySet() else numbersText
                .split(',', '，', '、', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.map { token ->
                    token.removeSuffix("号").toIntOrNull()?.takeIf { it in 1..15 }
                        ?: error("号码需为1—15：$token")
                }.toSet()
            require(outcome != MeetingOutcome.ELIMINATED || numbers.isNotEmpty()) { "放逐结果需要至少一个号码" }
            val counts = linkedMapOf<Int, Int>()
            countsText.split(',', '，', '、', ';', '；', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { token ->
                val match = Regex("^(\\d{1,2})号?\\s*[=＝:：]\\s*(\\d{1,2})票?$").find(token)
                    ?: error("票数格式应为 3号=4：$token")
                val number = match.groupValues[1].toInt().takeIf { it in 1..15 } ?: error("票数号码需为1—15：$token")
                require(number !in counts) { "${number}号的公开票数重复，请只保留一条" }
                counts[number] = match.groupValues[2].toInt()
            }
            val abstain = abstainText.trim().takeIf { it.isNotEmpty() }?.let {
                it.toIntOrNull()?.takeIf { n -> n in 0..99 } ?: error("弃票数需为0—99的整数，留空表示未知")
            }
            return MeetingRecord(outcome, numbers, counts, note, abstainCount = abstain)
        }

        fun read(note: String): MeetingRecord? = runCatching {
            if (!note.contains(PREFIX)) return null
            val raw = note.substringAfter(PREFIX).substringBefore('\n')
            val json = JSONObject(raw)
            if (json.optInt("v") != 1 || json.optString("source") != SOURCE) return null
            val outcome = MeetingOutcome.entries.firstOrNull { it.name == json.getString("outcome") } ?: return null
            fun integer(value: Any?, range: IntRange): Int {
                val number = value as? Number ?: error("Expected an integer")
                val exact = number.toString().toBigDecimal().intValueExact()
                require(exact in range)
                return exact
            }
            val eliminated = json.optJSONArray("eliminated")?.let { array ->
                (0 until array.length()).map { index -> integer(array.get(index), 1..15) }.toSet()
            }.orEmpty()
            val counts = json.optJSONObject("voteCounts")?.let { objectRows ->
                objectRows.keys().asSequence().associate { key ->
                    val number = key.toIntOrNull()?.takeIf { it in 1..15 && it.toString() == key }
                        ?: error("Invalid player number")
                    number to integer(objectRows.get(key), 0..99)
                }
            }.orEmpty()
            val abstain = if (!json.has("abstainCount") || json.isNull("abstainCount")) null else integer(json.get("abstainCount"), 0..99)
            MeetingRecord(outcome, eliminated, counts, json.optString("note"), abstainCount = abstain)
        }.getOrNull()
    }
}
