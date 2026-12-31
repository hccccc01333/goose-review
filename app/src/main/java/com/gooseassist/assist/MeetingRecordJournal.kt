package com.gooseassist.assist

import com.gooseassist.detect.Phase
import com.gooseassist.game.goose.GooseAdapter
import kotlinx.coroutines.flow.first

/** Public meeting outcomes are player-recorded evidence, appended to the same event journal. */
object MeetingRecordJournal {
    suspend fun record(gameId: Long, round: Int, record: MeetingRecord) {
        require(gameId > 0 && round > 0)
        val note = record.noteText()
        val wall = System.currentTimeMillis()
        val timer = AssistRuntime.timer.value
        val repo = ServiceLocator.gameRepository
        val live = repo.currentGameId.value == gameId
        check(!live || timer.phase == Phase.MEETING) { "会议结果只能在会议阶段记录；赛后请从路线档案补录" }
        check(!live || round <= timer.meetingCount) { "该轮会议尚未开始" }
        val offset = if (live) {
            checkNotNull(AssistRuntime.events.value.lastOrNull {
                it.type == EventType.MEETING_START && it.roundIndex == round
            }) { "会议时间尚未同步，请稍后重试。" }.offsetMs
        } else {
            // Archive edits have no live clock. Keep the result at that round's meeting point,
            // so an earlier action cutoff does not silently include it.
            val rows = repo.eventsOf(gameId).first().filter { it.roundIndex == round }
            check(rows.isNotEmpty()) { "该轮尚无可关联的对局记录" }
            rows.firstOrNull { it.type == EventType.MEETING_START.name }?.offsetMs
                ?: rows.maxOfOrNull { it.offsetMs } ?: 0L
        }
        val entry = RoundEvent(0, EventType.MANUAL_NOTE, round, offset, wall, note, java.util.UUID.randomUUID().toString())
        commitPlayerRecord(entry,
            isCurrent = { !live || repo.currentGameId.value == gameId && timer.sameJournalScope(AssistRuntime.timer.value) },
            persist = { repo.addEvent(gameId, it.type.name, it.roundIndex, it.offsetMs, it.wallClock, it.note, it.sourceEventId) },
            publish = {
                val event = if (live && repo.currentGameId.value == gameId && timer.sameJournalScope(AssistRuntime.timer.value))
                    AssistRuntime.logEvent(it.type, it.roundIndex, it.offsetMs, it.wallClock, it.note, it.sourceEventId)
                else it
                ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(event, gameId))
            },
            mayPublish = { ServiceLocator.worldState.state.value.gameId == gameId },
        )
    }
}
