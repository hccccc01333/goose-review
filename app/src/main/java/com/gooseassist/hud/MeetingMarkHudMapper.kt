package com.gooseassist.hud

import com.gooseassist.perception.FastBadge
import com.gooseassist.perception.MeetingMark

object MeetingMarkHudMapper {
    const val LIFETIME_MS = 450L
    fun elements(marks: Map<Int, MeetingMark>, badges: List<FastBadge>, sourceAt: Long, now: Long,
                 self: Int?, allowed: Boolean): List<HudElement.MeetingRoleTag> {
        if (!allowed || self == null || now - sourceAt !in 0 until LIFETIME_MS) return emptyList()
        return badges.groupBy { it.number }.values.mapNotNull { rows ->
            val badge = rows.singleOrNull()?.takeIf { it.number != self && it.confidence >= .95f &&
                it.x in 0f..1f && it.y in 0f..1f && it.width in .005f..15f/100 } ?: return@mapNotNull null
            val mark = marks[badge.number] ?: return@mapNotNull null
            HudElement.MeetingRoleTag(badge.number, mark.label, badge.x, badge.y, badge.width, sourceAt + LIFETIME_MS)
        }
    }
}
