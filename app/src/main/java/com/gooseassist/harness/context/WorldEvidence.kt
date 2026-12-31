package com.gooseassist.harness.context

import com.gooseassist.harness.common.EvidenceSource
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import org.json.JSONArray

/** Offsets restart each round. Never compare offsets from different rounds directly. */
data class EventTime(val round: Int, val offsetMs: Long, val wallClock: Long, val eventId: String) : Comparable<EventTime> {
    override fun compareTo(other: EventTime): Int = compareValuesBy(this, other,
        { it.round }, { it.offsetMs }, { it.wallClock }, { it.eventId })
}

fun GameEvent.eventTime() = EventTime(round, offsetMs, wallClock, id)

/** Explicit first-person claim targets. The original note remains the authority for wording. */
data class StatementClaim(
    val kind: String,
    val value: String,
    val target: Int?,
    val scope: String,
)

data class StatementRecord(
    val speaker: Int?,
    val claims: List<StatementClaim>,
)

/** Metadata index, not another copy of the original note, image or audio. */
data class EvidenceRecord(
    val evidenceId: String,
    val gameId: Long?,
    val kind: GameEventKind,
    val time: EventTime,
    val source: EvidenceSource,
    val confidence: Float?,
    val relatedPlayers: Set<Int>,
    val contentType: String = kind.name,
    val schemaVersion: Int = 1,
    /** Speaker/target index only; a statement is still PLAYER_CLAIM, never an observation. */
    val statement: StatementRecord? = null,
)

data class PlayerKey(val gameId: Long, val playerNumber: Int)

/** The area is the label in the original observation, not a live or verified map position. */
data class PlayerSighting(
    val evidenceId: String,
    val time: EventTime,
    val reportedArea: String?,
    val perceptionMode: String,
)

/** Session projection. Claims, corpse candidates and skill deductions cannot set a true role or life state. */
data class PlayerEntity(
    val key: PlayerKey,
    val labels: Set<String> = emptySet(),
    val firstSeen: PlayerSighting? = null,
    val lastSeen: PlayerSighting? = null,
    val sightingEvidenceIds: Set<String> = emptySet(),
    val sightingsByRound: Map<Int, Int> = emptyMap(),
    /** Includes claims/skill/body references without promoting them to observations. */
    val evidenceIds: Set<String> = emptySet(),
) {
    val seenCount: Int get() = sightingEvidenceIds.size
}

internal fun playerNumber(label: String): Int? =
    Regex("^(1[0-5]|[1-9])号(?:·|\\s|$)").find(label.trim())?.groupValues?.get(1)?.toIntOrNull()

internal fun GameEvent.playerLabels(): List<String> = data["players"].orEmpty()
    .split('、').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun GameEvent.relatedPlayers(): Set<Int> = playerLabels().mapNotNull(::playerNumber).toSet() +
    data["relatedPlayers"].orEmpty().split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { n -> n in 1..15 } }

internal fun recordedArea(value: String?): String? = value?.trim()?.takeIf {
    it.isNotEmpty() && it != "未知区域" && it != "未知" && "待确认" !in it && "未确认" !in it
}

/** Reads the adapter-provided claim index without reparsing game-specific note formats. */
internal fun GameEvent.statementRecord(): StatementRecord? {
    val speaker = data["statementSpeaker"]?.toIntOrNull()?.takeIf { it in 1..15 }
    val claims = data["claims"]?.let { raw ->
        runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val claim = array.optJSONObject(index) ?: return@mapNotNull null
                StatementClaim(
                    kind = claim.optString("kind"),
                    value = claim.optString("value"),
                    target = if (claim.isNull("target")) null else claim.optInt("target").takeIf { it in 1..15 },
                    scope = claim.optString("scope"),
                )
            }
        }.getOrDefault(emptyList())
    }.orEmpty()
    return if (speaker == null && claims.isEmpty()) null else StatementRecord(speaker, claims)
}
