package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import java.text.Normalizer
import kotlin.math.abs

/**
 * 纯 OCR 文本 -> 单帧会议观测。无状态，不访问 Bitmap/Android Context。
 *
 * 坐标基准固定为 1280 宽；传入的 OcrLine 必须来自 OcrEngine(width = 1280)，即 x/y 都是
 * “按宽度缩放后的设计像素”。y 不能再除以 stateHeight：16:10 的设计高度是 800，20:9 是 576，
 * 但阶段标题、发言提示、卡片等顶部元素在设计像素上保持相同。stateHeight 只用于实际画面高度
 * （居中/过渡/开局锚点搜索），不是顶部元素的 y 分母。
 */
object MeetingOcrParser {
    const val STATE_WIDTH = 1280

    private const val PROMPT_X1 = .62f
    private const val PROMPT_X2 = .80f
    private const val PROMPT_Y1 = 320f
    private const val PROMPT_Y2 = 440f
    private const val SELF_BUTTON_X1 = .60f
    private const val SELF_BUTTON_X2 = .82f
    private const val SELF_BUTTON_Y1 = 336f
    private const val SELF_BUTTON_Y2 = 416f
    private const val OUTCOME_X1 = .25f
    private const val OUTCOME_X2 = .75f
    private const val OUTCOME_Y1 = 190f
    private const val OUTCOME_Y2 = 470f
    private const val HEADER_Y1 = 10f
    private const val HEADER_Y2 = 56f

    fun stateHeight(fullWidth: Int, fullHeight: Int): Int =
        if (fullWidth <= 0 || fullHeight <= 0) 800
        else (STATE_WIDTH.toLong() * fullHeight / fullWidth).toInt().coerceAtLeast(1)

    /** 由原始画面宽高推导 1280 基准高度。OCR 行坐标须已是 1280 宽设计坐标。 */
    fun parse(
        lines: List<OcrLine>,
        fullWidth: Int,
        fullHeight: Int,
        context: ParseContext = ParseContext(),
    ): FrameObservation = parseAt(lines, STATE_WIDTH, stateHeight(fullWidth, fullHeight), context)

    /**
     * 直接传入设计高度（1280 基准下的可用高度，16:10=800、20:9=576）。
     * stateWidth 仅用于 x 比例；y 使用设计像素常量。
     */
    fun parseAt(
        lines: List<OcrLine>,
        stateWidth: Int = STATE_WIDTH,
        stateHeight: Int = 800,
        context: ParseContext = ParseContext(),
    ): FrameObservation {
        val parsed = lines.mapNotNull { toLine(it, stateWidth, stateHeight) }
        val triggerEvidence = context.triggerEvidence?.takeIf { it.kind != TriggerType.UNKNOWN }
        val trigger = triggerEvidence?.kind ?: TriggerType.UNKNOWN

        // 加载、转场、选择菜单：拒绝产出任何强会议状态。
        parsed.firstOrNull { it.compact.contains("加载中") || it.compact.contains("请稍后") }?.let {
            return occluded("occluded:loading", it, context, trigger, triggerEvidence)
        }
        parsed.firstOrNull {
            it.compact.contains("现在进入") || it.compact.contains("现在进人")
        }?.let {
            return occluded("occluded:transition", it, context, trigger, triggerEvidence)
        }
        val overlayCenterY = stateHeight / 2f
        parsed.firstOrNull {
            inDesignRoi(it, stateWidth, .30f, .70f, overlayCenterY - 200f, overlayCenterY + 200f) &&
                it.box.height >= 48f &&
                phaseOf(it.compact) != MeetingPhase.UNKNOWN
        }?.let {
            return occluded("occluded:transition_overlay", it, context, trigger, triggerEvidence)
        }
        val hasConfirm = parsed.any { it.compact == "确认" }
        val hasCancel = parsed.any { it.compact == "取消" }
        parsed.firstOrNull {
            it.compact.contains("重置") || it.compact.contains("角色详情") ||
                it.compact.contains("开始训练") || (hasConfirm && hasCancel)
        }?.let {
            return occluded("occluded:selection_menu", it, context, trigger, triggerEvidence)
        }

        val evidence = mutableListOf<Evidence>()
        val notes = mutableListOf<String>()

        // 1) 阶段标题（左上角）。
        val headerBand = parsed.filter { inDesignRoi(it, stateWidth, .05f, .30f, HEADER_Y1, HEADER_Y2) }
        val headerLine = headerBand.firstOrNull { phaseOf(it.compact) != MeetingPhase.UNKNOWN }
        var phase = headerLine?.let { phaseOf(it.compact) } ?: MeetingPhase.UNKNOWN
        var remainingSec: Int? = null
        if (headerLine != null) {
            remainingSec = parseSeconds(headerLine.compact)
                ?: headerBand.asSequence().mapNotNull { parseSeconds(it.compact) }.firstOrNull()
            evidence += evidence("phase_header", headerLine, context, .96f)
            notes += "phase_header"
        }

        // 2) 公布阶段票面（与阶段标题同帧，一次性读取，绝不累计）。
        var vote: VoteObservation? = null
        if (phase == MeetingPhase.BALLOT_REVEAL) {
            vote = parseVote(parsed, headerBand, context, stateWidth, stateHeight, evidence)
        }

        // 3) 报告开局（没有阶段标题时）。
        var opening: OpeningObservation? = null
        if (phase == MeetingPhase.UNKNOWN) {
            opening = parseOpening(parsed, context, stateWidth, stateHeight, evidence)
            if (opening != null) {
                phase = MeetingPhase.OPENING
                notes += "opening"
            }
        }

        // 4) 结果动画（没有阶段标题/开局时）。不从票数反推放逐。
        var outcome: MeetingOutcome? = null
        if (phase == MeetingPhase.UNKNOWN) {
            outcome = parseOutcome(parsed, context, stateWidth, stateHeight, evidence)
            if (outcome != null) {
                phase = MeetingPhase.RESULT
                notes += "outcome"
            }
        }

        // 5) 轮麦阶段专用：current/next 发言提示、自己结束发言按钮。
        var current: SpeakerPrompt? = null
        var next: SpeakerPrompt? = null
        var selfSpeaking = false
        var selfEvidence: Evidence? = null
        if (phase == MeetingPhase.ROLL_CALL) {
            val prompts = parsed.filter {
                inDesignRoi(it, stateWidth, PROMPT_X1, PROMPT_X2, PROMPT_Y1, PROMPT_Y2) &&
                    parsePrompt(it.compact) != null
            }
            val distinct=prompts.distinctBy { parsePrompt(it.compact)?.currentSeat }
            if(distinct.size>1)notes+="conflicting_speakers"
            val promptLine=distinct.singleOrNull()
            if (promptLine != null) {
                val prompt = parsePrompt(promptLine.compact)!!
                current = SpeakerPrompt(
                    prompt.currentSeat,
                    prompt.currentConfidence,
                    evidence("speaker_prompt", promptLine, context, prompt.currentConfidence),
                )
                if (prompt.nextSeat != null) {
                    val nextConfidence = prompt.nextConfidence ?: prompt.currentConfidence
                    next = SpeakerPrompt(
                        prompt.nextSeat,
                        nextConfidence,
                        evidence("next_speaker_prompt", promptLine, context, nextConfidence),
                    )
                }
                evidence += current.evidence
                if (next != null) evidence += next.evidence
            }
            val selfLine = parsed.firstOrNull {
                inDesignRoi(it, stateWidth, SELF_BUTTON_X1, SELF_BUTTON_X2, SELF_BUTTON_Y1, SELF_BUTTON_Y2) &&
                    selfButtonOf(it.compact)
            }
            if (selfLine != null) {
                selfSpeaking = true
                val conf = if (selfLine.compact == "结束发言") .97f else .84f
                selfEvidence = evidence("self_speaking_button", selfLine, context, conf)
                evidence += selfEvidence
            }
        }

        return FrameObservation(
            phase = phase,
            phaseRemainingSec = remainingSec,
            trigger = trigger,
            triggerEvidence = triggerEvidence,
            currentSpeaker = current,
            nextSpeaker = next,
            selfSpeaking = selfSpeaking,
            selfSpeakingEvidence = selfEvidence,
            opening = opening,
            vote = vote,
            outcome = outcome,
            notes = notes,
            occluded = false,
            evidence = evidence,
            selfSeat = context.selfSeat,
            selfName = context.selfName,
            frameSeq = context.frameSeq,
            sourceSequence = context.sourceSequence,
        )
    }

    // ---- 内部表示 ----

    private data class L(val raw: OcrLine, val compact: String, val box: Box) {
        val cx: Float get() = box.centerX
        val cy: Float get() = box.centerY
    }

    private data class DesignPosition(val nx: Float, val designY: Float)

    private fun L.designPosition(stateWidth: Int) = DesignPosition(cx / stateWidth, cy)

    /** x1/x2 are fractions of the design width; y1/y2 are 1280-wide design pixels. */
    private fun inDesignRoi(
        line: L,
        stateWidth: Int,
        x1: Float,
        x2: Float,
        y1: Float,
        y2: Float,
    ): Boolean {
        val p = line.designPosition(stateWidth)
        return p.nx in x1..x2 && p.designY in y1..y2
    }

    private fun toLine(line: OcrLine, stateWidth: Int, stateHeight: Int): L? {
        if (stateWidth <= 0 || stateHeight <= 0) return null
        if (line.text.isBlank()) return null
        val box = Box(line.left, line.top, line.right, line.bottom)
        if (box.width <= 0 || box.height <= 0) return null
        return L(line, compact(line.text), box)
    }

    private fun compact(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).replace(Regex("\\s+"), "")

    private fun evidence(
        kind: String,
        line: L?,
        context: ParseContext,
        confidence: Float?,
    ) = Evidence(
        kind = kind,
        frameSeq = context.frameSeq,
        atMs = context.atMs,
        text = line?.raw?.text?.trim(),
        box = line?.box,
        confidence = confidence,
    )

    private fun occluded(
        note: String,
        line: L?,
        context: ParseContext,
        trigger: TriggerType,
        triggerEvidence: TriggerEvidence?,
    ) = FrameObservation(
        phase = MeetingPhase.UNKNOWN,
        trigger = trigger,
        triggerEvidence = triggerEvidence,
        notes = listOf(note),
        occluded = true,
        evidence = listOfNotNull(
            line?.let { evidence("occlusion", it, context, null) },
        ),
        selfSeat = context.selfSeat,
        selfName = context.selfName,
        frameSeq = context.frameSeq,
        sourceSequence = context.sourceSequence,
    )

    // ---- 阶段 ----

    private fun phaseOf(text: String): MeetingPhase = when {
        text.contains("轮麦阶段") || text.contains("轮麥阶段") || text.contains("轮麦") -> MeetingPhase.ROLL_CALL
        text.contains("投票阶段") || text.contains("投票阶") || text.contains("讨论阶段") ||
            text.contains("自由发言") || text.contains("自由麦") -> MeetingPhase.OPEN_MIC_VOTE
        text.contains("公布阶段") || text.contains("公佈阶段") -> MeetingPhase.BALLOT_REVEAL
        else -> MeetingPhase.UNKNOWN
    }

    private fun parseSeconds(text: String): Int? {
        val m = Regex("阶段\\s*([0-9OolI]{1,3})\\s*秒").find(text)
            ?: Regex("([0-9OolI]{1,3})\\s*秒").find(text)
            ?: return null
        return repairNumber(m.groupValues[1])?.takeIf { it in 0..999 }
    }

    // ---- 发言提示与自己发言 ----

    private data class ParsedPrompt(
        val currentSeat: Int,
        val nextSeat: Int?,
        val currentConfidence: Float,
        val nextConfidence: Float?,
    )

    private val currentPrompt = Regex("^0?([1-9]|1[0-5])号?发[言吉高育]?中(.*)$")
    private val nextPrompt = Regex(
        "^[,，、\\s]*0?([1-9]|1[0-5])号?\\s*(?:请|靖|清|诸|淮)?(?:准备|淮备|准[备各]|淮各)",
    )

    private fun parsePrompt(compact: String): ParsedPrompt? {
        val text = compact.trimStart('|', '丨', '_', '-', '—', '[', ']', '【', '】', ',', '，')
        val m = currentPrompt.find(text) ?: return null
        val current = m.groupValues[1].toIntOrNull() ?: return null
        val tail = m.groupValues[2]
        val n = nextPrompt.find(tail)
        val next = n?.groupValues?.get(1)?.toIntOrNull()
        val cleanCurrent = text.contains("发言中")
        val cleanNext = next != null && Regex("""^[,，、]*0?(?:[1-9]|1[0-5])号?请准备$""").matches(tail)
        val noisyNext = next != null && !cleanNext
        val trailing = tail.isNotEmpty() && next == null
        val currentConfidence = when {
            trailing -> .62f
            next != null && cleanCurrent && cleanNext -> .96f
            next != null -> .82f
            cleanCurrent -> .86f
            else -> .80f
        }
        val nextConfidence = when {
            next == null -> null
            cleanNext -> .95f
            else -> .80f
        }
        return ParsedPrompt(
            currentSeat = current,
            nextSeat = next,
            currentConfidence = if (noisyNext && nextConfidence != null && cleanCurrent) minOf(currentConfidence, .90f) else currentConfidence,
            nextConfidence = nextConfidence,
        )
    }

    private fun selfButtonOf(compact: String): Boolean =
        compact.contains("结束发言") || compact.contains("结束发吉")

    // ---- 报告开局 ----

    private fun parseOpening(
        lines: List<L>,
        context: ParseContext,
        stateWidth: Int,
        stateHeight: Int,
        allEvidence: MutableList<Evidence>,
    ): OpeningObservation? {
        val rawLines = lines.map { it.raw }
        val anchor = MeetingOpeningLayout.findTitleAnchor(
            rawLines,
            designWidth = stateWidth,
            designHeight = stateHeight.toFloat(),
        ) ?: return null
        val title = lines.firstOrNull { it.raw == anchor.title } ?: return null
        val outLabel = MeetingOpeningLayout.findOutLabel(rawLines, anchor.title)
            ?.let { target -> lines.firstOrNull { it.raw == target } }
        val noDeadLine = MeetingOpeningLayout.findNoDeadLine(rawLines, anchor.title)
            ?.let { target -> lines.firstOrNull { it.raw == target } }
        val hostLine = MeetingOpeningLayout.findHostLine(rawLines, anchor.title)
            ?.let { target -> lines.firstOrNull { it.raw == target } }
        val hostDeadCount = hostLine?.let { MeetingOpeningLayout.parseHostDeadCount(it.raw.text) }

        val titleEvidence = evidence("opening_report_title", title, context, .95f)
        val hostEvidence = hostLine?.let { evidence("opening_host_dead_count", it, context, if (hostDeadCount != null) .9f else .5f) }
        val noDeadEvidence = noDeadLine?.let { evidence("opening_no_dead", it, context, .9f) }
        allEvidence += titleEvidence
        hostEvidence?.let { allEvidence += it }
        noDeadEvidence?.let { allEvidence += it }

        // caller：只在中上报告者卡片区域找；读不清座位就置 null，不猜测。
        val upper = outLabel?.box?.top?.toFloat() ?: (title.box.bottom + 144f)
        val yMin = title.box.bottom - 2
        val callerCandidates = lines.asSequence()
            .filter {
                val p = it.designPosition(stateWidth)
                p.nx in .24f.. .62f && it.cy in yMin.toFloat()..upper && it.compact.isNotEmpty()
            }
            .filterNot { l ->
                val t = l.compact
                t.contains("报告") || t.contains("出局") || t.contains("主持") || t.contains("本回") ||
                    t.contains("找到了") || t.contains("托管中") || t.contains("输入") ||
                    t.contains("总任务") || t.contains("任务进度") || t == "提醒" || t == "警告"
            }
            .toList()
        val numericSeatLines = callerCandidates.mapNotNull { line ->
            pureSeatOf(line.raw.text)?.let { seat -> line to seat }
        }
        val namedCandidates = callerCandidates
            .filter { pureSeatOf(it.raw.text) == null }
            .mapNotNull { line ->
                parseCaller(line.raw.text).takeIf { it.name != null || it.seat != null }?.let { parsed -> line to parsed }
            }
        val namePick = namedCandidates
            .filter { it.second.name != null }
            .minByOrNull { callerScore(it.first, title) }
        val anyPick = namedCandidates.minByOrNull { callerScore(it.first, title) }
        val callerLine = namePick?.first ?: anyPick?.first
            ?: numericSeatLines.minByOrNull { callerScore(it.first, title) }?.first
        val caller = namePick?.second ?: anyPick?.second
            ?: numericSeatLines.minByOrNull { callerScore(it.first, title) }?.let { CallerParse(it.second, null) }
        var callerSeat = caller?.seat
        val callerName = caller?.name
        if (callerSeat == null && callerLine != null) {
            // Real 20:9 OCR often splits the reporter badge into "9" and "hyL" on the same row.
            // Join only an adjacent numeric badge to that caller row; never guess from geometry alone.
            val numeric = numericSeatLines
                .filter { abs(it.first.cy - callerLine.cy) <= 20f }
                .minByOrNull { abs(it.first.cx - callerLine.cx) + abs(it.first.cy - callerLine.cy) }
            if (numeric != null) callerSeat = numeric.second
        }
        val callerEvidence = callerLine?.let {
            evidence("opening_caller", it, context, caller?.let { c -> if (c.seat != null) .82f else .55f })
        }
        callerEvidence?.let { allEvidence += it }

        val deadCoverage: Coverage
        val deadCandidates = mutableListOf<SeatCandidate>()
        val foundCandidates = mutableListOf<SeatCandidate>()
        val managedCandidates = mutableListOf<SeatCandidate>()

        val knownNoDead = noDeadLine != null || hostDeadCount == 0
        if (knownNoDead) {
            deadCoverage = Coverage.FULL
        } else {
            val cardLines = if (outLabel != null) {
                lines.filter {
                    val p = it.designPosition(stateWidth)
                    p.nx in .05f.. .72f && it.cy > outLabel.box.centerY + 2f &&
                        parseSeatLabel(it.raw.text) != null
                }
            } else emptyList()
            cardLines.forEach { l ->
                val seat = parseSeatLabel(l.raw.text) ?: return@forEach
                if (deadCandidates.none { it.seat == seat }) {
                    deadCandidates += SeatCandidate(
                        seat,
                        .45f,
                        evidence("dead_card_candidate", l, context, .45f),
                    )
                }
            }
            val distinctDeadSeats = deadCandidates.map { it.seat }.distinct()
            deadCoverage = when {
                // 仅 OCR 时，明确来源的座位号数量与主持文案人数一致才允许升 FULL。
                hostDeadCount != null && hostDeadCount > 0 &&
                    distinctDeadSeats.size == hostDeadCount -> Coverage.FULL
                deadCandidates.isNotEmpty() -> Coverage.PARTIAL
                else -> Coverage.UNKNOWN
            }

            // 找到了 / 托管中：同行最近卡片座位；独立行也可带座位前缀。
            lines.forEach { marker ->
                if (!marker.compact.contains("找到了") && !marker.compact.contains("托管中")) return@forEach
                val directSeat = parseSeatLabel(marker.raw.text)
                val seat = directSeat ?: nearestCardSeat(marker, cardLines, stateWidth)
                if (seat != null) {
                    val candidate = SeatCandidate(
                        seat,
                        .52f,
                        evidence(if (marker.compact.contains("找到了")) "found_body_candidate" else "managed_candidate", marker, context, .52f),
                    )
                    if (marker.compact.contains("找到了")) {
                        if (foundCandidates.none { it.seat == seat }) foundCandidates += candidate
                    } else {
                        if (managedCandidates.none { it.seat == seat }) managedCandidates += candidate
                    }
                }
            }
        }

        foundCandidates.forEach { it.evidence?.let { e -> allEvidence += e } }
        managedCandidates.forEach { it.evidence?.let { e -> allEvidence += e } }
        deadCandidates.forEach { it.evidence?.let { e -> allEvidence += e } }

        return OpeningObservation(
            callerSeat = callerSeat,
            callerName = callerName,
            callerSeatConfidence = callerSeat?.let { .72f },
            callerNameConfidence = callerName?.let { if (callerSeat != null) .82f else .55f },
            callerEvidence = callerEvidence,
            selfSeat = context.selfSeat,
            selfName = context.selfName,
            seatCount = context.seatCount,
            hostDeadCount = hostDeadCount,
            hostDeadEvidence = hostEvidence,
            deadSeats = deadCandidates,
            deadCoverage = deadCoverage,
            foundBodySeats = foundCandidates,
            foundBodyCoverage = if (foundCandidates.isNotEmpty()) Coverage.PARTIAL else Coverage.UNKNOWN,
            managedSeats = managedCandidates,
            managedCoverage = if (managedCandidates.isNotEmpty()) Coverage.PARTIAL else Coverage.UNKNOWN,
            noDeadEvidence = noDeadEvidence,
            titleEvidence = titleEvidence,
        )
    }

    private data class CallerParse(val seat: Int?, val name: String?)

    private val callerSeatRegex = Regex("^[（(【\\[]?0?([1-9]|1[0-5])[)）】\\]]?(?:号)?(?:[\\s、,，:：\\-]+)(.+)$")
    private val seatLabelRegex = callerSeatRegex

    private fun parseSeatLabel(raw: String): Int? {
        val t = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
        return callerSeatRegex.find(t)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun parseCaller(raw: String): CallerParse {
        val t = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim(' ', '|', '丨', '_', '-', '—', ',', '，')
        val m = callerSeatRegex.find(t)
        if (m != null) {
            val seat = m.groupValues[1].toIntOrNull()
            val name = cleanName(m.groupValues[2])
            return CallerParse(seat, name)
        }
        return CallerParse(null, cleanName(t))
    }

    /** A standalone badge such as "9" / "09" / "(9)" on the reporter row; never a name. */
    private fun pureSeatOf(raw: String): Int? {
        val t = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim(
            ' ', '|', '丨', '_', '-', '—', ',', '，',
        )
        return Regex("^[（(【\\[]?0?([1-9]|1[0-5])[)）】\\]]?(?:号)?$")
            .find(t)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun callerScore(line: L, title: L): Float =
        abs(line.cy - title.box.bottom) + abs(line.cx - title.box.centerX) * .35f

    private fun cleanName(raw: String): String? {
        val t = raw.trim(' ', '|', '丨', '-', '—', ',', '，', ':', '：')
        if (t.isBlank()) return null
        val parts = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        val name = if (parts.size >= 2) parts.last() else t.replace(Regex("^[^\\p{IsHan}A-Za-z]+"), "")
        return name.trim().takeIf { it.isNotBlank() && it.any { c -> c.isLetter() || c in '\u4e00'..'\u9fff' } }
    }

    private fun nearestCardSeat(marker: L, cardLines: List<L>, stateWidth: Int): Int? {
        val candidates = cardLines.mapNotNull { line ->
            val seat = parseSeatLabel(line.raw.text) ?: return@mapNotNull null
            val dy = abs(line.box.centerY - marker.box.centerY)
            val dx = marker.box.centerX - line.box.centerX
            // Both x and y use 1280-wide design pixels; the old code compared an x distance with
            // a height-derived threshold, which drifted on taller phones.
            if (dy <= 32f && dx >= -stateWidth * .02f) Triple(seat, dy, dx) else null
        }.sortedWith(compareBy<Triple<Int, Float, Float>> { it.second }.thenBy { abs(it.third) })
        return candidates.firstOrNull()?.first
    }

    // ---- 票面 ----

    private fun parseVote(
        lines: List<L>,
        headerBand: List<L>,
        context: ParseContext,
        stateWidth: Int,
        stateHeight: Int,
        allEvidence: MutableList<Evidence>,
    ): VoteObservation {
        val headerTexts = headerBand.sortedWith(compareBy<L> { it.box.top }.thenBy { it.box.left })
        val headerCombined = headerTexts.joinToString(" ") { it.raw.text }
        val abstain = parseAbstain(headerCombined) ?: headerTexts.asSequence().mapNotNull { parseAbstain(it.compact) }.firstOrNull()
        val voteEvidence = mutableListOf<Evidence>()
        headerTexts.firstOrNull { it.compact.contains("弃票") || it.compact.contains("公布阶段") }?.let {
            val ev = evidence("ballot_header", it, context, if (abstain != null) .9f else .6f)
            voteEvidence += ev
            allEvidence += ev
        }

        val seatVotes = linkedMapOf<Int, Int>()
        val rawTexts = mutableListOf<String>()
        headerTexts.forEach { rawTexts += it.raw.text }
        lines.forEach { line ->
            val t = line.raw.text
            val compact = line.compact
            val seatCount = parseSeatVote(compact)
            if (seatCount != null) {
                rawTexts += t
                val ev = evidence("seat_vote", line, context, .82f)
                voteEvidence += ev
                allEvidence += ev
                val (seat, count) = seatCount
                val existing = seatVotes[seat]
                if (existing == null) seatVotes[seat] = count
                else if (existing != count) {
                    // 同一帧出现冲突，宁可撤掉该座位的阳性票数并留原文，也不猜一个值。
                    seatVotes.remove(seat)
                    allEvidence += evidence("seat_vote_conflict", line, context, .5f)
                }
            } else if (Regex("^[xX×][0-9OolI]{1,2}$").matches(compact)) {
                if (inDesignRoi(line, stateWidth, .05f, .60f, 0f, stateHeight.toFloat())) rawTexts += t
            }
        }
        val coverage = if (abstain != null || seatVotes.isNotEmpty()) Coverage.PARTIAL else Coverage.UNKNOWN
        return VoteObservation(
            abstainCount = abstain,
            seatVotes = seatVotes,
            rawTexts = rawTexts.distinct(),
            coverage = coverage,
            evidence = voteEvidence,
        )
    }

    private fun parseAbstain(text: String): Int? {
        val clean = compact(text)
        val numbered = Regex("公布阶段.{0,6}?0?[xX×]([0-9OolIsS|B]{1,2})弃票").find(clean)
            ?: Regex("(?:^|[^0-9A-Za-z])0?[xX×]([0-9OolIsS|B]{1,2})弃票").find(clean)
        val digits = numbered?.groupValues?.get(1) ?: return null
        return repairNumber(digits)?.takeIf { it in 0..99 }
    }

    private fun parseSeatVote(compact: String): Pair<Int, Int>? {
        val m1 = Regex("(?:^|[^0-9])0?([1-9]|1[0-5])号(?:玩家)?[:：]?[xX×]([0-9OolIsS|B]{1,2})(?![0-9])")
            .find(compact)
        if (m1 != null) {
            val seat = m1.groupValues[1].toIntOrNull() ?: return null
            val count = repairNumber(m1.groupValues[2]) ?: return null
            return if (count > 0 && count <= 99) seat to count else null
        }
        val m2 = Regex("(?:^|[^0-9])0?([1-9]|1[0-5])号(?:玩家)?[:：]([1-9]|[1-9][0-9])票").find(compact)
        if (m2 != null) {
            val seat = m2.groupValues[1].toIntOrNull() ?: return null
            val count = m2.groupValues[2].toIntOrNull() ?: return null
            return if (count > 0) seat to count else null
        }
        return null
    }

    private fun repairNumber(text: String): Int? = buildString {
        text.forEach { c ->
            append(
                when (c) {
                    'I', 'l', '|' -> '1'
                    'O', 'o' -> '0'
                    'S', 's' -> '5'
                    'B' -> '8'
                    else -> c
                },
            )
        }
    }.toIntOrNull()

    // ---- 结果动画 ----

    private fun parseOutcome(
        lines: List<L>,
        context: ParseContext,
        stateWidth: Int,
        stateHeight: Int,
        allEvidence: MutableList<Evidence>,
    ): MeetingOutcome? {
        val center = lines.filter { inDesignRoi(it, stateWidth, OUTCOME_X1, OUTCOME_X2, OUTCOME_Y1, OUTCOME_Y2) }
        if (center.isEmpty()) return null
        val cleaned = center.map { it to stripSkipButton(it.compact) }
            .filter { (_, text) -> text.isNotBlank() && !skipOnly.containsMatchIn(text) }
        if (cleaned.isEmpty()) return null

        // 放逐只在结果区出现明确「N号…放逐」时成立；绝不用票数推断。
        val exile = cleaned.firstOrNull { (_, t) ->
            Regex("(?:[1-9]|1[0-5])号(?:玩家)?(?:被)?放逐").containsMatchIn(t) ||
                Regex("放逐[:：]?(?:[1-9]|1[0-5])号").containsMatchIn(t)
        }
        if (exile != null) {
            val (line, text) = exile
            val seats = Regex("([1-9]|1[0-5])号").findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()
            if (seats.isNotEmpty()) {
                val ev = evidence("outcome_exiled", line, context, .86f)
                allEvidence += ev
                val raw = cleaned.joinToString(" / ") { it.second }
                return MeetingOutcome(
                    kind = ResultKind.EXILED,
                    eliminatedSeats = seats,
                    rawText = raw,
                    evidence = ev,
                    confidence = .86f,
                )
            }
        }
        // 真实放逐动画文案：“<玩家名>不被需要了”（也可能缺失“了”）。名字不是座位号，绝不从票数映射。
        val animation = Regex("^(.{1,28}?)(?:不被需要了?|被投出(?:去看)?[星呈]星了?|不会回[来來]了|要去一个更好的地方|想凑近点看看星星)[!！。.,，]*$")
        val named = cleaned.firstOrNull { (_, t) -> animation.matches(t) }
        if (named != null) {
            val (line, text) = named
            val phrase = animation.find(text)
            if (phrase != null) {
                val rawPrefix = phrase.groupValues[1].trim(
                    ' ', '|', '丨', '_', '-', '—', ',', '，', '、', ':', '：',
                    '[', ']', '【', '】', '(', ')', '（', '）',
                )
                // 只有玩家名前明确带“N号”时才填座位；名字本身或票数都不能反推座位。
                val seatPrefix = Regex("^[（(【\\[]?0?([1-9]|1[0-5])[)）】\\]]?号(?:玩家)?(.*)$").find(rawPrefix)
                val seats = seatPrefix?.groupValues?.get(1)?.toIntOrNull()?.let { listOf(it) } ?: emptyList()
                val namePart = (if (seatPrefix != null) seatPrefix.groupValues[2] else rawPrefix).trim(
                    ' ', '|', '丨', '_', '-', '—', ',', '，', '、', ':', '：',
                    '[', ']', '【', '】', '(', ')', '（', '）',
                )
                val eliminatedName = namePart.takeIf { it.isNotBlank() }?.let {
                    // Digits can be part of a nickname, not a seat prefix ("63岁…").
                    if(it.first().isDigit() && it.any { c->c.isLetter() }) it else cleanName(it)
                }
                val ev = evidence("outcome_exiled_name", line, context, .90f)
                allEvidence += ev
                val raw = cleaned.joinToString(" / ") { it.second }
                return MeetingOutcome(
                    kind = ResultKind.EXILED,
                    eliminatedSeats = seats,
                    rawText = raw,
                    evidence = ev,
                    confidence = .90f,
                    eliminatedName = eliminatedName,
                )
            }
        }
        val tie = cleaned.firstOrNull { (_, t) -> t.contains("平票") || t.contains("平栗") }
        val majority = cleaned.firstOrNull { (_, t) ->
            t.contains("多数弃票") || t.contains("多数弃栗") || t.contains("多数弃标")
        }
        val insufficient = cleaned.firstOrNull { (_, t) ->
            t.contains("少数票") || t.contains("未达多数") || t.contains("票数不足")
        }
        val safety = cleaned.firstOrNull { (_, t) ->
            t.contains("安全") || t.contains("大家暂时")
        }
        val main = tie ?: majority ?: insufficient ?: safety ?: return null
        val kind = ResultKind.NO_ELIMINATION
        val reason = when {
            tie != null -> NoEliminationReason.TIE
            majority != null -> NoEliminationReason.MAJORITY_ABSTAIN
            // “少数票/未达多数/票数不足”或仅出现“暂时安全”都不足以断定多数弃票。
            else -> NoEliminationReason.UNKNOWN
        }
        val ev = evidence(
            when {
                tie != null -> "outcome_tie"
                majority != null -> "outcome_majority_abstain"
                insufficient != null -> "outcome_insufficient_votes"
                else -> "outcome_safety_only"
            },
            main.first,
            context,
            if (reason == NoEliminationReason.UNKNOWN) .68f else .93f,
        )
        allEvidence += ev
        val raw = cleaned.joinToString(" / ") { it.second }
        return MeetingOutcome(
            kind = kind,
            eliminatedSeats = emptyList(),
            noEliminationReason = reason,
            rawText = raw,
            evidence = ev,
            confidence = ev.confidence,
        )
    }

    private val skipOnly = Regex("^[\\[【(（]?跳过[\\]】)）]?$")
    private fun stripSkipButton(text: String): String {
        var s = text.replace(Regex("\\[[^\\]]*跳过[^\\]]*\\]"), "")
        s = s.replace(Regex("【[^】]*跳过[^】]*】"), "")
        s = s.replace(Regex("\\[[^\\]]*跳[^\\]]*$"), "")
        return s.trim()
    }
}
