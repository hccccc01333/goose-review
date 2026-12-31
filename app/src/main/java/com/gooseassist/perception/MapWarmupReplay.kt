package com.gooseassist.perception

/** The budget is checked before EACH source frame, not just after a whole batch.
 * Once an absolute start is verified, ordinary asynchronous tracking takes over.
 * Native calls cannot be interrupted; at most the current frame can overrun. */
internal object MapWarmupReplay {
    const val BUDGET_MS = 2_000L
    data class Step(val at: Long, val position: MinimapPosition?)
    data class Result(val history: List<RecoveredMapPosition>, val throughAt: Long,
        val processedFrames: Int, val elapsedMs: Long)

    fun run(clock: () -> Long, current: () -> Boolean,
        next: (bootstrap: Boolean) -> Step?): Result =
        replay(clock,current,BUDGET_MS,Int.MAX_VALUE,{!MapWarmupPolicy.accepted(it)},next)

    fun catchUp(clock: () -> Long, next: () -> Step?): Result =
        replay(clock,{true},100L,8,{false}) {next()}

    private fun replay(clock: () -> Long, current: () -> Boolean, budgetMs: Long, maxFrames: Int,
        bootstrap: (List<RecoveredMapPosition>) -> Boolean, next: (Boolean) -> Step?): Result {
        val start = clock()
        val history = mutableListOf<RecoveredMapPosition>()
        var through = Long.MIN_VALUE
        var processed = 0
        while (current() && processed<maxFrames && clock() - start in 0 until budgetMs) {
            val step = next(bootstrap(history)) ?: break
            through = step.at
            processed++
            step.position?.let { history += RecoveredMapPosition(step.at, it) }
        }
        return Result(history, through, processed, clock() - start)
    }
}
