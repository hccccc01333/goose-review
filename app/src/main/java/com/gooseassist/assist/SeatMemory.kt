package com.gooseassist.assist

import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt

/** Read-only index over one game's evidence. A name on a different photo never joins this one. */
internal data class MemoryRow(val round:Int, val at:Long, val label:String, val open:RoundEvent? = null,
                              val targets:Set<Int> = emptySet()) {
    val text get() = "第${round}轮  ${TimeFmt.mmss(at)}  $label"
}

internal data class SeatMoment(val seat:Int,val row:MemoryRow)

internal data class SeatMemory(
    val players:Map<Int,List<MemoryRow>>, val skills:List<MemoryRow>, val summary:String,
    val overview:List<SeatMoment>, val closing:List<MemoryRow>, val unseen:List<Int>,
    val candidates:List<SeatMoment> = emptyList(), val bell:Long?=null,
    val groups:List<MemoryRow> = emptyList(), val glance:MeetingGlance?=null
) {
    companion object {
        private val newest = compareByDescending<MemoryRow> { it.round }.thenByDescending { it.at }

        fun live(round:Int,self:Int?,events:List<RoundEvent>,sightings:List<SeatSighting>,
                 route:List<RoutePoint>,scale:ProjectionScale?,roster:Set<Int>):SeatMemory {
            val life=SelfLifeResolver.resolveRoundEvents(events,self)
            val own=SelfLifePolicy.ownObservations(events,life).filterNot {
                life.isDead && it.type==EventType.MANUAL_NOTE && life.isAfter(it.roundIndex,it.offsetMs) &&
                    (it.note.startsWith("【技能情报") || it.note.startsWith("【出刀】"))
            }
            return build(round,self,own,SelfLifePolicy.ownSightings(sightings,life),
                SelfLifePolicy.ownRoute(route,life),scale,roster)
        }

        fun build(round:Int, self:Int?, events:List<RoundEvent>, sightings:List<SeatSighting>) =
            build(round,self,events,sightings,emptyList(),null,emptySet())

        fun build(round:Int, self:Int?, events:List<RoundEvent>, sightings:List<SeatSighting>,
                  route:List<RoutePoint>, scale:ProjectionScale?, roster:Set<Int>):SeatMemory {
            val overview=mutableListOf<SeatMoment>()
            val points=route.filter { it.round==round && it.confidence>=.65f }.sortedBy {it.offsetMs}
            fun place(s:SeatSighting):String {
                val evidence=s.spatial
                if(evidence.perceptionMode!="NORMAL")return "特殊视野，距离未知"
                if(evidence.recovered)return "截图补记，地点未确认"
                val point=if(s.round!=round || points.isEmpty())null else {
                    val idx=points.binarySearchBy(s.offsetMs) {it.offsetMs}.let { if(it<0) -1-it else it }
                    listOfNotNull(points.getOrNull(idx-1),points.getOrNull(idx))
                        .minByOrNull {kotlin.math.abs(it.offsetMs-s.offsetMs)}
                        ?.takeIf { kotlin.math.abs(it.offsetMs-s.offsetMs)<=150 &&
                            (evidence.mapId==GameMaps.UNKNOWN || evidence.mapId==it.mapId) }
                }
                val projected=evidence.project(point,if(s.round==round) scale else null)
                if(projected!=null) return (if(projected.approximate) "约在" else "")+projected.displayArea
                val observer=if(evidence.observerX!=null && evidence.observerY!=null && evidence.sourceAgeMs<=150)
                    GameMaps.displayArea(evidence.mapId,evidence.observerX,evidence.observerY)
                    else point?.let { GameMaps.displayArea(it.mapId,it.x,it.y) }
                return observer?.let { "本人在$it，目标地点待核" } ?: "地点未确认"
            }
            val end=events.lastOrNull { it.roundIndex==round && it.type==EventType.MEETING_START }?.offsetMs
            val glance=end?.let { MeetingGlance.Builder(round,self,it,points) }
            val closing=mutableListOf<MemoryRow>()
            val candidates=mutableMapOf<Int,MemoryRow>()
            fun usable(row:SeatSighting):EvidenceImage? = row.spatial.image?.takeIf {
                it.round==row.round && EvidenceImage.safePath(it.path) &&
                    kotlin.math.abs(it.offsetMs-row.offsetMs)<=350
            }
            fun duration(row:SeatSighting):String {
                val pair=row.togetherMs.filterKeys { it!=row.number && it!=self && it in 1..15 }
                    .maxByOrNull {it.value} ?: return ""
                return if(pair.value<100) "" else " · 与${pair.key}号累计同框${pair.value/100/10.0}秒"
            }
            val players=sortedMapOf<Int,MutableList<MemoryRow>>()
            val skills=mutableListOf<MemoryRow>()
            val latest=mutableMapOf<Int,Long>()
            val effects=mutableMapOf<String,Pair<Long,SkillEffect>>()
            val photos=mutableSetOf<Pair<Int,String>>()
            val groups=mutableMapOf<String,MemoryRow>()
            fun group(image:EvidenceImage,seats:Collection<Int>,event:RoundEvent,special:Boolean,fromCard:Boolean) {
                if(image.round!=round || image.offsetMs<0 || end!=null && image.offsetMs>end)return
                val others=seats.filter { it in 1..15 && it!=self }.distinct().sorted()
                if(others.size<2)return
                val status=when {
                    special -> "特殊视野 · "
                    self==null -> "可能含本人 · "
                    else -> ""
                }
                val source=if(fromCard)"同框候选" else "同框目击"
                val row=MemoryRow(round,image.offsetMs,status+source+" · "+others.joinToString("、"){"${it}号"},event)
                // A single photo may be referenced by a sighting, a skill and several cards.
                // Keep one entry. Never union names from distinct frames.
                groups.putIfAbsent(image.path,row)
            }
            fun add(n:Int, row:MemoryRow) {
                if(n in 1..15 && n!=self) players.getOrPut(n) { mutableListOf() }.add(row)
            }
            fun peers(numbers:Collection<Int>, seat:Int):String {
                val others=numbers.filter { it!=seat && it!=self && it in 1..15 }.sorted()
                return if(others.isEmpty()) "" else " · 同框 "+others.joinToString("、") { "${it}号" }
            }
            sightings.filter { it.round in 1..round && it.number in 1..15 && it.number!=self &&
                (it.round!=round || end==null || it.offsetMs<=end) }.groupBy { it.round to it.number }.forEach { (key,rows) ->
                val n=key.second
                val ordered=rows.sortedBy { it.offsetMs }
                val first=ordered.first()
                val last=ordered.last()
                if(key.first==round) {
                    latest[n]=last.offsetMs
                    for(s in ordered) {
                        val direct=usable(s)
                        glance?.observe(s,direct)
                        val image=direct ?: continue
                        if(image.offsetMs!=s.offsetMs || image.path in groups || s.sameFrame.isNullOrEmpty())continue
                        val note=EncounterNote.format(EncounterEventKind.MET,listOf("${n}号"),place(s))
                        val ev=RoundEvent(-1L,EventType.OBSERVE,round,s.offsetMs,0,SpatialEvidence.attach(note,s.spatial))
                        group(image,s.sameFrame+n,ev,s.spatial.perceptionMode!="NORMAL",false)
                    }
                }
                val changes=ordered.zipWithNext().mapNotNull { (a,z) ->
                    when {
                        z.offsetMs-a.offsetMs>1500 -> z to "再次目击"
                        z.sameFrame!=a.sameFrame && !z.sameFrame.isNullOrEmpty() -> z to "同框变化"
                        else -> null
                    }
                }.toMap()
                for(s in (listOf(first,last)+changes.keys).distinct()) {
                    val where=place(s)
                    val direct=usable(s)
                    val prior=if(s==last && direct==null)ordered.asReversed().firstOrNull { prev ->
                        prev.offsetMs<s.offsetMs && s.offsetMs-prev.offsetMs<=1000 &&
                            prev.spatial.perceptionMode==s.spatial.perceptionMode &&
                            usable(prev)?.let { s.offsetMs-it.offsetMs in 1..1000 }==true
                    } else null
                    val source=prior ?: s
                    val ref=direct ?: prior?.let(::usable)
                    val picture=ref?.let {
                        val note=EncounterNote.format(EncounterEventKind.MET,listOf("${n}号"),if(prior==null)where else "上次有图目击 · "+place(source))
                        RoundEvent(-1L,EventType.OBSERVE,s.round,s.offsetMs,0,SpatialEvidence.attach(note,source.spatial))
                    }
                    val hint=when {
                        prior!=null && ref!=null -> " · 上次有图，早${s.offsetMs-ref.offsetMs}毫秒"
                        ref!=null && ref.offsetMs!=s.offsetMs -> " · 邻近图"
                        else -> ""
                    }
                    val earlier=if(s==last && s.spatial.perceptionMode=="NORMAL" &&
                        (where=="地点未确认" || where.startsWith("本人在"))) {
                        ordered.asReversed().firstNotNullOfOrNull { old ->
                            val gap=s.offsetMs-old.offsetMs
                            if(gap !in 1..1500 || old.spatial.recovered || old.spatial.perceptionMode!="NORMAL" ||
                                s.spatial.mapId!=GameMaps.UNKNOWN && s.spatial.mapId!=old.spatial.mapId)null
                            else place(old).takeUnless { it.startsWith("本人在") || it=="地点未确认" }
                                ?.let { " · ${gap}毫秒前$it" }
                        }
                    } else null
                    val detail=where+earlier.orEmpty()+peers(s.sameFrame.orEmpty(),n)+(if(s==last)duration(s) else "")+hint
                    val whenSeen=when(s) {
                        first -> if(first==last) "目击" else "首次目击"
                        last -> "最后目击"
                        else -> changes.getValue(s)
                    }
                    val row=MemoryRow(s.round,s.offsetMs,"$whenSeen · $detail",picture)
                    add(n,row)
                    if(s.round==round && s==last) {
                        val entry=row.copy(label="${n}号 · $detail")
                        overview+=SeatMoment(n,entry)
                        if(end!=null && end-s.offsetMs in 0..15000)closing+=entry
                    }
                }
            }
            for(e in events) {
                if(e.roundIndex !in 1..round) continue
                val raw=RecallCard.read(e.note)
                if(raw!=null) {
                    val card=raw.forViewer(self) ?: continue
                    if(card.primary.round!=e.roundIndex) continue
                    val primaryEvent by lazy(LazyThreadSafetyMode.NONE) {
                        e.copy(offsetMs=card.primary.offsetMs,note=card.note(self))
                    }
                    if(end!=null && e.roundIndex==round && end-card.primary.offsetMs in 0..15000)
                        closing+=MemoryRow(round,card.primary.offsetMs,card.title(self)+" · "+card.detail(self),primaryEvent)
                    // Prefer the group's original picture, then index additional people by their exact frame.
                    val indexed=mutableSetOf<Int>()
                    for(ref in listOf(card.primary)+card.frames.filterNot {it==card.primary}) {
                        if(ref.offsetMs<0 || ref.round==round && end!=null && ref.offsetMs>end)continue
                        val primary=ref==card.primary
                        val numbers=if(primary) card.seats else card.frameSeats[ref.sourceAt].orEmpty()
                        if(numbers.isEmpty())continue
                        val shown=if(primary) card else card.copy(kind=RecallKind.SIGHTING,primary=ref,seats=numbers,
                            nearby=emptySet(),repeated=emptySet(),target=null,seconds=null)
                        val event by lazy(LazyThreadSafetyMode.NONE) {
                            if(primary)primaryEvent else e.copy(offsetMs=ref.offsetMs,note=shown.note(self))
                        }
                        if(ref.round==round)glance?.picture(ref,numbers,card.specialView,event)
                        if(ref.round==round && numbers.size>=2 && ref.path !in groups)
                            group(ref,numbers,event,card.specialView,true)
                        for(n in numbers) {
                            if(n in indexed || !photos.add(n to ref.path))continue
                            indexed+=n
                            val status=if(n in shown.repeated) "重复读到" else "截图候选"
                            val view=if(card.specialView) "特殊视野 · " else ""
                            val label=if(primary && card.target==n) card.title(self) else status
                            val photoRow=MemoryRow(e.roundIndex,ref.offsetMs,view+label+peers(numbers,n),event)
                            add(n,photoRow)
                            if(e.roundIndex==round && n !in latest && n!=self && (end==null || ref.offsetMs<=end) &&
                                ref.offsetMs>(candidates[n]?.at ?: -1L))candidates[n]=photoRow
                        }
                    }
                    continue
                }
                val combat=CombatNote.parse(e.note)
                if(combat!=null) {
                    val image=SpatialEvidence.read(e.note)?.image
                    val row=MemoryRow(e.roundIndex,e.offsetMs,
                        "${combat.kind} · ${combat.subject} · ${combat.area} · ${combat.evidence}",
                        e.takeIf { image?.round==e.roundIndex })
                    if(e.roundIndex==round && combat.kind=="出刀") {
                        glance?.kill(e,combat,row.open)
                        skills+=row
                        if(end!=null && end-row.at in 0..15000)closing+=row
                    }
                    combat.subject.removeSuffix("号").toIntOrNull()?.let { add(it,row) }
                    continue
                }
                val intel=RoleIntel.read(e.note)
                if(intel!=null && intel.kind!=IntelKind.COOLDOWN) {
                    val effect=intel.effect
                    if(effect!=null && effect.key in setOf("vent","birdwatch") && e.roundIndex==round &&
                        intel.origin==IntelOrigin.SCREEN && e.offsetMs>=(effects[effect.key]?.first ?: -1L))
                        effects[effect.key]=e.offsetMs to effect
                    val stage=when(intel.effect?.status) {
                        EffectStatus.APPLIED -> "效果出现"
                        EffectStatus.ENDED -> "效果结束"
                        EffectStatus.RELEASED -> "已释放"
                        null -> intel.kind.label
                    }
                    val source=if(intel.origin==IntelOrigin.SCREEN) "" else intel.origin.label+" · "
                    val target=intel.target?.let { "${it}号 · " }.orEmpty()
                    val row=MemoryRow(e.roundIndex,e.offsetMs,"$source$stage · $target"+intel.result+
                        intel.area?.let { " · $it" }.orEmpty(),
                        e.takeIf { intel.image?.round==e.roundIndex })
                    if(e.roundIndex==round) {
                        glance?.skill(e,intel,row.open)
                        skills+=row
                        if(end!=null && end-row.at in 0..15000)closing+=row
                    }
                    intel.target?.let { add(it,row) }
                }
                val met=EncounterNote.parse(e.note) ?: continue
                val spatial=SpatialEvidence.read(e.note)
                if(e.roundIndex==round)glance?.encounter(e,met,spatial)
                for(player in met.players) {
                    val n=player.substringBefore('号').toIntOrNull() ?: continue
                    val place=if(spatial!=null && spatial.perceptionMode!="NORMAL") "特殊视野，距离未知" else met.area
                    add(n, MemoryRow(e.roundIndex,e.offsetMs,met.kind.prefix+player+" · "+place,
                        e.takeIf { spatial?.image?.round==e.roundIndex }))
                }
            }
            val recent=latest.entries.sortedByDescending { it.value }.take(4).joinToString("  ") { "${it.key}号 ${TimeFmt.mmss(it.value)}" }
            // The bell closes our evidence window, not necessarily the actual skill.
            if(end!=null) for((_,effect) in effects.values) {
                if(effect.status!=EffectStatus.APPLIED)continue
                skills+=MemoryRow(round,end,"会议开始 · ${effect.label}记录截止，未确认退出")
            }
            val summary=buildList {
                add(if(recent.isBlank()) "本轮暂无跟踪记录" else "本轮跟踪 ${latest.size} 人 · 最近目击\n$recent")
                for((at,state) in effects.values) if(state.status==EffectStatus.APPLIED)
                    add("${TimeFmt.mmss(at)} 确认${state.label} · 结束时间未确认")
            }.joinToString("\n")
            val known=(roster+sightings.filter { it.round in 1..round }.map {it.number})
                .filter { it in 1..15 && it!=self && it !in latest && it !in candidates }.sorted()
            return SeatMemory(players.mapValues { it.value.sortedWith(newest) },skills.sortedWith(newest),summary,
                overview.sortedByDescending { it.row.at },closing.sortedWith(newest),known,
                candidates.map { (n,row)-> SeatMoment(n,row) }.sortedByDescending {it.row.at},end,
                groups.values.sortedWith(newest),glance?.build())
        }
    }
}
