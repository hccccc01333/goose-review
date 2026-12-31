package com.gooseassist.assist

import com.gooseassist.roleintel.IntelKind
import com.gooseassist.util.TimeFmt

/** Count only adjacent confirmed frames. Never interpolate the one-second archive. */
internal class FrameVisibility {
    private var round = 0
    private var time = -1L
    private var previous = emptySet<Int>()
    private val elapsed = mutableMapOf<Int,MutableMap<Int,Long>>()
    fun frame(r:Int, at:Long, seats:Set<Int>) {
        if (r < round || r == round && at <= time) return
        if (r != round) {
            elapsed.clear()
            previous = emptySet()
            round = r
        }
        val dt = at - time
        if (dt in 1..300 && seats.size >= 2) {
            val common = seats.intersect(previous)
            for (n in common) for (other in common) if (n < other) {
                val totals = elapsed.getOrPut(n) { mutableMapOf() }
                totals[other] = (totals[other] ?: 0L) + dt
            }
        }
        previous = seats.toSet()
        time = at
    }
    fun totals(n:Int) = elapsed[n]?.toMap().orEmpty()
}

data class LastLook(val seen:SeenPlayer, val others:List<Int>, val deathBy:Long?, val earlier:SeenPlayer?=null) {
    val title get() = "${seen.number}号 · 最后目击  ${TimeFmt.mmss(seen.offsetMs)}"
    val detail get() = listOfNotNull(seen.area.takeUnless { it.contains("未确认") || it.isBlank() },
        others.takeIf { it.isNotEmpty() }?.joinToString("、",prefix="同时看到 ") { "${it}号" },
        deathBy?.let { "${TimeFmt.mmss(it)} 已确认死亡" }).joinToString("  ·  ")
    fun picture():RoundEvent? {
        val s = seen.spatial ?: return null
        val image = s.image ?: return null
        if (image.round != seen.round || image.offsetMs != seen.offsetMs) return null
        val note = EncounterNote.format(EncounterEventKind.MET,listOf("${seen.number}号"),seen.area)
        return RoundEvent(seen.eventId ?: -seen.number.toLong(),EventType.OBSERVE,seen.round,seen.offsetMs,0,SpatialEvidence.attach(note,s))
    }
}

data class RoundRecap(val looks:List<LastLook>, val pairs:List<String>) {
    val highlights get() = looks.filter { it.deathBy != null }.ifEmpty { looks.take(3) }
    companion object {
        fun own(round:Int, events:List<RoundEvent>, sightings:List<SeatSighting>, points:List<RoutePoint>,
                scale:ProjectionScale?, self:Int?):RoundRecap {
            val life = SelfLifeResolver.resolveRoundEvents(events,self)
            return build(round,SelfLifePolicy.ownObservations(events,life),
                SelfLifePolicy.ownSightings(sightings,life).filter { it.number != self },SelfLifePolicy.ownRoute(points,life),scale)
        }
        fun build(round:Int, events:List<RoundEvent>, sightings:List<SeatSighting>, points:List<RoutePoint> = emptyList(),
                  scale:ProjectionScale? = null, at:Long = Long.MAX_VALUE):RoundRecap {
            val rows = events.filter { it.roundIndex == round && it.offsetMs <= at }
            val limit = rows.filter { it.type == EventType.MEETING_START }.minOfOrNull { it.offsetMs } ?: at
            val frames = sightings.filter { it.round == round && it.offsetMs <= limit }
            val last = frames.groupBy { it.number }.mapValues { (_,v) -> v.maxBy { it.offsetMs } }
            val deaths = mutableMapOf<Int,Long>()
            for (row in PreparedRecords.build(rows)) {
                val n = when {
                    row.category == "kill" -> row.players.singleOrNull()
                    row.intel?.kind == IntelKind.BODY_CHECK -> row.intel.target
                    else -> null
                } ?: continue
                // Meeting results may use the meeting clock, not the movement clock.
                val time = if (row.category == "kill") row.event.offsetMs else limit.takeIf { it != Long.MAX_VALUE && rows.any { e -> e.type == EventType.MEETING_START } } ?: continue
                deaths[n] = minOf(deaths[n] ?: time,time)
            }
            val looks = ReviewInsights.lastSeen(rows,last.values.toList(),points,scale,round,limit).map { seen ->
                val same = last[seen.number]?.takeIf { it.offsetMs == seen.offsetMs && it.offsetMs > 0 }?.sameFrame.orEmpty()
                val earlier=frames.asSequence().filter { it.number==seen.number && it.offsetMs<seen.offsetMs &&
                    it.spatial.image?.round==round && it.spatial.image.offsetMs==it.offsetMs }
                    .maxByOrNull { it.offsetMs }?.let { SeenPlayer(it.number,round,it.offsetMs,"区域未确认",it.spatial,null) }
                LastLook(seen,same.filter { it != seen.number && it in 1..15 }.distinct().sorted(),deaths[seen.number]?.takeIf { it >= seen.offsetMs },earlier)
            }.sortedWith(compareByDescending<LastLook> { it.deathBy != null }.thenByDescending { it.seen.offsetMs })
            val pairs = last.values.flatMap { s -> s.togetherMs.filter { (n,t) -> n > s.number && t >= 1000 }.map { (n,t) ->
                t to "${s.number}号、${n}号  同屏约 ${t/1000} 秒"
            } }.sortedByDescending { it.first }.map { it.second }
            return RoundRecap(looks,pairs)
        }
    }
}

fun TaskCountEstimate.increaseFrom(previous:TaskCountEstimate?):String? {
    if (previous == null || minimum < previous.maximum) return null
    val low = minimum - previous.maximum
    val high = maximum - previous.minimum
    if (low == 0 && (estimated || previous.estimated)) return null
    return "比上轮新增" + (if (estimated || previous.estimated) "约" else "") +
        (if (low == high) "$low" else "$low–$high") + " 个任务"
}
