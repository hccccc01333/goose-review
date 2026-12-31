package com.gooseassist.assist

import com.gooseassist.harness.common.EvidenceSource
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import org.json.JSONArray
import org.json.JSONObject

/** Positive readings in a public announcement frame. Missing counts and the final outcome stay unknown. */
data class PublicVoteRecord(
    val voteCounts: Map<Int, Int>,
    val abstainCount: Int?,
    val sourceAt: Long,
    val sourceSequence: Long,
    val rawTexts: List<String> = emptyList(),
    val image: EvidenceImage? = null,
) {
    init {
        require(voteCounts.isNotEmpty() || abstainCount != null)
        require(voteCounts.keys.all { it in 1..15 } && voteCounts.values.all { it in 0..99 })
        require(abstainCount == null || abstainCount in 0..99)
        require(sourceAt >= 0 && sourceSequence >= 0)
        require(rawTexts.size <= 16 && rawTexts.all { it.length <= 160 && '\n' !in it && '\r' !in it })
        require(image == null || EvidenceImage.safePath(image.path) && image.round > 0 &&
            image.offsetMs >= 0 && image.sourceAt == sourceAt)
    }

    fun summary(): String = (listOfNotNull(abstainCount?.let { "弃票 $it 张" }) +
        voteCounts.toSortedMap().map { (n, c) -> "${n}号 ${c}票" }).joinToString("；")

    fun json(includeLocalImage: Boolean = true): JSONObject = JSONObject().put("v", 1).put("source", SOURCE)
        .put("reader", READER).put("voteCounts", JSONObject().apply { voteCounts.toSortedMap().forEach { (n, c) -> put(n.toString(), c) } })
        .put("abstainCount", abstainCount ?: JSONObject.NULL).put("sourceAt", sourceAt).put("sourceSequence", sourceSequence)
        .put("rawTexts", JSONArray(rawTexts)).put("outcomeConfirmed", false).put("coverageComplete", false)
        .put("image", if (includeLocalImage) image?.json() ?: JSONObject.NULL else JSONObject.NULL)
        .put("hasImageReference", image != null)

    fun noteText() = "【公开票数】${summary()}（画面读取，最终放逐未确认）$PREFIX${json()}"

    companion object {
        const val SOURCE = "SCREEN"
        const val READER = "meeting-votes-v1"
        private const val PREFIX = "\n@public-votes:"

        fun read(note: String): PublicVoteRecord? = runCatching {
            if (PREFIX !in note) return null
            val j = JSONObject(note.substringAfter(PREFIX).substringBefore('\n'))
            fun whole(value: Any?): Long = (value as? Number)?.toString()?.toBigDecimal()?.longValueExact()
                ?: error("Expected integer")
            require(whole(j.get("v")) == 1L && j.getString("source") == SOURCE && j.getString("reader") == READER)
            require(j.get("outcomeConfirmed") == false && j.get("coverageComplete") == false)
            val votes = j.getJSONObject("voteCounts").let { counts -> counts.keys().asSequence().associate { key ->
                val number = key.toIntOrNull()?.takeIf { it in 1..15 && key == it.toString() } ?: error("Invalid seat")
                number to whole(counts.get(key)).also { require(it in 0..99) }.toInt()
            } }
            require(j.has("abstainCount"))
            val abstain = if (j.isNull("abstainCount")) null else whole(j.get("abstainCount"))
                .also { require(it in 0..99) }.toInt()
            val texts = j.getJSONArray("rawTexts").let { a -> (0 until a.length()).map { a.get(it) as? String ?: error("Invalid OCR text") } }
            val image = if (!j.has("image") || j.isNull("image")) null else
                EvidenceImage.read(j.getJSONObject("image")) ?: error("Invalid image reference")
            PublicVoteRecord(votes, abstain, whole(j.get("sourceAt")), whole(j.get("sourceSequence")), texts, image)
        }.getOrNull()

        fun forEvent(e: GameEvent): PublicVoteRecord? {
            if (e.kind != GameEventKind.OBSERVATION || e.source != EvidenceSource.OBSERVED || e.round <= 0 || e.offsetMs < 0)
                return null
            return read(e.note)?.takeIf { r -> r.image == null || r.image.round == e.round && r.image.offsetMs == e.offsetMs }
        }

        fun history(events: List<GameEvent>): List<PublicVoteEntry> = events.mapNotNull { e ->
            forEvent(e)?.let { PublicVoteEntry(e, it) }
        }.sortedWith(compareBy<PublicVoteEntry> { it.event.round }
            .thenBy { it.event.wallClock.takeIf { time -> time > 0 } ?: it.event.offsetMs }
            .thenBy { it.record.sourceAt }.thenBy { it.event.id })

        /** A later occluded card is not zero and does not erase its earlier positive reading. */
        fun latestCounts(entries: List<PublicVoteEntry>): Map<Int, PublicVoteEntry> = buildMap {
            entries.forEach { entry -> entry.record.voteCounts.keys.forEach { put(it, entry) } }
        }
    }
}

data class PublicVoteEntry(val event: GameEvent, val record: PublicVoteRecord) {
    fun queryJson(): JSONObject = record.json(includeLocalImage = false).put("eventId", event.id)
        .put("round", event.round).put("offsetMs", event.offsetMs).put("evidenceSource", "OBSERVED")
        .put("evidenceImage", record.image?.let { JSONObject().put("eventId", event.id).put("localOnly", true)
            .put("round", it.round).put("offsetMs", it.offsetMs).put("sourceAt", it.sourceAt) } ?: JSONObject.NULL)
}
