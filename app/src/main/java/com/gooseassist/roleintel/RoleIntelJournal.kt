package com.gooseassist.roleintel

import android.os.SystemClock
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.EventType
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.detect.Phase
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.util.roundElapsedAt

/** Same durable journal and event bus as recognition. No separate volatile-only role notebook. */
object RoleIntelJournal {
    suspend fun recordSpeech(player: Int, text: String) {
        require(player in 1..15 && text.isNotBlank())
        val gameId = ServiceLocator.gameRepository.currentGameId.value ?: error("没有进行中的对局")
        val timer = AssistRuntime.timer.value
        check(timer.phase == Phase.MEETING || timer.phase == Phase.ROUND)
        val round = if (timer.phase == Phase.MEETING) timer.meetingCount else timer.meetingCount + 1
        val offset = if (timer.phase == Phase.MEETING) AssistRuntime.events.value.lastOrNull {
            it.type == EventType.MEETING_START && it.roundIndex == round
        }?.offsetMs ?: 0L else timer.roundElapsedAt(SystemClock.elapsedRealtime())
        val wall = System.currentTimeMillis()
        val note = "${player}号：${text.take(500)}"
        ServiceLocator.gameRepository.addEvent(gameId, EventType.TRANSCRIPT.name, round, offset, wall, note)
        val event = AssistRuntime.logEvent(EventType.TRANSCRIPT, round, offset, wall, note)
        ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(event, gameId))
    }
    suspend fun record(intel: RoleIntel) {
        val gameId = ServiceLocator.gameRepository.currentGameId.value ?: error("没有进行中的对局")
        val timer = AssistRuntime.timer.value
        check(timer.phase == Phase.ROUND || timer.phase == Phase.MEETING) { "进入对局后才能记录技能情报" }
        val round = if (timer.phase == Phase.MEETING) timer.meetingCount else timer.meetingCount + 1
        val offset = if (timer.phase == Phase.MEETING) AssistRuntime.events.value.lastOrNull {
            it.type == EventType.MEETING_START && it.roundIndex == round
        }?.offsetMs ?: 0L else timer.roundElapsedAt(SystemClock.elapsedRealtime())
        val wall = System.currentTimeMillis()
        ServiceLocator.gameRepository.addEvent(gameId, EventType.MANUAL_NOTE.name, round, offset, wall, intel.note())
        val event = AssistRuntime.logEvent(EventType.MANUAL_NOTE, round, offset, wall, intel.note())
        ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(event, gameId))
        if (ServiceLocator.gameRepository.currentGameId.value == gameId && AssistRuntime.timer.value.phase == Phase.ROUND &&
            AssistRuntime.timer.value.roundAnchorElapsed == timer.roundAnchorElapsed) intel.visionMode?.let { AssistRuntime.setVisionMode(it) }
    }
}
