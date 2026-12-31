package com.gooseassist.detect

/**
 * 逐帧检测器：对每帧运行全部模板匹配，输出边缘触发的状态机信号。
 *
 * 防抖规则：
 * - GAME_START：连续命中 1 帧即触发（开局画面停留时间短），未命中时复位
 * - MEETING：连续命中 2 帧触发 MEETING_START；之后连续缺失 2 帧触发 MEETING_END
 * - GAME_END：连续命中 2 帧触发
 * - 每类模板每次出现只触发一次（fired 标记）
 */
class GameDetector(private val templates: List<DetectTemplate>) {

    private class TplState {
        var streak = 0
        var fired = false
    }

    private val stateById = templates.associate { it.id to TplState() }
    private var meetingOpen = false
    private var meetingMissStreak = 0

    /** 最近一帧各模板的匹配得分（供识别测试界面显示） */
    var lastScores: Map<String, Double> = emptyMap()
        private set

    /**
     * 纯评分：只计算各模板得分，不改变检测状态（供识别测试对冻结帧评分）。
     */
    fun scoreFrame(frame: GrayFrame): Map<String, Double> =
        templates.associate { it.id to TemplateMatcher.match(frame, it.gray).score }

    fun onFrame(frame: GrayFrame): List<Signal> {
        val signals = mutableListOf<Signal>()
        val scores = HashMap<String, Double>(templates.size)

        for (tpl in templates) {
            val score = TemplateMatcher.match(frame, tpl.gray).score
            scores[tpl.id] = score
            val state = stateById.getValue(tpl.id)
            val matched = score >= tpl.threshold

            when (tpl.kind) {
                DetectKind.GAME_START, DetectKind.GAME_END -> {
                    val need = if (tpl.kind == DetectKind.GAME_START) 1 else 2
                    if (matched) {
                        state.streak++
                        if (!state.fired && state.streak >= need) {
                            state.fired = true
                            signals += if (tpl.kind == DetectKind.GAME_START) Signal.GAME_START else Signal.GAME_END
                        }
                    } else {
                        state.streak = 0
                        state.fired = false
                    }
                }

                DetectKind.MEETING -> {
                    if (matched) {
                        meetingMissStreak = 0
                        state.streak++
                        if (!meetingOpen && state.streak >= 2) {
                            meetingOpen = true
                            signals += Signal.MEETING_START
                        }
                    } else {
                        state.streak = 0
                        if (meetingOpen) {
                            meetingMissStreak++
                            if (meetingMissStreak >= 2) {
                                meetingOpen = false
                                signals += Signal.MEETING_END
                            }
                        }
                    }
                }
            }
        }

        lastScores = scores
        return signals
    }

    fun reset() {
        stateById.values.forEach {
            it.streak = 0
            it.fired = false
        }
        meetingOpen = false
        meetingMissStreak = 0
    }
}
