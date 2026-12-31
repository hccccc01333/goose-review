package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import java.util.concurrent.Executor

/**
 * Pure-Kotlin adapter between the live capture loop and the pure meeting parser/tracker.
 *
 * The recorder owns the meeting time origin: callers pass the same monotonic capture clock they
 * use everywhere else (elapsedRealtime-like) and the recorder converts it to a meeting-relative
 * clock before it reaches [MeetingSessionTracker]. A scope change starts a new origin; the old
 * session is closed with a FINAL record rather than being merged into the new one.
 *
 * Android-only pieces (reading the bitmap and choosing when to call this recorder) are injected
 * through [BoardProvider] and the service's candidate-frame gate. This file has no Android imports.
 *
 * Concurrency: parsing / board reading / merging happen outside the state lock. The final commit
 * re-validates the scope generation and the closed-scope boundary so a slow OCR/board reader that
 * started before finish() can never write a late SNAPSHOT over FINAL or reopen a closed meeting.
 */
class MeetingLiveRecorder(
    private val history: MeetingArchiveStore,
    private val saveExecutor: Executor = Executor { it.run() },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val onError: (Throwable) -> Unit = {},
    private val onConflict: (String) -> Unit = {},
    private val triggerWindowMs: Long = 12_000L,
) {
    private data class ClosedScope(
        val closedAtAbsMs: Long,
        val lastFrameSeq: Long?,
    )

    private data class Prepared(
        val scope: MeetingScope,
        val sameScope: Boolean,
        val relativeMs: Long,
        val generation: Long,
        val atMs: Long,
        val cachedRollCallBoard: CachedRollCallBoard? = null,
    )

    private data class CachedRollCallBoard(
        val reading: MeetingBoardReading,
        val frameSeq: Long?,
        val relativeAtMs: Long,
    )

    private data class PendingTrigger(
        val gameId: Long,
        val evidence: TriggerEvidence,
        val detectedAtMs: Long,
        val detectedFrameSeq: Long?,
    )

    private val tracker = MeetingSessionTracker()
    private val seatNameEvidence = SeatNameEvidence()
    private val lock = Any()
    private var currentScope: MeetingScope? = null
    private var sessionStartAtMs: Long? = null
    private var sessionGeneration = 0L
    private var lastAcceptedRelativeMs = 0L
    private var lastAcceptedFrameSeq: Long? = null
    private val closedScopes = mutableMapOf<MeetingScope, ClosedScope>()
    private val lastClosedAtByGame = mutableMapOf<Long, Long>()
    private var lastQueuedRecord: MeetingSessionRecord? = null
    private var pendingTrigger: PendingTrigger? = null
    private var rollCallBoard: CachedRollCallBoard? = null

    /**
     * Parse and observe one candidate meeting frame.
     *
     * @param atMs same monotonic clock as the capture loop (elapsedRealtime-style, NOT AssistTimer's
     * frozen offset). The recorder subtracts the origin of the current meeting scope.
     * @param stateLines OCR lines in the 1280-wide coordinate system used by [MeetingOcrParser].
     * @param annotations annotations in meeting-relative time; a null atMs is filled with this
     * frame's relative time. The service maps MeetingMarkChange with atMs=null.
     * @param vote a vote observation from the existing PublicVoteVision reader. Unconfirmed seats
     * must already be omitted by the caller; this recorder never fabricates zero votes. It is
     * merged with the parser's same-frame vote, never accumulated across frames.
     * @param triggerEvidence reserved for pre-meeting evidence (发现受害者/拉铃); when absent the
     * trigger remains UNKNOWN. This recorder never infers it from dead cards or the report title.
     * @param meetingPhaseActive whether the service state machine is currently in MEETING. When
     * false (an opening may be visible while still ROUND/IDLE) only an OPENING frame may start a
     * new scope; a late BALLOT_REVEAL/RESULT frame can never open the next meeting index.
     * @param knownSeatNames current player-nameplate snapshot. It is merged with board card names
     * into FrameObservation.seatNames; same-seat or same-name conflicts are omitted, never guessed.
     */
    fun observe(
        gameId: Long,
        meetingIndex: Int,
        atMs: Long,
        frameSeq: Long?,
        stateLines: List<OcrLine>,
        fullWidth: Int,
        fullHeight: Int,
        selfSeat: Int? = null,
        selfName: String? = null,
        seatCount: Int? = null,
        annotations: List<AnnotationChange> = emptyList(),
        boardProvider: BoardProvider? = null,
        triggerEvidence: TriggerEvidence? = null,
        vote: VoteObservation? = null,
        sourceSequence: Long? = null,
        meetingPhaseActive: Boolean = true,
        knownSeatNames: Map<Int, String> = emptyMap(),
        verifiedCards: Map<Int,String> = emptyMap(),
        confirmedVotesOnly: Boolean = false,
        exileCards: MeetingCardNames? = null,
    ): List<MeetingSessionUpdate> {
        if (gameId <= 0L || meetingIndex !in 1..99 || atMs < 0L) return emptyList()
        val scope = MeetingScope(gameId, meetingIndex)
        val prepared = synchronized(lock) { prepareScope(scope, atMs, frameSeq) }
        if (prepared == null) {
            reportConflict("late_or_closed_frame_rejected:game=$gameId meeting=$meetingIndex at=$atMs frame=$frameSeq")
            return emptyList()
        }

        var observation = try {
            MeetingOcrParser.parse(
                stateLines,
                fullWidth,
                fullHeight,
                ParseContext(
                    selfSeat = selfSeat,
                    selfName = selfName,
                    seatCount = seatCount,
                    triggerEvidence = triggerEvidence,
                    frameSeq = frameSeq,
                    atMs = prepared.relativeMs,
                    sourceSequence = sourceSequence ?: frameSeq,
                ),
            )
        } catch (failure: Throwable) {
            reportError(failure)
            return emptyList()
        }

        // An occluded/UNKNOWN frame is never allowed to switch or reopen a scope. Neither is it
        // allowed to advance the accepted time used by finish; it is simply rejected.
        if (observation.occluded || observation.phase == MeetingPhase.UNKNOWN) {
            return emptyList()
        }
        if (!prepared.sameScope && !meetingPhaseActive && observation.phase != MeetingPhase.OPENING) {
            reportConflict(
                "non_meeting_stage_rejected:phase=${observation.phase} game=$gameId meeting=$meetingIndex",
            )
            return emptyList()
        }

        // Board reads are expensive and deliberately not performed for voting/announcement/result
        // or UNKNOWN phases. OPENING fills missing opening evidence. ROLL_CALL reads at least once
        // per meeting for cumulative dead/names/seatCount even when OCR has a speaker prompt; after
        // that the cached board is reused, except a missing OCR speaker still requests a live board
        // for the speaker highlight.
        var freshBoard: MeetingBoardReading? = null
        if (boardProvider != null && shouldReadBoard(observation, prepared.cachedRollCallBoard != null)) {
            val board = try {
                boardProvider.read()
            } catch (failure: Throwable) {
                reportError(failure)
                null
            }
            if (board != null && board.accepted) {
                freshBoard = board
                val (merged, conflicts) = try {
                    mergeBoard(observation, board, prepared.relativeMs, frameSeq)
                } catch (failure: Throwable) {
                    reportError(failure)
                    observation to emptyList()
                }
                observation = merged
                conflicts.forEach { conflict -> reportConflict(conflict) }
            }
        }

        val normalisedVote = vote?.let { incoming ->
            incoming.copy(
                evidence = incoming.evidence.map { evidence ->
                    if (evidence.atMs == null) evidence.copy(atMs = prepared.relativeMs) else evidence
                },
            )
        }
        // Production has a two-frame tracker shared with the event journal.
        // Never let the raw OCR parser overwrite it with a one-frame ballot.
        val mergedVote = if(confirmedVotesOnly) normalisedVote else mergeVoteObservations(observation.vote, normalisedVote)
        observation = observation.copy(vote = mergedVote)

        val normalisedAnnotations = annotations.map { annotation ->
            val at = annotation.atMs ?: prepared.relativeMs
            annotation.copy(
                atMs = at,
                meetingIndex = annotation.meetingIndex ?: scope.meetingIndex,
                evidence = annotation.evidence?.let { evidence ->
                    if (evidence.atMs == null) evidence.copy(atMs = at) else evidence
                },
            )
        }

        val updates = synchronized(lock) {
            val names=observation.outcome?.eliminatedName?.let { exileCards?.forExile(it) } ?: verifiedCards
            commitLocked(prepared, observation, normalisedAnnotations, frameSeq, freshBoard, knownSeatNames, names)
        }
        if (updates == null) {
            reportConflict(
                "concurrent_session_change_rejected:game=$gameId meeting=$meetingIndex at=$atMs frame=$frameSeq",
            )
            return emptyList()
        }
        return updates
    }

    /**
     * Observe a pre-meeting round frame for an explicit "发现受害者" banner. The detector is
     * intentionally narrow: bell/other triggers are not inferred, so they stay UNKNOWN.
     *
     * The evidence is cached in the same lock as [observe]. It is consumed only by the first
     * meeting observation of the same gameId whose capture time/sequence is at or after the
     * detection and within [triggerWindowMs]. A new game, finish(), reset(), or a meeting
     * boundary clears the pending trigger so it cannot leak into the next meeting.
     *
     * Lines are in the parser's 1280-wide coordinate space; fullWidth/fullHeight derive the
     * same state height the OCR parser uses. The returned evidence keeps the capture-clock atMs.
     */
    fun observePreMeeting(
        gameId: Long,
        atMs: Long,
        frameSeq: Long?,
        stateLines: List<OcrLine>,
        fullWidth: Int,
        fullHeight: Int,
    ): TriggerEvidence? {
        if (gameId <= 0L || atMs < 0L || fullWidth <= 0 || fullHeight <= 0) return null
        return synchronized(lock) {
            val current = currentScope
            // Pre-meeting evidence must precede the live meeting observation. Once a meeting
            // scope for this game is active, a later banner observation is not a pre-meeting fact.
            if (current?.gameId == gameId) return@synchronized null
            lastClosedAtByGame[gameId]?.let { closedAt ->
                if (atMs <= closedAt) return@synchronized null
            }
            val existing = pendingTrigger
            if (existing != null && existing.gameId != gameId) pendingTrigger = null
            val stateWidth = MeetingOcrParser.STATE_WIDTH
            val stateHeight = MeetingOcrParser.stateHeight(fullWidth, fullHeight)
            val evidence = MeetingTriggerDetector.detect(
                stateLines,
                stateWidth = stateWidth,
                stateHeight = stateHeight,
                frameSeq = frameSeq,
                atMs = atMs,
            ) ?: return@synchronized null
            val currentPending = pendingTrigger
            if (currentPending != null && currentPending.gameId == gameId) {
                val olderTime = atMs < currentPending.detectedAtMs
                val olderFrame = frameSeq != null && currentPending.detectedFrameSeq != null &&
                    frameSeq < currentPending.detectedFrameSeq
                if (olderTime || olderFrame) return@synchronized null
            }
            pendingTrigger = PendingTrigger(gameId, evidence, atMs, frameSeq)
            evidence
        }
    }

    /**
     * Close a meeting at an explicit capture-clock boundary, write FINAL, and clear the live state.
     * Active turns are closed at the tracker's last ACCEPTED frame time, not at a late boundary, so
     * an out-of-order frame can never stretch the last turn. The explicit atMs is still recorded
     * as the closed-scope boundary used to reject late frames.
     */
    fun finish(atMs: Long? = null): Boolean {
        return synchronized(lock) {
            // GAME_START / MEETING_END / GAME_END / RESET all route through finish. Clear cached
            // pre-meeting evidence even when no meeting scope is active, so a banner cannot leak
            // into the next game/meeting.
            pendingTrigger = null
            val scope = currentScope ?: run {
                rollCallBoard = null
                return@synchronized false
            }
            val start = sessionStartAtMs ?: return@synchronized false
            val lastRel = tracker.snapshot()?.lastAtMs ?: lastAcceptedRelativeMs
            val boundary = atMs ?: (start + lastRel)
            closeCurrentLocked(boundary)
        }
    }

    /**
     * Signal boundary helper: if an older meeting scope is still active when the state machine
     * enters MEETING_START, write that older scope's FINAL record. A scope that already matches the
     * new meeting (an opening frame may be observed while the phase is still ROUND) is preserved;
     * a stale MEETING_START for an older meeting never closes a newer pre-observed opening.
     */
    fun noteMeetingStart(gameId: Long, meetingIndex: Int): Boolean {
        return synchronized(lock) {
            val current = currentScope ?: return@synchronized false
            if (gameId <= 0L || meetingIndex !in 1..99) return@synchronized false
            if (current.gameId == gameId && current.meetingIndex >= meetingIndex) {
                return@synchronized false
            }
            closeCurrentLocked(null)
        }
    }

    /** Discard in-memory live state and closed-scope guards without writing another file. */
    fun reset() {
        synchronized(lock) {
            tracker.reset()
            currentScope = null
            sessionStartAtMs = null
            sessionGeneration++
            lastAcceptedRelativeMs = 0L
            lastAcceptedFrameSeq = null
            lastQueuedRecord = null
            closedScopes.clear()
            lastClosedAtByGame.clear()
            pendingTrigger = null
            rollCallBoard = null
            seatNameEvidence.reset()
        }
    }

    fun snapshot(): MeetingSessionRecord? = synchronized(lock) { tracker.snapshot() }

    private fun prepareScope(scope: MeetingScope, atMs: Long, frameSeq: Long?): Prepared? {
        val gameId = scope.gameId ?: return null
        if (closedScopes.containsKey(scope)) return null
        lastClosedAtByGame[gameId]?.let { closedAt ->
            if (atMs <= closedAt) return null
        }
        val current = currentScope
        if (current == scope) {
            val start = sessionStartAtMs ?: return null
            val lastSeq = lastAcceptedFrameSeq
            if (frameSeq != null && lastSeq != null && frameSeq <= lastSeq) {
                return null
            }
            val lastAcceptedAbs = start + lastAcceptedRelativeMs
            if (atMs < lastAcceptedAbs) return null
            return Prepared(
                scope = scope,
                sameScope = true,
                relativeMs = (atMs - start).coerceAtLeast(0L),
                generation = sessionGeneration,
                atMs = atMs,
                cachedRollCallBoard = rollCallBoard,
            )
        }
        if (current != null) {
            val start = sessionStartAtMs ?: return null
            val lastAcceptedAbs = start + lastAcceptedRelativeMs
            // A frame for a new scope that is older than the active meeting's accepted time is a
            // stale tail, not an opening of the next meeting.
            if (atMs <= lastAcceptedAbs) return null
        }
        return Prepared(
            scope = scope,
            sameScope = false,
            relativeMs = 0L,
            generation = sessionGeneration,
            atMs = atMs,
        )
    }

    private fun commitLocked(
        prepared: Prepared,
        observation: FrameObservation,
        annotations: List<AnnotationChange>,
        frameSeq: Long?,
        freshBoard: MeetingBoardReading?,
        knownSeatNames: Map<Int, String>,
        verifiedCards: Map<Int,String>,
    ): List<MeetingSessionUpdate>? {
        if (closedScopes.containsKey(prepared.scope)) return null
        val gameId = prepared.scope.gameId ?: return null
        lastClosedAtByGame[gameId]?.let { closedAt ->
            if (prepared.atMs <= closedAt) return null
        }
        if (sessionGeneration != prepared.generation) return null

        if (prepared.sameScope) {
            if (currentScope != prepared.scope) return null
            val start = sessionStartAtMs ?: return null
            val lastSeq = lastAcceptedFrameSeq
            if (frameSeq != null && lastSeq != null && frameSeq <= lastSeq) return null
            if (prepared.atMs < start + lastAcceptedRelativeMs) return null
        } else {
            if (currentScope == prepared.scope) return null
            if (currentScope != null) {
                val oldStart = sessionStartAtMs ?: return null
                val oldLastAcceptedAbs = oldStart + lastAcceptedRelativeMs
                if (prepared.atMs <= oldLastAcceptedAbs) return null
                closeCurrentLocked(null)
            }
            if (currentScope != null) return null
            // A new scope always begins with a clean tracker state.
            tracker.reset()
            currentScope = prepared.scope
            sessionStartAtMs = prepared.atMs
            sessionGeneration++
            lastAcceptedRelativeMs = 0L
            lastAcceptedFrameSeq = null
            lastQueuedRecord = null
            rollCallBoard = null
            seatNameEvidence.reset()
        }

        // Pre-meeting evidence is consumed under the same lock as the opening observation. It is
        // applied only to a later (or same-capture) frame of the same game within the window; a
        // future/expired/other-game banner is never attached. Once any valid meeting observation
        // is committed for this game the pending banner is no longer reusable.
        var trackedObservation = observation
        val pending = pendingTrigger
        if (pending != null) {
            if (pending.gameId != gameId) {
                pendingTrigger = null
            } else if (
                trackedObservation.trigger == TriggerType.UNKNOWN &&
                pending.detectedAtMs <= prepared.atMs &&
                prepared.atMs - pending.detectedAtMs <= triggerWindowMs &&
                (pending.detectedFrameSeq == null || frameSeq == null || pending.detectedFrameSeq <= frameSeq)
            ) {
                trackedObservation = trackedObservation.copy(
                    trigger = pending.evidence.kind,
                    triggerEvidence = pending.evidence,
                )
            }
        }

        // Cumulative dead / roster / seat count come only from explicit board reads. The first
        // accepted ROLL_CALL board is cached for later frames of the same meeting; a lower-coverage
        // reading never replaces an already complete cached one.
        if (freshBoard != null && trackedObservation.phase == MeetingPhase.ROLL_CALL) {
            val old = rollCallBoard
            if (old == null || freshBoard.currentDeadComplete == true ||
                old.reading.currentDeadComplete != true
            ) {
                rollCallBoard = CachedRollCallBoard(freshBoard, frameSeq, prepared.relativeMs)
            }
        }
        val boardForFacts = freshBoard
            ?: prepared.cachedRollCallBoard?.reading
            ?: rollCallBoard?.reading
        trackedObservation = applyBoardFacts(
            trackedObservation,
            boardForFacts,
            knownSeatNames,
            prepared.relativeMs,
            frameSeq,
        )
        // Seat-anchored nickname evidence: known plates/self name and repeated card names can
        // correct a stylised OCR misread, while ties/ambiguous names stay untouched.
        seatNameEvidence.observeMap(boardForFacts?.seatNames.orEmpty(), 0.8f, "board")
        seatNameEvidence.observeMap(knownSeatNames, 0.9f, "known_plate")
        seatNameEvidence.observeMap(trackedObservation.seatNames, 0.7f, "merged")
        trackedObservation.selfSeat?.let { seat ->
            trackedObservation.selfName?.let { name -> seatNameEvidence.observe(seat, name, 2f, "self") }
        }
        val resolvedNames = seatNameEvidence.resolveSeatNames(trackedObservation.seatNames, fillMissing = true)
        if (resolvedNames != trackedObservation.seatNames) {
            trackedObservation = trackedObservation.copy(seatNames = resolvedNames)
        }
        val updates = try {
            tracker.observe(prepared.scope, trackedObservation, prepared.relativeMs, frameSeq, annotations, verifiedCards)
        } catch (failure: Throwable) {
            reportError(failure)
            return emptyList()
        }
        if (pendingTrigger?.gameId == gameId) pendingTrigger = null
        // Only the tracker's own accepted timestamp/sequence is authoritative. A frame that the
        // tracker rejected (e.g. duplicate sourceSequence) must not stretch the final turn.
        val accepted = tracker.snapshot()
        accepted?.lastAtMs?.let { lastAcceptedRelativeMs = it }
        accepted?.lastFrameSequence?.let { lastAcceptedFrameSeq = it }
        if (updates.isNotEmpty()) {
            queueSnapshot(prepared.scope, updates.last().record)
        }
        return updates
    }

    private fun closeCurrentLocked(explicitBoundaryAbsMs: Long?): Boolean {
        val scope = currentScope ?: return false
        val start = sessionStartAtMs ?: return false
        val accepted = tracker.snapshot()
        val lastRel = accepted?.lastAtMs ?: lastAcceptedRelativeMs
        val lastAcceptedAbs = start + lastRel
        val boundary = maxOf(explicitBoundaryAbsMs ?: lastAcceptedAbs, lastAcceptedAbs)
        val record = tracker.finalRecord()
        closedScopes[scope] = ClosedScope(
            closedAtAbsMs = boundary,
            lastFrameSeq = accepted?.lastFrameSequence ?: lastAcceptedFrameSeq,
        )
        scope.gameId?.let { gameId ->
            val previous = lastClosedAtByGame[gameId]
            if (previous == null || boundary > previous) lastClosedAtByGame[gameId] = boundary
        }
        if (record != null) queueFinal(scope, record)
        tracker.reset()
        currentScope = null
        sessionStartAtMs = null
        sessionGeneration++
        lastAcceptedRelativeMs = 0L
        lastAcceptedFrameSeq = null
        lastQueuedRecord = null
        rollCallBoard = null
        return true
    }

    private fun queueSnapshot(scope: MeetingScope, record: MeetingSessionRecord) {
        if (record == lastQueuedRecord) return
        val json = try {
            record.toJson()
        } catch (failure: Throwable) {
            reportError(failure)
            return
        }
        lastQueuedRecord = record
        submit(scope, json, record)
    }

    private fun queueFinal(scope: MeetingScope, record: MeetingSessionRecord) {
        val json = try {
            record.toJson()
        } catch (failure: Throwable) {
            reportError(failure)
            return
        }
        submit(scope, json, null)
    }

    private fun submit(scope: MeetingScope, json: org.json.JSONObject, dedupeRecord: MeetingSessionRecord?) {
        val gameId = scope.gameId ?: return
        val savedAt = nowMs()
        val onFailure: (Throwable) -> Unit = { failure ->
            synchronized(lock) {
                if (dedupeRecord != null && lastQueuedRecord == dedupeRecord) lastQueuedRecord = null
            }
            reportError(failure)
        }
        try {
            saveExecutor.execute {
                try {
                    history.save(gameId, scope.meetingIndex, json, savedAt)
                } catch (failure: Throwable) {
                    onFailure(failure)
                }
            }
        } catch (failure: Throwable) {
            onFailure(failure)
        }
    }

    private fun reportError(failure: Throwable) {
        runCatching { onError(failure) }
    }

    private fun reportConflict(message: String) {
        runCatching { onConflict(message) }
    }
}

/** Supplies the optional bitmap/board classification result for one candidate frame. */
fun interface BoardProvider {
    fun read(): MeetingBoardReading?
}

/**
 * Board reads are only useful in two well-defined cases; all other phases must not pay for a
 * bitmap scan and must not merge late board evidence into opening/vote/speaker fields.
 */
internal fun shouldReadBoard(observation: FrameObservation, hasRollCallBoard: Boolean = false): Boolean {
    if (observation.occluded) return false
    return when (observation.phase) {
        MeetingPhase.OPENING -> openingNeedsBoard(observation.opening)
        // A ROLL_CALL board is read at least once per meeting even when the OCR prompt is present,
        // so cumulative dead / roster / seat count are available. Later missing-speaker frames may
        // request a fresh board for the speaker highlight.
        MeetingPhase.ROLL_CALL -> !hasRollCallBoard ||
            (observation.currentSpeaker == null && !observation.selfSpeaking)
        else -> false
    }
}

internal fun openingNeedsBoard(opening: OpeningObservation?): Boolean {
    if (opening == null) return true
    if (opening.callerSeat == null || opening.callerName == null || opening.hostDeadCount == null) return true
    if (opening.deadCoverage != Coverage.FULL) return true
    if (opening.deadSeats.isNotEmpty() &&
        (opening.foundBodySeats.isEmpty() || opening.managedSeats.isEmpty())
    ) return true
    return false
}

/**
 * Merge seat→name observations conservatively: a seat with more than one normalized name is
 * dropped, and a name that appears at more than one seat is dropped everywhere. This keeps the
 * name-only exile resolver honest (unresolved is better than a wrong seat).
 */
internal fun mergeSeatNames(vararg sources: Map<Int, String>): Map<Int, String> {
    val namesBySeat = linkedMapOf<Int, MutableSet<String>>()
    val rawBySeat = linkedMapOf<Int, MutableMap<String, String>>()
    sources.forEach { source ->
        source.forEach { (seat, rawName) ->
            if (seat !in 1..15) return@forEach
            val normalized = normalizeSeatName(rawName) ?: return@forEach
            namesBySeat.getOrPut(seat) { linkedSetOf() }.add(normalized)
            rawBySeat.getOrPut(seat) { linkedMapOf() }.putIfAbsent(normalized, rawName.trim())
        }
    }
    val seatsByName = mutableMapOf<String, MutableSet<Int>>()
    namesBySeat.forEach { (seat, names) ->
        names.forEach { name -> seatsByName.getOrPut(name) { linkedSetOf() }.add(seat) }
    }
    val result = linkedMapOf<Int, String>()
    namesBySeat.toSortedMap().forEach { (seat, names) ->
        if (names.size != 1) return@forEach
        val name = names.single()
        if (seatsByName[name]?.size != 1) return@forEach
        rawBySeat[seat]?.get(name)?.let { result[seat] = it }
    }
    return result
}

/**
 * Add board-derived facts to a frame observation:
 * - seat→name roster for the name-only exile resolver (any phase, cached board of this meeting);
 * - cumulative dead + seatCount only during ROLL_CALL, and only from a board that positively
 *   reports completeness. A partial board may only add positive dead seats (PARTIAL), never FULL;
 * - opening.deadSeats is never touched here (that is the per-meeting new-death list).
 */
internal fun applyBoardFacts(
    observation: FrameObservation,
    board: MeetingBoardReading?,
    knownSeatNames: Map<Int, String> = emptyMap(),
    relativeAtMs: Long = 0L,
    frameSeq: Long? = observation.frameSeq,
): FrameObservation {
    if (board == null && knownSeatNames.isEmpty()) return observation
    val mergedNames = mergeSeatNames(board?.seatNames.orEmpty(), observation.seatNames, knownSeatNames)
    var result = if (mergedNames != observation.seatNames) {
        observation.copy(seatNames = mergedNames)
    } else {
        observation
    }
    if (board == null) return result
    if (result.phase != MeetingPhase.ROLL_CALL) return result

    val deadSeats = board.deadSeats.filter { it in 1..15 }.distinct().sorted()
    fun deadEvidence(seat: Int, confidence: Float) = Evidence(
        kind = if (board.currentDeadComplete == true) "board_current_dead" else "board_current_dead_partial",
        frameSeq = frameSeq,
        atMs = relativeAtMs,
        text = "seat=$seat",
        confidence = confidence,
    )
    val currentDead = when {
        board.currentDeadComplete == true -> CurrentDeadObservation(
            seats = deadSeats.map { SeatCandidate(it, .85f, deadEvidence(it, .85f)) },
            coverage = Coverage.FULL,
            source = "board_roll_call",
            evidence = listOf(
                Evidence(
                    kind = "board_current_dead_complete",
                    frameSeq = frameSeq,
                    atMs = relativeAtMs,
                    text = "dead=${deadSeats.joinToString(",")}",
                    confidence = .85f,
                ),
            ),
        )
        deadSeats.isNotEmpty() -> CurrentDeadObservation(
            seats = deadSeats.map { SeatCandidate(it, .55f, deadEvidence(it, .55f)) },
            coverage = Coverage.PARTIAL,
            source = "board_roll_call",
        )
        else -> null
    }
    if (currentDead != null) result = result.copy(currentDead = currentDead)

    val seatCount = board.seatCount?.takeIf { it in 1..15 }
    if (seatCount != null) {
        val opening = result.opening
        result = when {
            opening == null -> result.copy(
                opening = OpeningObservation(
                    selfSeat = result.selfSeat,
                    selfName = result.selfName,
                    seatCount = seatCount,
                ),
            )
            opening.seatCount == null -> result.copy(opening = opening.copy(seatCount = seatCount))
            else -> result
        }
    }
    return result
}

/**
 * Parser output + accepted board reading -> one conservative observation.
 *
 * Rules:
 * - Opening fields (dead/found/managed/host count/caller) are merged only for an OPENING frame
 *   whose board classifier also reports the REPORT_OPENING layout. Announcement/vote/result board
 *   readings never touch opening evidence.
 * - OCR evidence wins when both sources are present and agree. Board evidence only fills gaps.
 * - Missing/occluded cards never turn into "dead"; an empty list becomes a fact only when the
 *   board classifier positively confirms a complete dead-card set (host count matched).
 * - Disagreements are left unmerged and reported through [onConflict] rather than guessed.
 * - Board currentSpeaker can fill a missing OCR prompt during ROLL_CALL only and only for another
 *   seat; it is never used during BALLOT_REVEAL/announcement or to replace self-speaking logic.
 */
internal fun mergeBoard(
    observation: FrameObservation,
    board: MeetingBoardReading,
    relativeAtMs: Long,
    frameSeq: Long?,
): Pair<FrameObservation, List<String>> {
    if (!board.accepted) return observation to emptyList()
    val conflicts = mutableListOf<String>()
    fun boardEvidence(kind: String, text: String, confidence: Float = .85f) =
        Evidence(kind, frameSeq = frameSeq, atMs = relativeAtMs, text = text, confidence = confidence)

    var opening = observation.opening
    // Both signals must agree on the opening stage. This blocks a stray dead-card reading during
    // the announcement/vote/result phases from rewriting the opening already stored by the tracker.
    val openingStage = observation.phase == MeetingPhase.OPENING &&
        board.scene == MeetingBoardScene.REPORT_OPENING
    if (openingStage) {
        val boardHasOpeningData = board.scene == MeetingBoardScene.REPORT_OPENING ||
            board.callerSeat != null || !board.callerName.isNullOrBlank() || board.hostDeadCount != null ||
            board.deadSeats.isNotEmpty() || board.foundBodySeats.isNotEmpty() || board.managedSeats.isNotEmpty() ||
            board.deadCardsComplete != null
        if (opening == null && boardHasOpeningData) {
            opening = OpeningObservation(selfSeat = observation.selfSeat, selfName = observation.selfName)
        }
        if (opening != null) {
            if (board.callerSeat != null) {
                val boardName = board.callerName
                when {
                    opening.callerSeat == null -> {
                        opening = opening.copy(
                            callerSeat = board.callerSeat,
                            callerName = opening.callerName ?: boardName,
                            callerSeatConfidence = opening.callerSeatConfidence ?: .85f,
                            callerNameConfidence = opening.callerNameConfidence
                                ?: boardName?.let { .85f },
                            callerEvidence = opening.callerEvidence ?: boardEvidence(
                                "board_opening_caller",
                                "seat=${board.callerSeat}${boardName?.let { " name=$it" } ?: ""}",
                            ),
                        )
                    }
                    opening.callerSeat == board.callerSeat -> {
                        if (opening.callerName == null && boardName != null) {
                            opening = opening.copy(
                                callerName = boardName,
                                callerNameConfidence = opening.callerNameConfidence ?: .85f,
                                callerEvidence = opening.callerEvidence ?: boardEvidence("board_opening_caller", "seat=${board.callerSeat}"),
                            )
                        } else if (opening.callerName != null && boardName != null &&
                            opening.callerName.trim() != boardName.trim()
                        ) {
                            conflicts += "board_caller_name_conflict:ocr=${opening.callerName},board=$boardName"
                        }
                    }
                    else -> conflicts += "board_caller_conflict:ocr=${opening.callerSeat},board=${board.callerSeat}"
                }
            } else if (opening.callerName == null && board.callerName != null) {
                opening = opening.copy(
                    callerName = board.callerName,
                    callerNameConfidence = opening.callerNameConfidence ?: .85f,
                )
            }

            if (board.hostDeadCount != null) {
                if (opening.hostDeadCount == null) {
                    opening = opening.copy(
                        hostDeadCount = board.hostDeadCount,
                        hostDeadEvidence = boardEvidence("board_host_dead_count", "count=${board.hostDeadCount}"),
                    )
                } else if (opening.hostDeadCount != board.hostDeadCount) {
                    conflicts += "board_host_dead_conflict:ocr=${opening.hostDeadCount},board=${board.hostDeadCount}"
                }
            }

            val boardDead = board.deadSeats.filter { it in 1..15 }.distinct().sorted()
            val ocrDead = opening.deadSeats.map { it.seat }.distinct().sorted()
            val boardDeadComplete = board.deadCardsComplete == true
            when {
                ocrDead.isEmpty() -> if (boardDead.isNotEmpty() || boardDeadComplete) {
                    opening = opening.copy(
                        deadSeats = boardDead.map {
                            SeatCandidate(it, .85f, boardEvidence("board_dead_card", "seat=$it"))
                        },
                        deadCoverage = if (boardDeadComplete) Coverage.FULL else Coverage.PARTIAL,
                    )
                }
                boardDead.isEmpty() -> if (boardDeadComplete) {
                    conflicts += "board_dead_conflict:ocr=$ocrDead,board=[]"
                }
                ocrDead == boardDead -> if (boardDeadComplete && opening.deadCoverage != Coverage.FULL) {
                    opening = opening.copy(deadCoverage = Coverage.FULL)
                }
                ocrDead.containsAll(boardDead) -> if (boardDeadComplete) {
                    conflicts += "board_dead_conflict:ocr=$ocrDead,board=$boardDead"
                }
                boardDead.containsAll(ocrDead) -> {
                    val missing = boardDead.filterNot { it in ocrDead }
                    val merged = (opening.deadSeats + missing.map {
                        SeatCandidate(it, .85f, boardEvidence("board_dead_card", "seat=$it"))
                    }).sortedBy { it.seat }
                    opening = opening.copy(
                        deadSeats = merged,
                        deadCoverage = when {
                            boardDeadComplete -> Coverage.FULL
                            merged.isNotEmpty() -> Coverage.PARTIAL
                            else -> opening.deadCoverage
                        },
                    )
                }
                else -> conflicts += "board_dead_conflict:ocr=$ocrDead,board=$boardDead"
            }

            // Found-body and managed markers are positive observations only. An empty board result
            // never proves absence, so these lists are unioned and keep PARTIAL/UNKNOWN coverage.
            val boardFound = board.foundBodySeats.filter { it in 1..15 }.distinct().sorted()
            if (boardFound.isNotEmpty()) {
                val ocrFound = opening.foundBodySeats.map { it.seat }.toSet()
                val missing = boardFound.filterNot { it in ocrFound }
                if (missing.isNotEmpty()) {
                    opening = opening.copy(
                        foundBodySeats = (opening.foundBodySeats + missing.map {
                            SeatCandidate(it, .85f, boardEvidence("board_found_body", "seat=$it"))
                        }).sortedBy { it.seat },
                    )
                }
                if (opening.foundBodyCoverage == Coverage.UNKNOWN) {
                    opening = opening.copy(foundBodyCoverage = Coverage.PARTIAL)
                }
            }
            val boardManaged = board.managedSeats.filter { it in 1..15 }.distinct().sorted()
            if (boardManaged.isNotEmpty()) {
                val ocrManaged = opening.managedSeats.map { it.seat }.toSet()
                val missing = boardManaged.filterNot { it in ocrManaged }
                if (missing.isNotEmpty()) {
                    opening = opening.copy(
                        managedSeats = (opening.managedSeats + missing.map {
                            SeatCandidate(it, .85f, boardEvidence("board_managed", "seat=$it"))
                        }).sortedBy { it.seat },
                    )
                }
                if (opening.managedCoverage == Coverage.UNKNOWN) {
                    opening = opening.copy(managedCoverage = Coverage.PARTIAL)
                }
            }
            if (opening.titleEvidence == null) {
                opening = opening.copy(
                    titleEvidence = boardEvidence("board_report_opening", "scene=report_opening"),
                )
            }
            if (opening.noDeadEvidence == null && board.hostDeadCount == 0) {
                opening = opening.copy(
                    noDeadEvidence = boardEvidence("board_host_zero_dead", "host_dead_count=0"),
                )
            }
        }
    }

    var currentSpeaker = observation.currentSpeaker
    if (observation.phase == MeetingPhase.ROLL_CALL && !observation.selfSpeaking) {
        val boardSpeaker = board.currentSpeaker
        if (currentSpeaker == null && board.scene == MeetingBoardScene.BOARD && boardSpeaker != null) {
            val self = observation.selfSeat
            // The board has no "结束发言" button semantics. Never let a highlight turn the self
            // turn into an OCR-prompt turn; the core tracker owns self-turn starts.
            if (self == null || boardSpeaker != self) {
                currentSpeaker = SpeakerPrompt(
                    boardSpeaker,
                    .80f,
                    Evidence(
                        "board_speaker_highlight",
                        frameSeq = frameSeq,
                        atMs = relativeAtMs,
                        text = "seat=$boardSpeaker",
                        confidence = .80f,
                    ),
                )
            }
        } else if (currentSpeaker != null && board.scene == MeetingBoardScene.BOARD &&
            boardSpeaker != null && boardSpeaker != currentSpeaker.seat &&
            boardSpeaker != observation.selfSeat
        ) {
            conflicts += "board_speaker_conflict:ocr=${currentSpeaker.seat},board=$boardSpeaker"
        }
    }

    val merged = observation.copy(
        opening = opening,
        currentSpeaker = currentSpeaker,
        notes = if (conflicts.isEmpty()) observation.notes else observation.notes + conflicts.map { "board_conflict:$it" },
    )
    return merged to conflicts
}

private fun voteCoverageRank(coverage: Coverage): Int = when (coverage) {
    Coverage.UNKNOWN -> 0
    Coverage.PARTIAL -> 1
    Coverage.FULL -> 2
}

/**
 * Same-frame vote merge. Parser and PublicVoteVision each contribute positive-only counts; a weak
 * reader value (e.g. abstain only, no seat votes) never replaces a fuller parser ballot. Fields are
 * unioned only when seat values do not conflict, and this function is called per frame so nothing
 * is accumulated across frames.
 */
internal fun mergeVoteObservations(ocr: VoteObservation?, reader: VoteObservation?): VoteObservation? {
    if (ocr == null) {
        return reader?.takeIf { it.abstainCount != null || it.seatVotes.isNotEmpty() }
    }
    if (reader == null) return ocr
    val ocrHasData = ocr.abstainCount != null || ocr.seatVotes.isNotEmpty()
    val readerHasData = reader.abstainCount != null || reader.seatVotes.isNotEmpty()
    if (!readerHasData) return ocr
    if (!ocrHasData) return reader

    val ocrSeatCount = ocr.seatVotes.size
    val readerSeatCount = reader.seatVotes.size
    val ocrRank = voteCoverageRank(ocr.coverage)
    val readerRank = voteCoverageRank(reader.coverage)
    val primary: VoteObservation
    val secondary: VoteObservation
    when {
        ocrSeatCount > readerSeatCount -> { primary = ocr; secondary = reader }
        readerSeatCount > ocrSeatCount -> { primary = reader; secondary = ocr }
        ocr.seatVotes != reader.seatVotes && ocrSeatCount > 0 ->
            if (ocrRank >= readerRank) { primary = ocr; secondary = reader }
            else { primary = reader; secondary = ocr }
        ocrRank != readerRank ->
            if (ocrRank > readerRank) { primary = ocr; secondary = reader }
            else { primary = reader; secondary = ocr }
        (ocr.abstainCount != null) != (reader.abstainCount != null) ->
            if (ocr.abstainCount != null) { primary = ocr; secondary = reader }
            else { primary = reader; secondary = ocr }
        ocr.rawTexts.size + ocr.evidence.size >= reader.rawTexts.size + reader.evidence.size ->
            { primary = ocr; secondary = reader }
        else -> { primary = reader; secondary = ocr }
    }

    val conflictingSeatValue = secondary.seatVotes.any { (seat, count) ->
        primary.seatVotes[seat]?.let { it != count } == true
    }
    val mergedSeats = when {
        primary.seatVotes.isEmpty() -> secondary.seatVotes
        secondary.seatVotes.isEmpty() -> primary.seatVotes
        !conflictingSeatValue -> linkedMapOf<Int, Int>().apply {
            putAll(secondary.seatVotes)
            putAll(primary.seatVotes)
        }
        else -> primary.seatVotes
    }
    return primary.copy(
        abstainCount = primary.abstainCount ?: secondary.abstainCount,
        seatVotes = mergedSeats,
        rawTexts = (primary.rawTexts + secondary.rawTexts).distinct(),
        evidence = (primary.evidence + secondary.evidence).distinct(),
        coverage = if (voteCoverageRank(primary.coverage) >= voteCoverageRank(secondary.coverage)) {
            primary.coverage
        } else {
            secondary.coverage
        },
    )
}

/**
 * Cheap pre-filter for the capture loop: does this OCR frame look like a meeting/report frame?
 * Result words alone ("平票"/"大多数弃票"/"被放逐") are intentionally NOT accepted here because
 * the service uses this only when the state machine is not in MEETING; accepting those would let a
 * stale result frame open the next meeting index. Round HUD's "报告" button alone is also rejected.
 */
fun looksLikeMeetingFrame(lines: List<OcrLine>): Boolean {
    val compact = lines.map { it.text.replace(Regex("[\\s\\u3000]+"), "") }
    if (compact.any { text -> listOf("轮麦阶段", "投票阶段", "公布阶段").any { it in text } }) return true
    val reportTitle = compact.any { text ->
        text.trim('|', ',', '，', '.', '。', '!', '！') in setOf("报告", "报吉", "报苦", "报吿")
    }
    if (!reportTitle) return false
    return compact.any { text ->
        text.contains("无人出局") || text.contains("玩家出局") || text.contains("位玩家出局") ||
            text.trim('|', ',', '，', '.', '。', '!', '！', '：', ':') == "出局"
    }
}
