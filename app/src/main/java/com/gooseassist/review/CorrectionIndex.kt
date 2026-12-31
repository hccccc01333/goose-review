package com.gooseassist.review

import com.gooseassist.harness.events.GameEvent
import org.json.JSONObject

/** One source record's append-only revision chain. The original source is never replaced. */
data class CorrectionChain(val sourceKey: String, val history: List<ReviewCorrection>) {
    init {
        require(history.isNotEmpty() && history.all { it.source.sourceKey == sourceKey })
    }

    val head: ReviewCorrection get() = history.last()
    val active: ReviewCorrection? get() = head.takeIf { it.action == ReviewAction.CORRECT }
    val suppressed: Boolean get() = active?.finding == ReviewFinding.FALSE_POSITIVE
    val correctedNumber: Int? get() = active?.expected?.number
    val correctedPosition: ReviewPosition? get() = active?.expected?.position
    val correctedSkillResult: String? get() = active?.expected?.skillResult

    fun json(): JSONObject = JSONObject()
        .put("sourceKey", sourceKey)
        .put("revisionCount", history.size)
        .put("headId", head.id)
        .put("headAction", head.action.name)
        .put("suppressed", suppressed)
        .put("active", active?.let { correction ->
            JSONObject().put("id", correction.id)
                .put("finding", correction.finding.name)
                .put("expected", correction.expected.json())
                .put("reason", correction.reason)
                .put("basis", correction.basis.name)
                .put("authoredAt", correction.authoredAt)
        } ?: JSONObject.NULL)
}

/**
 * Binds correction source keys to the events already in this game. Only the frozen fingerprint
 * produced by [ReviewSource.fromGameEvent] is accepted; no correction is guessed from similar text.
 */
class CorrectionIndex private constructor(
    val chains: Map<String, CorrectionChain>,
    val byEventId: Map<String, CorrectionChain>,
    val revision: String,
) {
    val suppressedEventIds: Set<String> get() = byEventId.filterValues { it.suppressed }.keys

    fun forEvent(eventId: String): CorrectionChain? = byEventId[eventId]

    fun forSourceKey(sourceKey: String): CorrectionChain? = chains[sourceKey]

    companion object {
        fun build(ledger: ReviewLedger, events: List<GameEvent>): CorrectionIndex {
            val chains = ledger.revisions.groupBy { it.source.sourceKey }
                .mapValues { (key, rows) -> CorrectionChain(key, rows) }
            if (chains.isEmpty()) return CorrectionIndex(chains, emptyMap(), ledger.revision)
            val byEvent = buildMap {
                events.forEach { event ->
                    val source = ReviewSource.fromGameEvent(event) ?: return@forEach
                    chains[source.sourceKey]?.let { chain -> put(event.id, chain) }
                }
            }
            return CorrectionIndex(chains, byEvent, ledger.revision)
        }
    }
}
