package com.gooseassist.assist

import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt
import kotlin.math.abs

/** Each line comes from one observation. Never join a set of names across a time window. */
internal data class MeetingScene(
    val at:Long, val area:String?, val seats:List<Int>, val photo:RoundEvent?,
    val special:Boolean=false, val candidate:Boolean=false, val recovered:Boolean=false
) {
    val label:String get() = buildString {
        append(when {
            special -> "特殊视野"
            area!=null -> "我在$area"
            else -> "位置待核"
        })
        append("  ")
        if(candidate)append("候选 ") else if(recovered)append("补记 ")
        append(seats.joinToString("、"))
        append("号")
    }
}

internal data class MeetingGlance(val scenes:List<MeetingScene>,val actions:List<MemoryRow>,
                                  val speakers:SpeakerIndex) {
    fun banner():String? {
        val best=scenes.filterNot {it.special || it.candidate}.maxByOrNull {it.seats.size}
        val group=best?.let {TimeFmt.mmss(it.at)+" "+it.label}
        val action=actions.firstOrNull()?.label
        if(group!=null && action!=null && group.length+action.length<=36)return "$group  ·  $action"
        return group ?: action?.takeIf {it.length<=40}
    }

    class Builder(private val round:Int,private val self:Int?,private val bell:Long,
                  private val points:List<RoutePoint>) {
        private val observations=mutableListOf<MeetingScene>()
        private val fallback=mutableListOf<MeetingScene>()
        private val tracked=mutableSetOf<Int>()
        private val actions=mutableListOf<Pair<Int,MemoryRow>>()
        private val awaiting=mutableListOf<Pair<Pair<String,Int>,MemoryRow>>()
        private val results=mutableMapOf<Pair<String,Int>,MutableList<Long>>()

        // Where *I* was, never a projection of someone else's feet.
        private fun area(at:Long, spatial:SpatialEvidence?=null):String? {
            if(spatial!=null && spatial.perceptionMode!="NORMAL")return null
            val idx=points.binarySearchBy(at){it.offsetMs}.let { if(it<0)-1-it else it }
            val point=listOfNotNull(points.getOrNull(idx-1),points.getOrNull(idx))
                .minByOrNull {abs(it.offsetMs-at)}?.takeIf {
                    abs(it.offsetMs-at)<=150 && it.offsetMs<=bell && it.confidence>=.65f &&
                        (spatial==null || spatial.mapId==GameMaps.UNKNOWN || spatial.mapId==it.mapId)
                }
            if(spatial!=null && spatial.sourceAgeMs in 0..150 &&
                (spatial.offsetMs==null || abs(spatial.offsetMs-at)<=150))
                spatial.project(null,null,self=true)?.displayArea?.takeUnless {it=="区域未确认"}?.let {return it}
            return point?.let { GameMaps.displayArea(it.mapId,it.x,it.y) }
        }
        private fun others(numbers:Collection<Int>)=numbers.filter {it in 1..15 && it!=self}.distinct().sorted()

        fun observe(s:SeatSighting,ref:EvidenceImage?) {
            if(s.offsetMs !in 0..bell)return
            val seats=others(s.sameFrame.orEmpty()+s.number)
            if(seats.isEmpty())return
            val special=s.spatial.perceptionMode!="NORMAL"
            val location=area(s.offsetMs,s.spatial)
            val photo=if(ref?.offsetMs==s.offsetMs) {
                val note=EncounterNote.format(EncounterEventKind.MET,seats.map {"${it}号"},
                    location?.let {"本人在$it"} ?: "位置待核")
                RoundEvent(-1,EventType.OBSERVE,round,s.offsetMs,0,SpatialEvidence.attach(note,s.spatial))
            } else null
            observations+=MeetingScene(s.offsetMs,location,seats,photo,special,recovered=s.spatial.recovered)
            tracked+=seats
        }

        fun encounter(event:RoundEvent,met:EncounterNote,spatial:SpatialEvidence?) {
            if(event.offsetMs !in 0..bell || met.kind==EncounterEventKind.LEFT)return
            val seats=others(met.players.mapNotNull { it.substringBefore('号').toIntOrNull() })
            if(seats.isEmpty() || seats.all {it in tracked})return
            val photo=event.takeIf { spatial?.image?.round==round && spatial.image.offsetMs==event.offsetMs }
            // The older encounter journal can aggregate several arrivals. Keep them separate.
            for(n in seats)if(n !in tracked)fallback+=MeetingScene(event.offsetMs,area(event.offsetMs,spatial),
                listOf(n),photo,spatial!=null && spatial.perceptionMode!="NORMAL")
        }

        fun picture(ref:EvidenceImage,numbers:Set<Int>,special:Boolean,event:RoundEvent) {
            if(ref.offsetMs !in 0..bell)return
            val seats=others(numbers)
            if(seats.isEmpty())return
            fallback+=MeetingScene(ref.offsetMs,if(special)null else area(ref.offsetMs),seats,event,special,candidate=true)
        }

        fun kill(event:RoundEvent,combat:CombatNote,photo:RoundEvent?) {
            if(event.offsetMs !in 0..bell)return
            val result=if(combat.evidence=="游戏击倒提示确认")"击倒确认" else combat.evidence.ifBlank {"结果待核"}
            val place=area(event.offsetMs,SpatialEvidence.read(event.note))
            val detail="出刀 → ${combat.subject} · $result"+(place?.let {" · 我在$it"} ?: "")
            val target=combat.subject.removeSuffix("号").toIntOrNull()?.takeIf {it in 1..15}
            actions+=0 to MemoryRow(round,event.offsetMs,detail,photo,setOfNotNull(target))
        }

        fun skill(event:RoundEvent,intel:RoleIntel,photo:RoundEvent?) {
            if(event.offsetMs !in 0..bell || intel.origin !in setOf(IntelOrigin.SCREEN,IntelOrigin.MANUAL))return
            val target=intel.target
            val effect=intel.effect
            if(intel.kind in setOf(IntelKind.COOLDOWN,IntelKind.TRACK,IntelKind.PROGRESS))return
            val name=when {
                intel.kind==IntelKind.CHECK -> "查验"
                intel.kind==IntelKind.BODY_CHECK -> "验尸"
                intel.roleId=="birdwatcher" -> "观鸟"
                intel.roleId=="cupid" -> "牵线"
                effect!=null -> effect.label.removeSuffix("使用")
                else -> intel.kind.label
            }
            val result=when {
                intel.kind==IntelKind.CHECK && intel.result.startsWith("可见查验标记") -> "白鹅图标，阵营待核"
                effect?.status==EffectStatus.RELEASED -> "已释放"
                effect?.status==EffectStatus.ENDED -> "已结束"
                effect?.key=="vent" -> "已进入"
                effect?.key=="infect" -> "已感染"
                effect?.key=="swallow" -> "已吞噬"
                effect?.key=="silence" -> "已静语"
                effect?.key=="poison" -> "已投毒"
                effect?.key=="bomb" -> "已交付"
                effect?.key=="mark" -> "已标记"
                effect?.key=="mirror" -> "已控制"
                effect?.key=="possession" -> "已附身"
                effect?.key=="balloon" -> "已绑气球"
                effect?.key=="red_packet" -> "已发放"
                effect?.key=="appearance" -> "已采集"
                effect?.key in setOf("investigate","autopsy") -> "已使用，结果待核"
                effect!=null && intel.result.endsWith("成功提示；结果及目标位置另需证据") -> "收到成功提示"
                else -> intel.result
            }
            val subject=target?.let {" → ${it}号"}.orEmpty()
            val source=if(intel.origin==IntelOrigin.MANUAL)"补记 · " else ""
            val label=source+name+subject+" · "+result+intel.area?.let {" · $it"}.orEmpty()
            val priority=when {
                target!=null && intel.kind in setOf(IntelKind.CHECK,IntelKind.BODY_CHECK) -> 0
                target!=null && intel.roleId!="birdwatcher" -> 1
                else -> 2
            }
            val row=MemoryRow(round,event.offsetMs,label,photo,TargetFeedback.targets(intel))
            if(target!=null && intel.origin==IntelOrigin.SCREEN) {
                val key=intel.roleId to target
                if(effect?.key in setOf("investigate","autopsy")) {
                    awaiting+=key to row
                    return
                }
                if(intel.kind in setOf(IntelKind.CHECK,IntelKind.BODY_CHECK))
                    results.getOrPut(key){mutableListOf()}+=event.offsetMs
            }
            actions+=priority to row
        }

        fun build():MeetingGlance {
            // Prefer full groups to transient subsets at the same place. Only discard a
            // redundant row, never edit the people, time or photo on the surviving row.
            val byTime=compareByDescending<MeetingScene>{it.at}.thenByDescending {it.seats.size}
            val scenes=mutableListOf<MeetingScene>()
            val covered=mutableSetOf<Int>()
            val counts=mutableMapOf<List<Int>,Int>()
            val sorted=observations.sortedWith(byTime)
            val groups=sorted.filter {it.seats.size>1}
            for(s in sorted) {
                if(counts.getOrDefault(s.seats,0)>=2)continue
                if(scenes.any { it.area==s.area && it.special==s.special && it.seats==s.seats })continue
                if(groups.any {it.seats.size>s.seats.size && abs(it.at-s.at)<=1200 &&
                        it.special==s.special && it.area==s.area && it.seats.containsAll(s.seats)})continue
                scenes+=s
                covered+=s.seats
                counts[s.seats]=(counts[s.seats] ?: 0)+1
            }
            for(s in fallback.sortedWith(compareBy<MeetingScene>{it.candidate}.then(byTime))) {
                if(s.seats.all {it in covered})continue
                scenes+=s
                covered+=s.seats
            }
            val rows=scenes.sortedWith(compareBy<MeetingScene>{it.candidate}.then(byTime)).toMutableList()
            // A later singleton must not bury a crowd below the fold.
            val crowd=rows.indices.filter { !rows[it].candidate && !rows[it].special && rows[it].seats.size>=2 }
                .maxByOrNull { rows[it].seats.size } ?: -1
            if(crowd>1)rows.add(1,rows.removeAt(crowd))
            // The densest retained photo can show a larger set than any stable track.
            // Keep it separate, even when all of its numbers were tracked individually.
            val photo=fallback.filter {it.candidate && !it.special && it.seats.size>=3}
                .maxWithOrNull(compareBy<MeetingScene>{it.seats.size}.thenBy {it.at})
            if(photo!=null && photo.seats.size>(rows.filterNot {it.candidate}.maxOfOrNull {it.seats.size} ?: 0)) {
                rows.remove(photo)
                rows.add(minOf(2,rows.size),photo)
            }
            // Drop only a pending label resolved by a later same-seat, same-role result.
            for((key,row) in awaiting)if(results[key].orEmpty().none {it-row.at in 0..8000})
                actions+=1 to row
            val skills=actions.sortedWith(compareBy<Pair<Int,MemoryRow>> { it.first }.thenByDescending {it.second.at})
                .map {it.second}.distinctBy {it.at to it.label}
            return MeetingGlance(rows,skills,SpeakerIndex(round,self,observations+fallback,skills))
        }
    }
}
