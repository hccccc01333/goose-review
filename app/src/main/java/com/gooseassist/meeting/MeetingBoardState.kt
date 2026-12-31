package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import com.gooseassist.perception.MeetingCardMark

/** OCR-derived frame hints. The reader never infers a meeting trigger from them or from the cards. */
data class MeetingBoardHints(
    val phase: MeetingBoardPhase = MeetingBoardPhase.UNKNOWN,
    val reportTitle: Boolean = false,
    val hostDeadCount: Int? = null,
    val transition: Boolean = false,
    val selectionMenu: Boolean = false,
    /** Original state OCR lines, 1280-wide coordinates. Used for card headers and 托管中 labels. */
    val lines: List<OcrLine> = emptyList(),
    val stateWidth: Int = 1280,
    /** Design-pixel title centre of a validated report opening; null when no opening is visible. */
    val openingTitleCenterY: Float? = null,
) {
    companion object {
        /**
         * Parses only things the state OCR positively read: stage title, 报告 title, host dead count,
         * transition/loading and mark-selection cues. It deliberately does not derive a trigger type:
         * 拉铃 and 报告尸体 share the same 报告 opening and both can show dead cards.
         */
        fun fromOcrLines(
            lines: List<OcrLine>,
            frameWidth: Int,
            frameHeight: Int,
            stateWidth: Int = 1280,
        ): MeetingBoardHints {
            if (stateWidth <= 0 || frameWidth <= 0 || frameHeight <= 0) return MeetingBoardHints(lines = lines, stateWidth = stateWidth)
            val space = UiDesignSpace.fromBitmapSize(frameWidth, frameHeight, stateWidth)
            var phase = MeetingBoardPhase.UNKNOWN
            var reportTitle = false
            var openingTitleCenterY: Float? = null
            var hostDeadCount: Int? = null
            var transition = false
            var selection = false
            lines.forEach { line ->
                val compact = line.text.replace(Regex("[\\s\\u3000]+"), "")
                // OcrLine y is already a width-scaled design pixel. Never divide by designHeight.
                val cy = (line.top + line.bottom) / 2f
                if ("现在进入" in compact || "加载中" in compact || "匹配成功" in compact) transition = true
                if ("重置" in compact || compact.trim('|', ',', '，', '.', '。') == "确认") selection = true
                if (cy <= space.topAnchoredY(.12f)) {
                    when {
                        "公布阶段" in compact -> phase = MeetingBoardPhase.ANNOUNCEMENT
                        "轮麦阶段" in compact -> phase = MeetingBoardPhase.ROLL_CALL
                        "投票阶段" in compact -> phase = MeetingBoardPhase.VOTE
                        "讨论阶段" in compact -> phase = MeetingBoardPhase.DISCUSSION
                        "自由发言" in compact -> phase = MeetingBoardPhase.FREE_SPEECH
                    }
                }
                if (hostDeadCount == null && "玩家出局" in compact) {
                    val m = Regex("本回[合台]有(\\d+|[一二两三四五六七八九十]+)位玩家出局").find(compact)
                    if (m != null) hostDeadCount = parseCount(m.groupValues[1])
                }
            }
            // The report title is a centred overlay, not a fixed top fraction. Locate it with the
            // same shared anchor helper as MeetingOcrParser, so both readers agree on 16:10/20:9.
            MeetingOpeningLayout.findTitleAnchor(lines, stateWidth, space.designHeight)?.let { anchor ->
                reportTitle = true
                openingTitleCenterY = anchor.centerY
            }
            return MeetingBoardHints(
                phase = phase,
                reportTitle = reportTitle,
                openingTitleCenterY = openingTitleCenterY,
                hostDeadCount = hostDeadCount,
                transition = transition,
                selectionMenu = selection,
                lines = lines,
                stateWidth = stateWidth,
            )
        }

        private fun parseCount(text: String): Int? {
            text.toIntOrNull()?.let { return it }
            val chinese = mapOf(
                "零" to 0, "一" to 1, "二" to 2, "两" to 2, "三" to 3, "四" to 4, "五" to 5,
                "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10,
            )
            return chinese[text]
        }

    }
}

enum class MeetingBoardPhase { UNKNOWN, ROLL_CALL, VOTE, DISCUSSION, FREE_SPEECH, ANNOUNCEMENT }

enum class MeetingBoardScene { BOARD, REPORT_OPENING, ANNOUNCEMENT_BOARD, UNKNOWN }

enum class MeetingBoardReject {
    NONE,
    INVALID_FRAME,
    TRANSITION_OR_LOADING,
    SELECTION_MENU,
    BOARD_GEOMETRY_UNVERIFIED,
    REPORT_LAYOUT_UNVERIFIED,
}

/**
 * Pixel observation of a meeting screen. Missing/occluded values stay unknown rather than zero.
 *
 * - `occupiedSlots`: card positions that carry visible card pixels (normal board indices 0..14;
 *   report-opening dead-card grid indices 0..11).
 * - `occupiedSeats`: seats whose card is visible and whose number was read. For a report opening
 *   this includes the reporter card plus the dead cards; the reporter is also in `callerSeat`.
 * - `deadSeats` / `foundBodySeats`: only positively detected red-X / 找到了 cards.
 * - `deadSlots` / `foundBodySlots`: the same pixel-positive cards by slot even when their seat
 *   number could not be read. Use these as candidates while `seatMappingComplete == false`.
 * - `seatNames`: only uniquely resolved seat→name pairs from current card headers. A name with no
 *   reliable seat, a seat with conflicting names, or a name seen at multiple seats is omitted.
 * - `currentDeadComplete`: normal-board cumulative-dead coverage. True only when every occupied
 *   slot has a reliable seat mapping and a confirmed dead/alive state. False otherwise; null for
 *   report openings and rejected frames. Callers must still phase-gate using cumulative dead
 *   (announcement/vote boards must not retroactively change the roll-call expectedOrder).
 * - `seatCount`: only populated from a complete board when occupied seats are exactly 1..N.
 * - `currentSpeaker`: a single yellow-bordered speaker card, never a 公布阶段 vote highlight.
 * - `marks`: intentionally not read here in v1; combine with the existing MeetingMarkVision
 *   reader so player-authored marks remain a separate, explicitly-self-authored field.
 * - Trigger type is deliberately absent. 拉铃/报告尸体 opening layouts and dead cards are shared;
 *   the caller must combine this reading with pre-meeting evidence.
 */
data class MeetingBoardReading(
    val scene: MeetingBoardScene = MeetingBoardScene.UNKNOWN,
    val reject: MeetingBoardReject = MeetingBoardReject.NONE,
    val reason: String = "",
    val phase: MeetingBoardPhase = MeetingBoardPhase.UNKNOWN,
    val occupiedSeats: List<Int> = emptyList(),
    val occupiedSlots: List<Int> = emptyList(),
    val deadSeats: List<Int> = emptyList(),
    val foundBodySeats: List<Int> = emptyList(),
    val deadSlots: List<Int> = emptyList(),
    val foundBodySlots: List<Int> = emptyList(),
    val managedSeats: List<Int> = emptyList(),
    val highlightedSeats: List<Int> = emptyList(),
    val highlightedSlots: List<Int> = emptyList(),
    val currentSpeaker: Int? = null,
    val callerSeat: Int? = null,
    val callerName: String? = null,
    val seatNames: Map<Int, String> = emptyMap(),
    val hostDeadCount: Int? = null,
    val deadCardsComplete: Boolean? = null,
    /** BOARD cumulative dead coverage; null on REPORT_OPENING/rejected frames. */
    val currentDeadComplete: Boolean? = null,
    /** 1..N total-seat derivation, only from a complete normal board. */
    val seatCount: Int? = null,
    val seatMappingComplete: Boolean = false,
    val seatBySlot: Map<Int, Int> = emptyMap(),
    val unreadableOccupiedSlots: List<Int> = emptyList(),
    val marks: List<MeetingCardMark> = emptyList(),
    val notes: List<String> = emptyList(),
) {
    val accepted: Boolean get() = reject == MeetingBoardReject.NONE && scene != MeetingBoardScene.UNKNOWN
}
