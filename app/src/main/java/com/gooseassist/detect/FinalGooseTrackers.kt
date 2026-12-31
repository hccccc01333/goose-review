package com.gooseassist.detect

/** 法医：报告尸体可在该会议多投一票 */
class CoronerTracker {
    private var earnedAtMs: Long? = null
    private var usedMeeting: Int? = null

    /** @return 是否首次拿到额外票 */
    fun recordReport(reporter: String, atMs: Long): Boolean {
        if (reporter != "我" || earnedAtMs != null) return false
        earnedAtMs = atMs
        return true
    }

    /** 进入会议时提醒使用；同一次会议只提醒一次 */
    fun remindOnMeeting(meetingIndex: Int): String? {
        if (earnedAtMs == null || usedMeeting == meetingIndex) return null
        usedMeeting = meetingIndex
        return "你报告过尸体，本次会议有额外投票权，别忘记用"
    }

    fun available(): Boolean = earnedAtMs != null

    fun reset() {
        earnedAtMs = null
        usedMeeting = null
    }
}

/** 士兵：完成一定数量的任务后解锁一次击倒 */
class SoldierTracker(private val tasksPerKill: Int = 3) {
    private var completed = 0
    private var charges = 0

    /** @return 新解锁的击倒次数（0 表示没有） */
    fun recordTaskDone(): Int {
        completed++
        if (completed % tasksPerKill == 0) {
            charges++
            return 1
        }
        return 0
    }

    /** @return false 表示当前没有可用击倒次数 */
    fun consumeKill(): Boolean {
        if (charges <= 0) return false
        charges--
        return true
    }

    fun status(): String = "任务 $completed · 可用击倒 $charges（每 $tasksPerKill 个任务 +1）"

    fun reset() {
        completed = 0
        charges = 0
    }
}

/** 观鸟者：穿墙看到的玩家位置（技能只有穿墙视野，没有护盾） */
data class WallSight(val target: String, val area: String, val atMs: Long)

class BirdwatcherTracker {
    private val sights = mutableListOf<WallSight>()

    fun recordSight(sight: WallSight): Boolean {
        if (sight.target.isBlank()) return false
        if (sights.any {
                it.target == sight.target && it.area == sight.area && sight.atMs - it.atMs < 10_000L
            }
        ) return false
        sights += sight
        return true
    }

    fun history(): List<WallSight> = sights.toList()

    fun reset() {
        sights.clear()
    }
}
