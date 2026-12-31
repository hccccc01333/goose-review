package com.gooseassist.meeting

/**
 * 会议会话状态机；纯内存、无持久化。
 * 每次 observe 绑定一个 (gameId, meetingIndex) 作用域；切换作用域自动丢弃上一场状态。
 */
class MeetingSessionTracker {
    private data class PendingSpeaker(
        val seat: Int,
        val atMs: Long,
        val evidence: Evidence?,
        val nextSeat: Int?,
    )

    private class MutableState(val scope: MeetingScope) {
        var phase = MeetingPhase.UNKNOWN
        var trigger = TriggerType.UNKNOWN
        var triggerEvidence: TriggerEvidence? = null
        var opening: OpeningObservation? = null
        val turns = mutableListOf<Turn>()
        var activeTurn: Turn? = null
        var pendingSpeaker: PendingSpeaker? = null
        var lastNextHint: SpeakerPrompt? = null
        var vote: VoteObservation? = null
        var outcome: MeetingOutcome? = null
        val annotations = mutableListOf<AnnotationChange>()
        val conflicts = mutableListOf<String>()
        val notes = mutableListOf<String>()
        var expectedOrder: List<Int>? = null
        var lastOrderSeat: Int? = null
        var selfSeat: Int? = null
        var selfName: String? = null
        var lastAtMs: Long? = null
        var lastFrameSequence: Long? = null
        var lastSourceSequence: Long? = null
        var rollCallSeen = false
        var rollCallCompleted = false
        var firstTurnStarted = false
        var currentDead = CurrentDeadObservation()
        val nameResolver = MeetingNameResolver()
    }

    private data class Event(
        val kind: UpdateKind,
        val turn: Turn? = null,
        val vote: VoteObservation? = null,
        val outcome: MeetingOutcome? = null,
        val annotation: AnnotationChange? = null,
        val message: String? = null,
    )

    private var state: MutableState? = null
    private val seenSourceSequences = mutableSetOf<Long>()
    private val seenAnnotationKeys = mutableSetOf<String>()

    /**
     * 消费一帧观测。atMs 必须是调用方提供的会议内 monotonic 时间；turn 时长只由此值计算。
     * `frameSeq` 仅作闭源帧/证据定位；去重优先用 observation.sourceSequence。
     */
    fun observe(
        scope: MeetingScope,
        observation: FrameObservation,
        atMs: Long,
        frameSeq: Long? = null,
        annotations: List<AnnotationChange> = emptyList(),
        verifiedCards: Map<Int,String> = emptyMap(),
    ): List<MeetingSessionUpdate> {
        val current = state
        if (current != null && current.scope != scope && compareScopes(scope, current.scope) < 0) {
            // 上一场/上一局的迟到帧直接丢弃，不污染当前会议。
            return emptyList()
        }
        val st = ensureScope(scope)
        val events = mutableListOf<Event>()
        val sequence = observation.sourceSequence ?: frameSeq
        val regressions = mutableListOf<String>()
        st.lastAtMs?.let { last -> if (atMs < last) regressions += "atMs_retrogress:$atMs<$last" }
        st.lastSourceSequence?.let { last ->
            if (sequence != null && sequence < last) regressions += "sourceSequence_retrogress:$sequence<$last"
        }
        if (regressions.isNotEmpty()) {
            addNoteEvent(st, events, "rejected_out_of_order:${regressions.joinToString(";")}")
            return publication(st, events)
        }
        applyAnnotations(st, scope, atMs, annotations, events)

        if (sequence != null && !seenSourceSequences.add(sequence)) {
            return publication(st, events)
        }
        if (observation.occluded || observation.phase == MeetingPhase.UNKNOWN) {
            return publication(st, events)
        }

        st.lastAtMs = atMs
        st.lastFrameSequence = frameSeq ?: observation.frameSeq
        st.lastSourceSequence = sequence
        observation.selfSeat?.let { st.selfSeat = it }
        observation.selfName?.let { st.selfName = it }
        st.nameResolver.observeCards(verifiedCards)
        if (observation.seatNames.isNotEmpty()) st.nameResolver.observe(observation.seatNames)

        applyTrigger(st, observation, events)
        applyCurrentDead(st, observation, events)
        applyOpening(st, observation, events)

        val oldPhase = st.phase
        val newPhase = observation.phase
        if (newPhase != MeetingPhase.UNKNOWN && newPhase != oldPhase) {
            if (oldPhase == MeetingPhase.ROLL_CALL && newPhase != MeetingPhase.ROLL_CALL) {
                endActiveTurn(st, atMs, events)
                if (st.rollCallSeen) st.rollCallCompleted = true
                st.pendingSpeaker = null
                st.lastNextHint = null
            }
            st.phase = newPhase
            events += Event(UpdateKind.PHASE)
            if (newPhase == MeetingPhase.ROLL_CALL) {
                st.rollCallSeen = true
                refreshExpectedOrder(st, events)
            }
        }

        if (newPhase == MeetingPhase.ROLL_CALL) {
            processRollCall(st, observation, atMs, frameSeq, events)
        }

        observation.vote?.let { vote ->
            if (shouldReplaceVote(st.vote, vote) && vote != st.vote) {
                // 公布画面一次性完整展示；替换而不跨帧累计，且不允许低覆盖/空票面降级旧观测。
                st.vote = vote
                events += Event(UpdateKind.VOTE, vote = vote)
            }
        }
        val outcomeBefore = st.outcome
        observation.outcome?.let { outcome ->
            val merged = mergeOutcome(st, outcome, events)
            if (merged != st.outcome) st.outcome = merged
        }
        resolveOutcomeSeat(st, observation.seatNames, events)
        if (st.outcome != outcomeBefore) {
            events += Event(UpdateKind.OUTCOME, outcome = st.outcome)
        }

        return publication(st, events)
    }

    fun snapshot(): MeetingSessionRecord? = state?.let { buildRecord(it, RecordKind.SNAPSHOT) }

    /** 不修改状态地生成终稿记录；若提供 endAtMs/lastAtMs，会把当前轮次在此时收口。 */
    fun finalRecord(endAtMs: Long? = null): MeetingSessionRecord? {
        val st = state ?: return null
        return buildRecord(st, RecordKind.FINAL, endAtMs ?: st.lastAtMs)
    }

    fun reset() {
        state = null
        seenSourceSequences.clear()
        seenAnnotationKeys.clear()
    }

    private fun ensureScope(scope: MeetingScope): MutableState {
        val current = state
        if (current != null && current.scope == scope) return current
        state = MutableState(scope)
        seenSourceSequences.clear()
        seenAnnotationKeys.clear()
        return state!!
    }

    private fun publication(st: MutableState, events: List<Event>): List<MeetingSessionUpdate> {
        if (events.isEmpty()) return emptyList()
        val record = buildRecord(st, RecordKind.SNAPSHOT)
        return events.map { e ->
            MeetingSessionUpdate(
                scope = st.scope,
                kind = e.kind,
                record = record,
                turn = e.turn,
                vote = e.vote,
                outcome = e.outcome,
                annotation = e.annotation,
                message = e.message,
            )
        }
    }

    private fun applyAnnotations(
        st: MutableState,
        scope: MeetingScope,
        atMs: Long,
        annotations: List<AnnotationChange>,
        events: MutableList<Event>,
    ) {
        annotations.forEach { change ->
            if (change.meetingIndex != null && change.meetingIndex != scope.meetingIndex) return@forEach
            if (change.beforeLabel == change.afterLabel) return@forEach
            // 去重键必须使用原始内容与显式 atMs；不能用帧时间兜底，否则 atMs=null 的同一标注每帧都会重复。
            val key = listOf(
                scope.gameId?.toString() ?: "",
                scope.meetingIndex,
                change.targetSeat,
                change.beforeLabel ?: "",
                change.afterLabel ?: "",
                change.meetingIndex?.toString() ?: "",
                change.atMs?.toString() ?: "",
            ).joinToString("|")
            if (!seenAnnotationKeys.add(key)) return@forEach
            val normalized = change.copy(
                atMs = change.atMs ?: atMs,
                meetingIndex = change.meetingIndex ?: scope.meetingIndex,
            )
            st.annotations += normalized
            events += Event(UpdateKind.ANNOTATION, annotation = normalized)
        }
    }

    private fun applyTrigger(st: MutableState, observation: FrameObservation, events: MutableList<Event>) {
        val incoming = observation.trigger.takeIf { it != TriggerType.UNKNOWN } ?: return
        if (st.trigger == TriggerType.UNKNOWN) {
            st.trigger = incoming
            st.triggerEvidence = observation.triggerEvidence
            addNote(st, "trigger_from_pre_meeting_evidence")
        } else if (st.trigger != incoming) {
            addConflict(st, events, "trigger_conflict:${st.trigger.name}->${incoming.name}")
        }
    }

    private fun applyOpening(st: MutableState, observation: FrameObservation, events: MutableList<Event>) {
        var opening = observation.opening ?: return
        val selfSeat = st.selfSeat ?: opening.selfSeat
        val selfName = st.selfName ?: opening.selfName
        if (opening.selfSeat == null && selfSeat != null) opening = opening.copy(selfSeat = selfSeat)
        if (opening.selfName == null && selfName != null) opening = opening.copy(selfName = selfName)
        if (opening.callerSeat == null && selfSeat != null && selfName != null && opening.callerName != null &&
            samePlayerName(opening.callerName, selfName)) {
            opening = opening.copy(
                callerSeat = selfSeat,
                callerSeatConfidence = opening.callerSeatConfidence ?: .70f,
            )
            addNote(st, "caller_seat_from_self_name")
        }
        var merged = mergeOpening(st.opening, opening, st, events)
        val mergedSelfSeat = st.selfSeat ?: merged.selfSeat
        val mergedSelfName = st.selfName ?: merged.selfName
        if (merged.callerSeat == null && mergedSelfSeat != null && mergedSelfName != null &&
            merged.callerName != null && samePlayerName(merged.callerName, mergedSelfName)
        ) {
            merged = merged.copy(
                callerSeat = mergedSelfSeat,
                callerSeatConfidence = merged.callerSeatConfidence ?: .70f,
            )
            addNote(st, "caller_seat_from_self_name")
        }
        if (merged != st.opening) {
            st.opening = merged
            events += Event(UpdateKind.OPENING)
        }
        if (st.phase == MeetingPhase.ROLL_CALL || st.rollCallSeen) refreshExpectedOrder(st, events)
    }

    /**
     * 累计阵亡只来自显式 [FrameObservation.currentDead]（例如轮麦棋盘红叉），
     * 不由开局本轮新增阵亡或票数推导。覆盖度更低/不完整的新读数不会降级已有完整集合。
     */
    private fun applyCurrentDead(
        st: MutableState,
        observation: FrameObservation,
        events: MutableList<Event>,
    ) {
        val incoming = observation.currentDead ?: return
        if (observation.phase != MeetingPhase.OPENING && observation.phase != MeetingPhase.ROLL_CALL) return
        if (incoming.coverage == Coverage.UNKNOWN && incoming.seats.isEmpty()) return
        val old = st.currentDead
        val merged = mergeSeatCandidates(
            field = "currentDead",
            old = old.seats,
            oldCoverage = old.coverage,
            incoming = incoming.seats,
            incomingCoverage = incoming.coverage,
            st = st,
            events = events,
            prefix = "current_dead_conflict",
        )
        val seats = merged.first.sortedBy { it.seat }
        val coverage = merged.second
        if (seats == old.seats && coverage == old.coverage) {
            if (st.firstTurnStarted &&
                (incoming.seats.map { it.seat }.distinct().sorted() != old.seats.map { it.seat }.distinct().sorted() ||
                    incoming.coverage != old.coverage)
            ) {
                addNoteEvent(st, events, "current_dead_after_turns_started:order_frozen")
            }
            return
        }
        st.currentDead = CurrentDeadObservation(
            seats = seats,
            coverage = coverage,
            source = incoming.source ?: old.source,
            evidence = if (incoming.evidence.isNotEmpty()) incoming.evidence else old.evidence,
        )
        val eventNote = "current_dead_updated:count=${seats.size}:coverage=${coverage.name}"
        if (st.firstTurnStarted) {
            addNoteEvent(st, events, "$eventNote:after_turns_started:order_frozen")
        } else {
            addNoteEvent(st, events, eventNote)
        }
        refreshExpectedOrder(st, events)
    }

    /**
     * 名字型放逐结果（如「疯批贝贝龙不被需要了」）只按当前会话独立观测到的 seat→name 名册
     * 做唯一解析；不从票数、身份标注或猜测补座位。号码与名册冲突时保留首个结果并报冲突。
     */
    private fun resolveOutcomeSeat(
        st: MutableState,
        currentSeatNames: Map<Int, String>,
        events: MutableList<Event>,
    ) {
        val outcome = st.outcome ?: return
        if (outcome.kind != ResultKind.EXILED) return
        val name = outcome.eliminatedName?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val resolved = st.nameResolver.resolve(name, currentSeatNames) ?: return
        val seats = outcome.eliminatedSeats.distinct().sorted()
        if (seats.isNotEmpty()) {
            if (resolved.seat !in seats) {
                addConflict(
                    st, events,
                    "outcome_name_seat_conflict:name=$name:resolved=${resolved.seat}:result=$seats",
                )
            }
            return
        }
        val updated = outcome.copy(eliminatedSeats = listOf(resolved.seat))
        st.outcome = updated
        addNote(
            st,
            "outcome_name_seat_resolved:name=$name:seat=${resolved.seat}:source=${resolved.source}",
        )
    }

    /**
     * Opening 逐字段合并：旧非空值不覆盖；双方非空不同则保留首个并记 conflict；
     * 座位候选做并集；coverage 取更完整者；读取完整闭合集合时允许升级 FULL。
     */
    private fun mergeOpening(
        existing: OpeningObservation?,
        incoming: OpeningObservation,
        st: MutableState,
        events: MutableList<Event>,
    ): OpeningObservation {
        val old = existing ?: OpeningObservation()
        val callerSeat = keepOld("opening_conflict:callerSeat", old.callerSeat, incoming.callerSeat, true, st, events)
        val callerName = keepOld("opening_conflict:callerName", old.callerName, incoming.callerName, true, st, events)
        val callerSeatConfidence = keepOld(
            "opening_conflict:callerSeatConfidence", old.callerSeatConfidence, incoming.callerSeatConfidence, false, st, events,
        )
        val callerNameConfidence = keepOld(
            "opening_conflict:callerNameConfidence", old.callerNameConfidence, incoming.callerNameConfidence, false, st, events,
        )
        val callerEvidence = keepOld("opening_conflict:callerEvidence", old.callerEvidence, incoming.callerEvidence, false, st, events)
        val selfSeat = keepOld("opening_conflict:selfSeat", old.selfSeat, incoming.selfSeat, true, st, events)
        val selfName = keepOld("opening_conflict:selfName", old.selfName, incoming.selfName, true, st, events)
        val seatCount = keepOld("opening_conflict:seatCount", old.seatCount, incoming.seatCount, true, st, events)
        val hostDeadCount = keepOld("opening_conflict:hostDeadCount", old.hostDeadCount, incoming.hostDeadCount, true, st, events)
        val hostDeadEvidence = keepOld(
            "opening_conflict:hostDeadEvidence", old.hostDeadEvidence, incoming.hostDeadEvidence, false, st, events,
        )
        val noDeadEvidence = keepOld("opening_conflict:noDeadEvidence", old.noDeadEvidence, incoming.noDeadEvidence, false, st, events)
        val titleEvidence = keepOld("opening_conflict:titleEvidence", old.titleEvidence, incoming.titleEvidence, false, st, events)

        val deadMerged = mergeSeatCandidates(
            "deadSeats", old.deadSeats, old.deadCoverage, incoming.deadSeats, incoming.deadCoverage, st, events,
        )
        var deadSeats = deadMerged.first
        var deadCoverage = deadMerged.second
        val distinctDead = deadSeats.map { it.seat }.distinct().sorted()
        if (deadCoverage == Coverage.FULL) {
            if (hostDeadCount != null && distinctDead.size != hostDeadCount) {
                addConflict(
                    st, events,
                    "opening_conflict:deadCoverage:full_count_mismatch:${distinctDead.size}!=$hostDeadCount",
                )
                deadCoverage = if (hostDeadCount == 0 && distinctDead.isEmpty()) Coverage.FULL else Coverage.PARTIAL
            }
        } else if (hostDeadCount != null) {
            when {
                hostDeadCount == 0 && distinctDead.isEmpty() -> deadCoverage = Coverage.FULL
                hostDeadCount > 0 && distinctDead.size == hostDeadCount -> {
                    deadCoverage = Coverage.FULL
                    addNote(st, "dead_coverage_upgraded_by_host_count")
                }
                distinctDead.size > hostDeadCount -> addConflict(
                    st, events,
                    "opening_conflict:deadCount:${distinctDead.size}>$hostDeadCount",
                )
            }
        } else if (deadCoverage == Coverage.UNKNOWN && distinctDead.isNotEmpty()) {
            deadCoverage = Coverage.PARTIAL
        }

        val foundMerged = mergeSeatCandidates(
            "foundBodySeats", old.foundBodySeats, old.foundBodyCoverage,
            incoming.foundBodySeats, incoming.foundBodyCoverage, st, events,
        )
        val managedMerged = mergeSeatCandidates(
            "managedSeats", old.managedSeats, old.managedCoverage,
            incoming.managedSeats, incoming.managedCoverage, st, events,
        )
        var foundSeats = foundMerged.first
        var foundCoverage = foundMerged.second
        if (foundSeats.isNotEmpty() && foundCoverage == Coverage.UNKNOWN) foundCoverage = Coverage.PARTIAL
        var managedSeats = managedMerged.first
        var managedCoverage = managedMerged.second
        if (managedSeats.isNotEmpty() && managedCoverage == Coverage.UNKNOWN) managedCoverage = Coverage.PARTIAL

        return OpeningObservation(
            callerSeat = callerSeat,
            callerName = callerName,
            callerSeatConfidence = callerSeatConfidence,
            callerNameConfidence = callerNameConfidence,
            callerEvidence = callerEvidence,
            selfSeat = selfSeat,
            selfName = selfName,
            seatCount = seatCount,
            hostDeadCount = hostDeadCount,
            hostDeadEvidence = hostDeadEvidence,
            deadSeats = deadSeats.sortedBy { it.seat },
            deadCoverage = deadCoverage,
            foundBodySeats = foundSeats.sortedBy { it.seat },
            foundBodyCoverage = foundCoverage,
            managedSeats = managedSeats.sortedBy { it.seat },
            managedCoverage = managedCoverage,
            noDeadEvidence = noDeadEvidence,
            titleEvidence = titleEvidence,
        )
    }

    private fun <T> keepOld(
        conflictPrefix: String,
        old: T?,
        new: T?,
        recordConflict: Boolean,
        st: MutableState,
        events: MutableList<Event>,
    ): T? {
        if (old == null) return new
        if (new != null && new != old && recordConflict) {
            addConflict(st, events, "$conflictPrefix:$old->$new")
        }
        return old
    }

    private fun mergeSeatCandidates(
        field: String,
        old: List<SeatCandidate>,
        oldCoverage: Coverage,
        incoming: List<SeatCandidate>,
        incomingCoverage: Coverage,
        st: MutableState,
        events: MutableList<Event>,
        prefix: String = "opening_conflict",
    ): Pair<List<SeatCandidate>, Coverage> {
        val oldSeats = old.map { it.seat }.distinct().sorted()
        val newSeats = incoming.map { it.seat }.distinct().sorted()
        if (incomingCoverage == Coverage.UNKNOWN && incoming.isEmpty()) {
            return old to oldCoverage
        }
        if (oldCoverage == Coverage.FULL) {
            val extra = newSeats.filter { it !in oldSeats }
            if (extra.isNotEmpty() || (incomingCoverage == Coverage.FULL && newSeats != oldSeats)) {
                addConflict(
                    st, events,
                    "$prefix:$field:complete_mismatch:$oldSeats->$newSeats",
                )
            }
            return old to Coverage.FULL
        }
        if (incomingCoverage == Coverage.FULL) {
            if (newSeats.isEmpty() && oldSeats.isNotEmpty()) {
                addConflict(
                    st, events,
                    "$prefix:$field:complete_mismatch:$oldSeats->$newSeats",
                )
                return old to oldCoverage
            }
            if (oldSeats.all { it in newSeats }) {
                return incoming.sortedBy { it.seat } to Coverage.FULL
            }
            addConflict(
                st, events,
                "$prefix:$field:complete_mismatch:$oldSeats->$newSeats",
            )
            return unionSeatCandidates(old, incoming) to oldCoverage
        }
        val maxCoverage = if (coverageRank(incomingCoverage) > coverageRank(oldCoverage)) incomingCoverage else oldCoverage
        return unionSeatCandidates(old, incoming) to maxCoverage
    }

    private fun unionSeatCandidates(a: List<SeatCandidate>, b: List<SeatCandidate>): List<SeatCandidate> {
        val result = a.toMutableList()
        val seen = a.map { it.seat }.toMutableSet()
        b.forEach { candidate ->
            if (seen.add(candidate.seat)) result += candidate
        }
        return result
    }

    private fun coverageRank(coverage: Coverage): Int = when (coverage) {
        Coverage.UNKNOWN -> 0
        Coverage.PARTIAL -> 1
        Coverage.FULL -> 2
    }

    // ---- 轮麦 ----

    private fun processRollCall(
        st: MutableState,
        observation: FrameObservation,
        atMs: Long,
        frameSeq: Long?,
        events: MutableList<Event>,
    ) {
        val selfSeat = st.selfSeat ?: observation.selfSeat ?: st.opening?.selfSeat
        val callerSeat = st.opening?.callerSeat

        if (observation.selfSpeaking && selfSeat != null) {
            val active = st.activeTurn
            if (active?.seat != selfSeat) {
                observation.currentSpeaker?.takeIf { it.seat != selfSeat }?.let {
                    addConflict(
                        st, events,
                        "self_speaking_button_but_prompt_${it.seat}_at_${atMs}",
                    )
                }
                endActiveTurn(st, atMs, events)
                startTurn(
                    st = st,
                    seat = selfSeat,
                    startMs = atMs,
                    source = TurnSource.SELF_SPEAKING_UI,
                    confidence = observation.selfSpeakingEvidence?.confidence ?: .95f,
                    managed = false,
                    speaking = true,
                    evidence = observation.selfSpeakingEvidence ?: observation.evidence.firstOrNull(),
                    events = events,
                    frameSeq = frameSeq,
                    atMs = atMs,
                )
            } else if (active.speaking != true ||
                (active.evidence?.kind != "self_speaking_button" && observation.selfSpeakingEvidence != null)
            ) {
                val updated = active.copy(
                    speaking = true,
                    evidence = observation.selfSpeakingEvidence ?: active.evidence,
                )
                if (updated != active) {
                    st.activeTurn = updated
                    events += Event(UpdateKind.TURN_UPDATED, turn = updated)
                }
            }
            st.pendingSpeaker = null
            st.lastNextHint = null
            return
        }

        val prompt = observation.currentSpeaker
        if (prompt != null) {
            val seat = prompt.seat
            val active = st.activeTurn
            if (active?.seat == seat) {
                st.pendingSpeaker = null
                st.lastNextHint = observation.nextSpeaker
                return
            }
            val pending = st.pendingSpeaker
            val pendingMatches = pending?.seat == seat
            val announcedByPreviousNext = st.lastNextHint?.seat == seat
            val canSwitchImmediately = active == null || active.seat == selfSeat ||
                pendingMatches || announcedByPreviousNext
            if (canSwitchImmediately) {
                val startAt = if (pendingMatches) pending!!.atMs else atMs
                if (active != null) endActiveTurn(st, startAt, events)
                val managed = managedFlag(st, seat)
                val speaking = if (managed == true) null else true
                startTurn(
                    st = st,
                    seat = seat,
                    startMs = startAt,
                    source = TurnSource.OCR_PROMPT,
                    confidence = prompt.confidence,
                    managed = managed,
                    speaking = speaking,
                    evidence = prompt.evidence,
                    events = events,
                    frameSeq = frameSeq,
                    atMs = atMs,
                )
                st.pendingSpeaker = null
                st.lastNextHint = observation.nextSpeaker
            } else {
                // 从一名非自己发言人切到下一位：需要连续一帧再次确认（或本轮此前被下一位提示过）。
                st.pendingSpeaker = PendingSpeaker(seat, atMs, prompt.evidence, observation.nextSpeaker?.seat)
            }
            return
        }

        // 无当前发言提示，也非自己按钮。
        st.pendingSpeaker = null
        val active = st.activeTurn
        if (active != null && active.seat == selfSeat && active.speaking == true) {
            // 自己发言时黄色“结束发言”按钮消失且没有下一提示：结束自己的轮次。
            endActiveTurn(st, atMs, events)
            return
        }
        if (active == null && callerSeat != null && callerSeat == selfSeat && !st.firstTurnStarted) {
            // 发起人是自己：从轮麦画面开始即占第一轮（无“X发言中”文本）。
            startTurn(
                st = st,
                seat = selfSeat,
                startMs = atMs,
                source = TurnSource.CALLER_FIRST,
                confidence = st.opening?.callerSeatConfidence ?: .72f,
                managed = false,
                speaking = null,
                evidence = st.opening?.callerEvidence ?: observation.evidence.firstOrNull(),
                events = events,
                frameSeq = frameSeq,
                atMs = atMs,
            )
            st.lastNextHint = null
            return
        }
        val hint = st.lastNextHint
        if (selfSeat != null && hint != null && hint.seat == selfSeat && active?.seat != selfSeat) {
            if (active != null) endActiveTurn(st, atMs, events)
            startTurn(
                st = st,
                seat = selfSeat,
                startMs = atMs,
                source = TurnSource.NEXT_HINT_SELF,
                confidence = minOf(hint.confidence, .80f),
                managed = false,
                speaking = null,
                evidence = hint.evidence,
                events = events,
                frameSeq = frameSeq,
                atMs = atMs,
            )
            st.lastNextHint = null
        }
    }

    private fun startTurn(
        st: MutableState,
        seat: Int,
        startMs: Long,
        source: TurnSource,
        confidence: Float,
        managed: Boolean?,
        speaking: Boolean?,
        evidence: Evidence?,
        events: MutableList<Event>,
        frameSeq: Long?,
        atMs: Long,
    ) {
        val turn = Turn(
            seat = seat,
            startMs = startMs,
            source = source,
            confidence = confidence,
            managed = managed,
            assigned = true,
            speaking = speaking,
            evidence = evidence,
        )
        st.activeTurn = turn
        st.firstTurnStarted = true
        events += Event(UpdateKind.TURN_STARTED, turn = turn)
        if (st.currentDead.coverage == Coverage.FULL &&
            seat in st.currentDead.seats.map { it.seat }
        ) {
            addConflict(st, events, "dead_seat_observed_conflict:seat=$seat")
        }
        checkOrder(st, seat, atMs, frameSeq, events)
    }

    private fun endActiveTurn(st: MutableState, atMs: Long, events: MutableList<Event>): Turn? {
        val active = st.activeTurn ?: return null
        val end = atMs.coerceAtLeast(active.startMs)
        val closed = active.copy(endMs = end)
        st.activeTurn = null
        st.turns += closed
        events += Event(UpdateKind.TURN_ENDED, turn = closed)
        return closed
    }

    private fun managedFlag(st: MutableState, seat: Int): Boolean? {
        if (seat == st.selfSeat) return false
        val opening = st.opening ?: return null
        if (opening.managedSeats.any { it.seat == seat }) return true
        return if (opening.managedCoverage == Coverage.FULL) false else null
    }

    /**
     * 只用累计 currentDead（不是 opening.deadSeats 的本轮新增阵亡）生成固定轮麦顺序。
     * 一旦本轮已有发言/轮次开始，顺序冻结：后续新读数不改写 expectedOrder，只保留冲突/说明。
     */
    private fun refreshExpectedOrder(st: MutableState, events: MutableList<Event>) {
        if (st.firstTurnStarted) return
        val opening = st.opening ?: run { st.expectedOrder = null; return }
        val caller = opening.callerSeat ?: run { st.expectedOrder = null; return }
        val count = opening.seatCount ?: run { st.expectedOrder = null; return }
        if (count !in 1..15 || st.currentDead.coverage != Coverage.FULL) {
            st.expectedOrder = null
            return
        }
        val dead = st.currentDead.seats.map { it.seat }.distinct().toSet()
        if (caller in dead) {
            st.expectedOrder = null
            addConflict(st, events, "caller_seat_dead_conflict:caller=$caller")
            return
        }
        st.expectedOrder = MeetingTurnOrder.expectedOrder(caller, (1..count).toList(), dead)
            .takeIf { it.isNotEmpty() }
        if (st.expectedOrder == null) addNote(st, "expected_order_unavailable")
    }

    private fun checkOrder(
        st: MutableState,
        seat: Int,
        atMs: Long,
        frameSeq: Long?,
        events: MutableList<Event>,
    ) {
        val order = st.expectedOrder ?: return
        if (order.isEmpty()) return
        val previous = st.lastOrderSeat
        val expectedNext = if (previous == null) order.first()
        else {
            val idx = order.indexOf(previous)
            if (idx >= 0) order[(idx + 1) % order.size] else order.first()
        }
        if (expectedNext != seat) {
            addConflict(
                st, events,
                "order_conflict:expected_${expectedNext}_observed_${seat}_at_${atMs}_frame_${frameSeq ?: "?"}",
            )
        }
        if (seat in order) st.lastOrderSeat = seat
    }

    // ---- 结果与工具 ----

    private fun mergeOutcome(st: MutableState, incoming: MeetingOutcome, events: MutableList<Event>): MeetingOutcome {
        val existing = st.outcome ?: return incoming
        if (existing == incoming) return existing
        if (existing.kind != incoming.kind) {
            addConflict(
                st, events,
                "outcome_conflict:${describeOutcome(existing)}->${describeOutcome(incoming)}",
            )
            return existing
        }
        return when (existing.kind) {
            ResultKind.EXILED -> {
                val oldSeats = existing.eliminatedSeats.distinct().sorted()
                val newSeats = incoming.eliminatedSeats.distinct().sorted()
                val oldName = existing.eliminatedName?.trim()?.takeIf { it.isNotEmpty() }
                val newName = incoming.eliminatedName?.trim()?.takeIf { it.isNotEmpty() }
                if (oldSeats.isNotEmpty() && newSeats.isNotEmpty() && oldSeats != newSeats) {
                    addConflict(st, events, "outcome_conflict:EXILED:$oldSeats->$newSeats")
                    return existing
                }
                if (oldName != null && newName != null && oldName != newName) {
                    addConflict(st, events, "outcome_conflict:EXILED:name:$oldName->$newName")
                    return existing
                }
                // 同名/同一座位时允许互补空缺字段（先只有名字、后读到座位，或反之）；
                // 名字不同或双方都有座但冲突则保守保留首个并记 conflict。
                val mergedSeats = if (oldSeats.isNotEmpty()) oldSeats else newSeats
                val mergedName = oldName ?: newName
                if (mergedSeats == oldSeats && mergedName == existing.eliminatedName?.trim()) {
                    existing
                } else {
                    existing.copy(
                        eliminatedSeats = if (mergedSeats == oldSeats) existing.eliminatedSeats else mergedSeats,
                        eliminatedName = existing.eliminatedName ?: mergedName,
                    )
                }
            }
            ResultKind.NO_ELIMINATION -> {
                val oldReason = existing.noEliminationReason ?: NoEliminationReason.UNKNOWN
                val newReason = incoming.noEliminationReason ?: NoEliminationReason.UNKNOWN
                when {
                    oldReason == newReason -> existing
                    // 首个只能确定“无淘汰”但 reason 未知时，允许由后续明确依据补全。
                    oldReason == NoEliminationReason.UNKNOWN && newReason != NoEliminationReason.UNKNOWN -> incoming
                    // 更弱的 UNKNOWN 不能覆盖已知原因。
                    newReason == NoEliminationReason.UNKNOWN -> existing
                    else -> {
                        addConflict(
                            st, events,
                            "outcome_conflict:NO_ELIMINATION:$oldReason->$newReason",
                        )
                        existing
                    }
                }
            }
        }
    }

    private fun describeOutcome(outcome: MeetingOutcome): String = when (outcome.kind) {
        ResultKind.EXILED -> "EXILED:${outcome.eliminatedSeats.distinct().sorted()}"
        ResultKind.NO_ELIMINATION -> "NO_ELIMINATION:${outcome.noEliminationReason ?: NoEliminationReason.UNKNOWN}"
    }

    private fun shouldReplaceVote(old: VoteObservation?, incoming: VoteObservation): Boolean {
        if (old == null) return true
        if (old == incoming) return false
        val newRank = coverageRank(incoming.coverage)
        val oldRank = coverageRank(old.coverage)
        if (newRank < oldRank) return false
        val oldHasData = old.abstainCount != null || old.seatVotes.isNotEmpty()
        val newHasData = incoming.abstainCount != null || incoming.seatVotes.isNotEmpty()
        // 标题帧/空票面不得降级已有票面；非空票面保持覆盖度不降低，且整帧替换不跨帧累计。
        if (!newHasData) return false
        return oldHasData || newHasData
    }

    private fun compareScopes(incoming: MeetingScope, current: MeetingScope): Int {
        fun compareLong(a: Long?, b: Long?): Int = when {
            a == null && b == null -> 0
            a == null -> -1
            b == null -> 1
            else -> a.compareTo(b)
        }
        val gameCmp = compareLong(incoming.gameId, current.gameId)
        if (gameCmp != 0) return gameCmp
        return incoming.meetingIndex.compareTo(current.meetingIndex)
    }

    private fun addNote(st: MutableState, note: String) {
        if (note !in st.notes) st.notes += note
    }

    private fun addNoteEvent(st: MutableState, events: MutableList<Event>, note: String) {
        if (note !in st.notes) {
            st.notes += note
            events += Event(UpdateKind.NOTE, message = note)
        }
    }

    private fun addConflict(st: MutableState, events: MutableList<Event>, message: String) {
        if (message !in st.conflicts) {
            st.conflicts += message
            events += Event(UpdateKind.CONFLICT, message = message)
        }
    }

    private fun buildRecord(st: MutableState, kind: RecordKind, closeActiveAt: Long? = null): MeetingSessionRecord {
        val effective = linkedMapOf<Int, String>()
        st.annotations.forEach { change ->
            val label = change.afterLabel
            if (label == null) effective.remove(change.targetSeat) else effective[change.targetSeat] = label
        }
        var active = st.activeTurn
        val turns = st.turns.toMutableList()
        if (kind == RecordKind.FINAL && active != null && closeActiveAt != null) {
            val end = closeActiveAt.coerceAtLeast(active.startMs)
            turns += active.copy(endMs = end)
            active = null
        }
        val opening = st.opening
        val openingCoverage = when {
            opening == null -> Coverage.UNKNOWN
            opening.callerSeat != null && opening.deadCoverage == Coverage.FULL -> Coverage.FULL
            else -> Coverage.PARTIAL
        }
        val rollCallCoverage = when {
            st.rollCallCompleted -> Coverage.FULL
            st.rollCallSeen || turns.isNotEmpty() || active != null -> Coverage.PARTIAL
            else -> Coverage.UNKNOWN
        }
        return MeetingSessionRecord(
            version = MEETING_RECORD_VERSION,
            source = MEETING_SOURCE_SCREEN_AUTO,
            kind = kind,
            scope = st.scope,
            phase = st.phase,
            trigger = st.trigger,
            triggerEvidence = st.triggerEvidence,
            opening = opening,
            turns = turns,
            activeTurn = active,
            vote = st.vote,
            outcome = st.outcome,
            annotations = st.annotations.toList(),
            effectiveAnnotations = effective,
            expectedOrder = st.expectedOrder,
            currentDeadSeats = st.currentDead.seats.sortedBy { it.seat },
            currentDeadCoverage = st.currentDead.coverage,
            observedSeatNames = st.nameResolver.currentNames(),
            conflicts = st.conflicts.toList(),
            notes = st.notes.toList(),
            coverage = SessionCoverage(
                opening = openingCoverage,
                rollCall = rollCallCoverage,
                vote = st.vote?.coverage ?: Coverage.UNKNOWN,
                outcome = when {
                    st.outcome==null -> Coverage.UNKNOWN
                    st.outcome?.kind==ResultKind.EXILED && st.outcome?.eliminatedSeats.isNullOrEmpty() -> Coverage.PARTIAL
                    else -> Coverage.FULL
                },
                annotations = if (st.annotations.isNotEmpty()) Coverage.PARTIAL else Coverage.UNKNOWN,
                currentDead = st.currentDead.coverage,
            ),
            lastAtMs = st.lastAtMs,
            lastFrameSequence = st.lastFrameSequence,
            lastSourceSequence = st.lastSourceSequence,
        )
    }

    private fun samePlayerName(a: String, b: String): Boolean {
        fun norm(s: String) = s.trim().replace(Regex("\\s+"), "").lowercase()
        val na = norm(a)
        val nb = norm(b)
        if (na.isEmpty() || nb.isEmpty()) return false
        return na == nb || na.startsWith("$nb-") || nb.startsWith("$na-")
    }
}
