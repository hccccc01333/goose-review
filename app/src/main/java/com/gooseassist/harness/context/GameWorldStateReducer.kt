package com.gooseassist.harness.context

import com.gooseassist.harness.common.EvidenceSource
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind

/** Pure, session-scoped projection. Only direct observations update player sightings. */
object GameWorldStateReducer {
    val eventOrder: Comparator<GameEvent> = compareBy<GameEvent> { it.round }
        .thenBy { it.offsetMs }.thenBy { it.wallClock }.thenBy { it.id }

    fun apply(current: GameWorldState, event: GameEvent, maxEvents: Int = 2000): GameWorldState {
        require(maxEvents > 0) { "maxEvents must be positive" }
        val observed = event.source == EvidenceSource.OBSERVED
        val start = event.kind == GameEventKind.GAME_START && observed
        if (start && event.gameId == null && current.gameId != null) return current
        val newGame = start && (current.gameId != event.gameId || current.sessionEventCount == 0)
        // A foreign/unscoped observation cannot join a bound session. Only GAME_START switches it.
        if (!start && current.gameId != null && event.gameId != current.gameId) return current
        if (newGame && event.gameId in current.retiredGameIds) return current
        if (!newGame && event.id in current.evidence) return current

        var base = if (newGame) GameWorldState(
            gameId = event.gameId, phase = GamePhase.ROUND, round = 1,
            source = WorldStateSource.LIVE, startedAt = event.wallClock,
            retiredGameIds = current.retiredGameIds + listOfNotNull(current.gameId).filter { it != event.gameId },
        ) else current.copy(gameId = current.gameId ?: event.gameId)
        if (start && base.startedAt == null) base = base.copy(startedAt = event.wallClock)
        val previousCount = if (newGame) 0 else current.sessionEventCount
        // Explicit event.round is authoritative. Two notifications for round 2 must not create round 3.
        val nextRound = if (observed && event.kind != GameEventKind.GAME_END)
            event.round.coerceAtLeast(if (start) 1 else base.round) else base.round
        val advancedRound = nextRound > base.round
        if (advancedRound) base = base.copy(
            round = nextRound,
            phase = if (base.phase == GamePhase.ENDED) GamePhase.ENDED else GamePhase.ROUND,
            currentArea = null, visits = emptyList(), players = emptyMap(), bodies = emptyList(),
            areaUpdatedAt = null, playerUpdatedAt = emptyMap(), roundEventCount = 0,
        )
        val inRound = event.round == base.round || start && base.round == 1
        val time = event.eventTime()
        val isLatestArea = base.areaUpdatedAt?.let { time >= it } != false
        val area = recordedArea(event.data["area"])
        when (event.kind) {
            GameEventKind.GAME_START -> Unit // A repeated start of the same game never clears its memory.
            GameEventKind.ROUND_START, GameEventKind.MEETING_END -> Unit
            GameEventKind.MEETING_START -> if (observed && inRound && base.phase != GamePhase.ENDED)
                base = base.copy(phase = GamePhase.MEETING)
            GameEventKind.GAME_END -> if (observed && event.round >= base.round)
                base = base.copy(phase = GamePhase.ENDED)
            GameEventKind.ROOM_CHANGE -> if (observed && inRound) {
                val visited = area ?: recordedArea(event.note.removePrefix("【途经】"))
                if (visited != null) {
                    val visits = (base.visits + AreaVisit(visited, event.offsetMs))
                        .distinct().sortedWith(compareBy<AreaVisit> { it.atMs }.thenBy { it.area }).takeLast(200)
                    base = base.copy(visits = visits)
                    if (isLatestArea) base = base.copy(currentArea = visited, areaUpdatedAt = time)
                }
            }
            GameEventKind.ENCOUNTER -> {
                val labels = event.playerLabels()
                if (observed) {
                    if (inRound) {
                        val players = base.players.toMutableMap()
                        val updated = base.playerUpdatedAt.toMutableMap()
                        for (label in labels) {
                            val old = players[label]
                            val latest = updated[label]?.let { time >= it } != false
                            players[label] = PlayerMemory(label, label,
                                if (latest) event.offsetMs else old!!.lastSeenOffsetMs,
                                if (latest) area else old?.lastArea,
                                (old?.seenCount ?: 0) + 1)
                            if (latest) updated[label] = time
                        }
                        base = base.copy(players = players, playerUpdatedAt = updated)
                    }
                    val gameId = base.gameId
                    if (gameId != null) {
                        val players = base.sessionPlayers.toMutableMap()
                        for ((number, aliases) in labels.mapNotNull { label -> playerNumber(label)?.let { it to label } }
                            .groupBy({ it.first }, { it.second })) {
                            val key = PlayerKey(gameId, number)
                            val old = players[key] ?: PlayerEntity(key)
                            val sighting = PlayerSighting(event.id, time, area,
                                event.data["perceptionMode"] ?: "NOT_RECORDED")
                            players[key] = old.copy(
                                labels = old.labels + aliases,
                                firstSeen = if (old.firstSeen == null || time < old.firstSeen.time) sighting else old.firstSeen,
                                lastSeen = if (old.lastSeen == null || time > old.lastSeen.time) sighting else old.lastSeen,
                                sightingEvidenceIds = old.sightingEvidenceIds + event.id,
                                sightingsByRound = old.sightingsByRound + (event.round to ((old.sightingsByRound[event.round] ?: 0) + 1)),
                            )
                        }
                        base = base.copy(sessionPlayers = players)
                    }
                }
                if (observed && inRound && isLatestArea && area != null)
                    base = base.copy(currentArea = area, areaUpdatedAt = time)
            }
            GameEventKind.BODY_FOUND -> if (observed && inRound)
                base = base.copy(bodies = (base.bodies + event).sortedWith(eventOrder).takeLast(50))
            GameEventKind.ROLE_DETECTED, GameEventKind.ROLE_REVEALED ->
                if (event.source == EvidenceSource.OBSERVED && base.roleUpdatedAt?.let { time >= it } != false)
                    event.data["roleId"]?.takeIf { it.isNotBlank() }?.let {
                        base = base.copy(roleId = it, roleUpdatedAt = time)
                    }
            GameEventKind.OBSERVATION -> if (observed && inRound && isLatestArea && area != null)
                base = base.copy(currentArea = area, areaUpdatedAt = time)
            GameEventKind.ENCOUNTER_LEFT, GameEventKind.SPEECH,
            GameEventKind.TRANSCRIPT, GameEventKind.MANUAL_NOTE -> Unit
        }
        val relatedPlayers = event.relatedPlayers()
        base.gameId?.takeIf { relatedPlayers.isNotEmpty() }?.let { gameId ->
            val players = base.sessionPlayers.toMutableMap()
            for (number in relatedPlayers) {
                val key = PlayerKey(gameId, number)
                val player = players[key] ?: PlayerEntity(key)
                players[key] = player.copy(evidenceIds = player.evidenceIds + event.id)
            }
            base = base.copy(sessionPlayers = players)
        }
        val evidence = EvidenceRecord(event.id, base.gameId, event.kind, time, event.source,
            event.confidence, relatedPlayers, contentType = event.data["contentType"] ?: event.kind.name,
            statement = event.statementRecord())
        val countedRound = if (start) event.round.coerceAtLeast(1) else event.round
        val roundCounts = base.eventCountsByRound +
            (countedRound to ((base.eventCountsByRound[countedRound] ?: 0) + 1))
        return base.copy(
            events = (base.events + event).sortedWith(eventOrder).takeLast(maxEvents),
            evidence = base.evidence + (event.id to evidence),
            sessionEventCount = previousCount + 1,
            eventCountsByRound = roundCounts,
            roundEventCount = roundCounts[base.round] ?: 0,
            revision = (if (newGame) 0 else current.revision) + 1,
            updatedAt = maxOf(base.updatedAt, event.wallClock),
        )
    }
}
