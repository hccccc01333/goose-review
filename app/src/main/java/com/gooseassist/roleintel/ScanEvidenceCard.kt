package com.gooseassist.roleintel

import com.gooseassist.detect.CooldownChannel
import org.json.JSONArray
import org.json.JSONObject

/** A review-time link, never a cast detector. Keeps event time and original reading time separate. */
data class ScanEvidenceCard(
    val choice: ScanWindowChoice,
    val first: ScanSample,
    val last: ScanSample,
    val cooldownContext: List<IntelEntry>,
) {
    val anchorMs get() = choice.candidate?.event?.offsetMs ?: last.event.offsetMs
    val sameCaptureCooldown get()=cooldownContext.firstOrNull {sameCapture(choice.candidate ?: last,it)}
    fun json() = choice.json()
        .put("roleId", first.intel.roleId).put("gameId", first.event.gameId ?: JSONObject.NULL)
        .put("firstSnapshotMs", first.event.offsetMs).put("lastSnapshotMs", last.event.offsetMs)
        .put("contextAnchorMs", anchorMs).put("cooldownContextRadiusMs", ScanEvidenceCards.CONTEXT_RADIUS_MS)
        .put("candidateEventId", choice.candidate?.event?.id ?: JSONObject.NULL)
        .put("hasCandidateImage", choice.candidate?.intel?.image != null)
        .put("sameCaptureCooldownEventId",sameCaptureCooldown?.event?.id ?: JSONObject.NULL)
        .put("cooldownContext", JSONArray(cooldownContext.map { row ->
            val cd = row.intel.cooldown!!
            cd.json().put("eventId", row.event.id).put("recordedOffsetMs", row.event.offsetMs)
                .put("recordDeltaMs", row.event.offsetMs - anchorMs)
                .put("readingDeltaMs", cd.observedOffsetMs - anchorMs)
                .put("origin", row.intel.origin.name).put("hasEvidenceImage", row.intel.image != null)
                .put("sourceAlignment",if(sameCapture(choice.candidate ?: last,row))"SAME_CAPTURE_TIMESTAMP_AND_SEQUENCE" else "TEMPORAL_CONTEXT_ONLY")
        }))
        .put("association", "TEMPORAL_CONTEXT_ONLY")
        .put("limits", "时间邻近仅供回看，不证明同一次施放或成功使用。CD读数属于observedOffsetMs，状态记录属于recordedOffsetMs；UNKNOWN及推算结束不能当作画面已就绪。缺少附近读数时保持未知；不补算实际施放时间、次数或完整红点人数。")
    companion object {
        fun sameCapture(sample: ScanSample,row: IntelEntry): Boolean {
            val cd=row.intel.cooldown ?: return false
            return sample.event.gameId!=null && row.event.gameId==sample.event.gameId && row.event.round==sample.event.round &&
                row.intel.roleId==sample.intel.roleId && row.intel.target==null && cd.label=="扫描" && cd.channel==CooldownChannel.ABILITY &&
                row.intel.origin==IntelOrigin.SCREEN && cd.status in setOf(CooldownStatus.COUNTDOWN,CooldownStatus.ZERO_OBSERVED) &&
                sample.capture?.sourceSequence==cd.sourceSequence && sample.event.offsetMs==cd.observedOffsetMs
        }
    }
}

object ScanEvidenceCards {
    // Review search radius, not a skill duration or an observation freshness promise.
    const val CONTEXT_RADIUS_MS = 10000L
    fun build(samples: List<ScanSample>, entries: List<IntelEntry>): List<ScanEvidenceCard> =
        samples.groupBy { listOf(it.event.gameId, it.event.round, it.intel.roleId, it.windowId, it.snapshot.markerStyle) }.values.map { group ->
            val rows = group.sortedBy { it.event.offsetMs }
            val choice = ScanWindowSelection.choose(rows, entries).single()
            val first = rows.first(); val last = rows.last()
            val at = choice.candidate?.event?.offsetMs ?: last.event.offsetMs
            val nearby = entries.filter { row ->
                val cd = row.intel.cooldown
                first.event.gameId != null && row.event.gameId == first.event.gameId && row.event.round == first.event.round && row.intel.roleId == first.intel.roleId &&
                    row.intel.kind == IntelKind.COOLDOWN && row.intel.target == null && cd != null && cd.label == "扫描" &&
                    cd.channel == CooldownChannel.ABILITY && row.intel.origin in setOf(IntelOrigin.SCREEN, IntelOrigin.DERIVED) &&
                    row.event.offsetMs >= 0 && cd.observedOffsetMs <= row.event.offsetMs &&
                    distance(row.event.offsetMs, at) <= CONTEXT_RADIUS_MS && distance(cd.observedOffsetMs, at) <= CONTEXT_RADIUS_MS
            }.sortedWith(compareBy<IntelEntry> { it.event.offsetMs }.thenBy { it.event.id })
            val before = nearby.lastOrNull { it.event.offsetMs <= at }
            val after = nearby.firstOrNull { it.event.offsetMs > at }
            val exact=nearby.firstOrNull {ScanEvidenceCard.sameCapture(choice.candidate ?: last,it)}
            ScanEvidenceCard(choice, first, last, listOfNotNull(exact,before, after).distinctBy {it.event.id})
        }.sortedWith(compareBy<ScanEvidenceCard> { it.first.event.round }.thenBy { it.first.event.offsetMs })
    private fun distance(a: Long, b: Long) = if (a >= b) a - b else b - a
}
