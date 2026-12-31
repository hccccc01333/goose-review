package com.gooseassist.meeting

import org.json.JSONArray
import org.json.JSONObject

enum class RecordKind { SNAPSHOT, FINAL }

enum class UpdateKind {
    PHASE,
    OPENING,
    TURN_STARTED,
    TURN_UPDATED,
    TURN_ENDED,
    VOTE,
    OUTCOME,
    ANNOTATION,
    CONFLICT,
    NOTE,
}

data class MeetingScope(
    val gameId: Long? = null,
    val meetingIndex: Int = 1,
)

data class SessionCoverage(
    val opening: Coverage = Coverage.UNKNOWN,
    val rollCall: Coverage = Coverage.UNKNOWN,
    val vote: Coverage = Coverage.UNKNOWN,
    val outcome: Coverage = Coverage.UNKNOWN,
    val annotations: Coverage = Coverage.UNKNOWN,
    /** 累计阵亡（棋盘累计红叉）读数的覆盖度，不是开局的本轮新增阵亡覆盖度。 */
    val currentDead: Coverage = Coverage.UNKNOWN,
)

/**
 * 可持久化的会议快照/终稿记录。未观测值保留 null，不用 0/空列表伪装，
 * 并由 coverage 按区段说明覆盖程度。source 固定说明来源为屏幕自动观测。
 */
data class MeetingSessionRecord(
    val version: Int = MEETING_RECORD_VERSION,
    val source: String = MEETING_SOURCE_SCREEN_AUTO,
    val kind: RecordKind = RecordKind.SNAPSHOT,
    val scope: MeetingScope = MeetingScope(),
    val phase: MeetingPhase = MeetingPhase.UNKNOWN,
    val trigger: TriggerType = TriggerType.UNKNOWN,
    val triggerEvidence: TriggerEvidence? = null,
    val opening: OpeningObservation? = null,
    val turns: List<Turn> = emptyList(),
    val activeTurn: Turn? = null,
    val vote: VoteObservation? = null,
    val outcome: MeetingOutcome? = null,
    val annotations: List<AnnotationChange> = emptyList(),
    val effectiveAnnotations: Map<Int, String> = emptyMap(),
    val expectedOrder: List<Int>? = null,
    val conflicts: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val coverage: SessionCoverage = SessionCoverage(),
    val lastAtMs: Long? = null,
    val lastFrameSequence: Long? = null,
    val lastSourceSequence: Long? = null,
    /** 累计阵亡座位（例如轮麦棋盘全部红叉）；不是 opening.deadSeats 的本轮新增阵亡。 */
    val currentDeadSeats: List<SeatCandidate> = emptyList(),
    val currentDeadCoverage: Coverage = Coverage.UNKNOWN,
    /** 本场会议观察到的 seat → 名字名册，仅供名字型放逐结果的审计/解析。 */
    val observedSeatNames: Map<Int, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("v", version)
        .put("source", source)
        .put("kind", kind.name)
        .put("gameId", scope.gameId ?: JSONObject.NULL)
        .put("meetingIndex", scope.meetingIndex)
        .put("phase", phase.name)
        .put("trigger", trigger.name)
        .put("triggerEvidence", triggerEvidence?.toJson() ?: JSONObject.NULL)
        .put("opening", opening?.toJson() ?: JSONObject.NULL)
        .put("turns", JSONArray().also { a -> turns.forEach { a.put(it.toJson()) } })
        .put("activeTurn", activeTurn?.toJson() ?: JSONObject.NULL)
        .put("vote", vote?.toJson() ?: JSONObject.NULL)
        .put("outcome", outcome?.toJson() ?: JSONObject.NULL)
        .put("annotations", JSONArray().also { a ->
            annotations.forEach { a.put(it.toJson()) }
        })
        .put("effectiveAnnotations", JSONObject().also { o ->
            effectiveAnnotations.toSortedMap().forEach { (seat, label) -> o.put(seat.toString(), label) }
        })
        .put("expectedOrder", expectedOrder?.let { values ->
            JSONArray().also { a -> values.forEach { a.put(it) } }
        } ?: JSONObject.NULL)
        .put("conflicts", JSONArray(conflicts))
        .put("notes", JSONArray(notes))
        .put("coverage", coverage.toJson())
        .put("lastAtMs", lastAtMs ?: JSONObject.NULL)
        .put("lastFrameSequence", lastFrameSequence ?: JSONObject.NULL)
        .put("lastSourceSequence", lastSourceSequence ?: JSONObject.NULL)
        .put("currentDeadSeats", JSONArray().also { a -> currentDeadSeats.forEach { a.put(it.toJson()) } })
        .put("currentDeadCoverage", currentDeadCoverage.name)
        .put("observedSeatNames", JSONObject().also { o ->
            observedSeatNames.toSortedMap().forEach { (seat, name) -> o.put(seat.toString(), name) }
        })

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun fromJson(text: String): MeetingSessionRecord = fromJson(JSONObject(text))

        fun fromJson(obj: JSONObject): MeetingSessionRecord {
            val version = obj.optInt("v", MEETING_RECORD_VERSION)
            require(version == MEETING_RECORD_VERSION) { "unsupported meeting record version: $version" }
            val source = obj.optString("source", MEETING_SOURCE_SCREEN_AUTO)
            val scope = MeetingScope(
                gameId = obj.nullableLong("gameId"),
                meetingIndex = obj.optInt("meetingIndex", 1),
            )
            val opening = obj.optJSONObject("opening")?.let { openingFromJson(it) }
            val turns = obj.optJSONArray("turns")?.objects()?.map { turnFromJson(it) }.orEmpty()
            val active = obj.optJSONObject("activeTurn")?.let { turnFromJson(it) }
            val vote = obj.optJSONObject("vote")?.let { voteFromJson(it) }
            val outcome = obj.optJSONObject("outcome")?.let { outcomeFromJson(it) }
            val annotations = obj.optJSONArray("annotations")?.objects()?.map { annotationFromJson(it) }.orEmpty()
            val effective = linkedMapOf<Int, String>()
            obj.optJSONObject("effectiveAnnotations")?.let { o ->
                o.keys().forEach { key ->
                    key.toIntOrNull()?.let { seat ->
                        val label = o.nullableString(key)
                        if (label != null) effective[seat] = label
                    }
                }
            }
            return MeetingSessionRecord(
                version = version,
                source = source,
                kind = enumOrNull<RecordKind>(obj.optString("kind")) ?: RecordKind.SNAPSHOT,
                scope = scope,
                phase = enumOrNull<MeetingPhase>(obj.optString("phase")) ?: MeetingPhase.UNKNOWN,
                trigger = enumOrNull<TriggerType>(obj.optString("trigger")) ?: TriggerType.UNKNOWN,
                triggerEvidence = obj.optJSONObject("triggerEvidence")?.let { triggerEvidenceFromJson(it) },
                opening = opening,
                turns = turns,
                activeTurn = active,
                vote = vote,
                outcome = outcome,
                annotations = annotations,
                effectiveAnnotations = effective,
                expectedOrder = obj.optJSONArray("expectedOrder")?.ints(),
                conflicts = obj.optJSONArray("conflicts")?.strings().orEmpty(),
                notes = obj.optJSONArray("notes")?.strings().orEmpty(),
                coverage = obj.optJSONObject("coverage")?.let { coverageFromJson(it) } ?: SessionCoverage(),
                lastAtMs = obj.nullableLong("lastAtMs"),
                lastFrameSequence = obj.nullableLong("lastFrameSequence"),
                lastSourceSequence = obj.nullableLong("lastSourceSequence"),
                currentDeadSeats = obj.optJSONArray("currentDeadSeats")
                    ?.objects()?.map { seatCandidateFromJson(it) }.orEmpty(),
                currentDeadCoverage = enumOrNull<Coverage>(obj.optString("currentDeadCoverage"))
                    ?: Coverage.UNKNOWN,
                observedSeatNames = linkedMapOf<Int, String>().also { names ->
                    obj.optJSONObject("observedSeatNames")?.let { o ->
                        o.keys().forEach { key ->
                            key.toIntOrNull()?.let { seat ->
                                val name = o.nullableString(key)
                                if (seat in 1..15 && !name.isNullOrBlank()) names[seat] = name
                            }
                        }
                    }
                },
            )
        }
    }
}

/** 一次 observe 产生的事件；turn/outcome/vote/annotation 为对应载荷。 */
data class MeetingSessionUpdate(
    val scope: MeetingScope,
    val kind: UpdateKind,
    val record: MeetingSessionRecord,
    val turn: Turn? = null,
    val vote: VoteObservation? = null,
    val outcome: MeetingOutcome? = null,
    val annotation: AnnotationChange? = null,
    val message: String? = null,
)

// ---- JSON encode ----

private fun Box.toJson() = JSONObject()
    .put("left", left).put("top", top).put("right", right).put("bottom", bottom)

private fun Evidence.toJson() = JSONObject()
    .put("kind", kind)
    .putNullable("frameSeq", frameSeq)
    .putNullable("atMs", atMs)
    .putNullable("text", text)
    .put("box", box?.toJson() ?: JSONObject.NULL)
    .putNullable("confidence", confidence)

private fun TriggerEvidence.toJson() = JSONObject()
    .put("kind", kind.name)
    .putNullable("frameSeq", frameSeq)
    .putNullable("atMs", atMs)
    .putNullable("text", text)
    .put("box", box?.toJson() ?: JSONObject.NULL)

private fun SeatCandidate.toJson() = JSONObject()
    .put("seat", seat)
    .put("confidence", confidence)
    .put("evidence", evidence?.toJson() ?: JSONObject.NULL)

private fun OpeningObservation.toJson() = JSONObject()
    .putNullable("callerSeat", callerSeat)
    .putNullable("callerName", callerName)
    .putNullable("callerSeatConfidence", callerSeatConfidence)
    .putNullable("callerNameConfidence", callerNameConfidence)
    .put("callerEvidence", callerEvidence?.toJson() ?: JSONObject.NULL)
    .putNullable("selfSeat", selfSeat)
    .putNullable("selfName", selfName)
    .putNullable("seatCount", seatCount)
    .putNullable("hostDeadCount", hostDeadCount)
    .put("hostDeadEvidence", hostDeadEvidence?.toJson() ?: JSONObject.NULL)
    .put("deadSeats", JSONArray().also { a -> deadSeats.forEach { a.put(it.toJson()) } })
    .put("deadCoverage", deadCoverage.name)
    .put("foundBodySeats", JSONArray().also { a -> foundBodySeats.forEach { a.put(it.toJson()) } })
    .put("foundBodyCoverage", foundBodyCoverage.name)
    .put("managedSeats", JSONArray().also { a -> managedSeats.forEach { a.put(it.toJson()) } })
    .put("managedCoverage", managedCoverage.name)
    .put("noDeadEvidence", noDeadEvidence?.toJson() ?: JSONObject.NULL)
    .put("titleEvidence", titleEvidence?.toJson() ?: JSONObject.NULL)

private fun Turn.toJson() = JSONObject()
    .put("seat", seat)
    .put("startMs", startMs)
    .putNullable("endMs", endMs)
    .put("source", source.name)
    .put("confidence", confidence)
    .putNullable("managed", managed)
    .put("assigned", assigned)
    .putNullable("speaking", speaking)
    .put("evidence", evidence?.toJson() ?: JSONObject.NULL)

private fun VoteObservation.toJson() = JSONObject()
    .putNullable("abstainCount", abstainCount)
    .put("seatVotes", JSONObject().also { o -> seatVotes.toSortedMap().forEach { (seat, count) -> o.put(seat.toString(), count) } })
    .put("rawTexts", JSONArray(rawTexts))
    .put("coverage", coverage.name)
    .put("evidence", JSONArray().also { a -> evidence.forEach { a.put(it.toJson()) } })

private fun MeetingOutcome.toJson() = JSONObject()
    .put("kind", kind.name)
    .put("eliminatedSeats", JSONArray(eliminatedSeats))
    .putNullable("eliminatedName", eliminatedName)
    .putNullable("noEliminationReason", noEliminationReason?.name)
    .putNullable("rawText", rawText)
    .put("evidence", evidence?.toJson() ?: JSONObject.NULL)
    .putNullable("confidence", confidence)

private fun AnnotationChange.toJson() = JSONObject()
    .put("targetSeat", targetSeat)
    .putNullable("beforeLabel", beforeLabel)
    .putNullable("afterLabel", afterLabel)
    .putNullable("atMs", atMs)
    .putNullable("meetingIndex", meetingIndex)
    .put("evidence", evidence?.toJson() ?: JSONObject.NULL)
    .put("author", author)
    .put("annotationKind", "self-annotation")
    .put("identityFact", false)

private fun SessionCoverage.toJson() = JSONObject()
    .put("opening", opening.name)
    .put("rollCall", rollCall.name)
    .put("vote", vote.name)
    .put("outcome", outcome.name)
    .put("annotations", annotations.name)
    .put("currentDead", currentDead.name)

private fun JSONObject.putNullable(key: String, value: Any?): JSONObject {
    put(key, value ?: JSONObject.NULL)
    return this
}

// ---- JSON decode ----

private fun JSONObject.nullableString(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key)

private fun JSONObject.nullableInt(key: String): Int? =
    if (!has(key) || isNull(key)) null else optInt(key)

private fun JSONObject.nullableLong(key: String): Long? =
    if (!has(key) || isNull(key)) null else optLong(key)

private fun JSONObject.nullableFloat(key: String): Float? =
    if (!has(key) || isNull(key)) null else optDouble(key).toFloat()

private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
    enumValues<T>().firstOrNull { it.name == name }

private fun JSONArray.objects(): List<JSONObject> =
    (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONArray.strings(): List<String> =
    (0 until length()).mapNotNull { if (isNull(it)) null else optString(it) }

private fun JSONArray.ints(): List<Int> =
    (0 until length()).mapNotNull { if (isNull(it)) null else optInt(it) }

private fun JSONObject.boxOrNull(key: String): Box? = optJSONObject(key)?.let { o ->
    Box(o.optInt("left"), o.optInt("top"), o.optInt("right"), o.optInt("bottom"))
}

private fun JSONObject.evidenceOrNull(key: String): Evidence? = optJSONObject(key)?.let { evidenceFromJson(it) }

private fun evidenceFromJson(obj: JSONObject) = Evidence(
    kind = obj.optString("kind"),
    frameSeq = obj.nullableLong("frameSeq"),
    atMs = obj.nullableLong("atMs"),
    text = obj.nullableString("text"),
    box = obj.boxOrNull("box"),
    confidence = obj.nullableFloat("confidence"),
)

private fun triggerEvidenceFromJson(obj: JSONObject) = TriggerEvidence(
    kind = enumOrNull<TriggerType>(obj.optString("kind")) ?: TriggerType.UNKNOWN,
    frameSeq = obj.nullableLong("frameSeq"),
    atMs = obj.nullableLong("atMs"),
    text = obj.nullableString("text"),
    box = obj.boxOrNull("box"),
)

private fun seatCandidateFromJson(obj: JSONObject) = SeatCandidate(
    seat = obj.optInt("seat"),
    confidence = obj.optDouble("confidence", 0.0).toFloat(),
    evidence = obj.evidenceOrNull("evidence"),
)

private fun openingFromJson(obj: JSONObject) = OpeningObservation(
    callerSeat = obj.nullableInt("callerSeat"),
    callerName = obj.nullableString("callerName"),
    callerSeatConfidence = obj.nullableFloat("callerSeatConfidence"),
    callerNameConfidence = obj.nullableFloat("callerNameConfidence"),
    callerEvidence = obj.evidenceOrNull("callerEvidence"),
    selfSeat = obj.nullableInt("selfSeat"),
    selfName = obj.nullableString("selfName"),
    seatCount = obj.nullableInt("seatCount"),
    hostDeadCount = obj.nullableInt("hostDeadCount"),
    hostDeadEvidence = obj.evidenceOrNull("hostDeadEvidence"),
    deadSeats = obj.optJSONArray("deadSeats")?.objects()?.map { seatCandidateFromJson(it) }.orEmpty(),
    deadCoverage = enumOrNull<Coverage>(obj.optString("deadCoverage")) ?: Coverage.UNKNOWN,
    foundBodySeats = obj.optJSONArray("foundBodySeats")?.objects()?.map { seatCandidateFromJson(it) }.orEmpty(),
    foundBodyCoverage = enumOrNull<Coverage>(obj.optString("foundBodyCoverage")) ?: Coverage.UNKNOWN,
    managedSeats = obj.optJSONArray("managedSeats")?.objects()?.map { seatCandidateFromJson(it) }.orEmpty(),
    managedCoverage = enumOrNull<Coverage>(obj.optString("managedCoverage")) ?: Coverage.UNKNOWN,
    noDeadEvidence = obj.evidenceOrNull("noDeadEvidence"),
    titleEvidence = obj.evidenceOrNull("titleEvidence"),
)

private fun turnFromJson(obj: JSONObject) = Turn(
    seat = obj.optInt("seat"),
    startMs = obj.optLong("startMs"),
    endMs = obj.nullableLong("endMs"),
    source = enumOrNull<TurnSource>(obj.optString("source")) ?: TurnSource.OCR_PROMPT,
    confidence = obj.optDouble("confidence", 0.0).toFloat(),
    managed = if (!obj.has("managed") || obj.isNull("managed")) null else obj.optBoolean("managed"),
    assigned = obj.optBoolean("assigned", true),
    speaking = if (!obj.has("speaking") || obj.isNull("speaking")) null else obj.optBoolean("speaking"),
    evidence = obj.evidenceOrNull("evidence"),
)

private fun voteFromJson(obj: JSONObject) = VoteObservation(
    abstainCount = obj.nullableInt("abstainCount"),
    seatVotes = linkedMapOf<Int, Int>().also { map ->
        obj.optJSONObject("seatVotes")?.let { o ->
            o.keys().forEach { key -> key.toIntOrNull()?.let { map[it] = o.optInt(key) } }
        }
    },
    rawTexts = obj.optJSONArray("rawTexts")?.strings().orEmpty(),
    coverage = enumOrNull<Coverage>(obj.optString("coverage")) ?: Coverage.UNKNOWN,
    evidence = obj.optJSONArray("evidence")?.objects()?.map { evidenceFromJson(it) }.orEmpty(),
)

private fun outcomeFromJson(obj: JSONObject) = MeetingOutcome(
    kind = enumOrNull<ResultKind>(obj.optString("kind")) ?: ResultKind.NO_ELIMINATION,
    eliminatedSeats = obj.optJSONArray("eliminatedSeats")?.ints().orEmpty(),
    eliminatedName = obj.nullableString("eliminatedName"),
    noEliminationReason = obj.nullableString("noEliminationReason")?.let { enumOrNull<NoEliminationReason>(it) },
    rawText = obj.nullableString("rawText"),
    evidence = obj.evidenceOrNull("evidence"),
    confidence = obj.nullableFloat("confidence"),
)

private fun annotationFromJson(obj: JSONObject) = AnnotationChange(
    targetSeat = obj.optInt("targetSeat"),
    beforeLabel = obj.nullableString("beforeLabel"),
    afterLabel = obj.nullableString("afterLabel"),
    atMs = obj.nullableLong("atMs"),
    meetingIndex = obj.nullableInt("meetingIndex"),
    evidence = obj.evidenceOrNull("evidence"),
    author = obj.optString("author", ANNOTATION_AUTHOR_SELF),
)

private fun coverageFromJson(obj: JSONObject) = SessionCoverage(
    opening = enumOrNull<Coverage>(obj.optString("opening")) ?: Coverage.UNKNOWN,
    rollCall = enumOrNull<Coverage>(obj.optString("rollCall")) ?: Coverage.UNKNOWN,
    vote = enumOrNull<Coverage>(obj.optString("vote")) ?: Coverage.UNKNOWN,
    outcome = enumOrNull<Coverage>(obj.optString("outcome")) ?: Coverage.UNKNOWN,
    annotations = enumOrNull<Coverage>(obj.optString("annotations")) ?: Coverage.UNKNOWN,
    currentDead = enumOrNull<Coverage>(obj.optString("currentDead")) ?: Coverage.UNKNOWN,
)
