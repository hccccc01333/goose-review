package com.gooseassist.roleintel

import com.gooseassist.assist.CombatNote
import com.gooseassist.assist.EncounterNote
import com.gooseassist.assist.EncounterEventKind
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.util.TimeFmt
import com.gooseassist.data.GameAreas

data class IntelEntry(val event: GameEvent, val intel: RoleIntel)
enum class ClaimKind(val label: String) { ROLE("角色声明"), NO_KILL("未出刀声明"), LOCATION("位置声明"), SKILL("技能结果自述") }
data class PlayerClaim(val event: GameEvent, val player: Int, val kind: ClaimKind, val value: String, val text: String,
    val target: Int? = null, val scope: SkillScope = SkillScope.UNKNOWN)
data class IntelFinding(val title: String, val detail: String, val evidenceIds: List<String>,
    val players: Set<Int> = emptySet(), val disputed: Boolean = false)
data class SkillOpportunity(val title: String, val reason: String, val evidenceIds: List<String>)

object RoleIntelAnalysis {
    private data class CountContext(val role: String,val round: Int,val mode: String,val version: String,val key: String,val scope: SkillScope?)
    fun entries(events: List<GameEvent>): List<IntelEntry> = events.mapNotNull { e ->
        val intel = RoleIntel.read(e.note) ?: CombatNote.parse(e.note)?.takeIf { it.kind == "出刀" }?.let { c ->
            val target = Regex("^(1[0-5]|[1-9])号").find(c.subject)?.groupValues?.get(1)?.toIntOrNull()
            RoleIntel("self", IntelKind.ACTION, "自己的出刀：${c.evidence}", target, c.area,
                origin = IntelOrigin.SCREEN, image = com.gooseassist.assist.SpatialEvidence.read(e.note)?.image)
        }
        intel?.let { IntelEntry(e, it) }
    }
        .sortedWith(compareBy<IntelEntry> { it.event.round }.thenBy { it.event.offsetMs }.thenBy { it.event.wallClock })

    /** Explicit first-person claims only. Unknown/ambiguous speakers remain unassigned. */
    fun claims(events: List<GameEvent>, roles: Map<String, String>): List<PlayerClaim> = events
        .filter { it.kind == GameEventKind.TRANSCRIPT }
        .sortedWith(compareBy<GameEvent> { it.round }.thenBy { it.offsetMs }.thenBy { it.wallClock })
        .flatMap { claims(it, roles) }

    /** The same parser used for one event, so adapters can index targets without copying the note rules. */
    fun claims(event: GameEvent, roles: Map<String, String>): List<PlayerClaim> {
        if (event.kind != GameEventKind.TRANSCRIPT) return emptyList()
        val m = Regex("^(1[0-5]|[1-9])号(?:[·\\s][^：:]+)?[：:](.+)$").find(event.note.substringBefore('\n'))
            ?: return emptyList()
        val player = m.groupValues[1].toInt()
        val text = m.groupValues[2].trim()
        return buildList {
            roles.entries.sortedByDescending { it.value.length }.firstOrNull { (_, name) ->
                Regex("(?:^|[，。；！! ])(?:我(?:的身份)?是|我玩的是|我这把是|我是个|我是一个|我跳)${Regex.escape(name)}(?:[，。；！! ]|$)").containsMatchIn(text)
            }?.let { add(PlayerClaim(event, player, ClaimKind.ROLE, it.key, text)) }
            val denial = Regex("(?:^|[，。； ])我(这轮|本轮|这一轮|整局|这局|这一局)?(?:没有|没)(?:出过刀|出刀|刀过人|杀过人|杀人)(?!吗|么)").find(text)
            if (denial != null) {
                val scope = when(denial.groupValues[1]) { "这轮", "本轮", "这一轮" -> SkillScope.ROUND; "整局", "这局", "这一局" -> SkillScope.GAME; else -> SkillScope.UNKNOWN }
                add(PlayerClaim(event, player, ClaimKind.NO_KILL, "未出刀自述", text, scope = scope))
            }
            Regex("(?:^|[，。； ])我(?:这轮|本轮|这一轮)?(?:查验|查|验)(?:了|过)?(1[0-5]|[1-9])号(?:是|为|结果是|结果为)?(红刀|白刀)(?:[，。；！! ]|$)")
                .findAll(text).forEach { m -> add(PlayerClaim(event, player, ClaimKind.SKILL, "查验 ${m.groupValues[2]}", text, m.groupValues[1].toInt())) }
            Regex("(?:^|[，。； ])我(?:这轮|本轮|一直|刚才)?在([^，。；？！]{2,10})").find(text)?.let {
                val area = GameAreas.ALL.sortedByDescending { a -> a.length }.firstOrNull { a -> it.groupValues[1].startsWith(a) }
                if (area != null) add(PlayerClaim(event, player, ClaimKind.LOCATION, area, text))
            }
        }
    }

    fun findings(events: List<GameEvent>, roles: Map<String, String>): List<IntelFinding> {
        val entries = entries(events)
        val claims = claims(events, roles)
        return buildList {
            claims.filter { it.kind == ClaimKind.NO_KILL && it.scope != SkillScope.UNKNOWN }.forEach { claim ->
                entries.filter { it.intel.kind == IntelKind.CHECK && it.intel.result == "红刀" &&
                    it.intel.target == claim.player && (it.event.round == claim.event.round || claim.scope == SkillScope.GAME && it.event.round < claim.event.round) &&
                    (it.event.round < claim.event.round || it.event.offsetMs <= claim.event.offsetMs) && it.intel.origin in setOf(IntelOrigin.SCREEN, IntelOrigin.MANUAL) }.lastOrNull()?.let { check ->
                    add(IntelFinding("${claim.player}号出刀声明待核对", "第${check.event.round}轮 ${TimeFmt.mmss(check.event.offsetMs)} 查验记录为红刀（${check.intel.origin.label}）；之后声称${if(claim.scope==SkillScope.GAME)"整局" else "本轮"}没出刀。先核对技能覆盖范围和转写；红刀不等于鸭子。", listOf(check.event.id, claim.event.id),setOf(claim.player)))
                }
            }
            claims.filter { it.kind == ClaimKind.ROLE }.groupBy { it.player }.forEach { (player, history) ->
                if (history.map { it.value }.distinct().size > 1) add(IntelFinding("${player}号角色声明有变化", history.joinToString(" → ") { "第${it.event.round}轮 ${roles[it.value] ?: it.value}" } + "；需核对改口、转写及角色变化机制。", history.map { it.event.id },setOf(player)))
            }
            entries.filter { it.intel.kind == IntelKind.COUNT && it.intel.origin != IntelOrigin.VISION_MODEL }
                .groupBy {CountContext(it.intel.roleId,it.event.round,it.intel.mode,it.intel.rulesVersion,
                    it.intel.metric?.key ?: "legacy_dead_count",it.intel.metric?.scope)}.values.forEach {readings->
                readings.zipWithNext().forEach { (before, after) ->
                    val a = before.intel.metric?.value ?: before.intel.dead
                    val b = after.intel.metric?.value ?: after.intel.dead
                    if (a != null && b != null && b > a) {
                        val label = after.intel.metric?.label ?: "人数读数"
                        add(IntelFinding("${label}变化区间", "第${after.event.round}轮 ${TimeFmt.mmss(before.event.offsetMs)}–${TimeFmt.mmss(after.event.offsetMs)} $label $a → $b。只证明技能读数变化；核对统计口径和会议出局，不能指认死者或凶手。", listOf(before.event.id, after.event.id)))
                    }
                }
            }
            entries.filter { it.intel.kind == IntelKind.SCAN && it.intel.origin != IntelOrigin.VISION_MODEL && it.intel.counts.isNotEmpty() }
                .groupBy {CountContext(it.intel.roleId,it.event.round,it.intel.mode,it.intel.rulesVersion,"scan",null)}.values.forEach { scans ->
                scans.zipWithNext().forEach { (before, after) ->
                    if (before.intel.counts.isNotEmpty() && after.intel.counts.isNotEmpty()) {
                        val delta = before.intel.counts.keys.intersect(after.intel.counts.keys).sorted().mapNotNull { area ->
                            val d = after.intel.counts.getValue(area) - before.intel.counts.getValue(area)
                            if (d == 0) null else "$area ${if (d > 0) "+" else ""}$d"
                        }
                        if (delta.isNotEmpty()) add(IntelFinding("扫描区域变化", delta.joinToString("、") + "；匿名快照不证明具体身份、移动路线或死亡。", listOf(before.event.id, after.event.id)))
                        if(before.intel.counts.keys!=after.intel.counts.keys) {
                            val missingAfter=(before.intel.counts.keys-after.intel.counts.keys).sorted()
                            val missingBefore=(after.intel.counts.keys-before.intel.counts.keys).sorted()
                            val detail=listOfNotNull(missingAfter.takeIf {it.isNotEmpty()}?.let {"后一次未读到：${it.joinToString("、")}"},
                                missingBefore.takeIf {it.isNotEmpty()}?.let {"前一次未读到：${it.joinToString("、")}"}).joinToString("；")
                            add(IntelFinding("扫描覆盖区域不同","$detail。未读到不等于0人，仅比较两次均明确读到的区域。",listOf(before.event.id,after.event.id)))
                        }
                    }
                }
            }
        }
    }

    fun opportunities(roleId: String?, round: Int, events: List<GameEvent>): List<SkillOpportunity> {
        if (roleId == null) return emptyList()
        val current = events.filter { it.round == round }
        val history = entries(events.filter { it.round <= round }).filter { it.intel.origin in setOf(IntelOrigin.SCREEN, IntelOrigin.MANUAL) }
        val entries = history.filter { it.event.round == round }
        val bodies = current.filter { it.kind == GameEventKind.BODY_FOUND }
        return buildList {
            if (roleId == "mortician") bodies.lastOrNull()?.let { body ->
                if (entries.none { it.intel.kind == IntelKind.BODY_CHECK && it.event.offsetMs >= body.offsetMs })
                    add(SkillOpportunity("尸体还有一条技能信息可补充", "已记录尸体；若仍可接近且技能可用，可验尸并保存游戏显示的结果。", listOf(body.id)))
            }
            if (roleId == "detective") {
                val investigated=history.filter {it.intel.roleId==roleId && it.intel.target!=null &&
                    (it.intel.kind==IntelKind.CHECK || it.intel.effect?.let {e->e.key=="investigate" && e.status==EffectStatus.APPLIED}==true)}
                val used=investigated.mapNotNull {it.intel.target}.toSet()
                val sightings=current.filter {it.kind==GameEventKind.ENCOUNTER}.mapNotNull {event->
                    EncounterNote.parse(event.note)?.takeIf {it.kind!=EncounterEventKind.LEFT}?.let {event to it}
                }
                val targets=sightings.flatMap {(_,note)->note.players.mapNotNull {Regex("^(1[0-5]|[1-9])号").find(it)?.groupValues?.get(1)?.toIntOrNull()}}
                    .distinct().filter {it !in used}.sorted()
                if(targets.isNotEmpty())add(SkillOpportunity("可补充${targets.joinToString("、") {"${it}号"}}的调查信息",
                    "这些号码本轮有目击，整局记录中尚无调查使用或结果。客户端说明每名玩家每局只能被调查一次；仍需核对本局模式、CD和目标是否可接近，查验结果不能直接证明阵营。",
                    sightings.map {it.first.id}))
                val results=investigated.filter {it.intel.kind==IntelKind.CHECK}.mapNotNull {it.intel.target}.toSet()
                val missing=investigated.filter {it.intel.kind==IntelKind.ACTION && it.intel.target !in results}
                if(missing.isNotEmpty())add(SkillOpportunity("补存已调查目标的结果",
                    "${missing.mapNotNull {it.intel.target}.distinct().sorted().joinToString("、") {"${it}号"}}已有调查使用记录，但没有对应结果。若结果仍可见，可保存原图或补记；成功提示本身不证明红刀或白刀，不建议为补记录再次调查同一人。",
                    missing.map {it.event.id}))
            }
            if (roleId == "medium" && entries.none { it.intel.kind == IntelKind.COUNT })
                add(SkillOpportunity("建立本轮人数基线", "技能可用时记录一次实际读数，之后才能对比变化区间。", emptyList()))
            if (roleId in setOf("detector", "awaken_detector"))
                add(SkillOpportunity(if (entries.any { it.intel.kind == IntelKind.SCAN }) "保留下一次扫描作对比" else "保存一次技能扫描", "扫描出现时保存快照；匿名点保持匿名。号码只有画面明确显示才关联。", entries.filter { it.intel.kind == IntelKind.SCAN }.takeLast(1).map { it.event.id }))
            if (roleId == "engineer") add(SkillOpportunity("记录破坏提示的范围", "保留提示时间和区域，再查看同一时段的目击；范围提示不能替代玩家精确位置。", emptyList()))
            if (roleId in setOf("birdwatcher", "astral", "tracker")) add(SkillOpportunity("区分特殊视野与普通目击", "记录技能状态、可见目标或方位；没有号码时保留未知，方位不补画成完整路线。", emptyList()))
            if (roleId in setOf("canadian", "celebrity")) add(SkillOpportunity("保存被动技能的实际通知", "保留触发时间、通知原文与画面；报告人、技能触发与死亡原因需要分别核对。", emptyList()))
            if (roleId !in setOf("mortician", "detective", "medium", "detector", "awaken_detector", "engineer", "birdwatcher", "astral", "tracker"))
                add(SkillOpportunity("保存本轮技能行动与目标进度", "记录实际作用目标、游戏反馈及剩余次数；会议后以游戏显示为准核对，累计记录不等于当前有效进度。", emptyList()))
        }
    }
}
