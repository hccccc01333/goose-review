package com.gooseassist.assist

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Persist and publish exactly the same source. Navigation cancellation cannot split a successful write in half. */
internal suspend fun commitPlayerRecord(
    event: RoundEvent,
    isCurrent: () -> Boolean,
    persist: suspend (RoundEvent) -> Unit,
    publish: (RoundEvent) -> Unit,
    mayPublish: () -> Boolean = isCurrent,
): Boolean {
    require(!event.sourceEventId.isNullOrBlank())
    currentCoroutineContext().ensureActive()
    return withContext(NonCancellable) {
        check(isCurrent()) { "对局或阶段已变化，请重新打开记录入口。" }
        persist(event)
        if (!mayPublish()) false else {
            publish(event)
            true
        }
    }
}

internal fun TimerSnapshot.sameJournalScope(other: TimerSnapshot): Boolean =
    phase == other.phase && meetingCount == other.meetingCount &&
        roundAnchorElapsed == other.roundAnchorElapsed && serviceRunning == other.serviceRunning
