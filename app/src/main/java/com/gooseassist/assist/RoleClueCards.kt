package com.gooseassist.assist

import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt

data class RoleClueCard(val title:String,val lines:List<String>,val image:EvidenceImage?=null)
object RoleClueCards {
    fun build(role:String?,round:Int,events:List<RoundEvent>):RoleClueCard? {
        if(role !in setOf("medium","mortician","engineer","detective"))return null
        val rows=events.filter {it.roundIndex<=round}.sortedWith(compareBy<RoundEvent>{it.roundIndex}.thenBy {it.offsetMs})
            .mapNotNull {e->RoleIntel.read(e.note)?.takeIf {it.roleId==role && (it.origin==IntelOrigin.SCREEN ||
                role=="engineer" && it.origin==IntelOrigin.VISION_MODEL && it.engineer?.range!=null)}?.let {e to it}}
        fun time(e:RoundEvent)="第${e.roundIndex}轮 ${TimeFmt.mmss(e.offsetMs)}"
        return when(role) {
            "medium"->{
                val readings=rows.filter {it.second.kind==IntelKind.COUNT && (it.second.dead!=null || it.second.metric?.key=="ghost_count")}
                val last=readings.lastOrNull() ?: return null
                val previous=readings.dropLast(1).lastOrNull {if(last.second.dead!=null)it.second.dead!=null else it.second.metric?.key==last.second.metric?.key}
                val n=last.second.dead ?: last.second.metric!!.value
                val old=previous?.second?.let {it.dead ?: it.metric?.value}
                val count=readings.count {it.first.roundIndex==last.first.roundIndex}
                val unit=if(last.second.dead!=null)"阵亡" else "幽灵"
                RoleClueCard("通灵人数",listOf("$unit $n 人 · 本轮记录 $count 次","最近 ${time(last.first)}")+
                    if(previous!=null && old!=null)listOf(if(n>=old)"新增 ${n-old} 人" else "本次人数较少",
                        "${time(previous.first)} → ${time(last.first)}") else emptyList())
            }
            "mortician"->{
                val checked=rows.filter {it.second.kind==IntelKind.BODY_CHECK}.distinctBy {it.second.target?.let {n->"$n:${it.second.result}"} ?: "unknown:${it.first.roundIndex}:${it.first.id}"}
                val resolved=checked.mapNotNull {it.second.target}.toSet()
                val pending=rows.filter {it.second.kind==IntelKind.ACTION && it.second.effect?.key=="autopsy" && it.second.target!=null && it.second.target !in resolved}
                    .distinctBy {it.second.target}
                val results=checked.map {(e,i)->
                    "${i.target?.let {"${it}号"} ?: "号码未确认"} · ${i.result}\n${time(e)} · 验尸地点 ${i.area ?: "未确认"}"
                }
                val waiting=pending.map {(e,i)->"${i.target}号 · 已查验，身份待显示\n${time(e)} · 验尸时位置 ${i.area ?: "未确认"}"}
                // Keep known identities visible after meetings. Pending uses fill spare slots only.
                val visibleResults=results.takeLast(3)
                (visibleResults+waiting.takeLast(3-visibleResults.size)).takeIf {it.isNotEmpty()}?.let {RoleClueCard("验尸结果",it)}
            }
            "engineer"->{
                val last=rows.lastOrNull {it.second.engineer?.range!=null} ?: return null
                RoleClueCard("工程师红圈",listOf(time(last.first))+
                    if(last.second.engineer?.range?.mapFit==null)listOf("红圈已记录，地图位置未知") else emptyList(),EvidenceCaption.image(last.first))
            }
            "detective"->{
                val last=rows.filter {it.first.roundIndex==round && it.second.kind==IntelKind.CHECK}.takeLast(3)
                if(last.isEmpty())null else RoleClueCard("侦探查验",last.map {(e,i)->"${TimeFmt.mmss(e.offsetMs)} · ${i.target?.let {"${it}号"} ?: "号码未确认"} · ${i.result}"})
            }
            else->null
        }
    }
}
class RoleClueCache {
    private var lastRole:String?=null;private var lastRound=0;private var lastEvents:List<RoundEvent>?=null
    private var card:RoleClueCard?=null
    fun get(role:String?,round:Int,events:List<RoundEvent>):RoleClueCard? {
        if(role!=lastRole || round!=lastRound || events!==lastEvents) {
            lastRole=role;lastRound=round;lastEvents=events;card=RoleClueCards.build(role,round,events)
        }
        return card
    }
}
