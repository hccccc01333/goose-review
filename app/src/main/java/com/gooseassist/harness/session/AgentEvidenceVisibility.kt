package com.gooseassist.harness.session

import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.SelfLifeStatus
import com.gooseassist.review.ReviewLedger
import org.json.JSONObject

/** Shared by providers and the final snapshot gate; all evidence channels obey the same boundary. */
object AgentEvidenceVisibility {
    private fun restricted(life: SelfLifeStatus, source: String) = source == "live" && life.isDead

    fun route(points: List<RoutePoint>, life: SelfLifeStatus, source: String): List<RoutePoint> =
        if (restricted(life, source)) points.filterNot { life.isAfter(it.round, it.offsetMs, it.wallClock) } else points

    fun navigation(evidence: NavigationEvidence, life: SelfLifeStatus, source: String): NavigationEvidence {
        if (!restricted(life, source)) return evidence
        val sightings = evidence.sightings.filterNot { row ->
            // A retained screenshot can belong to an earlier sample; only use an exactly bound source time.
            val image = row.spatial.image?.takeIf { it.round == row.round && it.offsetMs == row.offsetMs }
            life.isAfter(row.round, row.offsetMs, image?.sourceAt ?: 0)
        }
        // Global scale has no capture timestamp; per-record calibrations remain in each sighting.
        return NavigationEvidence(sightings, scale = null)
    }

    fun corrections(ledger: ReviewLedger, gameId: Long?, life: SelfLifeStatus, source: String): ReviewLedger =
        ledger.copy(revisions = ledger.revisions.filter { correction ->
            val original = correction.source
            original.gameId == gameId && (!restricted(life, source) || !life.isAfter(
                original.round, original.offsetMs,
                runCatching { JSONObject(original.originalJson).optLong("wallClock", 0) }.getOrDefault(0),
            ))
        })
}
