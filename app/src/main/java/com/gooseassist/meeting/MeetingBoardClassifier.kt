package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import java.text.Normalizer
import kotlin.math.roundToInt

internal interface MeetingPixelFrame {
    val width: Int
    val height: Int
    fun argb(x: Int, y: Int): Int
}

internal enum class MeetingCardSlotKind { BOARD_CARD, OPENING_REPORTER, OPENING_DEAD_CARD }

/** Optional seat-number fallback (e.g. the existing MeetingCardGlyphs.number) for unread state OCR. */
internal fun interface MeetingSeatNumberProvider {
    fun read(slotIndex: Int, kind: MeetingCardSlotKind, x: Float, y: Float): Int?
}

/**
 * Pure-pixel meeting-board classifier.
 *
 * All geometry is expressed in 1280-wide design pixels. The meeting board, card rows and pixel
 * feature ROIs stay at fixed design-y positions on 16:10 and taller phones; only the report
 * opening block is title-anchored (see [MeetingOpeningLayout]). The OCR hints are only used for
 * stage/report titles, the host dead count, and card-header numbers/托管中 labels. A trigger type
 * is never derived: 拉铃 and 报告尸体 use the same 报告 board, and a bell meeting may still show dead cards.
 */
internal object MeetingBoardClassifier {
    internal const val BOARD_COLUMNS = 3
    internal const val BOARD_ROWS = 5
    internal const val OPENING_DEAD_ROWS = 4

    // 1280-wide design pixels, derived from the 16:10 reference canvas: x = old fraction * 1280;
    // y = old fraction * 800. They intentionally do NOT scale with shorter/taller screens.
    internal const val BOARD_X0 = 96f
    internal const val BOARD_DX = 209.92f
    internal const val BOARD_Y0 = 56f
    internal const val BOARD_DY = 90.4f
    internal const val OPENING_X0 = 198.4f
    internal const val OPENING_Y0 = 335.2f
    internal const val OPENING_REPORTER_X = 401.92f
    internal const val OPENING_REPORTER_Y = 188f

    internal const val CARD_WIDTH = 199.68f
    internal const val CARD_HEIGHT = 84.8f
    private const val OCCUPANCY_MIN_BRIGHTNESS = 30.0
    private const val DEAD_HALF_RED_MIN = .06
    private const val RED_EVIDENCE_MIN = .02
    private const val RED_UNCERTAIN_TOP_MIN = .05
    private const val RED_UNCERTAIN_BOTTOM_MIN = .03
    private const val FOUND_BANNER_YELLOW_MIN = .06
    private const val HIGHLIGHT_TOP_YELLOW_MIN = .15
    private const val TRANSITION_TEAL_MAX = .18
    private const val SELECTION_PURPLE_MAX = .30
    private const val MIN_GAME_CARDS = 3

    fun classify(
        frame: MeetingPixelFrame,
        hints: MeetingBoardHints,
        seatNumbers: MeetingSeatNumberProvider? = null,
    ): MeetingBoardReading {
        if (frame.width < 400 || frame.height < 250) return rejected(MeetingBoardReject.INVALID_FRAME, "frame_too_small", hints)
        val space = UiDesignSpace.fromBitmapSize(frame.width, frame.height, hints.stateWidth)
        if (hints.transition || tealFraction(frame, space) > TRANSITION_TEAL_MAX) {
            return rejected(MeetingBoardReject.TRANSITION_OR_LOADING, "transition_or_loading", hints)
        }
        if (hints.selectionMenu || purpleFraction(frame, space) > SELECTION_PURPLE_MAX) {
            return rejected(MeetingBoardReject.SELECTION_MENU, "selection_menu", hints)
        }
        return if (hints.reportTitle) {
            readOpening(frame, hints, seatNumbers, space)
        } else {
            readBoard(frame, hints, seatNumbers, space)
        }
    }

    private fun rejected(reject: MeetingBoardReject, reason: String, hints: MeetingBoardHints): MeetingBoardReading =
        MeetingBoardReading(
            scene = MeetingBoardScene.UNKNOWN,
            reject = reject,
            reason = reason,
            phase = hints.phase,
            hostDeadCount = hints.hostDeadCount,
            notes = listOf("empty result: $reason; fields are unknown, not zero"),
        )

    private fun readBoard(
        frame: MeetingPixelFrame,
        hints: MeetingBoardHints,
        numbers: MeetingSeatNumberProvider?,
        space: UiDesignSpace,
    ): MeetingBoardReading {
        val notes = mutableListOf<String>()
        val slotCount = BOARD_COLUMNS * BOARD_ROWS
        val headerLists = Array(slotCount) { slot ->
            headersFor(hints.lines, boardX(slot), boardY(slot))
        }
        // A dark card can fail the brightness gate. Header OCR and the seat-number glyph
        // fallback can still confirm that a card exists; red pixels confirm a dark dead card.
        val providerSeats = IntArray(slotCount) { slot ->
            numbers?.read(slot, MeetingCardSlotKind.BOARD_CARD, boardX(slot), boardY(slot))
                ?.takeIf { it in 1..15 } ?: 0
        }
        val brightness = DoubleArray(slotCount) { slot ->
            cardBrightness(frame, boardX(slot), boardY(slot), space)
        }
        val redSignals = Array(slotCount) { slot ->
            redHalves(frame, boardX(slot), boardY(slot), space)
        }
        val occupiedSlots = mutableListOf<Int>()
        for (slot in 0 until slotCount) {
            val bright = brightness[slot] >= OCCUPANCY_MIN_BRIGHTNESS
            val headerPresent = headerLists[slot].isNotEmpty()
            val glyphPresent = providerSeats[slot] != 0
            val red = redSignals[slot]
            val redEvidence = red.first >= RED_EVIDENCE_MIN || red.second >= RED_EVIDENCE_MIN
            if (bright || headerPresent || glyphPresent || redEvidence) occupiedSlots += slot
        }
        if (occupiedSlots.size < MIN_GAME_CARDS) {
            return rejected(MeetingBoardReject.BOARD_GEOMETRY_UNVERIFIED, "board_geometry_unverified", hints)
        }

        // A misread header must not transfer another card's red cross to a live seat.
        val ordered = OrderedBoard.verified(occupiedSlots.mapNotNull { slot ->
            providerSeats[slot].takeIf {it!=0}?.let {slot to it}
        }.toMap())
        val seatBySlot = linkedMapOf<Int, Int>()
        val unreadable = mutableListOf<Int>()
        val seatConflicts = mutableListOf<Int>()
        val occupiedSeatValues = mutableSetOf<Int>()
        var reliableSeatCount = 0
        occupiedSlots.forEach { slot ->
            val headerSeats = headerLists[slot].mapNotNull { it.seat }.distinct()
            val providerSeat = providerSeats[slot].takeIf { it != 0 }
            val conflict = providerSeat != null && headerSeats.isNotEmpty() &&
                (headerSeats.size > 1 || headerSeats.single() != providerSeat)
            val headerSeat = headerSeats.singleOrNull()
            val seat = if(ordered && (providerSeat==slot+1 || headerSeat==slot+1 ||
                (providerSeat==null && headerSeat==null && headerLists[slot].isNotEmpty()))) slot+1
                else if(ordered) null else providerSeat ?: headerSeat
            if (seat == null || seat !in 1..15 || seat in occupiedSeatValues) {
                unreadable += slot
                if (seat != null) notes += "slot=$slot seat=$seat rejected (invalid/duplicate)"
            } else {
                seatBySlot[slot] = seat
                occupiedSeatValues += seat
                if (conflict) {
                    seatConflicts += slot
                    notes += "slot=$slot header seat(s)=$headerSeats conflict with glyph seat=$seat"
                } else {
                    reliableSeatCount++
                }
            }
        }
        val seatMappingComplete = reliableSeatCount == occupiedSlots.size
        if (!seatMappingComplete) {
            notes += "some occupied card slots have no reliable seat number: unreadable=$unreadable conflicts=$seatConflicts"
        }

        val dead = mutableListOf<Int>()
        val found = mutableListOf<Int>()
        val deadCandidateSlots = mutableListOf<Int>()
        val foundCandidateSlots = mutableListOf<Int>()
        val highlighted = mutableListOf<Int>()
        val highlightedCandidateSlots = mutableListOf<Int>()
        val stateUnknownSlots = mutableListOf<Int>()
        // Only an explicit turn-taking stage may declare a current speaker. UNKNOWN, VOTE,
        // ANNOUNCEMENT and FREE_SPEECH may still render yellow UI highlights; they are not turns.
        val allowSpeaker = hints.phase == MeetingBoardPhase.ROLL_CALL || hints.phase == MeetingBoardPhase.DISCUSSION
        occupiedSlots.forEach { slot ->
            val x = boardX(slot)
            val y = boardY(slot)
            val seat = seatBySlot[slot]
            val red = redSignals[slot]
            val deadPositive = red.first >= DEAD_HALF_RED_MIN && red.second >= DEAD_HALF_RED_MIN
            // The existing .06/.06 thresholds still decide dead cards. Red in only part of the
            // range is neither a safe death nor a safe alive reading; keep that card uncertain.
            val borderlineRed = !deadPositive &&
                red.first >= RED_UNCERTAIN_TOP_MIN && red.second >= RED_UNCERTAIN_BOTTOM_MIN
            val bright = brightness[slot] >= OCCUPANCY_MIN_BRIGHTNESS
            val stateKnown = deadPositive || (bright && !borderlineRed)
            if (!stateKnown) stateUnknownSlots += slot
            if (deadPositive) {
                deadCandidateSlots += slot
                // A matching printed glyph plus a verified board outweighs a noisy OCR
                // prefix. With no independent grid proof, conflicting cards stay unknown.
                if (seat != null && (slot !in seatConflicts || (ordered && providerSeats[slot]==seat))) dead += seat
                if (isFoundBodyCard(frame, x, y, space)) {
                    foundCandidateSlots += slot
                    if (seat != null) found += seat
                }
            }
            if (allowSpeaker && isSpeakerHighlight(frame, x, y, space)) {
                highlightedCandidateSlots += slot
                if (seat != null) highlighted += seat
            }
        }
        if (highlightedCandidateSlots.size > 1) notes += "multiple highlighted speaker cards: slots=${highlightedCandidateSlots.sorted()}"
        if (!seatMappingComplete) {
            notes += "dead candidate slots=${deadCandidateSlots.sorted()}; found candidate slots=${foundCandidateSlots.sorted()}"
        }
        if (stateUnknownSlots.isNotEmpty()) {
            notes += "dead/alive state uncertain for slots=${stateUnknownSlots.sorted()}"
        }
        val seatNames = uniqueSeatNames(
            seatBySlot.mapNotNull { (slot, seat) ->
                if (slot in seatConflicts) null else seat to headerLists[slot]
            },
            notes,
        )
        if (seatNames.size < seatBySlot.size) {
            notes += "unique seat names ${seatNames.size}/${seatBySlot.size}; name-less/ambiguous cards stay out"
        }
        val occupiedSeats = seatBySlot.values.sorted()
        val currentDeadComplete = seatMappingComplete && stateUnknownSlots.isEmpty()
        val contiguousSeats = occupiedSeats == (1..occupiedSeats.size).toList()
        val seatCount = if (currentDeadComplete && contiguousSeats) occupiedSeats.size else null
        if (currentDeadComplete && !contiguousSeats) {
            notes += "complete board but occupied seats are not contiguous 1..N; seatCount unavailable"
        }
        val managed = managedSeats(hints.lines, seatBySlot, opening = false)
        val deadSorted = dead.sorted()
        val foundSorted = found.sorted()
        val highlightedSorted = highlighted.sorted()
        val announcement = hints.phase == MeetingBoardPhase.ANNOUNCEMENT
        return MeetingBoardReading(
            scene = if (announcement) MeetingBoardScene.ANNOUNCEMENT_BOARD else MeetingBoardScene.BOARD,
            reject = MeetingBoardReject.NONE,
            reason = if (announcement) "announcement_board" else "board",
            phase = hints.phase,
            occupiedSeats = occupiedSeats,
            occupiedSlots = occupiedSlots.sorted(),
            deadSeats = deadSorted,
            foundBodySeats = foundSorted,
            deadSlots = deadCandidateSlots.sorted(),
            foundBodySlots = foundCandidateSlots.sorted(),
            managedSeats = managed,
            highlightedSeats = if (announcement) emptyList() else highlightedSorted,
            highlightedSlots = if (announcement) emptyList() else highlightedCandidateSlots.sorted(),
            currentSpeaker = if (allowSpeaker && highlightedCandidateSlots.size == 1 && highlightedSorted.size == 1) {
                highlightedSorted.single()
            } else {
                null
            },
            hostDeadCount = hints.hostDeadCount,
            seatNames = seatNames,
            deadCardsComplete = null,
            currentDeadComplete = currentDeadComplete,
            seatCount = seatCount,
            seatMappingComplete = seatMappingComplete,
            seatBySlot = seatBySlot.toMap(),
            unreadableOccupiedSlots = unreadable.sorted(),
            marks = emptyList(),
            notes = notes,
        )
    }

    private fun readOpening(
        frame: MeetingPixelFrame,
        hints: MeetingBoardHints,
        numbers: MeetingSeatNumberProvider?,
        space: UiDesignSpace,
    ): MeetingBoardReading {
        val notes = mutableListOf<String>()
        val reporterX = OPENING_REPORTER_X
        // The report opening block is vertically centred; anchor every row to the actual title
        // centre instead of the screen-height ratio. No title anchor -> no synthetic 16:10 layout.
        val anchorShiftY = (hints.openingTitleCenterY ?: MeetingOpeningLayout.REFERENCE_TITLE_CENTER_Y) -
            MeetingOpeningLayout.REFERENCE_TITLE_CENTER_Y
        val reporterY = OPENING_REPORTER_Y + anchorShiftY
        val reporterVisible = cardBrightness(frame, reporterX, reporterY, space) >= OCCUPANCY_MIN_BRIGHTNESS
        val reporterHeaders = headersFor(hints.lines, reporterX, reporterY)
        val callerHeader = summarizeHeader(reporterHeaders)
        val caller = readSeat(hints, numbers, 0, MeetingCardSlotKind.OPENING_REPORTER, reporterX, reporterY)
        val callerName = callerHeader?.let { header ->
            header.name?.takeIf { header.seat == null || (caller != null && header.seat == caller) }
        }
        if (!callerName.isNullOrBlank()) notes += "caller name from state OCR header"
        if (caller == null) notes += "report caller seat unreadable; callerSeat stays null (not guessed)"

        val deadSlots = mutableListOf<Int>()
        val deadSeatsBySlot = linkedMapOf<Int, Int>()
        val deadSeatValues = mutableSetOf<Int>()
        val unreadable = mutableListOf<Int>()
        for (row in 0 until OPENING_DEAD_ROWS) {
            for (col in 0 until BOARD_COLUMNS) {
                val slot = row * BOARD_COLUMNS + col
                val x = openingX(slot)
                val y = openingY(slot, anchorShiftY)
                if (!isDeadCard(frame, x, y, space)) continue
                deadSlots += slot
                val seat = readSeat(hints, numbers, slot, MeetingCardSlotKind.OPENING_DEAD_CARD, x, y)
                if (seat == null || seat !in 1..15 || seat in deadSeatValues) {
                    unreadable += slot
                    if (seat != null) notes += "open slot=$slot seat=$seat rejected (invalid/duplicate)"
                } else {
                    deadSeatsBySlot[slot] = seat
                    deadSeatValues += seat
                }
            }
        }
        if (!reporterVisible && deadSlots.isEmpty()) {
            return rejected(MeetingBoardReject.REPORT_LAYOUT_UNVERIFIED, "report_layout_unverified", hints)
        }
        val deadSorted = deadSeatValues.sorted()
        val foundCandidateSlots = deadSlots.filter { slot ->
            isFoundBodyCard(frame, openingX(slot), openingY(slot, anchorShiftY), space)
        }.sorted()
        val foundSorted = deadSeatsBySlot.filterKeys { it in foundCandidateSlots }.values.sorted()
        val hostCount = hints.hostDeadCount
        val deadCardsComplete = hostCount?.let { it == deadSlots.size }
        if (hostCount != null && hostCount != deadSlots.size) {
            notes += "host reported $hostCount dead but ${deadSlots.size} dead cards were detected; missing cards stay unknown"
        }
        val seatMappingComplete = caller != null && deadSlots.size == deadSeatsBySlot.size
        val managed = managedSeats(
            hints.lines,
            deadSeatsBySlot,
            opening = true,
            openingShiftY = anchorShiftY,
        )
        // A report opening may legitimately have zero dead cards (bell meeting). That is only a valid
        // zero when the host line explicitly says 0; otherwise the missing cards stay unknown.
        if (hostCount == null && deadSlots.isEmpty()) notes += "no dead cards read and host dead count unavailable; absence is unconfirmed"
        if (!reporterVisible) notes += "reporter card pixels not visible; dead cards only"
        if (!seatMappingComplete) notes += "dead candidate slots=${deadSlots.sorted()}; found candidate slots=$foundCandidateSlots"
        val occupiedSeats = (listOfNotNull(caller) + deadSorted).distinct().sorted()
        val nameCandidates = mutableListOf<Pair<Int, List<MeetingBoardCardHeader>>>()
        if (caller != null) nameCandidates += caller to reporterHeaders
        deadSeatsBySlot.forEach { (slot, seat) ->
            nameCandidates += seat to headersFor(hints.lines, openingX(slot), openingY(slot, anchorShiftY))
        }
        val seatNames = uniqueSeatNames(nameCandidates, notes)
        if (seatNames.size < occupiedSeats.size) {
            notes += "unique seat names ${seatNames.size}/${occupiedSeats.size}; name-less/ambiguous cards stay out"
        }
        return MeetingBoardReading(
            scene = MeetingBoardScene.REPORT_OPENING,
            reject = MeetingBoardReject.NONE,
            reason = "report_opening",
            phase = hints.phase,
            occupiedSeats = occupiedSeats,
            occupiedSlots = deadSlots.sorted(),
            deadSeats = deadSorted,
            foundBodySeats = foundSorted,
            deadSlots = deadSlots.sorted(),
            foundBodySlots = foundCandidateSlots,
            managedSeats = managed,
            highlightedSeats = emptyList(),
            highlightedSlots = emptyList(),
            currentSpeaker = null,
            callerSeat = caller,
            callerName = callerName,
            seatNames = seatNames,
            hostDeadCount = hostCount,
            deadCardsComplete = deadCardsComplete,
            seatMappingComplete = seatMappingComplete,
            seatBySlot = deadSeatsBySlot.toMap(),
            unreadableOccupiedSlots = unreadable.sorted(),
            marks = emptyList(),
            notes = notes,
        )
    }

    /** Normal board cards have a legible header; when OCR/glyph failed the slot remains unknown. */
    private fun readSeat(
        hints: MeetingBoardHints,
        numbers: MeetingSeatNumberProvider?,
        slot: Int,
        kind: MeetingCardSlotKind,
        x: Float,
        y: Float,
    ): Int? {
        numbers?.read(slot, kind, x, y)?.let { if (it in 1..15) return it }
        return headerFor(hints.lines, x, y)?.seat
    }

    /**
     * Parsed card-header OCR. `seat` is null for placeholder/misread badge text such as `00)` or
     * `(00)`; callers must not invent a seat number in that case.
     */
    internal data class MeetingBoardCardHeader(val seat: Int?, val name: String?)

    private fun headerFor(
        lines: List<OcrLine>,
        x: Float,
        y: Float,
    ): MeetingBoardCardHeader? = summarizeHeader(headersFor(lines, x, y))

    private fun headersFor(
        lines: List<OcrLine>,
        x: Float,
        y: Float,
    ): List<MeetingBoardCardHeader> {
        if (lines.isEmpty()) return emptyList()
        val headers = mutableListOf<MeetingBoardCardHeader>()
        lines.forEach { line ->
            val cx = (line.left + line.right) / 2f
            val cy = (line.top + line.bottom) / 2f
            // Both line and card geometry are 1280-wide design pixels.
            if (cx !in (x - 12.8f)..(x + 192f) || cy !in (y - 3.2f)..(y + 25.6f)) return@forEach
            parseMeetingBoardCardHeader(line.text)?.let { headers += it }
        }
        return headers
    }

    private fun summarizeHeader(headers: List<MeetingBoardCardHeader>): MeetingBoardCardHeader? {
        if (headers.isEmpty()) return null
        val seated = headers.filter { it.seat != null }
        if (seated.isNotEmpty()) {
            val seats = seated.mapNotNull { it.seat }.distinct()
            // Two conflicting numbers inside one card header are ambiguous, not a confidence vote.
            if (seats.size != 1) return null
            val seat = seats.single()
            val name = seated.firstOrNull { it.seat == seat }?.name ?: headers.firstNotNullOfOrNull { it.name }
            return MeetingBoardCardHeader(seat, name)
        }
        val names = headers.mapNotNull { it.name }.distinct()
        return if (names.size == 1) MeetingBoardCardHeader(null, names.single()) else null
    }

    internal fun parseMeetingBoardCardHeader(text: String): MeetingBoardCardHeader? {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).trim()
        if (normalized.isEmpty()) return null
        val bracketed = Regex("^[（(【\\[]\\s*0*(\\d{1,2})\\s*[)）】\\]]\\s*(.*)$").find(normalized)
        val closing = Regex("^0*(\\d{1,2})\\s*[)）]\\s*(.*)$").find(normalized)
        val hao = Regex("^0*(\\d{1,2})号\\s*(.*)$").find(normalized)
        val spaced = Regex("^0*(\\d{1,2})[\\s、,，:：\\-—]+(.*)$").find(normalized)
        val tight = Regex("^0*(\\d{1,2})([^\\d\\s].*)$").find(normalized)
        val match = bracketed ?: closing ?: hao ?: spaced ?: tight
        if (match != null) {
            val seat = match.groupValues[1].toIntOrNull()
            val rest = match.groupValues[2]
            if (seat != null && seat in 1..15) return MeetingBoardCardHeader(seat, cleanHeaderName(rest))
            // A badge-like prefix with an unreadable/placeholder number ("00)", "(00)", "(0...")
            // identifies a card header but not its seat. Keep the name, leave seat null.
            val name = if (match === tight) cleanHeaderName(normalized) else cleanHeaderName(rest)
            if (name != null) return MeetingBoardCardHeader(null, name)
        }
        return cleanHeaderName(normalized)?.let { MeetingBoardCardHeader(null, it) }
    }

    private fun cleanHeaderName(raw: String): String? {
        val cleaned = raw.trim().trim(
            ' ', '\u3000', '|', '丨', '_', '-', '—', '–', '·', '•', ':', '：', ';', '；',
            ',', '，', '.', '。', ')', '）', ']', '】', '(', '（', '[', '【', '号',
        ).trim()
        return cleaned.takeIf { value -> value.isNotEmpty() && value.any { it.isLetterOrDigit() } }?.take(32)
    }

    /**
     * Build the unique seat→name dictionary. A name with no seat, a slot with conflicting header
     * seats or names, and one name appearing at multiple seats are deliberately omitted.
     */
    private fun uniqueSeatNames(
        candidates: List<Pair<Int, List<MeetingBoardCardHeader>>>,
        notes: MutableList<String>,
    ): Map<Int, String> {
        val bySeat = sortedMapOf<Int, String>()
        candidates.forEach { (seat, headers) ->
            val headerSeats = headers.mapNotNull { it.seat }.distinct()
            if (headerSeats.isNotEmpty() && headerSeats.any { it != seat }) {
                notes += "seat=$seat header seat(s)=$headerSeats conflict; name skipped"
                return@forEach
            }
            val names = headers.mapNotNull { it.name }.distinct()
            when {
                names.size == 1 -> bySeat[seat] = names.single()
                names.size > 1 -> notes += "seat=$seat has conflicting names; skipped"
            }
        }
        val normalized = bySeat.mapValues { (_, name) -> normalizeSeatNameForCompare(name) }
        val seatsByName = normalized.entries.groupBy({ it.value }, { it.key })
        val result = sortedMapOf<Int, String>()
        bySeat.forEach { (seat, name) ->
            val key = normalizeSeatNameForCompare(name)
            val seats = seatsByName[key].orEmpty()
            if (seats.size == 1) {
                result[seat] = name
            } else {
                notes += "name ambiguous across seats=${seats.sorted()}; seat=$seat skipped"
            }
        }
        return result
    }

    private fun normalizeSeatNameForCompare(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .replace(Regex("\\s+"), "")
            .lowercase()

    private fun managedSeats(
        lines: List<OcrLine>,
        seatBySlot: Map<Int, Int>,
        opening: Boolean,
        openingShiftY: Float = 0f,
    ): List<Int> {
        if (lines.isEmpty() || seatBySlot.isEmpty()) return emptyList()
        val out = mutableSetOf<Int>()
        lines.forEach { line ->
            val compact = line.text.replace(Regex("[\\s\\u3000]+"), "")
            if ("托管中" !in compact) return@forEach
            val cx = (line.left + line.right) / 2f
            val cy = (line.top + line.bottom) / 2f
            seatBySlot.forEach { (slot, seat) ->
                val x = if (opening) openingX(slot) else boardX(slot)
                val y = if (opening) openingY(slot, openingShiftY) else boardY(slot)
                if (cx in (x - 5.12f)..(x + CARD_WIDTH) && cy in y..(y + CARD_HEIGHT)) out += seat
            }
        }
        return out.sorted()
    }

    private fun boardX(slot: Int) = BOARD_X0 + (slot % BOARD_COLUMNS) * BOARD_DX
    private fun boardY(slot: Int) = BOARD_Y0 + (slot / BOARD_COLUMNS) * BOARD_DY
    private fun openingX(slot: Int) = OPENING_X0 + (slot % BOARD_COLUMNS) * BOARD_DX
    private fun openingY(slot: Int, shiftY: Float = 0f) = OPENING_Y0 + (slot / BOARD_COLUMNS) * BOARD_DY + shiftY

    private fun cardBrightness(frame: MeetingPixelFrame, x: Float, y: Float, space: UiDesignSpace): Double {
        val l = space.frameX(x + 5.12f)
        val r = space.frameX(x + 192f) - 1
        val t = space.frameY(y + 6.4f)
        val b = space.frameY(y + 80f) - 1
        val sx = maxOf(1, (frame.width / 640f).roundToInt())
        var sum = 0.0
        var n = 0
        var yy = t
        while (yy <= b) {
            var xx = l
            while (xx <= r) {
                val c = frame.argb(xx.coerceIn(0, frame.width - 1), yy.coerceIn(0, frame.height - 1))
                val mx = maxOf((c shr 16) and 255, (c shr 8) and 255, c and 255)
                sum += mx
                n++
                xx += sx
            }
            yy += sx
        }
        return if (n > 0) sum / n else 0.0
    }

    private fun isDeadCard(frame: MeetingPixelFrame, x: Float, y: Float, space: UiDesignSpace): Boolean {
        val red = redHalves(frame, x, y, space)
        return red.first >= DEAD_HALF_RED_MIN && red.second >= DEAD_HALF_RED_MIN
    }

    private fun redHalves(
        frame: MeetingPixelFrame,
        x: Float,
        y: Float,
        space: UiDesignSpace,
    ): Pair<Double, Double> {
        if (frame.width <= 0 || frame.height <= 0) return 0.0 to 0.0
        val l = space.frameX(x + 19.2f).coerceIn(0, frame.width - 1)
        val r = space.frameX(x + 172.8f).coerceIn(l, frame.width - 1)
        val t = space.frameY(y + 24.8f).coerceIn(0, frame.height - 1)
        val b = space.frameY(y + 79.2f).coerceIn(t, frame.height - 1)
        val mid = (t + b) / 2
        return redFraction(frame, l, t, r, mid) to redFraction(frame, l, mid, r, b)
    }

    private fun isFoundBodyCard(frame: MeetingPixelFrame, x: Float, y: Float, space: UiDesignSpace): Boolean {
        val l = space.frameX(x + 10.24f).coerceIn(0, frame.width - 1)
        val r = space.frameX(x + 189.44f).coerceIn(l, frame.width - 1)
        val t = space.frameY(y + 25.6f).coerceIn(0, frame.height - 1)
        val b = space.frameY(y + 62.4f).coerceIn(t, frame.height - 1)
        val sx = maxOf(1, (frame.width / 640f).roundToInt())
        var yellow = 0
        var n = 0
        var yy = t
        while (yy <= b) {
            var xx = l
            while (xx <= r) {
                val c = frame.argb(xx.coerceIn(0, frame.width - 1), yy.coerceIn(0, frame.height - 1))
                val rr = (c shr 16) and 255
                val gg = (c shr 8) and 255
                val bb = c and 255
                if (rr > 140 && gg > 105 && bb < 100 && rr > bb * 1.7f) yellow++
                n++
                xx += sx
            }
            yy += sx
        }
        return n > 0 && yellow.toDouble() / n >= FOUND_BANNER_YELLOW_MIN
    }

    private fun isSpeakerHighlight(frame: MeetingPixelFrame, x: Float, y: Float, space: UiDesignSpace): Boolean {
        val l = space.frameX(x + 5.12f).coerceIn(0, frame.width - 1)
        val r = space.frameX(x + 192f).coerceIn(l, frame.width - 1)
        val t = space.frameY(y).coerceIn(0, frame.height - 1)
        val b = space.frameY(y + 4f).coerceIn(t, frame.height - 1)
        val sx = maxOf(1, (frame.width / 640f).roundToInt())
        var yellow = 0
        var n = 0
        var yy = t
        while (yy <= b) {
            var xx = l
            while (xx <= r) {
                val c = frame.argb(xx.coerceIn(0, frame.width - 1), yy.coerceIn(0, frame.height - 1))
                val rr = (c shr 16) and 255
                val gg = (c shr 8) and 255
                val bb = c and 255
                if (rr > 170 && gg > 120 && bb < 90) yellow++
                n++
                xx += sx
            }
            yy++
        }
        return n > 0 && yellow.toDouble() / n >= HIGHLIGHT_TOP_YELLOW_MIN
    }

    private fun redFraction(
        frame: MeetingPixelFrame,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ): Double {
        if (r < l || b < t) return 0.0
        val sx = maxOf(1, (frame.width / 640f).roundToInt())
        var red = 0
        var n = 0
        var yy = t
        while (yy <= b) {
            var xx = l
            while (xx <= r) {
                val c = frame.argb(xx.coerceIn(0, frame.width - 1), yy.coerceIn(0, frame.height - 1))
                val rr = (c shr 16) and 255
                val gg = (c shr 8) and 255
                val bb = c and 255
                if (rr > 110 && rr > gg * 1.45f + 15 && rr > bb * 1.45f + 15) red++
                n++
                xx += sx
            }
            yy += sx
        }
        return if (n > 0) red.toDouble() / n else 0.0
    }

    private fun tealFraction(frame: MeetingPixelFrame, space: UiDesignSpace): Double {
        val x0 = space.frameX(space.designWidth * .20f).coerceAtLeast(0)
        val x1 = space.frameX(space.designWidth * .80f).coerceAtMost(frame.width - 1)
        // Transition overlays are vertically centred; use a fixed design-pixel band around the
        // available screen centre instead of a height ratio.
        val centerY = space.designHeight / 2f
        val y0 = space.frameY((centerY - 200f).coerceAtLeast(0f)).coerceAtLeast(0)
        val y1 = space.frameY((centerY + 200f).coerceAtMost(space.designHeight)).coerceAtMost(frame.height - 1)
        val sx = maxOf(1, (frame.width / 320f).roundToInt())
        val sy = maxOf(1, (frame.height / 200f).roundToInt())
        var teal = 0
        var n = 0
        var yy = y0
        while (yy <= y1) {
            var xx = x0
            while (xx <= x1) {
                val c = frame.argb(xx, yy)
                val rr = (c shr 16) and 255
                val gg = (c shr 8) and 255
                val bb = c and 255
                if (gg > rr * 1.25f && gg > bb * 1.02f && gg > 110) teal++
                n++
                xx += sx
            }
            yy += sy
        }
        return if (n > 0) teal.toDouble() / n else 0.0
    }

    private fun purpleFraction(frame: MeetingPixelFrame, space: UiDesignSpace): Double {
        val x0 = space.frameX(space.designWidth * .25f).coerceAtLeast(0)
        val x1 = space.frameX(space.designWidth * .75f).coerceAtMost(frame.width - 1)
        val centerY = space.designHeight / 2f
        val y0 = space.frameY((centerY - 160f).coerceAtLeast(0f)).coerceAtLeast(0)
        val y1 = space.frameY((centerY + 144f).coerceAtMost(space.designHeight)).coerceAtMost(frame.height - 1)
        val sx = maxOf(1, (frame.width / 320f).roundToInt())
        val sy = maxOf(1, (frame.height / 240f).roundToInt())
        var purple = 0
        var n = 0
        var yy = y0
        while (yy <= y1) {
            var xx = x0
            while (xx <= x1) {
                val c = frame.argb(xx, yy)
                val rr = (c shr 16) and 255
                val gg = (c shr 8) and 255
                val bb = c and 255
                if (bb > 100 && rr > 65 && bb > gg * 1.10f) purple++
                n++
                xx += sx
            }
            yy += sy
        }
        return if (n > 0) purple.toDouble() / n else 0.0
    }
}
