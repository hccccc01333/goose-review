package com.gooseassist.harness.session

import com.gooseassist.assist.RoutePoint
import com.gooseassist.assist.SelfLifeStatus
import com.gooseassist.harness.events.GameEvent

/** 对局快照，供 Runtime 构建 system prompt 与工具默认参数。 */
data class AgentSessionContext(
    val gameId: Long?,
    val phase: String,
    val serviceRunning: Boolean,
    val rounds: List<Int>,
    val latestRound: Int?,
    val roleId: String?,
    val eventCount: Int,
    val routePointCount: Int,
    /** live = 当前进程内存；archive = 已落盘的上一局 */
    val source: String,
    /** Changes to the same game and phase must also invalidate an in-flight snapshot. */
    val worldRevision: Long? = null,
    /** Content digest of the frozen correction ledger; retracting a correction changes it. */
    val reviewRevision: String? = null,
    /** Live queries stop at a recorded death boundary; archive review may still read later rows. */
    val selfLife: SelfLifeStatus = SelfLifeStatus(),
)

/** Agent 读取对局数据的唯一入口；测试可替换为内存实现。 */
interface AgentSessionProvider {
    /** Providers with a changing live world can pin its data without requiring observation intake to stop. */
    suspend fun frozenView(): AgentSessionProvider = this
    suspend fun navigationEvidence(): NavigationEvidence = NavigationEvidence()
    /** Retrospective player assertions remain separate from the frozen observations. */
    suspend fun reviewCorrections(): com.gooseassist.review.ReviewLedger = com.gooseassist.review.ReviewLedger(emptyList())
    suspend fun context(): AgentSessionContext

    /** round 为 null 时返回所有回合。 */
    suspend fun events(round: Int?): List<GameEvent>

    /** round 为 null 时返回所有回合。 */
    suspend fun route(round: Int?): List<RoutePoint>
}

data class NavigationEvidence(val sightings: List<com.gooseassist.assist.SeatSighting> = emptyList(),
    val scale: com.gooseassist.assist.ProjectionScale?=null)
