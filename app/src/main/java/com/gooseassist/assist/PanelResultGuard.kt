package com.gooseassist.assist

import com.gooseassist.detect.Phase

/** A visible result belongs to one match, phase, round and player/role binding, even after completion. */
data class PanelResultScope(
    val gameId: Long?, val phase: Phase, val meetingCount: Int, val serviceRunning: Boolean,
    val roleId: String? = null, val selfNumber: String? = null,
)
data class PanelRequest(val generation: Long, val scope: PanelResultScope)

class PanelResultGuard {
    private var generation = 0L
    private var active: PanelRequest? = null

    @Synchronized
    fun begin(scope: PanelResultScope): PanelRequest = PanelRequest(++generation, scope).also { active = it }
    @Synchronized
    fun isCurrent(request: PanelRequest, scope: PanelResultScope): Boolean = active == request && request.scope == scope
    @Synchronized
    fun invalidateIfChanged(scope: PanelResultScope): Boolean {
        val request = active ?: return false
        if (request.scope == scope) return false
        clear()
        return true
    }
    @Synchronized
    fun clear() { generation++; active = null }
}

/** AssistService resets the displayed meeting clock to zero. The MEETING_START event carries action end. */
fun localMeetingBrief(gameId: Long, timer: TimerSnapshot,
                      events: List<com.gooseassist.harness.events.GameEvent>, points: List<RoutePoint>): RoundEvidenceBrief {
    require(timer.phase == Phase.MEETING && timer.meetingCount > 0) { "请在会议中查询本轮摘要。" }
    return RoundEvidenceBriefBuilder.build(gameId, timer.meetingCount, events, points)
}
