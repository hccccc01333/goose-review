package com.gooseassist.assist

import com.gooseassist.harness.common.EvidenceSource
import com.gooseassist.harness.events.GameEvent
import com.gooseassist.harness.events.GameEventKind
import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt
import com.gooseassist.harness.tools.RouteSummarizer
import org.json.JSONArray
import org.json.JSONObject

data class BriefLine(val text: String,val source: EvidenceSource,val eventIds: List<String> = emptyList(),
    val offsetMs: Long?=null,val imageEventId: String?=null,val endOffsetMs: Long?=null) {
    fun json()=JSONObject().put("text",text).put("source",source.name).put("eventIds",JSONArray(eventIds))
        .put("offsetMs",offsetMs ?: JSONObject.NULL).put("imageEventId",imageEventId ?: JSONObject.NULL)
        .put("endOffsetMs",endOffsetMs ?: JSONObject.NULL)
}
data class BriefSection(val key: String,val title: String,val total: Int,val lines: List<BriefLine>) {
    val truncated get()=total>lines.size
    fun json()=JSONObject().put("key",key).put("title",title).put("total",total).put("returned",lines.size)
        .put("truncated",truncated).put("lines",JSONArray(lines.map {it.json()}))
}
data class RoundEvidenceBrief(val gameId: Long?,val round: Int,val throughMs: Long,val actionEndMs: Long?,
    val counts: Map<String,Int>,val sections: List<BriefSection>) {
    val empty get()=sections.all {it.total==0}
    fun text(routeAndSightingsOnly: Boolean=false)=buildString {
        append("第${round}轮 · 截至${TimeFmt.mmss(throughMs)}")
        actionEndMs?.let {append(" · 行动在${TimeFmt.mmss(it)}结束")}
        sections.filter { !routeAndSightingsOnly || it.key in setOf("route","sightings") }.forEach { section ->
            append("\n${section.title}：")
            if(section.lines.isEmpty())append("暂无记录")
            section.lines.forEach {append("\n${it.text}（${it.source.label}）")}
            if(section.truncated)append("\n仅展示${section.lines.size}/${section.total}条，更多请查原记录")
        }
    }
    fun json()=JSONObject().put("gameId",gameId ?: JSONObject.NULL).put("round",round).put("throughMs",throughMs)
        .put("actionEndMs",actionEndMs ?: JSONObject.NULL).put("counts",JSONObject(counts)).put("empty",empty)
        .put("sections",JSONArray(sections.map {it.json()})).put("routeAndSightingsText",text(true)).put("fullText",text())
        .put("limits","来自本机已保存记录；无记录不代表无人或没有事件。路线每段仅是采样范围，缺口不补线、不补停留时间；旧/特殊视野目击单列，离开记录不作为新目击。尸体候选、技能图样、推算CD和玩家陈述各保留来源，不据此确认身份、死亡或说谎。各类独立限量并报告完整计数，CD不会挤掉目击和技能。图片仅返回本地事件引用。")
}

/** One frozen, local evidence boundary for the notebook, meeting entry and Agent. No model calls. */
object RoundEvidenceBriefBuilder {
    fun build(gameId: Long?,round: Int,events: List<GameEvent>,points: List<RoutePoint>,throughMs: Long=Long.MAX_VALUE): RoundEvidenceBrief {
        require(round>0 && throughMs>=0)
        val window = RoundEvidenceWindow(events, gameId, round)
        fun postMeeting(e: GameEvent) = window.postMeeting(e)
        val rows=window.through(throughMs)
            .distinctBy {listOf(it.kind,it.offsetMs,it.wallClock,it.note)}
            .sortedWith(compareBy<GameEvent> {it.offsetMs}.thenBy {it.wallClock}.thenBy {it.id})
        val actionEnd=rows.firstOrNull {it.kind==GameEventKind.MEETING_START}?.offsetMs
        val routeEnd=minOf(throughMs,actionEnd ?: Long.MAX_VALUE)
        val routePoints=points.filter {it.round==round && it.offsetMs in 0..routeEnd}.sortedWith(compareBy<RoutePoint> {it.offsetMs}.thenBy {it.capturedAt})
        val until=if(throughMs==Long.MAX_VALUE)maxOf(rows.lastOrNull()?.offsetMs ?: 0,routePoints.lastOrNull()?.offsetMs ?: 0) else throughMs
        fun imageId(e: GameEvent): String? {
            val image=RecallCard.read(e.note)?.primary ?: RoleIntel.read(e.note)?.image ?: SpatialEvidence.read(e.note)?.image ?: return null
            return e.id.takeIf {image.round==round && image.offsetMs in 0..until}
        }
        fun line(e: GameEvent,text: String,source: EvidenceSource=e.source)=BriefLine(text,source,listOf(e.id),e.offsetMs,imageId(e))
        fun section(key: String,title: String,lines: List<BriefLine>,limit: Int=20)=BriefSection(key,title,lines.size,
            if(lines.size<=limit)lines else lines.take(limit/2)+lines.takeLast(limit-limit/2))
        val routeSampling=RouteSummarizer.analyze(routePoints,displayAreas=true)
        val gaps=routeSampling.breaks.size
        val route=routeSampling.segments.map {sample->
            val span=when {
                sample.points==1 -> "${TimeFmt.mmss(sample.startMs)} 单点采样"
                sample.startMs/1000==sample.endMs/1000 -> "${TimeFmt.mmss(sample.startMs)}附近短时采样"
                else -> "${TimeFmt.mmss(sample.startMs)}–${TimeFmt.mmss(sample.endMs)}"
            }
            BriefLine("$span ${sample.room} · 本段定位采样"+if(sample.breakBefore.isNotEmpty())" · 新分段，之前存在定位缺口/移动跳转" else "",
                EvidenceSource.OBSERVED,offsetMs=sample.startMs,endOffsetMs=sample.endMs)
        }.toMutableList()
        if(route.isEmpty())rows.filter {it.offsetMs<=routeEnd && it.kind==GameEventKind.ROOM_CHANGE}.forEach {e->
            e.data["area"]?.takeIf {it.isNotBlank()}?.let {route+=line(e,"${TimeFmt.mmss(e.offsetMs)} 地点标签：$it（未保存连续定位）")}
        }
        data class Sighting(val e: GameEvent,val n: Int,val mode: String,val place: String)
        val sightings=rows.filter {it.offsetMs<=routeEnd && !postMeeting(it)}.flatMap {e->
            val note=EncounterNote.parse(e.note) ?: return@flatMap emptyList()
            if(note.kind==EncounterEventKind.LEFT)return@flatMap emptyList()
            val spatial=SpatialEvidence.read(e.note)
            val timely=spatial?.takeIf {(it.offsetMs==null || it.offsetMs in 0..until) && (it.image==null || it.image.round==round && it.image.offsetMs<=until)}
            val mode=timely?.perceptionMode ?: "NOT_RECORDED"
            val target=if(note.players.size==1)timely?.project(null,null) else null
            val place=target?.let {
                if(it.area!="区域未确认")"目标投影区域${it.area}${if(it.approximate)"（约）" else ""}"
                else it.displayArea.takeIf {area->area!="区域未确认"}?.let {area->"目标投影区域${area}（推断）"}
            }
                ?: if(note.area in setOf("未知区域","目标位置待确认","目标位置未确认","位置未确认")) {
                    val inferred=EncounterPlaces.areaFromSpatial(timely,routePoints,round,e.offsetMs)
                    if(inferred!=null)"记录区域${inferred}（推断）" else "目标位置未确认"
                } else "记录区域${note.area}；目标位置未确认"
            note.players.mapNotNull {ReviewInsights.number(it)}.distinct().map {Sighting(e,it,mode,place)}
        }
        val sightLines=sightings.groupBy {Triple(it.n,it.mode,it.e.source)}.values.map {group->
            val first=group.first();val last=group.last()
            val mode=when(first.mode) {"NORMAL"->"普通视野";"NOT_RECORDED"->"旧记录，视野未记载";else->"特殊视野${first.mode}"}
            val moments=listOf(first,last).distinctBy {it.e.id}.joinToString("；") {"${TimeFmt.mmss(it.e.offsetMs)} ${it.place}"}
            BriefLine("${first.n}号 · $mode · $moments",first.e.source,listOf(first.e.id,last.e.id).distinct(),last.e.offsetMs,
                imageId(last.e) ?: imageId(first.e))
        }.sortedBy {it.offsetMs}
        val combat=rows.filter {it.offsetMs<=routeEnd && !postMeeting(it)}.mapNotNull {e->CombatNote.parse(e.note)?.let {e to it}}
        val combatLines=combat.map {(e,c)->line(e,"${TimeFmt.mmss(e.offsetMs)} · ${if(c.kind=="出刀")"本人出刀记录" else "尸体观察，确认程度见原记录"} · ${c.subject} · ${c.area}")}
        val entries=RoleIntelAnalysis.entries(rows)
        val samples=ScanComparison.samples(rows)
        val scans=samples.groupBy {listOf(it.intel.roleId,it.windowId,it.snapshot.markerStyle)}.values.flatMap {group->ScanWindowSelection.choose(group,entries).map {c->
            val s=c.candidate ?: group.first()
            line(s.event,"${TimeFmt.mmss(s.event.offsetMs)} 扫描可见反馈段：${c.sampleCount}张快照；"+
                (c.candidate?.let {"候选有${it.snapshot.points.size}个清晰图样${if(c.status=="SINGLE_PEAK_REQUIRES_REVIEW")"（仅单帧峰值）" else ""}，完整显示待确认"} ?: "展开证据不足，未自动选帧"),EvidenceSource.INFERRED)
        }}
        fun origin(o: IntelOrigin)=when(o) {IntelOrigin.SCREEN->EvidenceSource.OBSERVED;IntelOrigin.DERIVED,IntelOrigin.VISION_MODEL->EvidenceSource.INFERRED;else->EvidenceSource.PLAYER_CLAIM}
        val engineer=entries.filter {it.intel.engineer!=null}.groupBy {it.intel.engineer!!.episodeId}.values.map {group->
            val chosen=group.lastOrNull {it.intel.engineer!!.stage==EngineerStage.RANGE_CANDIDATE} ?: group.last()
            line(chosen.event,"${TimeFmt.mmss(chosen.event.offsetMs)} 工程师：${chosen.intel.result.take(220)}",origin(chosen.intel.origin))
        }
        val otherSkills=entries.filter {it.intel.kind!=IntelKind.COOLDOWN && it.intel.localScan==null && it.intel.scanCapture==null && it.intel.engineer==null}
            .map {e->line(e.event,"${TimeFmt.mmss(e.event.offsetMs)} ${e.intel.kind.label} · ${e.intel.target?.let {"${it}号 · "}.orEmpty()}${e.intel.result.take(220)}",origin(e.intel.origin))}
        val legacySkills=rows.filter {it.kind==GameEventKind.MANUAL_NOTE && RoleIntel.read(it.note)==null &&
            Regex("^【[^】]+·[^】]+】").containsMatchIn(it.note) && !it.note.startsWith("【技能情报")}
            .map {e->line(e,"${TimeFmt.mmss(e.offsetMs)} 旧技能手记（来源未记载） · ${SpatialEvidence.text(e.note).substringBefore('\n').take(220)}",EvidenceSource.UNKNOWN)}
        val cds=entries.filter {it.intel.kind==IntelKind.COOLDOWN && it.intel.cooldown!=null && it.intel.target==null && it.intel.cooldown!!.observedOffsetMs<=it.event.offsetMs}
        val latestCD=cds.groupBy {it.intel.roleId to it.intel.cooldown!!.label}.values.map {it.last()}.map {e->
            line(e.event,"记录${TimeFmt.mmss(e.event.offsetMs)} · ${e.intel.result}；原读数${TimeFmt.mmss(e.intel.cooldown!!.observedOffsetMs)}，不是当前就绪保证",origin(e.intel.origin))}
        val statements=rows.filter {it.kind==GameEventKind.TRANSCRIPT}.map {e->line(e,"${if(postMeeting(e))"会议发言 · 原记录时标" else "行动发言"} ${TimeFmt.mmss(e.offsetMs)} · ${SpatialEvidence.text(e.note).substringBefore('\n').take(240)}",EvidenceSource.PLAYER_CLAIM)}
        val meetingResults=MeetingRecord.history(rows).map {(event,record)->
            line(event,"${TimeFmt.mmss(event.offsetMs)} ${record.summary()}",EvidenceSource.PLAYER_CLAIM)
        }
        val publicVotes=PublicVoteRecord.history(rows).map { entry ->
            BriefLine("${entry.record.summary()}；未读到的票数和最终放逐保持未知", EvidenceSource.OBSERVED,
                listOf(entry.event.id), entry.event.offsetMs, entry.record.image?.let { entry.event.id })
        }
        val playerMarks=MeetingMarkRecord.history(rows).map {(event,record)->
            line(event,"第${event.round}轮 ${record.summary()}",EvidenceSource.PLAYER_CLAIM)
        }
        val taskProgress=MeetingTaskRecord.history(rows).map {entry->
            line(entry.event,"${TimeFmt.mmss(entry.event.offsetMs)} ${entry.record.sample.text()}；按画面填充比例估算，不是官方总数",
                EvidenceSource.OBSERVED)
        }
        val recall=rows.mapNotNull { e ->
            val card=RecallCard.read(e.note) ?: return@mapNotNull null
            if(card.primary.round!=round || card.frames.any { it.offsetMs>routeEnd })return@mapNotNull null
            card.kind to line(e,TimeFmt.mmss(e.offsetMs)+" · "+SpatialEvidence.text(e.note).removePrefix("【回忆】")+"（画面待核）",EvidenceSource.INFERRED)
        }
        val skillKinds=setOf(RecallKind.MARK,RecallKind.COOLDOWN,RecallKind.SKILL)
        val recallSkills=recall.filter { it.first in skillKinds }.map { it.second }
        val photos=recall.filter { it.first !in skillKinds }.map { it.second }
        val skills=(scans+engineer+otherSkills+legacySkills+recallSkills).sortedBy {it.offsetMs}
        val sections=listOf(section("route","本轮路线采样",route,60),section("sightings","号码目击（首/末记录，不表示持续同处）",sightLines,45),
            section("combat","出刀与尸体",combatLines),section("skills","关键技能证据",skills),section("cooldowns","最后记录的技能CD",latestCD),
            section("statements","玩家发言原话",statements,12),section("meeting","公开会议结果（玩家录入）",meetingResults),
            section("publicVotes","公布画面票数（自动读取）",publicVotes),
            section("playerMarks","本轮会议标注变化（本人判断）",playerMarks),
            section("taskProgress","会议任务进度（画面比例读取）",taskProgress)) +
            if(photos.isEmpty())emptyList() else listOf(section("recall","回忆截图（候选）",photos,10))
        val counts=linkedMapOf("routePointCount" to routeSampling.usablePointCount,"routeRejectedPointCount" to routeSampling.rejectedPointCount,"routeDuplicatePointCount" to routeSampling.duplicatePointCount,
            "routeVisitCount" to route.size,"routeGapCount" to gaps,"sightingRecordCount" to sightings.map {it.e.id}.distinct().size,
            "recordedPlayerCount" to sightings.map {it.n}.distinct().size,"ordinaryPlayerCount" to sightings.filter {it.mode=="NORMAL"}.map {it.n}.distinct().size,
            "ownKillRecordCount" to combat.count {it.second.kind=="出刀"},"bodyRecordCount" to combat.count {it.second.kind=="尸体"},
            "scanSnapshotCount" to samples.size,"scanWindowCount" to scans.size,"skillEvidenceCount" to skills.size,
            "cooldownRecordCount" to cds.size,"cooldownStateCount" to latestCD.size,"statementCount" to statements.size,
            "meetingRecordCount" to meetingResults.size,"playerMarkRecordCount" to playerMarks.size,
            "publicVoteObservationCount" to publicVotes.size,"taskProgressCount" to taskProgress.size)
        return RoundEvidenceBrief(gameId,round,until,actionEnd,counts,sections)
    }
}
