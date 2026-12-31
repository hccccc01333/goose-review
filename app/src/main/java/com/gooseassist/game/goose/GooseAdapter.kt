package com.gooseassist.game.goose

import com.gooseassist.assist.EncounterEventKind
import com.gooseassist.assist.EncounterNote
import com.gooseassist.assist.EventType
import com.gooseassist.assist.MeetingRecord
import com.gooseassist.assist.MeetingMarkRecord
import com.gooseassist.assist.PublicVoteRecord
import com.gooseassist.assist.RoundEvent
import com.gooseassist.assist.SelfLifeRecord
import com.gooseassist.assist.RoundRoutes
import com.gooseassist.game.GameAdapter
import com.gooseassist.harness.common.EvidenceSource
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind

/**
 * 鹅鸭杀事件适配器。只做确定性分类，不推断玩家意图。
 * 现有 EventType 继续服务 UI/DB；GameEvent 是 Agent 与 World State 的统一入口。
 */
object GooseAdapter : GameAdapter<RoundEvent> {

    override val gameKey: String = "goose"

    override fun toGameEvent(event: RoundEvent, gameId: Long?): GameEvent {
        val (kind, data) = classify(event)
        val intel = com.gooseassist.roleintel.RoleIntel.read(event.note)
        val combat = com.gooseassist.assist.CombatNote.parse(event.note)
        val meeting = if (event.type == EventType.MANUAL_NOTE) MeetingRecord.read(event.note) else null
        val life = if (event.type == EventType.MANUAL_NOTE) SelfLifeRecord.read(event.note) else null
        val mark = if (event.type == EventType.MANUAL_NOTE) MeetingMarkRecord.read(event.note) else null
        val publicVotes = if (event.type == EventType.OBSERVE) PublicVoteRecord.read(event.note)?.takeIf {
            it.image == null || it.image.round == event.roundIndex && it.image.offsetMs == event.offsetMs
        } else null
        val speaker = if (event.type == EventType.TRANSCRIPT)
            Regex("^(1[0-5]|[1-9])号(?:[·\\s][^：:]+)?[：:]").find(event.note.substringBefore('\n'))
                ?.groupValues?.get(1)?.toIntOrNull() else null
        val subject = combat?.subject?.let { Regex("^(1[0-5]|[1-9])号").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val source = when {
            event.type == EventType.OBSERVE && com.gooseassist.assist.RecallCard.read(event.note)!=null -> EvidenceSource.INFERRED
            publicVotes != null -> EvidenceSource.OBSERVED
            meeting != null || life != null || mark != null -> EvidenceSource.PLAYER_CLAIM
            intel?.origin in setOf(com.gooseassist.roleintel.IntelOrigin.VISION_MODEL,
                com.gooseassist.roleintel.IntelOrigin.DERIVED) -> EvidenceSource.INFERRED
            event.type == EventType.TRANSCRIPT -> EvidenceSource.PLAYER_CLAIM
            intel?.origin in setOf(
                com.gooseassist.roleintel.IntelOrigin.MANUAL, com.gooseassist.roleintel.IntelOrigin.VOICE,
            ) -> EvidenceSource.PLAYER_CLAIM
            intel?.origin == com.gooseassist.roleintel.IntelOrigin.SCREEN -> EvidenceSource.OBSERVED
            // This legacy type also contains generated summaries. Its provenance cannot be inferred from its name.
            event.type == EventType.MANUAL_NOTE -> EvidenceSource.UNKNOWN
            else -> EvidenceSource.OBSERVED
        }
        val preliminary = GameEvent(
            id = "${gameId ?: "live"}:${event.sourceEventId ?: event.id}",
            gameId = gameId,
            kind = kind,
            round = event.roundIndex,
            offsetMs = event.offsetMs,
            wallClock = event.wallClock,
            note = event.note,
            source = source,
            data = data,
        )
        // Index explicit first-person targets here, not in the world reducer: note formats stay game-specific.
        val claims = if (event.type == EventType.TRANSCRIPT)
            com.gooseassist.roleintel.RoleIntelAnalysis.claims(preliminary, emptyMap()) else emptyList()
        val claimTargets = claims.mapNotNull { it.target }.toSet()
        val meetingTargets = (meeting?.eliminated.orEmpty() + meeting?.voteCounts?.keys.orEmpty())
            .filter { it in 1..15 }.toSet()
        val related = (listOfNotNull(intel?.target, speaker, subject, mark?.number) + claimTargets + meetingTargets + publicVotes?.voteCounts.orEmpty().keys +
            intel?.localScan?.points.orEmpty().mapNotNull { it.number }).filter { it in 1..15 }.toSet()
        val metadata = buildMap {
            putAll(data)
            put("eventType", event.type.name)
            if (related.isNotEmpty()) put("relatedPlayers", related.sorted().joinToString(","))
            if (speaker != null) put("statementSpeaker", speaker.toString())
            if (claimTargets.isNotEmpty()) put("claimTargets", claimTargets.sorted().joinToString(","))
            if (claims.isNotEmpty()) put("claims", org.json.JSONArray().apply {
                claims.forEach { claim -> put(org.json.JSONObject().put("kind", claim.kind.name)
                    .put("value", claim.value).put("target", claim.target ?: org.json.JSONObject.NULL)
                    .put("scope", claim.scope.name)) }
            }.toString())
            if (publicVotes != null) {
                put("contentType", "PUBLIC_VOTES")
                put("meetingSource", PublicVoteRecord.SOURCE)
                put("outcomeConfirmed", "false")
            } else if (mark != null) {
                put("contentType", "PLAYER_MARK")
                put("markPlayer", mark.number.toString())
            } else if (life != null) {
                put("contentType", "SELF_LIFE")
                put("selfLifeState", life.state.name)
                put("lifeSource", life.source)
            } else if (meeting != null) {
                put("contentType", "MEETING_RESULT")
                put("meetingOutcome", meeting.outcome.name)
                put("meetingSource", meeting.source)
                if (meeting.eliminated.isNotEmpty())
                    put("meetingEliminated", meeting.eliminated.sorted().joinToString(","))
                if (meeting.voteCounts.isNotEmpty())
                    put("meetingVoteTargets", meeting.voteCounts.keys.sorted().joinToString(","))
            } else if (intel != null) put("contentType", "SKILL_RESULT")
            else if (combat != null) put("contentType", if (combat.kind == "出刀") "OWN_KILL" else "BODY_OBSERVATION")
            event.sourceEventId?.let { put("sourceEventId", it) }
        }
        return preliminary.copy(data = metadata)
    }

    private fun classify(event: RoundEvent): Pair<GameEventKind, Map<String, String>> = when (event.type) {
        EventType.GAME_START -> GameEventKind.GAME_START to emptyMap()
        EventType.MEETING_START -> GameEventKind.MEETING_START to emptyMap()
        EventType.MEETING_END -> GameEventKind.ROUND_START to emptyMap()
        EventType.BODY_FOUND -> GameEventKind.BODY_FOUND to emptyMap()
        EventType.GAME_END -> GameEventKind.GAME_END to emptyMap()
        EventType.SPEECH -> GameEventKind.SPEECH to emptyMap()
        EventType.TRANSCRIPT -> GameEventKind.TRANSCRIPT to emptyMap()
        EventType.MANUAL_NOTE -> GameEventKind.MANUAL_NOTE to emptyMap()
        EventType.OBSERVE -> classifyObservation(event.note)
    }

    private fun classifyObservation(note: String): Pair<GameEventKind, Map<String, String>> {
        EncounterNote.parse(note)?.let { encounter ->
            val data = buildMap {
                put("players", encounter.players.joinToString("、"))
                put("area", encounter.area)
                put("encounterKind", encounter.kind.name)
                put("perceptionMode", com.gooseassist.assist.SpatialEvidence.read(note)?.perceptionMode ?: "NOT_RECORDED")
            }
            val kind = if (encounter.kind == EncounterEventKind.LEFT) {
                GameEventKind.ENCOUNTER_LEFT
            } else {
                GameEventKind.ENCOUNTER
            }
            return kind to data
        }
        if (note.startsWith(RoundRoutes.PREFIX)) {
            val area = note.removePrefix(RoundRoutes.PREFIX).trim()
            return GameEventKind.ROOM_CHANGE to if (area.isEmpty()) emptyMap() else mapOf("area" to area)
        }
        val visualArea = note.removePrefix(VISUAL_AREA_PREFIX).trim()
        if (note.startsWith(VISUAL_AREA_PREFIX) && visualArea.isNotEmpty()) {
            return GameEventKind.OBSERVATION to mapOf("area" to visualArea)
        }
        return GameEventKind.OBSERVATION to emptyMap()
    }

    private const val VISUAL_AREA_PREFIX = "【视觉】区域："
}
