package com.gooseassist.assist

import com.gooseassist.roleintel.*

/** Player-facing results. Sampling diagnostics and player-entered claims stay in their original journals. */
data class PreparedRecord(
    val event: RoundEvent,
    val category: String,
    val title: String,
    val detail: String = "",
    val players: Set<Int> = emptySet(),
    val intel: RoleIntel? = null,
)

object PreparedRecords {
    fun build(events: List<RoundEvent>): List<PreparedRecord> {
        val ordered = events.sortedWith(compareBy<RoundEvent> { it.roundIndex }.thenBy { it.offsetMs }.thenBy { it.wallClock })
        val rows = ordered.mapNotNull { e ->
            EncounterNote.parse(e.note)?.let { encounter ->
                val mode = SpatialEvidence.read(e.note)?.perceptionMode
                val verb = when {
                    mode != null && mode != "NORMAL" -> "特殊视野看到"
                    encounter.kind == EncounterEventKind.LEFT -> "离开视野"
                    else -> "遇到"
                }
                return@mapNotNull PreparedRecord(e, "encounter", "$verb ${encounter.players.joinToString("、")}",
                    encounter.area, encounter.players.mapNotNull(::number).toSet())
            }
            CombatNote.parse(e.note)?.let { c ->
                return@mapNotNull PreparedRecord(e, if (c.kind == "出刀") "kill" else "body",
                    "${c.kind} · ${c.subject}", c.area, setOfNotNull(number(c.subject)))
            }
            val i = RoleIntel.read(e.note) ?: return@mapNotNull null
            // A vision result may have actual geometry; prose inferred by a model is not a game result.
            if (i.origin != IntelOrigin.SCREEN && !(i.origin == IntelOrigin.VISION_MODEL &&
                    (i.engineer?.range != null || i.localScan != null))) return@mapNotNull null
            val target = i.target?.let { "${it}号" } ?: "号码未知"
            val title = when {
                i.engineer?.range != null -> "紧急任务 · 红圈范围"
                i.localScan != null -> "探测结果 · ${i.localScan.points.size}个清晰标记"
                i.roleId == "tracker" && i.effect?.key == "mark" && i.effect.status == EffectStatus.APPLIED -> "开始跟踪 $target"
                i.kind == IntelKind.BODY_CHECK -> "$target · ${i.result.substringBefore('；')}"
                i.kind == IntelKind.CHECK -> "已查验 $target" + when {
                    i.result in setOf("红刀", "白刀") -> " · ${i.result}"
                    i.result.startsWith("可见查验标记：白色鹅头像") -> " · 白色鹅头像"
                    else -> ""
                }
                i.roleId == "detective" && i.effect?.key == "investigate" -> "已查验 $target"
                i.roleId == "medium" && i.kind == IntelKind.COUNT && i.dead != null -> "通灵结果 · ${i.dead}人已死亡"
                i.roleId == "medium" && i.kind == IntelKind.COUNT && i.metric?.key == "ghost_count" -> "通灵结果 · ${i.metric.value}个幽灵"
                i.kind == IntelKind.ACTION && i.effect?.key == "autopsy" -> "$target · 已验尸，等待身份显示"
                i.kind == IntelKind.ACTION && i.effect?.status == EffectStatus.APPLIED && i.roleId != "tracker" -> "${i.effect.label}${i.target?.let { " · ${it}号" }.orEmpty()}"
                else -> return@mapNotNull null
            }
            val detail = when {
                i.engineer?.range != null -> if (i.engineer.range.mapFit == null) "红圈已记录，地图位置未知" else "地图上的红圈是本次破坏范围"
                i.localScan != null -> if (i.localScan.overlaps.isEmpty()) "标记数量不代表全场人数" else "另有${i.localScan.overlaps.size}组重叠，人数未知"
                i.kind == IntelKind.CHECK -> i.area.orEmpty()
                else -> i.area.orEmpty()
            }
            PreparedRecord(e, "skills", title, detail, setOfNotNull(i.target), i)
        }
        // Only collapse repeated frames of the SAME captured window/episode. Distinct skill uses survive.
        val keep = rows.groupBy { row ->
            val i = row.intel
            when {
                i?.engineer?.range != null -> "engineer:${row.event.roundIndex}:${i.engineer.episodeId}"
                i?.localScan != null && i.scanCapture?.windowId != null -> "scan:${row.event.roundIndex}:${i.scanCapture.windowId}"
                else -> "event:${row.event.sourceEventId}:${row.event.id}:${row.event.wallClock}"
            }
        }.values.map { it.last() }
        return keep.filterNot { row ->
            row.intel?.effect?.key == "autopsy" && keep.any { result ->
                result.intel?.kind == IntelKind.BODY_CHECK && row.intel.target != null &&
                    result.intel.target == row.intel.target && result.event.roundIndex == row.event.roundIndex &&
                    result.event.offsetMs >= row.event.offsetMs
            }
        }.sortedWith(compareBy<PreparedRecord> { it.event.roundIndex }.thenBy { it.event.offsetMs }).map { row ->
            val intel = row.intel
            if (intel?.roleId != "medium" || intel.kind != IntelKind.COUNT) return@map row
            val previous = rows.lastOrNull { old -> old.event.roundIndex == row.event.roundIndex && old.event.offsetMs < row.event.offsetMs &&
                old.intel?.roleId == "medium" && old.intel.kind == IntelKind.COUNT &&
                (if (intel.dead != null) old.intel.dead != null else old.intel.metric?.key == "ghost_count") }
                ?: return@map row
            val before = previous.intel?.dead ?: previous.intel?.metric?.value ?: return@map row
            val now = intel.dead ?: intel.metric?.value ?: return@map row
            if (now < before) return@map row
            row.copy(detail = "较上次新增 ${now-before}${if (intel.dead != null) "人" else "个幽灵"} · " +
                "${com.gooseassist.util.TimeFmt.mmss(previous.event.offsetMs)}–${com.gooseassist.util.TimeFmt.mmss(row.event.offsetMs)}")
        }
    }

    private fun number(label: String) = Regex("^(1[0-5]|[1-9])号").find(label)?.groupValues?.get(1)?.toIntOrNull()
}
