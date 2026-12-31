package com.gooseassist.hud

import com.gooseassist.perception.FastBadge
import com.gooseassist.perception.MeetingMark
import kotlin.math.hypot

/** Display continuity only. Never creates sightings, confirms seats, or extends source freshness. */
class MeetingMarkHudTracker {
    private data class Seen(val badge: FastBadge, val at: Long)
    private val seen = mutableMapOf<Int, Seen>()
    private var sequence = Long.MIN_VALUE
    private var frameAt = Long.MIN_VALUE
    private var own: Int? = null

    fun reset() { seen.clear(); sequence = Long.MIN_VALUE; frameAt = Long.MIN_VALUE; own = null }

    fun observe(sourceSequence: Long, at: Long, badges: List<FastBadge>, now: Long, self: Int?) {
        if (self == null) { reset(); return }
        if (own != self) { reset(); own = self }
        if (sourceSequence <= sequence || at <= frameAt || now - at !in 0 until MeetingMarkHudMapper.LIFETIME_MS) return
        sequence = sourceSequence; frameAt = at
        val grouped = badges.groupBy { it.number }
        // Ambiguity is stronger than a missing frame: remove that seat immediately.
        grouped.filterValues { it.size != 1 }.keys.forEach { seen.remove(it) }
        seen.entries.removeAll { at - it.value.at > MISS_GRACE_MS }
        val valid = grouped.values.mapNotNull { it.singleOrNull() }.filter {
            it.number in 1..15 && it.number != self && it.confidence >= .95f &&
                it.x in 0f..1f && it.y in 0f..1f && it.width in .005f.. .15f
        }
        // A different observed seat occupying a lost badge's circle cancels the old display.
        val current = valid.map { it.number }.toSet()
        seen.entries.removeAll { (number, old) -> number !in current && valid.any {
            hypot((it.x-old.badge.x).toDouble(), (it.y-old.badge.y).toDouble()) < minOf(it.width,old.badge.width)*.75
        } }
        valid.forEach { seen[it.number] = Seen(it, at) }
    }

    fun elements(marks: Map<Int, MeetingMark>, now: Long, self: Int?, allowed: Boolean): List<HudElement.MeetingRoleTag> {
        if (!allowed || self == null || self != own) { reset(); return emptyList() }
        return seen.values.flatMap { MeetingMarkHudMapper.elements(marks, listOf(it.badge), it.at, now, self, true) }
    }

    companion object { const val MISS_GRACE_MS = 180L }
}
