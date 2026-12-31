package com.gooseassist.harness.session

import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.SelfLifePolicy
import com.gooseassist.harness.events.GameEvent

/** One tool run reads one game/phase/round, even when the live provider advances. */
class SessionSnapshot private constructor(
    private val scope: AgentSessionContext,
    private val observations: List<GameEvent>,
    private val positions: List<RoutePoint>,
    private val corrections: com.gooseassist.review.ReviewLedger,
    private val navigation: NavigationEvidence,
) : AgentSessionProvider {
    override suspend fun context() = scope
    override suspend fun events(round: Int?) = observations.filter { round == null || it.round == round }
    override suspend fun route(round: Int?) = positions.filter { round == null || it.round == round }
    override suspend fun reviewCorrections() = corrections
    override suspend fun navigationEvidence() = navigation

    companion object {
        suspend fun capture(provider: AgentSessionProvider): SessionSnapshot {
            val source = provider.frozenView()
            val before = source.context()
            require(before.gameId != null && before.source in setOf("live", "archive")) { "尚无可查询的对局，请先记录一局。" }
            val events = SelfLifePolicy.liveVisible(source.events(null).filter { it.gameId == before.gameId },
                before.selfLife, before.source).toList()
            val points = AgentEvidenceVisibility.route(source.route(null), before.selfLife, before.source).toList()
            val ledger = source.reviewCorrections()
            val navigation = AgentEvidenceVisibility.navigation(source.navigationEvidence(), before.selfLife, before.source)
                .let {it.copy(sightings=it.sightings.toList())}
            val corrections = AgentEvidenceVisibility.corrections(ledger, before.gameId, before.selfLife, before.source)
                .let { it.copy(revisions = it.revisions.toList(),
                    errors = it.errors.toList()) }
            val after = source.context()
            require(sameSession(before, after)) { "对局、轮次或纠错已变化，请重新查询。" }
            return SessionSnapshot(before.copy(eventCount = events.size, routePointCount = points.size,
                reviewRevision = corrections.revision), events, points, corrections,navigation)
        }

        fun sameSession(a: AgentSessionContext, b: AgentSessionContext) =
            sameLease(a, b) && a.worldRevision == b.worldRevision

        /** New observations are allowed only when the provider has already frozen its data. */
        fun sameLease(a: AgentSessionContext, b: AgentSessionContext) =
            a.gameId == b.gameId && a.source == b.source && a.phase == b.phase &&
                a.latestRound == b.latestRound && a.serviceRunning == b.serviceRunning &&
                a.roleId == b.roleId && a.reviewRevision == b.reviewRevision &&
                a.selfLife == b.selfLife
    }
}
