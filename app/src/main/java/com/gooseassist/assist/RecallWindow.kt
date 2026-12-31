package com.gooseassist.assist

import kotlin.math.abs

/** Camera time, never processing time. A window belongs to one round and one uninterrupted POV. */
data class RecallFrame(
    val at: Long, val sequence: Long, val jpeg: ByteArray,
    val seats: Set<Int>, val marks: Set<Int> = emptySet(), val seconds: Int? = null,
    // Read only when serializing the exact retained frame. Never input to tracking.
    val photoCandidates:Set<Int> = emptySet()
) {
    val photoSeats:Set<Int> get()=if(photoCandidates.isEmpty())seats else seats+photoCandidates
}

enum class RecallKind(val label: String) {
    MARK("调查标记"), COOLDOWN("调查冷却"), SKILL("技能画面"), CROWD("多人同屏"),
    SIGHTING("号码目击"), MANUAL("手动回溯"), MEETING("会前回顾"), BODY("现场回顾")
}

data class RecallPick(
    val kind: RecallKind, val primary: RecallFrame, val frames: List<RecallFrame>,
    val nearby: Set<Int>, val target: Int? = null, val seconds: Int? = null,
    val confirmedSeats: Set<Int> = emptySet(), val specialView:Boolean = false
)

class RecallWindow(val anchor: Long, private val byteLimit: Int = 8*1024*1024) {
    private val samples = ArrayDeque<RecallFrame>()
    private var bytes = 0
    private var lastSeq = -1L
    private val lastSeen = mutableMapOf<Int,Long>()
    private val lastMark = mutableMapOf<Int,Long>()
    private val lastVisibleMark = mutableMapOf<Int,Long>()
    private val markExpires = mutableMapOf<Int,Long>()
    private val pairPhotos=mutableMapOf<Set<Int>,Long>()
    private var crowd = emptySet<Int>()
    private var crowdAt = -1L
    private val photographedAt = mutableMapOf<Int, Long>()
    private var cooldownUntil = anchor+8000
    private var lastCrowdFrame = -1L
    private var previousSeconds: Pair<Long,Int>? = null
    private var lastSkill = -1L

    fun append(frame: RecallFrame, self: Int?): List<RecallPick> {
        val now = frame.at
        if (now < anchor || frame.sequence <= lastSeq || now <= (samples.lastOrNull()?.at ?: -1) ||
            frame.jpeg.isEmpty() || frame.jpeg.size > byteLimit) return emptyList()
        lastSeq = frame.sequence
        samples.addLast(frame)
        bytes += frame.jpeg.size
        while (samples.size > 90 || now-samples.first().at > 15000 || bytes > byteLimit)
            bytes -= samples.removeFirst().jpeg.size

        val picks = mutableListOf<RecallPick>()
        val previous = samples.dropLast(1).takeLastWhile { now-it.at <= 3000 }
        val peers = frame.seats.filterTo(sortedSetOf()) { it != self }
        val stable = peers.filterTo(sortedSetOf()) { n ->
            previous.any { now-it.at in 80..1500 && n in it.seats }
        }
        // Missing a single intermediate frame must not erase an observed mark.
        val mark = frame.marks.singleOrNull()?.takeIf { n ->
            n in peers && previous.any { now-it.at >= 80 && it.marks.singleOrNull() == n && n in it.seats }
        }
        val cd = frame.seconds
        val before = previousSeconds
        val confirmed = cd != null && before != null && now-before.first in 100..3000 &&
            before.second >= cd && abs((before.second-cd)*1000L-(now-before.first)) <= 1050
        if (cd != null) previousSeconds = now to cd
        // A lingering icon is one investigation even if the cooldown has already ended.
        frame.marks.forEach { seat ->
            val last = lastVisibleMark.put(seat,now)
            if(last!=null && now-last>3000 && now >= (markExpires[seat] ?: 0)) lastMark.remove(seat)
        }
        if (mark != null && mark !in lastMark) {
            val prior = previous.first { it.marks.singleOrNull()==mark && mark in it.seats }
            val lead = samples.lastOrNull { prior.at-it.at in 600..3000 && mark !in it.marks }
            picks += pick(RecallKind.MARK, frame, listOfNotNull(lead,prior,frame), mark, cd)
            lastMark[mark] = now
            cooldownUntil = now+maxOf(20000L,(cd ?: 0)*1000L)
            markExpires[mark]=cooldownUntil
        } else if (confirmed && cd!! >= 10 && now>=cooldownUntil && frame.marks.isEmpty()) {
            picks += pick(RecallKind.COOLDOWN, frame, context(now,3000), seconds=cd)
            cooldownUntil = now+cd*1000L
        }
        // Only same-frame seats count towards crowd size; nearby seats are displayed separately.
        // If a group disperses before the next sample, retain its actual photograph.
        // pick() separately marks which seats have repeated evidence.
        val dispersed=previous.lastOrNull()?.takeIf { old ->
            val size=old.seats.count { it!=self }
            now-old.at<=650 && size>=3 && size>peers.size
        }
        // A single photograph with two *other* players is a group only
        // when both were read again. Never join separate solo encounters.
        val pair=self!=null && peers.size==2 && stable.size==2 &&
            previous.any { now-it.at in 80..1500 && it.seats.containsAll(peers) }
        val best=dispersed ?: frame.takeIf { peers.size>=3 && stable.isNotEmpty() }
        if(dispersed==null && pair && now-(pairPhotos[peers] ?: -12000L)>=12000L) {
            // Independent cadence: a pair must not suppress a larger group
            // arriving a few milliseconds later. Only store the shared frame.
            picks+=pick(RecallKind.CROWD,frame,listOf(frame))
            pairPhotos[peers]=now
        } else if (best!=null) {
            val group=best.seats.filterTo(sortedSetOf()) { it!=self }
            if (crowdAt < 0 || now-crowdAt >= 8000 ||
                now-crowdAt >= 180 && group.size > crowd.size ||
                now-crowdAt >= 700 && (group-crowd).size >= 2 ||
                now-crowdAt >= 350 && group.any { seat ->
                    seat !in crowd && now-(photographedAt[seat] ?: -8000L) >= 8000 &&
                        samples.any { abs(it.at-best.at) in 80..1500 && seat in it.seats }
                }) {
                if (best.sequence!=lastCrowdFrame) {
                    picks += pick(RecallKind.CROWD,best,context(now,2500)+best)
                    lastCrowdFrame=best.sequence
                    group.forEach { photographedAt[it] = now }
                }
                crowd = group
                crowdAt = now
            }
        } else if (stable.any { now-(lastSeen[it] ?: -15000L) >= 12000 }) {
            picks += pick(RecallKind.SIGHTING,frame,listOf(frame))
        }
        stable.forEach { lastSeen[it] = now }
        return picks
    }

    // Evidence can corroborate a plate on the original frame, never add an absent player.
    fun completeGroup(pick:RecallPick, through:Long):RecallPick {
        val primary=pick.primary
        val eligible=samples.filter { it.at<=through && it.at-primary.at in 80..500 }
        val missing=primary.seats.toMutableSet().apply { removeAll(pick.confirmedSeats) }
        val proof=mutableListOf<RecallFrame>()
        for (frame in eligible.sortedByDescending { it.seats.intersect(missing).size }) {
            if (missing.removeAll(frame.seats)) proof+=frame
            if (proof.size==2 || missing.isEmpty()) break
        }
        val frames=(pick.frames+proof).distinctBy { it.sequence }.sortedBy { it.at }
        val others=frames.flatMap { it.seats }.toSet()-primary.seats
        return pick.copy(frames=frames,nearby=others,confirmedSeats=primary.seats-missing)
    }

    fun withAfter(pick:RecallPick, through:Long):RecallPick {
        val after=samples.filter { it.at>pick.primary.at && it.at<=through && it.at-pick.primary.at<=5000 }
        if (after.isEmpty()) return if(pick.kind==RecallKind.MARK)pick.copy(seconds=null) else pick
        val frames=(pick.frames + listOfNotNull(after.getOrNull(after.size/2),after.last()))
            .distinctBy { it.sequence }.sortedBy { it.at }
        val verifiedSeconds=pick.seconds?.takeIf { initial ->
            pick.kind==RecallKind.COOLDOWN || after.any { f -> f.seconds?.let { s ->
                s<=initial && abs((initial-s)*1000L-(f.at-pick.primary.at))<=1050
            }==true }
        }
        return pick.copy(frames=frames,seconds=verifiedSeconds,
            nearby=frames.flatMap { it.seats }.toSet()-pick.primary.seats)
    }

    fun recent(kind: RecallKind, at: Long): RecallPick? {
        val span = when (kind) {
            RecallKind.MANUAL, RecallKind.MEETING -> 15000L
            RecallKind.BODY -> 10000L
            else -> 3000L
        }
        val frames = context(at,span)
        val primary = frames.lastOrNull() ?: return null
        if (kind == RecallKind.SKILL) {
            if (at-lastSkill < 3000 && lastSkill >= 0) return null
            lastSkill=at
        }
        return pick(kind,primary,frames)
    }

    private fun context(at: Long, span: Long): List<RecallFrame> {
        val candidates = samples.filter { at-it.at in 0..span }
        if (candidates.size<=5) return candidates
        val buckets = candidates.groupBy { (at-it.at)*5/(span+1) }
        return buckets.values.map { group ->
            if (group.last()===candidates.last()) group.last()
            else group.maxBy { it.seats.size + 5*it.marks.size }
        }
    }

    private fun pick(kind: RecallKind, primary: RecallFrame, frames: List<RecallFrame>,
                     target: Int?=null, seconds: Int?=null): RecallPick {
        val ordered = frames.distinctBy { it.sequence }.sortedBy { it.at }
        val supported = primary.seats.filterTo(sortedSetOf()) { n ->
            samples.any { f -> abs(f.at-primary.at) in 80..1500 && n in f.seats }
        }
        val nearby = ordered.flatMap { it.seats }.toSet()-primary.seats
        return RecallPick(kind,primary,ordered,nearby,target,seconds,supported)
    }
}
