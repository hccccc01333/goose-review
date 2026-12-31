package com.gooseassist.meeting

/**
 * 会议采集的纯数据模型。这里不包含身份推断：玩家自标注、系统可见状态与会前证据各自独立。
 * 可选数值/列表为 null 表示未观测；空列表是否等于“确认没有”由 Coverage 说明。
 */

const val MEETING_RECORD_VERSION = 1
const val MEETING_SOURCE_SCREEN_AUTO = "screen-auto"
const val ANNOTATION_AUTHOR_SELF = "self"

enum class MeetingPhase { OPENING, ROLL_CALL, OPEN_MIC_VOTE, BALLOT_REVEAL, RESULT, UNKNOWN }

enum class TriggerType { BODY_REPORT, EMERGENCY_BELL, UNKNOWN }

enum class Coverage { UNKNOWN, PARTIAL, FULL }

enum class TurnSource { OCR_PROMPT, SELF_SPEAKING_UI, NEXT_HINT_SELF, CALLER_FIRST }

enum class ResultKind { EXILED, NO_ELIMINATION }

enum class NoEliminationReason { TIE, MAJORITY_ABSTAIN, UNKNOWN }

/** 观测是否足够支持某个结论；UNKNOWN 不得序列化成 0 或空事实。 */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class Evidence(
    val kind: String,
    val frameSeq: Long? = null,
    val atMs: Long? = null,
    val text: String? = null,
    val box: Box? = null,
    val confidence: Float? = null,
)

/** 只接受调用方从会前画面得到的触发证据；不从阵亡卡片或票数反推。 */
data class TriggerEvidence(
    val kind: TriggerType,
    val frameSeq: Long? = null,
    val atMs: Long? = null,
    val text: String? = null,
    val box: Box? = null,
)

data class SpeakerPrompt(
    val seat: Int,
    val confidence: Float,
    val evidence: Evidence,
)

data class SeatCandidate(
    val seat: Int,
    val confidence: Float,
    val evidence: Evidence? = null,
)

/**
 * 当前累计阵亡观测（例如轮麦棋盘上的全部红叉）。
 * 这与 [OpeningObservation.deadSeats] 的“本轮新增阵亡”不同；只有 [coverage] 为 FULL 才可用于
 * 计算轮麦固定顺序的 expectedOrder。空列表 + UNKNOWN 表示未知，不等于“没有人阵亡”。
 */
data class CurrentDeadObservation(
    val seats: List<SeatCandidate> = emptyList(),
    val coverage: Coverage = Coverage.UNKNOWN,
    val source: String? = null,
    val evidence: List<Evidence> = emptyList(),
)

data class OpeningObservation(
    val callerSeat: Int? = null,
    val callerName: String? = null,
    val callerSeatConfidence: Float? = null,
    val callerNameConfidence: Float? = null,
    val callerEvidence: Evidence? = null,
    val selfSeat: Int? = null,
    val selfName: String? = null,
    val seatCount: Int? = null,
    val hostDeadCount: Int? = null,
    val hostDeadEvidence: Evidence? = null,
    /** 仅表示报告开局「出局」区列出的本轮新增阵亡；不是累计阵亡，也不可用于 expectedOrder。 */
    val deadSeats: List<SeatCandidate> = emptyList(),
    val deadCoverage: Coverage = Coverage.UNKNOWN,
    val foundBodySeats: List<SeatCandidate> = emptyList(),
    val foundBodyCoverage: Coverage = Coverage.UNKNOWN,
    val managedSeats: List<SeatCandidate> = emptyList(),
    val managedCoverage: Coverage = Coverage.UNKNOWN,
    val noDeadEvidence: Evidence? = null,
    val titleEvidence: Evidence? = null,
)

data class Turn(
    val seat: Int,
    val startMs: Long,
    val endMs: Long? = null,
    val source: TurnSource,
    val confidence: Float,
    /** null=不知道；true/false 只能来自明确的会议界面状态。 */
    val managed: Boolean? = null,
    val assigned: Boolean = true,
    /** 仅表示画面有“当前发言/结束发言”等证据；不代表音频检测。托管轮不声称说过话。 */
    val speaking: Boolean? = null,
    val evidence: Evidence? = null,
)

data class VoteObservation(
    val abstainCount: Int? = null,
    /** 只包含明确读到且大于 0 的座位票数；未读到的座位不补 0。 */
    val seatVotes: Map<Int, Int> = emptyMap(),
    val rawTexts: List<String> = emptyList(),
    val coverage: Coverage = Coverage.UNKNOWN,
    val evidence: List<Evidence> = emptyList(),
)

data class MeetingOutcome(
    val kind: ResultKind,
    val eliminatedSeats: List<Int> = emptyList(),
    val noEliminationReason: NoEliminationReason? = null,
    val rawText: String? = null,
    val evidence: Evidence? = null,
    val confidence: Float? = null,
    /** 放逐动画只显示玩家名时保留名字；未显示则为 null，绝不从票数/座位推断。 */
    val eliminatedName: String? = null,
)

/**
 * 本人（当前玩家）在游戏会议卡片上手动做的身份标注，按会议记录变化。
 * 不是被标记者说过的声明，不是系统揭示，也绝不作为身份事实。
 */
data class AnnotationChange(
    val targetSeat: Int,
    val beforeLabel: String? = null,
    val afterLabel: String? = null,
    val atMs: Long? = null,
    val meetingIndex: Int? = null,
    val evidence: Evidence? = null,
    val author: String = ANNOTATION_AUTHOR_SELF,
) {
    init {
        require(author == ANNOTATION_AUTHOR_SELF) { "会议标注只能以本人身份记录" }
    }
}

data class FrameObservation(
    val phase: MeetingPhase,
    val phaseRemainingSec: Int? = null,
    val trigger: TriggerType = TriggerType.UNKNOWN,
    val triggerEvidence: TriggerEvidence? = null,
    val currentSpeaker: SpeakerPrompt? = null,
    val nextSpeaker: SpeakerPrompt? = null,
    val selfSpeaking: Boolean = false,
    val selfSpeakingEvidence: Evidence? = null,
    val opening: OpeningObservation? = null,
    val vote: VoteObservation? = null,
    val outcome: MeetingOutcome? = null,
    val notes: List<String> = emptyList(),
    val occluded: Boolean = false,
    val evidence: List<Evidence> = emptyList(),
    val selfSeat: Int? = null,
    val selfName: String? = null,
    val frameSeq: Long? = null,
    val sourceSequence: Long? = null,
    /** 累计阵亡输入（由棋盘/其它可验证来源提供）；null 表示本帧没有新读数。 */
    val currentDead: CurrentDeadObservation? = null,
    /** 当前画面/本局玩家名册：seat → 名字；只用于名字型放逐结果的唯一座位解析。 */
    val seatNames: Map<Int, String> = emptyMap(),
)

/** 解析一帧 OCR 时的只读上下文；parser 本身无状态。 */
data class ParseContext(
    val selfSeat: Int? = null,
    val selfName: String? = null,
    val seatCount: Int? = null,
    val triggerEvidence: TriggerEvidence? = null,
    val frameSeq: Long? = null,
    val atMs: Long? = null,
    val sourceSequence: Long? = null,
)

/** 轮麦固定顺序：从发起人开始按座位循环，跳过已阵亡，托管座位保留。 */
object MeetingTurnOrder {
    fun expectedOrder(callerSeat: Int, seats: Collection<Int>, deadSeats: Set<Int> = emptySet()): List<Int> {
        if (callerSeat <= 0) return emptyList()
        val alive = seats.asSequence()
            .filter { it > 0 }
            .distinct()
            .sorted()
            .filter { it !in deadSeats }
            .toList()
        val start = alive.indexOf(callerSeat)
        if (start < 0) return emptyList()
        return alive.drop(start) + alive.take(start)
    }
}
