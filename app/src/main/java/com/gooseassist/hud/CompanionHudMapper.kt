package com.gooseassist.hud

import com.gooseassist.assist.ShipRooms
import com.gooseassist.game.goose.CompanionPresentation
import com.gooseassist.game.goose.GooseCompanion
import com.gooseassist.roleintel.ScanMarkerStyle
import com.gooseassist.roleintel.ScanSample

/** Use the screenshot's independent reference fit, never the observer's position or guessed map bounds. */
object CompanionHudMapper {
    fun elements(state: CompanionPresentation): List<HudElement> = buildList {
        if (state.cues.isNotEmpty()) add(HudElement.CompanionHints(state.cues.take(2).map { it.text }, state.cues.any { it.action == "map" }))
        state.scan?.let { scan ->
            fun points(sample: ScanSample) = sample.snapshot.points.mapNotNull { point ->
                sample.snapshot.mapFit.project(point.x, point.y)?.let { HudMapPoint(it.first, it.second, point.number) }
            }
            val current = points(scan.current)
            val previous = scan.previous?.let(::points).orEmpty()
            val compatible = scan.previous?.snapshot?.mapFit?.let {
                it.width == scan.current.snapshot.mapFit.width && it.height == scan.current.snapshot.mapFit.height
            } == true
            val numbered = compatible && scan.current.snapshot.markerStyle == ScanMarkerStyle.NUMBER_PIN &&
                scan.previous?.snapshot?.markerStyle == ScanMarkerStyle.NUMBER_PIN
            val links = if (!numbered) emptyList() else previous.mapNotNull { before ->
                current.singleOrNull { it.number == before.number }?.let { HudMapLink(before, it) }
            }
            fun counts(points: List<HudMapPoint>) = points.mapNotNull { ShipRooms.area(it.x, it.y) }.groupingBy { it }.eachCount()
            val a = counts(previous); val b = counts(current)
            val changes = if (!compatible) emptyList() else (a.keys + b.keys).sorted().filter { a[it] != b[it] }
                .take(2).map { "$it ${a[it] ?: 0}→${b[it] ?: 0}" }
            add(HudElement.ScanPreview(GooseCompanion.scanCaption(scan), current, if (compatible) previous else emptyList(), links,
                changes.joinToString(" · ").ifBlank { if (compatible) "未读到区域数量变化" else "等待下一段稳定画面" }))
        }
    }
}
