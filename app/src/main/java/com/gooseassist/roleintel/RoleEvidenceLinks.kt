package com.gooseassist.roleintel

import com.gooseassist.assist.CombatNote
import com.gooseassist.assist.EncounterEventKind
import com.gooseassist.assist.EncounterNote
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.util.TimeFmt
import org.json.JSONArray
import org.json.JSONObject

data class DeathEvidenceWindow(val player: Int, val round: Int, val lastAlive: GameEvent?, val upper: GameEvent, val body: GameEvent?, val laterSightings: List<GameEvent> = emptyList()) {
    val evidenceIds get() = listOfNotNull(lastAlive?.id, upper.id, body?.id).distinct()
    fun json() = JSONObject().put("player", player).put("round", round).put("fromMs", lastAlive?.offsetMs)
        .put("toMs", upper.offsetMs).put("upperKind", if (CombatNote.parse(upper.note)?.kind == "出刀") "OWN_KILL_TOAST" else "BODY_OBSERVATION")
        .put("laterSightingCount", laterSightings.size).put("needsReview", laterSightings.isNotEmpty())
        .put("evidenceIds", JSONArray(evidenceIds))
}

object RoleEvidenceLinks {
    private fun number(text: String) = Regex("^(1[0-5]|[1-9])号").find(text)?.groupValues?.get(1)?.toIntOrNull()
    private fun bodies(events: List<GameEvent>) = events.filter { it.kind == GameEventKind.BODY_FOUND && CombatNote.parse(it.note)?.kind == "尸体" }

    /** A visible self-kill toast can tighten an upper bound; anonymous scan loss cannot. */
    fun deaths(events: List<GameEvent>, round: Int, throughMs: Long = Long.MAX_VALUE): List<DeathEvidenceWindow> {
        val current = events.filter { it.round == round && it.offsetMs <= throughMs }.sortedBy { it.offsetMs }
        val bodies = bodies(current)
        val kills = current.filter { CombatNote.parse(it.note)?.kind == "出刀" }
        val confirmedBodies = bodies.mapNotNull { b ->
            val c = CombatNote.parse(b.note)!!
            if (!c.subject.contains("已确认")) null else number(c.subject)?.let { it to b }
        }
        val players = (kills.mapNotNull { number(CombatNote.parse(it.note)!!.subject) } + confirmedBodies.map { it.first }).distinct()
        return players.mapNotNull { player ->
            val body = confirmedBodies.firstOrNull { it.first == player }?.second
            val kill = kills.firstOrNull { number(CombatNote.parse(it.note)!!.subject) == player }
            val upper = listOfNotNull(body, kill).minByOrNull { it.offsetMs } ?: return@mapNotNull null
            val alive = current.lastOrNull { e ->
                val encounter = EncounterNote.parse(e.note)
                e.offsetMs < upper.offsetMs && encounter != null && encounter.kind != EncounterEventKind.LEFT && encounter.players.any { number(it) == player }
            }
            val later = current.filter { e -> e.offsetMs > upper.offsetMs && EncounterNote.parse(e.note)?.let { n ->
                n.kind != EncounterEventKind.LEFT && n.players.any { number(it) == player }
            } == true }
            DeathEvidenceWindow(player, round, alive, upper, body, later)
        }
    }

    fun findings(events: List<GameEvent>, round: Int, throughMs: Long = Long.MAX_VALUE): List<IntelFinding> {
        val current = events.filter { it.round == round && it.offsetMs <= throughMs }.sortedBy { it.offsetMs }
        val entries = RoleIntelAnalysis.entries(current).filter { it.intel.origin in setOf(IntelOrigin.SCREEN, IntelOrigin.MANUAL) }
        val bodies = bodies(current)
        return buildList {
            addAll(EngineerEvidenceLinks.findings(current,round,throughMs))
            entries.filter { it.intel.kind == IntelKind.BODY_CHECK }.forEach { check ->
                val nearby = bodies.filter { body -> check.event.offsetMs - body.offsetMs in 0..10_000L &&
                    (check.intel.target == null || number(CombatNote.parse(body.note)!!.subject) == check.intel.target) &&
                    (check.intel.area == null || CombatNote.parse(body.note)?.area == check.intel.area) }
                val relatedPlayers=check.intel.target?.let {setOf(it)} ?: nearby.mapNotNull {body->
                    CombatNote.parse(body.note)?.takeIf {it.subject.contains("已确认")}?.let {number(it.subject)}
                }.toSet()
                when (nearby.size) {
                    1 -> add(IntelFinding("验尸结果的候选尸体关联", "${TimeFmt.mmss(check.event.offsetMs)} 记录到「${check.intel.result}」（${check.intel.origin.label}）；前10秒只有一条符合条件的尸体记录。时间接近仅支持待核对关联，不能把观察者位置当尸体位置。", listOf(nearby.single().id, check.event.id),relatedPlayers))
                    in 2..Int.MAX_VALUE -> add(IntelFinding("验尸结果对应尸体不明确", "附近时间内有${nearby.size}条尸体记录，需要核对原图中的目标；不自动把角色结果贴给某个号码。", nearby.map { it.id } + check.event.id,relatedPlayers))
                }
            }
            entries.filter { it.intel.kind == IntelKind.SABOTAGE && it.intel.area != null }.forEach { point ->
                val sightings = current.filter { e ->
                    val n = EncounterNote.parse(e.note)
                    kotlin.math.abs(e.offsetMs - point.event.offsetMs) <= 3_000 && n != null && n.area == point.intel.area && n.kind != EncounterEventKind.LEFT
                }
                if (sightings.isNotEmpty()) add(IntelFinding("破坏范围附近的目击", "${point.intel.area} 提示前后3秒有目击记录，供核对进入和离开时间；范围与时间重叠不能证明是谁发动破坏。", listOf(point.event.id) + sightings.map { it.id },
                    sightings.flatMap {EncounterNote.parse(it.note)?.players.orEmpty()}.mapNotNull {number(it)}.toSet()))
            }
            deaths(current, round, throughMs).forEach { w ->
                val lo = w.lastAlive?.let { TimeFmt.mmss(it.offsetMs) } ?: "下界未知"
                add(IntelFinding("${w.player}号死亡信息区间", "$lo 至 ${TimeFmt.mmss(w.upper.offsetMs)}；上界依据${if(CombatNote.parse(w.upper.note)?.kind=="出刀")"本人击倒提示出现" else "已确认尸体目击"}。未用匿名红点变化倒推死者。",
                    listOfNotNull(w.lastAlive?.id, w.upper.id, w.body?.id).distinct(),setOf(w.player)))
                if(w.laterSightings.isNotEmpty())add(IntelFinding("${w.player}号之后又有号码目击", "死亡信息之后仍记录到该号码；需要核对复活/变形机制、目标绑定与识别误差，不能直接作为确定死亡结论。", listOf(w.upper.id)+w.laterSightings.map {it.id},setOf(w.player)))
                val reads = entries.filter { e -> e.intel.kind == IntelKind.COUNT && e.event.offsetMs <= w.upper.offsetMs &&
                    (w.lastAlive == null || e.event.offsetMs >= w.lastAlive.offsetMs) }
                if (reads.isNotEmpty()) add(IntelFinding("${w.player}号区间内的人数读数", reads.joinToString("；") { "${TimeFmt.mmss(it.event.offsetMs)} ${it.intel.result}" } + "。不能确定人数变化对应此人，暂不缩窄区间。",
                    reads.map { it.event.id } + w.upper.id,setOf(w.player)))
            }
        }
    }
}
