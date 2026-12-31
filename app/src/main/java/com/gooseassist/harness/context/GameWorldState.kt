package com.gooseassist.harness.context

import com.gooseassist.harness.events.GameEvent

enum class GamePhase(val label: String) {
    IDLE("待机"),
    ROUND("回合中"),
    MEETING("会议中"),
    ENDED("对局结束"),
}

enum class WorldStateSource(val label: String) {
    LIVE("live"),
    ARCHIVE("archive"),
}

data class PlayerMemory(
    val key: String,
    val label: String,
    val lastSeenOffsetMs: Long,
    val lastArea: String?,
    val seenCount: Int,
)

data class AreaVisit(val area: String, val atMs: Long)

/**
 * 一场对局的当前世界状态。它是 Agent 的唯一事实入口：
 * 事件流 → World State → Context / Tools，而不是让 Agent 到处读散落的 Store。
 */
data class GameWorldState(
    val gameId: Long? = null,
    val phase: GamePhase = GamePhase.IDLE,
    val round: Int = 0,
    val roleId: String? = null,
    val currentArea: String? = null,
    val visits: List<AreaVisit> = emptyList(),
    val players: Map<String, PlayerMemory> = emptyMap(),
    val bodies: List<GameEvent> = emptyList(),
    val events: List<GameEvent> = emptyList(),
    val roundEventCount: Int = 0,
    val sessionEventCount: Int = 0,
    val updatedAt: Long = 0L,
    val source: WorldStateSource = WorldStateSource.LIVE,
    /** The old players/visits/bodies fields remain round-scoped compatibility projections. */
    val sessionPlayers: Map<PlayerKey, PlayerEntity> = emptyMap(),
    /** Full-session metadata also provides deduplication after the bounded event cache evicts a row. */
    val evidence: Map<String, EvidenceRecord> = emptyMap(),
    val revision: Long = 0,
    val schemaVersion: Int = 2,
    val areaUpdatedAt: EventTime? = null,
    val roleUpdatedAt: EventTime? = null,
    val startedAt: Long? = null,
    val playerUpdatedAt: Map<String, EventTime> = emptyMap(),
    val eventCountsByRound: Map<Int, Int> = emptyMap(),
    /** IDs only, to reject delayed starts of a session already replaced in this process. */
    val retiredGameIds: Set<Long> = emptySet(),
) {
    val rounds: List<Int>
        get() = (evidence.values.map { it.time.round } + events.map { it.round })
            .filter { it > 0 }.distinct().sorted()

    val latestRound: Int?
        get() = rounds.maxOrNull()

    companion object {
        val EMPTY = GameWorldState()
    }
}
