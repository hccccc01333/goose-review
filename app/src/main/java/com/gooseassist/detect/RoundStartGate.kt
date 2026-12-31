package com.gooseassist.detect

/** 开局/散会信号只负责 arm；画面连续稳定后才真正开始回合计时。 */
class RoundStartGate {

    var isArmed: Boolean = false
        private set

    private var armedAt = 0L
    private var stableStreak = 0

    fun arm(nowElapsed: Long) {
        armedAt = nowElapsed
        stableStreak = 0
        isArmed = true
    }

    fun cancel() {
        armedAt = 0L
        stableStreak = 0
        isArmed = false
    }

    /** @return 本次是否应该把 roundAnchor 设为当前时间。 */
    fun update(nowElapsed: Long, stable: Boolean): Boolean {
        if (!isArmed) return false
        if (nowElapsed - armedAt >= MAX_WAIT_MS) {
            cancel()
            return false
        }
        if (nowElapsed - armedAt < MIN_WAIT_MS) return false
        stableStreak = if (stable) stableStreak + 1 else 0
        if (stableStreak < REQUIRED_STABLE_FRAMES) return false
        cancel()
        return true
    }

    private companion object {
        const val MIN_WAIT_MS = 2_500L
        const val MAX_WAIT_MS = 10_000L
        const val REQUIRED_STABLE_FRAMES = 2
    }
}
