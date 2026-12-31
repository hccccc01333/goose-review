package com.gooseassist.assist

import com.gooseassist.detect.Phase
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.util.roundElapsedAt
import kotlinx.coroutines.flow.first
import org.json.JSONObject

enum class SelfLifeState { UNKNOWN, ALIVE, DEAD }

/**
 * Manual or public-result life status. A dead status is a boundary:
 * live Agent queries must not use observations recorded after it.
 */
data class SelfLifeStatus(
    val state: SelfLifeState = SelfLifeState.UNKNOWN,
    val selfNumber: Int? = null,
    val sinceRound: Int? = null,
    val sinceOffsetMs: Long? = null,
    val sinceWallClock: Long? = null,
    val sinceId: String? = null,
    val source: String? = null,
) {
    val isDead: Boolean get() = state == SelfLifeState.DEAD

    fun isAfter(event: GameEvent): Boolean = isAfter(event.round, event.offsetMs, event.wallClock, event.id)

    fun isAfter(round: Int, offsetMs: Long, wallClock: Long, id: String): Boolean {
        if (!isDead || sinceRound == null || sinceOffsetMs == null) return false
        if (round != sinceRound) return round > sinceRound
        // Meeting speech can have offset=0 after the action clock freezes. Use real source time when known.
        if (wallClock > 0 && (sinceWallClock ?: 0) > 0 && wallClock != sinceWallClock)
            return wallClock > sinceWallClock!!
        if (offsetMs != sinceOffsetMs) return offsetMs > sinceOffsetMs
        if (wallClock != sinceWallClock) return wallClock > (sinceWallClock ?: Long.MIN_VALUE)
        return sinceId?.let { id > it } ?: false
    }

    /** Geometry has no event ID. Equal source instants remain on the visible side of the boundary. */
    fun isAfter(round: Int, offsetMs: Long, wallClock: Long): Boolean =
        isAfter(round, offsetMs, wallClock, sinceId.orEmpty())

    /** Legacy geometry without a source wall clock falls back to round and in-round offset. */
    fun isAfter(round: Int, offsetMs: Long): Boolean {
        return isAfter(round, offsetMs, 0)
    }

    fun label(): String = when (state) {
        SelfLifeState.DEAD -> "已出局" + (sinceRound?.let { " · 第${it}轮" } ?: "")
        SelfLifeState.ALIVE -> "存活（手动确认）"
        SelfLifeState.UNKNOWN -> "未确认"
    }
}

/** Explicit player status appended to the same journal as observations and meeting results. */
data class SelfLifeRecord(
    val state: SelfLifeState,
    val note: String = "",
    val source: String = SOURCE,
) {
    init {
        require(state == SelfLifeState.ALIVE || state == SelfLifeState.DEAD)
        require(note.length <= 1000)
        require(source == SOURCE)
    }

    fun summary(): String = (if (state == SelfLifeState.DEAD) "我已出局" else "我仍存活") +
        note.trim().takeIf { it.isNotEmpty() }?.let { " · ${it.replace('\n', ' ').take(160)}" }.orEmpty()

    fun noteText(): String = "【出局状态】${summary()}$PREFIX${json()}"

    fun json(): JSONObject = JSONObject().put("v", 1).put("state", state.name)
        .put("note", note).put("source", source)

    companion object {
        const val SOURCE = "PLAYER_RECORDED"
        private const val PREFIX = "\n@life:"

        fun read(note: String): SelfLifeRecord? = runCatching {
            if (!note.contains(PREFIX)) return null
            val json = JSONObject(note.substringAfter(PREFIX).substringBefore('\n'))
            if (json.optInt("v") != 1 || json.optString("source") != SOURCE) return null
            val state = SelfLifeState.entries.firstOrNull { it.name == json.getString("state") } ?: return null
            SelfLifeRecord(state, json.optString("note"))
        }.getOrNull()
    }
}

object SelfLifeResolver {
    private data class Moment(val round: Int, val offsetMs: Long, val wallClock: Long, val id: String, val note: String)

    fun resolveGameEvents(events: List<GameEvent>, selfNumber: Int?): SelfLifeStatus =
        resolveMoments(events.map { Moment(it.round, it.offsetMs, it.wallClock, it.id, it.note) }, selfNumber)

    /** Lightweight overload for UI lists that have not been adapted to GameEvent yet. */
    fun resolveRoundEvents(events: List<RoundEvent>, selfNumber: Int?): SelfLifeStatus =
        resolveMoments(events.map {
            Moment(it.roundIndex, it.offsetMs, it.wallClock, it.sourceEventId ?: it.id.toString(), it.note)
        }, selfNumber)

    private fun resolveMoments(moments: List<Moment>, selfNumber: Int?): SelfLifeStatus {
        var result = SelfLifeStatus(selfNumber = selfNumber)
        val ordered = moments.filter { it.round > 0 && it.offsetMs >= 0 }
            .sortedWith(compareBy<Moment> { it.round }.thenBy { it.wallClock.takeIf { time -> time > 0 } ?: it.offsetMs }
                .thenBy { it.offsetMs }.thenBy { it.id })
        // A later revision replaces the earlier public outcome for that round. Raw rows stay in the journal.
        val latestMeetings = ordered.filter { MeetingRecord.read(it.note) != null }.groupBy { it.round }
            .mapValues { it.value.last() }
        val publicDeathAnchors = if (selfNumber == null) emptyMap() else ordered
            .filter { MeetingRecord.read(it.note) != null }.groupBy { it.round }.mapValues { (_, history) ->
                val lastRetraction = history.indexOfLast { selfNumber !in MeetingRecord.read(it.note)!!.eliminated }
                history.drop(lastRetraction + 1).firstOrNull()
            }
        ordered.forEach { moment ->
            SelfLifeRecord.read(moment.note)?.let { record ->
                if (record.state != SelfLifeState.DEAD || !result.isDead)
                    result = SelfLifeStatus(record.state, selfNumber, moment.round, moment.offsetMs,
                        moment.wallClock, moment.id, record.source)
            }
            if (selfNumber != null && latestMeetings[moment.round] == moment) {
                MeetingRecord.read(moment.note)?.takeIf { selfNumber in it.eliminated }?.let {
                    val anchor = publicDeathAnchors[moment.round] ?: moment
                    if (!result.isDead) result = SelfLifeStatus(SelfLifeState.DEAD, selfNumber, anchor.round,
                        anchor.offsetMs, anchor.wallClock, anchor.id, "PUBLIC_MEETING")
                }
            }
        }
        return result
    }
}

object SelfLifePolicy {
    /** Retain meetings and delayed autopsy results, but never present spectator observations as own sightings. */
    fun ownObservations(events: List<RoundEvent>, status: SelfLifeStatus): List<RoundEvent> =
        if(status.isDead)events.filterNot {
            it.type in setOf(EventType.OBSERVE,EventType.BODY_FOUND) &&
                status.isAfter(it.roundIndex,it.offsetMs,it.wallClock,it.sourceEventId ?: it.id.toString())
        } else events

    /** Own-player geometry ends at death even if slower OCR confirmed it after newer samples. */
    fun ownRoute(points: List<RoutePoint>, status: SelfLifeStatus): List<RoutePoint> =
        if(status.isDead)points.filterNot {status.isAfter(it.round,it.offsetMs,it.wallClock)} else points

    fun ownSightings(sightings: List<SeatSighting>, status: SelfLifeStatus): List<SeatSighting> =
        if(status.isDead)sightings.filterNot {status.isAfter(it.round,it.offsetMs)} else sightings

    /** Live Agent tools see only up to the recorded death boundary; post-game review keeps all rows. */
    fun liveVisible(events: List<GameEvent>, status: SelfLifeStatus, source: String): List<GameEvent> =
        if (source == "live" && status.isDead) events.filterNot { status.isAfter(it) } else events
}

object SelfLifeJournal {
    suspend fun record(gameId: Long, round: Int, state: SelfLifeState, note: String = "") {
        require(gameId > 0 && round > 0)
        require(state == SelfLifeState.ALIVE || state == SelfLifeState.DEAD)
        val record = SelfLifeRecord(state, note)
        val wall = System.currentTimeMillis()
        val timer = AssistRuntime.timer.value
        val repo = ServiceLocator.gameRepository
        val live = repo.currentGameId.value == gameId
        check(!live || timer.phase == Phase.ROUND || timer.phase == Phase.MEETING) {
            "只能在对局行动或会议阶段记录出局状态"
        }
        check(!live || round == if (timer.phase == Phase.MEETING) timer.meetingCount else timer.meetingCount + 1) {
            "出局状态需记录在当前轮，请切换到当前轮后重试。"
        }
        val offset = if (live) {
            if (timer.phase == Phase.MEETING)
                checkNotNull(AssistRuntime.events.value.lastOrNull {
                    it.type == EventType.MEETING_START && it.roundIndex == round
                }) { "会议时间尚未同步，请稍后重试。" }.offsetMs
            else timer.roundElapsedAt(android.os.SystemClock.elapsedRealtime())
        } else {
            val rows = repo.eventsOf(gameId).first().filter { it.roundIndex == round }
            check(rows.isNotEmpty()) { "该轮尚无可关联的对局记录" }
            rows.firstOrNull { it.type == EventType.MEETING_START.name }?.offsetMs
                ?: rows.maxOfOrNull { it.offsetMs } ?: 0L
        }
        val entry = RoundEvent(0, EventType.MANUAL_NOTE, round, offset, wall, record.noteText(), java.util.UUID.randomUUID().toString())
        commitPlayerRecord(entry,
            isCurrent = { !live || repo.currentGameId.value == gameId && timer.sameJournalScope(AssistRuntime.timer.value) },
            persist = { repo.addEvent(gameId, it.type.name, it.roundIndex, it.offsetMs, it.wallClock, it.note, it.sourceEventId) },
            publish = {
                val event = if (live && repo.currentGameId.value == gameId && timer.sameJournalScope(AssistRuntime.timer.value))
                    AssistRuntime.logEvent(it.type, it.roundIndex, it.offsetMs, it.wallClock, it.note, it.sourceEventId)
                else it
                ServiceLocator.eventBus.publish(GooseAdapter.toGameEvent(event, gameId))
            },
            mayPublish = { ServiceLocator.worldState.state.value.gameId == gameId },
        )
    }
}
