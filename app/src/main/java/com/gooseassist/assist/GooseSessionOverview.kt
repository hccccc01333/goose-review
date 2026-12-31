package com.gooseassist.assist

import com.gooseassist.detect.Phase
import com.gooseassist.util.TimeFmt
import com.gooseassist.util.roundElapsedAt

/** Shared presentation boundary for the App and overlay; never starts or changes the game clock. */
data class GooseSessionOverview(
    val phaseLabel: String,
    val clockLabel: String,
    val timeText: String,
    val captureLabel: String,
    val round: Int?,
    val canOpenRoundRoute: Boolean,
    val canOpenArchives: Boolean,
    val canRecordPlayers: Boolean,
    val recent: List<RoundEvent>,
    val lastSighting: String?,
) {
    companion object {
        fun build(timer: TimerSnapshot, captureActive: Boolean, recording: Boolean,
                  events: List<RoundEvent>, nowElapsed: Long): GooseSessionOverview {
            val round = when (timer.phase) {
                Phase.IDLE -> null
                Phase.ROUND -> timer.meetingCount + 1
                Phase.MEETING -> timer.meetingCount.takeIf { it > 0 }
                Phase.ENDED -> events.maxOfOrNull { it.roundIndex }?.takeIf { it > 0 }
            }
            val rows = if (round == null) emptyList() else events.filter { it.roundIndex == round }
            val meetingActionEnd = timer.actionAtBellMs ?: rows.filter { it.type == EventType.MEETING_START && it.offsetMs >= 0 }
                .minByOrNull { if (it.wallClock > 0) it.wallClock else Long.MAX_VALUE }?.offsetMs
            val last = rows.asReversed().firstNotNullOfOrNull { event ->
                EncounterNote.parse(event.note)?.takeIf { it.kind != EncounterEventKind.LEFT }
                    ?.let { "${TimeFmt.mmss(event.offsetMs)} ${it.players.joinToString("、")} · ${it.area}" }
            }
            return GooseSessionOverview(
                phaseLabel = when {
                    !timer.serviceRunning && timer.phase == Phase.ROUND -> "辅助已停止 · 保留本轮记录"
                    timer.phase == Phase.IDLE -> if (timer.serviceRunning) "待命 · 等待进入对局" else "尚未开始辅助"
                    timer.phase == Phase.ROUND -> if (recording && captureActive) "第 $round 轮 · 行动中" else "第 $round 轮 · 记录暂停"
                    timer.phase == Phase.MEETING -> "会议中 · 第 ${round ?: "待确认"} 轮"
                    else -> "对局结束"
                },
                clockLabel = when (timer.phase) {
                    Phase.IDLE -> "大厅与加载阶段不计时"
                    Phase.ROUND -> if (timer.timerRunning && timer.serviceRunning) "本轮行动计时" else "本轮已保存时间"
                    Phase.MEETING -> if (meetingActionEnd != null) "本轮行动结束时间" else "会议中 · 行动计时已停止"
                    Phase.ENDED -> "最后保存的行动时间"
                },
                timeText = if (timer.phase == Phase.IDLE) "尚未开局"
                else if (timer.phase == Phase.MEETING) meetingActionEnd?.let(TimeFmt::mmss) ?: "行动时长待确认"
                else TimeFmt.mmss(
                    if (!timer.serviceRunning && timer.phase == Phase.ROUND) timer.frozenElapsedMs.coerceAtLeast(0)
                    else timer.roundElapsedAt(nowElapsed)),
                captureLabel = when {
                    !timer.serviceRunning -> "画面采集未运行"
                    !captureActive -> "辅助运行中 · 等待画面授权或恢复"
                    !recording -> "画面已连接 · 自动记录已暂停"
                    else -> "画面已连接 · 自动记录已开启"
                },
                round = round,
                canOpenRoundRoute = timer.phase == Phase.MEETING && round != null,
                canOpenArchives = timer.phase != Phase.ROUND,
                canRecordPlayers = timer.serviceRunning && timer.phase == Phase.ROUND,
                recent = rows.takeLast(3),
                lastSighting = last,
            )
        }
    }
}
