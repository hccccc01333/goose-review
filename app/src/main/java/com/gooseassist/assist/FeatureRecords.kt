package com.gooseassist.assist

import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt

data class FeatureRecord(val event: RoundEvent,val title: String)
object FeatureRecords {
    fun rows(feature:String,events:List<RoundEvent>,round:Int,role:String?):List<FeatureRecord> {
        val results = PreparedRecords.build(events).filter { if(feature=="mortician" || feature=="skills" && role=="mortician") it.event.roundIndex <= round else it.event.roundIndex == round }.filter { row -> when(feature) {
            "brief" -> true
            "encounter", "body", "kill" -> row.category == feature
            "engineer" -> row.intel?.engineer?.range != null
            "scan" -> row.intel?.localScan != null
            "skills" -> row.category == "skills" && row.intel?.roleId == role
            "detective", "medium", "mortician" -> row.intel?.roleId == feature
            else -> false
        } }.map { FeatureRecord(it.event, "${TimeFmt.mmss(it.event.offsetMs)}  ${it.title}" +
            if(it.detail.isNotBlank()) "\n${it.detail}" else "") }
        if(feature != "brief") return results
        val extras = events.filter { it.roundIndex == round }.mapNotNull { e ->
            MeetingTaskRecord.read(e.note)?.sample?.count?.let { FeatureRecord(e, "任务进度 · ${it.text()}") }
        }.takeLast(1)
        val votes = events.filter { it.roundIndex == round }.sortedBy { it.offsetMs }
            .mapNotNull { e -> PublicVoteRecord.read(e.note)?.let { e to it } }
        val counts = linkedMapOf<Int,Int>()
        votes.forEach { counts.putAll(it.second.voteCounts) }
        val abstain = votes.lastOrNull { it.second.abstainCount != null }?.second?.abstainCount
        val voting = votes.lastOrNull()?.let { (e, _) -> FeatureRecord(e, "画面中的票数\n" +
            (counts.toSortedMap().map { (n,c) -> "${n}号 ${c}票" } + listOfNotNull(abstain?.let { "弃票 $it 票" })).joinToString("　") + "\n最终出局结果未知") }
        return (results + extras + listOfNotNull(voting)).sortedBy { it.event.offsetMs }
    }
}
