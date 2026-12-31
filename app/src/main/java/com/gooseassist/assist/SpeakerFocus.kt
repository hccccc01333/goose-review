package com.gooseassist.assist

import com.gooseassist.util.TimeFmt

/** Read-only projection for one participant in one meeting. No seat matching on display text. */
internal data class SpeakerFocus(
    val seat:Int, val meetings:List<MeetingScene>, val skills:List<MemoryRow>
) {
    val lines:List<String> get()=buildList {
        val latest=meetings.firstOrNull()
        add("${seat}号轮麦  ·  "+(latest?.let { describe(it) } ?: "本轮暂无目击"))
        val skill=skills.firstOrNull()
        if(skill!=null)add(TimeFmt.mmss(skill.at)+"  "+skill.label)
        else meetings.getOrNull(1)?.let { add(describe(it)) }
    }

    fun describe(s:MeetingScene):String {
        val place=when {
            s.special -> "特殊视野"
            s.area!=null -> "我在${s.area}"
            else -> "位置待核"
        }
        val tag=if(s.candidate)"图中候选 " else if(s.recovered)"补记 " else ""
        val peers=s.seats.filter {it!=seat}
        return TimeFmt.mmss(s.at)+"  "+tag+place+
            if(peers.isEmpty())"" else "  同框 "+peers.joinToString("、")+"号"
    }
}

internal class SpeakerIndex(
    val round:Int, private val self:Int?,scenes:List<MeetingScene>,actions:List<MemoryRow>
) {
    private val bySeat=buildMap<Int,SpeakerFocus> {
        val sorted=scenes.sortedWith(compareBy<MeetingScene>{it.candidate}.thenByDescending {it.at}
            .thenByDescending {it.photo!=null})
        val latest=actions.sortedByDescending { it.at }
        for(n in 1..15) {
            if(n==self)continue
            val rows=sorted.filter {n in it.seats}
            val chosen=mutableListOf<MeetingScene>()
            fun pick(s:MeetingScene?) {
                if(s==null || chosen.any { it.area==s.area && it.seats==s.seats &&
                        it.special==s.special && it.candidate==s.candidate && it.recovered==s.recovered })return
                chosen+=s
            }
            pick(rows.firstOrNull())
            // Preserve a crowded moment even if this speaker was last seen alone.
            pick(rows.filterNot {it.candidate || it.special}.maxByOrNull {it.seats.size})
            val image=rows.filter {it.candidate && it.photo!=null}.maxByOrNull {it.seats.size}
            if(image!=null && image.seats.size>(chosen.maxOfOrNull {it.seats.size} ?: 0))pick(image)
            for(row in rows) {
                if(chosen.size>=3)break
                pick(row)
            }
            put(n,SpeakerFocus(n,chosen,latest.filter {n in it.targets}))
        }
    }
    fun get(index:Int,seat:Int?):SpeakerFocus? =
        if(index==round && seat!=null && seat!=self)bySeat[seat] else null
}
