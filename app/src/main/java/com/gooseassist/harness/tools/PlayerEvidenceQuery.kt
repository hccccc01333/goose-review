package com.gooseassist.harness.tools

import com.gooseassist.assist.CombatNote
import com.gooseassist.assist.EncounterEventKind
import com.gooseassist.assist.EncounterNote
import com.gooseassist.assist.EvidenceImage
import com.gooseassist.assist.MeetingRecord
import com.gooseassist.assist.MeetingMarkRecord
import com.gooseassist.assist.PublicVoteRecord
import com.gooseassist.assist.SpatialEvidence
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.roleintel.ClaimKind
import com.gooseassist.roleintel.IntelOrigin
import com.gooseassist.roleintel.RoleIntel
import com.gooseassist.roleintel.RoleIntelAnalysis
import org.json.JSONArray
import org.json.JSONObject

/**
 * Deterministic player evidence rows shared by the Agent tool and the native archive.
 * Nothing here promotes a statement, scan candidate or corpse candidate into an observation.
 */
object PlayerEvidenceQuery {
    fun records(
        events: List<GameEvent>,
        roles: Map<String, String>,
        player: Int,
        corrections: CorrectionIndex? = null,
        check: () -> Unit = {},
    ): List<JSONObject> {
        return collect(events, roles, setOf(player), corrections, check)[player].orEmpty()
    }

    /** Per projection, never a process-global cache: a new history or review creates a new index. */
    fun index(events: List<GameEvent>, roles: Map<String, String>,
              corrections: CorrectionIndex? = null, check: () -> Unit = {}): Map<Int, List<JSONObject>> =
        collect(events, roles, (1..15).toSet(), corrections, check)

    private fun collect(events: List<GameEvent>, roles: Map<String, String>, players: Set<Int>,
                        corrections: CorrectionIndex?, check: () -> Unit): Map<Int, List<JSONObject>> {
        val rows = linkedMapOf<Int, MutableList<JSONObject>>()
        check()
        for (event in events) {
            check()
            val decoded = decode(event, roles) ?: continue
            val review = corrections?.forEvent(event.id)
            for (player in decoded.players) {
                if (player !in players) continue
                val row = decoded.row(player)
                review?.let { row.put("review", it.json()) }
                rows.getOrPut(player) { mutableListOf() }.add(row)
            }
        }
        return rows.mapValues { it.value.toList() }
    }

    private class Decoded(val players: Set<Int>, val row: (Int) -> JSONObject)

    private fun decode(event: GameEvent, roles: Map<String, String>): Decoded? {
        PublicVoteRecord.forEvent(event)?.let { votes ->
            return Decoded(votes.voteCounts.keys) { player ->
                base(event, "PUBLIC_VOTE_COUNT", FactSource.OBSERVED, "公布画面：${player}号 ${votes.voteCounts.getValue(player)}票（最终放逐未确认）", votes.image)
                    .put("publicVoteCount", votes.voteCounts.getValue(player)).put("outcomeConfirmed", false)
                    .put("recordedSource", PublicVoteRecord.SOURCE).put("reader", PublicVoteRecord.READER)
            }
        }
        MeetingMarkRecord.read(event.note)?.let { mark ->
            return Decoded(setOf(mark.number)) {
                base(event, "PLAYER_MARK", FactSource.PLAYER_CLAIM, mark.summary(), null)
                    .put("label", mark.label ?: JSONObject.NULL).put("active", mark.label != null)
                    .put("recordedSource", MeetingMarkRecord.SOURCE)
            }
        }
        val intel = RoleIntel.read(event.note)
        if (intel != null) {
            val pins = intel.localScan?.points.orEmpty().filter { it.number != null }
                .groupBy { it.number!! }.mapNotNull { (number, points) ->
                    points.singleOrNull()?.let { number to it }
                }.toMap()
            val players = (pins.keys + listOfNotNull(intel.target)).filter { it in 1..15 }.toSet()
            val source = when (intel.origin) {
                IntelOrigin.SCREEN -> FactSource.OBSERVED
                IntelOrigin.MANUAL, IntelOrigin.VOICE -> FactSource.PLAYER_CLAIM
                IntelOrigin.VISION_MODEL, IntelOrigin.DERIVED -> FactSource.INFERRED
            }
            return Decoded(players) { player ->
                val pin = pins[player]
                val row = base(event, if (pin == null) "SKILL_RESULT" else "SCAN_PIN", source,
                    if (pin == null) "${player}号 · ${intel.kind.label}：${intel.result}" else "扫描号码${player}号（${intel.origin.label}，需核对原图）", intel.image)
                    .put("roleId", intel.roleId).put("intelKind", intel.kind.name).put("origin", intel.origin.name)
                    .put("target", player).put("rulesVersion", intel.rulesVersion).put("mode", intel.mode)
                if (pin != null) {
                    val scan = intel.localScan!!
                    val projected = scan.mapFit.project(pin.x, pin.y)
                    row.put("scanPin", pin.json()).put("sourceSpace", "source_image_pixels")
                        .put("sourceWidth", scan.sourceWidth).put("sourceHeight", scan.sourceHeight)
                        .put("mapReference", "mother_goose_reference_v2")
                        .put("mapPoint", projected?.let { (x, y) -> JSONObject().put("x", x).put("y", y).put("space", "reference_normalized") })
                        .put("locationBasis", "INDEPENDENT_SCAN_MAP_FIT")
                } else row.put("result", intel.result).put("metric", intel.metric?.json()).put("effect", intel.effect?.json())
                    .put("reportedArea", intel.area).put("locationBasis", "SKILL_RECORD_ONLY")
                row
            }
        }
        EncounterNote.parse(event.note)?.let { encounter ->
            val players = encounter.players.mapNotNull(::number).toSet()
            if (players.isEmpty()) return null
            val spatial = SpatialEvidence.read(event.note)
            val departure = encounter.kind == EncounterEventKind.LEFT
            val kind = when {
                departure -> "DEPARTURE"
                spatial == null -> "SIGHTING_MODE_UNKNOWN"
                spatial.perceptionMode == "NORMAL" -> "SIGHTING"
                else -> "SPECIAL_SIGHTING"
            }
            // A group note has no per-player geometry binding. Never assign its one target to everyone.
            val point = if (!departure && encounter.players.size == 1) spatial?.project(null, null) else null
            return Decoded(players) { player ->
                val row = base(event, kind, event.source,
                    "${player}号 · ${encounter.kind.label} · ${encounter.area}", spatial?.image)
                    .put("reportedArea", encounter.area).put("encounterKind", encounter.kind.name)
                    .put("perceptionMode", spatial?.perceptionMode ?: "NOT_RECORDED")
                row.put("mapPoint", point?.let { JSONObject().put("x", it.x).put("y", it.y)
                    .put("errorPixels", it.errorPixels).put("approximate", it.approximate).put("space", "reference_normalized").put("mapId", it.mapId) })
                    .put("locationBasis", if (point == null) "RECORDED_AREA_ONLY" else "TARGET_PROJECTION")
            }
        }
        CombatNote.parse(event.note)?.let { combat ->
            val target = number(combat.subject) ?: return null
            val spatial = SpatialEvidence.read(event.note)
            val kill = combat.kind == "出刀"
            return Decoded(setOf(target)) { player ->
                base(event, if (kill) "OWN_KILL" else "BODY", event.source,
                    if (kill) "本人对${player}号出刀 · ${combat.area}" else "${combat.subject} · ${combat.area}", spatial?.image)
                    .put("reportedArea", combat.area).put("detail", combat.evidence)
                    .put("identityStatus", if (kill) "OWN_KILL_TARGET" else if ("已确认" in combat.subject) "RECORDED_CONFIRMED_BODY" else "UNCONFIRMED_BODY")
                    .put("locationBasis", if (kill) "OWN_KILL_LOCATION_NOT_VICTIM_LOCATION" else "RECORDED_BODY_AREA")
            }
        }
        MeetingRecord.read(event.note)?.let { meeting ->
            return Decoded(meeting.eliminated + meeting.voteCounts.keys) { player ->
                base(event, "MEETING_RESULT", FactSource.PLAYER_CLAIM,
                    "公开结果：${meeting.summary()}", null)
                    .put("meetingOutcome", meeting.outcome.name)
                    .put("eliminatedByPublicResult", player in meeting.eliminated)
                    .put("publicVoteCount", meeting.voteCounts[player] ?: JSONObject.NULL)
                    .put("recordedSource", meeting.source)
            }
        }
        if (event.kind != GameEventKind.TRANSCRIPT) return null
        val speaker = SPEAKER.find(event.note.substringBefore('\n')) ?: return null
        val speakerNumber = speaker.groupValues[1].toInt()
        val claims = RoleIntelAnalysis.claims(event, roles)
        val players = (setOf(speakerNumber) + claims.flatMap { listOfNotNull(it.player, it.target) }).toSet()
        return Decoded(players) { player ->
            val related = claims.filter { it.player == player || it.target == player }
            base(event, "STATEMENT", FactSource.PLAYER_CLAIM,
                "${speakerNumber}号说：${speaker.groupValues[2].trim()}", null)
                .put("speaker", speakerNumber).put("relation", if (speakerNumber == player) "SPEAKER" else "REPORTED_SKILL_TARGET")
                .put("claims", JSONArray().apply { related.forEach { c -> put(JSONObject().put("kind", c.kind.name)
                    .put("value", if (c.kind == ClaimKind.ROLE) roles[c.value] ?: c.value else c.value)
                    .put("target", c.target).put("scope", c.scope.name)) } })
        }
    }

    private fun base(event: GameEvent, kind: String, source: FactSource, summary: String, image: EvidenceImage?) =
        JSONObject().put("eventId", event.id).put("round", event.round).put("offsetMs", event.offsetMs)
            .put("kind", kind).put("source", source.name).put("summary", summary)
            .put("evidenceImage", image?.let { JSONObject().put("eventId", event.id).put("localOnly", true)
                .put("round", it.round).put("offsetMs", it.offsetMs).put("sourceAt", it.sourceAt) })

    private val NUMBER = Regex("^(1[0-5]|[1-9])号")
    private val SPEAKER = Regex("^(1[0-5]|[1-9])号(?:[·\\s][^：:]+)?[：:](.+)$")
    private fun number(text: String): Int? = NUMBER.find(text)?.groupValues?.get(1)?.toIntOrNull()
}
