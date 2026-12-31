package com.gooseassist.harness.session

import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.RoundEvent
import com.gooseassist.assist.SelfLifePolicy
import com.gooseassist.assist.SelfLifeResolver
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.Phase
import com.gooseassist.game.goose.GooseWorldState
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.harness.context.GamePhase
import com.gooseassist.harness.context.GameWorldState
import com.gooseassist.harness.context.GameWorldStateStore
import com.gooseassist.harness.context.WorldStateSource
import com.gooseassist.harness.events.GameEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 生产中使用的数据源：World State 优先；为空时从实时记录或 Room/路线档案回放并 hydrate。
 * 所有读取只涉及本地结构化记录，不包含画面、音频或网络数据。
 */
class GooseAgentSessionProvider(
    private val liveEvents: () -> List<RoundEvent> = { AssistRuntime.events.value },
    private val liveRoute: () -> List<RoutePoint> = { AssistRuntime.continuousRoute.allPoints() },
    private val currentGameId: () -> Long? = { ServiceLocator.gameRepository.currentGameId.value },
    private val archivedEvents: suspend (Long) -> List<RoundEvent> = { gameId ->
        ServiceLocator.gameRepository.eventsOf(gameId).first().mapNotNull { entity ->
            val type = EventType.entries.firstOrNull { it.name == entity.type } ?: return@mapNotNull null
            RoundEvent(
                id = entity.id,
                type = type,
                roundIndex = entity.roundIndex,
                offsetMs = entity.offsetMs,
                wallClock = entity.wallClock,
                note = entity.note,
                sourceEventId = entity.sourceEventId,
            )
        }
    },
    private val archivedRoute: suspend (Long) -> List<RoutePoint> = { gameId ->
        ServiceLocator.routeArchiveStore.load(gameId)?.points.orEmpty()
    },
    private val latestArchiveId: () -> Long? = { ServiceLocator.routeArchiveStore.gameIds().maxOrNull() },
    private val worldState: GameWorldStateStore = ServiceLocator.worldState,
    private val reviewed: suspend (Long) -> com.gooseassist.review.ReviewLedger = { id ->
        withContext(Dispatchers.IO) { ServiceLocator.reviewCorrections.read(id) }
    },
    private val archivedRole: suspend (Long) -> String? = { id ->
        withContext(Dispatchers.IO) { ServiceLocator.gameRepository.gameById(id).first()?.myRole }
    },
    private val currentSelfNumber: () -> Int? = { AssistRuntime.selfNumber.value?.toIntOrNull() },
    private val archivedNavigation: suspend (Long) -> NavigationEvidence = { id ->
        if (!ServiceLocator.hasRouteArchives()) NavigationEvidence() else withContext(Dispatchers.IO) {
            ServiceLocator.routeArchiveStore.load(id).let { NavigationEvidence(it?.sightings.orEmpty(), it?.projectionScale) }
        }
    },
    private val liveNavigation: () -> NavigationEvidence = {
        NavigationEvidence(AssistRuntime.sightings.value, AssistRuntime.projectionScale.value)
    },
) : AgentSessionProvider {
    /** Archive queries never hydrate the store subscribed to live capture. */
    private val archiveWorldState = GameWorldStateStore()

    override suspend fun navigationEvidence(): NavigationEvidence {
        val state = ensureWorldState()
        return navigationFor(state, selfLife(state, allEvents(state)))
    }

    private suspend fun navigationFor(state: GameWorldState, life: com.gooseassist.assist.SelfLifeStatus): NavigationEvidence {
        val id = state.gameId ?: return NavigationEvidence()
        val saved = archivedNavigation(id)
        val active = state.source == WorldStateSource.LIVE
        val current = if (active) liveNavigation() else NavigationEvidence()
        val sightings = (current.sightings + saved.sightings)
            .distinctBy { Triple(it.round, it.number, it.offsetMs) }
        return AgentEvidenceVisibility.navigation(NavigationEvidence(sightings, current.scale ?: saved.scale),
            life, querySource(state))
    }

    override suspend fun frozenView(): AgentSessionProvider {
        val before = context()
        val state = ensureWorldState()
        require(state.gameId == before.gameId && querySource(state) == before.source) { "对局已切换，请重新查询。" }
        // The metadata index survives cache eviction. Do not import later Room rows into this pinned revision.
        val rows = allEvents(state).filter { it.id in state.evidence }
        require(rows.size == state.sessionEventCount) { "本局历史尚未完整同步，请稍后重试。" }
        val life = selfLife(state, rows)
        val source = querySource(state)
        val observations = SelfLifePolicy.liveVisible(rows, life, source).toList()
        val positions = visibleRoute(state, life).toList()
        val reviews = visibleReviews(state, life).let { it.copy(revisions = it.revisions.toList(), errors = it.errors.toList()) }
        val navigation = navigationFor(state, life).let { it.copy(sightings = it.sightings.toList()) }
        val after = context()
        require(SessionSnapshot.sameLease(before, after) && before.selfLife == life && before.reviewRevision == reviews.revision) {
            "对局、轮次或纠错已变化，请重新查询。"
        }
        val frozen = before.copy(worldRevision = state.revision, eventCount = observations.size,
            routePointCount = positions.size, reviewRevision = reviews.revision)
        return object : AgentSessionProvider {
            override suspend fun context() = frozen
            override suspend fun events(round: Int?) = observations.filter { round == null || it.round == round }
            override suspend fun route(round: Int?) = positions.filter { round == null || it.round == round }
            override suspend fun reviewCorrections() = reviews
            override suspend fun navigationEvidence() = navigation
        }
    }

    override suspend fun reviewCorrections(): com.gooseassist.review.ReviewLedger {
        val state = ensureWorldState()
        return visibleReviews(state, selfLife(state, allEvents(state)))
    }

    override suspend fun context(): AgentSessionContext {
        val state = ensureWorldState()
        val rows = allEvents(state)
        val life = selfLife(state, rows)
        val source = querySource(state)
        val visible = SelfLifePolicy.liveVisible(rows, life, source)
        val points = visibleRoute(state, life)
        val rounds = (visible.map { it.round } + points.map { it.round })
            .filter { it > 0 }
            .distinct()
            .sorted()
        val timer = AssistRuntime.timer.value
        val sessionRole = if (state.source == WorldStateSource.ARCHIVE) {
            state.gameId?.let { archivedRole(it) }
        } else state.roleId ?: AssistRuntime.currentRoleId.value.takeIf { state.gameId == currentGameId() }
        val phase = when {
            state.source == WorldStateSource.ARCHIVE && !timer.serviceRunning -> "存档回放"
            state.phase == GamePhase.IDLE -> phaseLabel(timer.phase)
            else -> state.phase.label
        }
        val gameId = state.gameId ?: currentGameId() ?: latestArchiveId()
        val reviewRevision = gameId?.let { visibleReviews(state, life).revision }
        return AgentSessionContext(
            gameId = gameId,
            phase = phase,
            serviceRunning = timer.serviceRunning,
            rounds = rounds,
            latestRound = rounds.maxOrNull(),
            roleId = sessionRole,
            eventCount = visible.size,
            routePointCount = points.size,
            source = source,
            worldRevision = state.revision,
            reviewRevision = reviewRevision,
            selfLife = life,
        )
    }

    override suspend fun events(round: Int?): List<GameEvent> {
        val state = ensureWorldState()
        val rows = allEvents(state)
        val visible = SelfLifePolicy.liveVisible(rows, selfLife(state, rows), querySource(state))
        return visible.filter { round == null || it.round == round }
    }

    private suspend fun allEvents(state: GameWorldState): List<GameEvent> {
        // World State is a bounded context cache; historical skill evidence must survive eviction.
        val rows = if (state.sessionEventCount > state.events.size) {
            val live = liveEvents()
            if (state.source == WorldStateSource.LIVE && live.size >= state.sessionEventCount)
                live.map { GooseAdapter.toGameEvent(it, state.gameId) }
            else state.gameId?.let { id ->
                (withContext(Dispatchers.IO) { archivedEvents(id) }.map { GooseAdapter.toGameEvent(it, id) } + state.events)
            } ?: state.events
        } else state.events
        val distinct = rows.filter { it.gameId == state.gameId }.distinctBy { it.id }
        require(distinct.size >= state.sessionEventCount) { "本局历史尚未完整同步，请稍后重试。" }
        return distinct
    }

    override suspend fun route(round: Int?): List<RoutePoint> {
        val state = ensureWorldState()
        val life = selfLife(state, allEvents(state))
        val points = visibleRoute(state, life)
        return if (round == null) points else points.filter { it.round == round }
    }

    private fun querySource(state: GameWorldState): String =
        if (state.phase == GamePhase.ENDED) "archive" else state.source.label

    private fun selfLife(state: GameWorldState, rows: List<GameEvent>) =
        SelfLifeResolver.resolveGameEvents(rows, if (state.source == WorldStateSource.LIVE) currentSelfNumber() else null)

    private suspend fun visibleRoute(state: GameWorldState, life: com.gooseassist.assist.SelfLifeStatus): List<RoutePoint> {
        return AgentEvidenceVisibility.route(allRoute(state), life, querySource(state))
    }

    private suspend fun visibleReviews(state: GameWorldState, life: com.gooseassist.assist.SelfLifeStatus): com.gooseassist.review.ReviewLedger {
        val id = state.gameId ?: return com.gooseassist.review.ReviewLedger(emptyList())
        return AgentEvidenceVisibility.corrections(reviewed(id), id, life, querySource(state))
    }

    /** World State 为空时，从实时记录或数据库/路线档案回放；已有实时状态时不覆盖。 */
    private suspend fun ensureWorldState(): GameWorldState {
        val current = worldState.state.value
        if (current.events.isNotEmpty()) {
            // A newly allocated Room ID can precede publication of GAME_START.
            // Never combine the previous world's events with the new live route.
            require(currentGameId()?.let { it == current.gameId } != false) { "当前对局尚未同步，请稍后重试。" }
            return current
        }
        val gameId = currentGameId() ?: latestArchiveId()
        val live = liveEvents()
        if (live.isNotEmpty()) {
            return GooseWorldState.hydrate(worldState, live, gameId, WorldStateSource.LIVE)
        }
        if (gameId == null) return current
        val archived = withContext(Dispatchers.IO) { archivedEvents(gameId) }
        return GooseWorldState.hydrate(archiveWorldState, archived, gameId, WorldStateSource.ARCHIVE)
    }

    private suspend fun allRoute(state: GameWorldState): List<RoutePoint> {
        if(state.source==WorldStateSource.LIVE) {
            require(currentGameId()?.let {it==state.gameId}!=false) { "当前对局尚未同步，请稍后重试。" }
            val live = liveRoute()
            if (live.isNotEmpty()) return live
        }
        val gameId = state.gameId ?: return emptyList()
        return withContext(Dispatchers.IO) { archivedRoute(gameId) }
    }

    private fun phaseLabel(phase: Phase): String = when (phase) {
        Phase.IDLE -> "待机"
        Phase.ROUND -> "回合中"
        Phase.MEETING -> "会议中"
        Phase.ENDED -> "对局结束"
    }
}
