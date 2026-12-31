package com.gooseassist.review

import com.gooseassist.assist.*
import com.gooseassist.data.db.GameEntity
import com.gooseassist.data.repo.projectGameHistory
import com.gooseassist.roleintel.RoleIntel
import java.io.File


/** Read the original event journal directly. Imported recordings retain their own media references. */
internal fun engineTimeline(game:GameEntity,events:List<RoundEvent>,route:StoredRoute?,settlement:Boolean):ReplayTimeline {
    val sources=linkedMapOf<String,Int>()
    val marks=mutableListOf<ClipMark>()
    val duration=((game.endedAt ?: game.startedAt)-game.startedAt).coerceAtLeast(1L)
    val life=SelfLifeResolver.resolveRoundEvents(events,null)
    val points=SelfLifePolicy.ownRoute(route?.points.orEmpty(),life)
    val visible=EncounterPlaces.enrich(SelfLifePolicy.ownObservations(events,life),points)
    val prepared=PreparedRecords.build(visible).associateBy {it.event.id}
    val seats=Regex("""(?<!\d)(1[0-5]|[1-9])\s*号""")
    fun add(round:Int,at:Long,kind:String,text:String,numbers:Collection<Int>,image:EvidenceImage?,source:String?=null) {
        val name=source ?: image?.path?.takeIf(EvidenceImage::safePath)?.let {"engine:$it"}
        val index=if(name==null)-1 else sources.getOrPut(name) {sources.size}
        marks+=ClipMark(at.coerceAtLeast(0),index,round,kind,text,numbers.filter {it in 1..15}.distinct().sorted())
    }
    val anchors=mutableMapOf(1 to 0L)
    for(e in visible.sortedBy {it.wallClock}) {
        val stamp=if(e.wallClock>0)(e.wallClock-game.startedAt).coerceAtLeast(0) else e.offsetMs
        if(e.type==EventType.MEETING_END)anchors[e.roundIndex]=stamp
        val row=prepared[e.id]
        val intel=RoleIntel.read(e.note)
        val recall=RecallCard.read(e.note)
        val votes=PublicVoteRecord.read(e.note)
        val image=EvidenceCaption.image(e)
        val room=if(row!=null || recall!=null || intel!=null)
            EncounterPlaces.areaAt(points,e.roundIndex,e.offsetMs,4000) else null
        val plain=e.note.substringBefore("\n@").trim()
        val (kind,label)=when {
            votes!=null->"投票" to votes.summary()
            recall!=null->"回看" to listOfNotNull(room,recall.title(null),recall.detail(null)).filter {it.isNotBlank()}.joinToString(" · ")
            intel!=null->"技能" to listOfNotNull(intel.area ?: room,intel.target?.let {"${it}号"},intel.kind.label,intel.result)
                .filter {it.isNotBlank()}.distinct().joinToString(" · ")
            row!=null->(if(row.category=="encounter")"同场" else "现场") to
                listOfNotNull(row.detail.ifBlank {room},row.title).joinToString(" · ")
            else->when(e.type) {
                EventType.GAME_START->"开局" to "对局开始"
                EventType.GAME_END->"结束" to "对局结束"
                EventType.MEETING_START->"会议" to "第 ${e.roundIndex} 次会议"
                EventType.MEETING_END->"会议" to "返回行动阶段"
                EventType.SPEECH->"轮麦" to plain
                EventType.TRANSCRIPT->"发言" to e.note
                EventType.BODY_FOUND->"尸体" to plain
                EventType.OBSERVE->"观察" to plain
                EventType.MANUAL_NOTE->(if("任务进度" in plain)"任务" else "记录") to plain
            }
        }
        val numbers=when {
            recall!=null -> recall.seats+listOfNotNull(recall.target)
            intel!=null -> listOfNotNull(intel.target)
            votes!=null -> votes.voteCounts.keys
            row!=null -> row.players
            else -> seats.findAll(label).map {it.groupValues[1].toInt()}.toList()
        }
        if(label.isNotBlank() || image!=null)add(e.roundIndex,stamp,kind,label.ifBlank {"查看原画面"},numbers,image)
        recall?.frames?.filter {it.path!=image?.path}?.forEach { ref ->
            add(ref.round,stamp+ref.offsetMs-recall.primary.offsetMs,"回看",recall.title(null),
                recall.frameSeats[ref.sourceAt].orEmpty(),ref)
        }
    }
    val seen=mutableSetOf<Triple<Int,Long,List<Int>>>()
    for(s in SelfLifePolicy.ownSightings(route?.sightings.orEmpty(),life)) {
        val ref=s.spatial.image
        if(ref!=null && "engine:"+ref.path in sources)continue
        val group=(s.sameFrame.orEmpty()+s.number).distinct().sorted()
        if(!seen.add(Triple(s.round,s.offsetMs,group)))continue
        val room=EncounterPlaces.areaAt(points,s.round,s.offsetMs,4000)
        val text=listOfNotNull(room,group.joinToString("、"){"${it}号"}).joinToString(" · ")
        val time=anchors[s.round]?.plus(s.offsetMs) ?: continue
        add(s.round,time,"同场",text,group,ref)
    }
    if(settlement)add(visible.lastOrNull()?.roundIndex ?: 1,duration,"结算","查看结算原图",emptyList(),null,"settlement:${game.id}")
    return ReplayTimeline(sources.keys.toList(),duration,marks.sortedBy {it.at},sources.size,true)
}

internal fun loadEngineTimeline(context:android.content.Context,game:GameEntity,rows:List<com.gooseassist.data.db.EventEntity>):ReplayTimeline {
    val id=game.id
    val events=projectGameHistory(id,rows)
    val route=runCatching {ServiceLocator.routeArchiveStore.load(id)}.getOrNull()
    return engineTimeline(game,events,route,File(context.noBackupFilesDir,"settlement-$id.jpg").isFile)
}
