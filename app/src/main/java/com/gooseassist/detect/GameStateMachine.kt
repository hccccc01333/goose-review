package com.gooseassist.detect

/**
 * 对局阶段
 */
enum class Phase { IDLE, ROUND, MEETING, ENDED }

/**
 * 状态机输入信号：自动识别与手动按钮共用同一套信号
 */
enum class Signal { GAME_START, MEETING_START, MEETING_END, GAME_END, RESET }

/**
 * 对局状态机（纯 Kotlin，可单元测试）。
 *
 * IDLE --GAME_START--> ROUND --MEETING_START--> MEETING --MEETING_END--> ROUND
 *   ROUND/MEETING --GAME_END--> ENDED --GAME_START--> 新对局 ROUND
 * 乱序信号一律忽略，避免误触发。
 */
class GameStateMachine {

    @Volatile var phase: Phase = Phase.IDLE
        private set

    /** 会议序号：第一次会议为 1 */
    @Volatile var meetingCount: Int = 0
        private set

    /**
     * 输入一个信号。
     * @return 信号是否被接受（引起真实的状态转移）
     */
    fun onSignal(signal: Signal): Boolean {
        return when (signal) {
            Signal.RESET -> {
                if (phase != Phase.IDLE) {
                    phase = Phase.IDLE
                    meetingCount = 0
                    true
                } else false
            }

            Signal.GAME_START -> when (phase) {
                Phase.IDLE, Phase.ENDED -> {
                    phase = Phase.ROUND
                    meetingCount = 0
                    true
                }
                else -> false
            }

            Signal.MEETING_START -> if (phase == Phase.ROUND) {
                phase = Phase.MEETING
                meetingCount++
                true
            } else false

            Signal.MEETING_END -> if (phase == Phase.MEETING) {
                phase = Phase.ROUND
                true
            } else false

            Signal.GAME_END -> if (phase == Phase.ROUND || phase == Phase.MEETING) {
                phase = Phase.ENDED
                true
            } else false
        }
    }
}
