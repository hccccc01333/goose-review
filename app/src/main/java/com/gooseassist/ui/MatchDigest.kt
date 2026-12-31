package com.gooseassist.ui

import android.content.Context
import com.gooseassist.assist.*
import com.gooseassist.data.db.GameEntity
import com.gooseassist.data.repo.projectGameHistory
import com.gooseassist.game.goose.GooseAdapter
import com.gooseassist.review.CorrectionIndex
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal sealed interface DigestLoad {
    data object Loading:DigestLoad
    data object Empty:DigestLoad
    data class Ready(val digest:MatchDigest):DigestLoad
    data class Failed(val message:String):DigestLoad
}

/** 单局档案的统一数据：应用内四类页面、分享卡与单局工作区共用，不再各自重新推导。 */
internal data class MatchDigest(
    val session:Session,
    val roleId:String?,
    val roleName:String?,
    val map:GameMap?,
    val points:List<RoutePoint>,
    val marks:List<Mark>,
    val rows:List<PreparedRecord>,
    val timeline:List<Pair<RoundEvent,String>>,
    val skills:List<Pair<RoundEvent,String>>,
    val people:List<Int>,
    val winner:String?,
    val roster:List<ResultPlayer>,
    val moments:List<Moment>,
    val meetingRounds:List<Int>,
    val rounds:List<Int>,
    val tags:List<String>,
    val stats:List<Pair<String,String>>,
    val skillRecords:List<PreparedRecord>,
    val events:List<RoundEvent>,
    val ownEvents:List<RoundEvent>,
) {
    val roleLabel get()=roleName ?: "角色未识别"
    val mapName get()=map?.name ?: "地图未识别"
    val title get()=if(roleName!=null) "$roleName · 高光时刻" else "这一局发生了什么"
    val subtitle get()=tags.joinToString("  /  ")
    val skillMarks get()=marks.filter {it.moment.skill}
    val encounterMarks get()=marks.filter {!it.moment.skill && it.moment.seat!=null}
    val locatedSkills get()=skillMarks.take(6)
    val locatedMoments get()=marks
    fun placeOf(moment:Moment):String? =
        marks.firstOrNull {it.moment==moment}?.room
            ?: EncounterPlaces.areaAt(points,moment.round,moment.ms,4000)
}

internal suspend fun buildMatchDigest(context:Context,session:Session,withRoster:Boolean=true):MatchDigest {
    val id=session.game.id
    val repo=ServiceLocator.gameRepository
    val raw=withContext(Dispatchers.IO) {
        projectGameHistory(id,repo.eventsOf(id).first())
    }
    val events=raw.map {GooseAdapter.toGameEvent(it,id)}
    val ledger=withContext(Dispatchers.IO) {ServiceLocator.reviewCorrections.read(id)}
    val hidden=ledger?.let {CorrectionIndex.build(it,events).suppressedEventIds}.orEmpty()
    val visible=raw.filterIndexed {i,_->events[i].id !in hidden}
    val store=withContext(Dispatchers.IO) {runCatching {ServiceLocator.routeArchiveStore.load(id)}.getOrNull()}
    val life=SelfLifeResolver.resolveRoundEvents(visible,null)
    val own=SelfLifePolicy.ownObservations(visible,life)
    val routeRaw=SelfLifePolicy.ownRoute(store?.points.orEmpty(),life)
    val map=GameMaps.find(store?.mapId ?: routeRaw.map {it.mapId}.distinct().singleOrNull())
        ?: GameMaps.all.firstOrNull { it.name==context.getSharedPreferences("import_maps",0).getString(id.toString(),null) }
    val pts=routeRaw.filter {it.mapId==map?.id && it.offsetMs>=0}
        .sortedWith(compareBy<RoutePoint>{it.round}.thenBy {it.offsetMs})
    val enrichedOwn=EncounterPlaces.enrich(own,pts.ifEmpty {routeRaw})
    val rows=PreparedRecords.build(enrichedOwn)
    val skills=rows.mapNotNull {row->highlight(row)?.let {row.event to it}}
    val frames=SelfLifePolicy.ownSightings(store?.sightings.orEmpty(),life).withoutRejected(raw-visible.toSet())
    val observedSeats=(frames.map {it.number}+rows.filter {it.category=="encounter" &&
        EncounterNote.parse(it.event.note)?.kind!=EncounterEventKind.LEFT}.flatMap {it.players})
        .filter {it in 1..15}.distinct().sorted()
    val meetingCount=visible.filter {it.type==EventType.MEETING_START}.distinctBy {it.roundIndex}.size
    val meetings=visible.filter {it.type==EventType.MEETING_START}.distinctBy {it.roundIndex}.map {it to "召开会议"}
    val meets=rows.filter {row->row.category=="encounter" && row.players.isNotEmpty() &&
        EncounterNote.parse(row.event.note)?.kind!=EncounterEventKind.LEFT}
        .groupBy {it.event.roundIndex}.values.map {it.first()}
        .map {row->row.event to "遇到 "+row.players.sorted().joinToString("、") {n->"${n}号"}}
    val seenRounds=meets.map {it.first.roundIndex}.toSet()
    val frameOnly=frames.filter {it.round !in seenRounds}.groupBy {it.round}.map {(_r,v)->
        val first=v.minBy {it.offsetMs}
        RoundEvent(0,EventType.OBSERVE,first.round,first.offsetMs,0,"") to "看到 ${first.number} 号"
    }
    val timeline=(skills+meetings+meets+frameOnly)
        .sortedWith(compareBy<Pair<RoundEvent,String>> {it.first.roundIndex}.thenBy {it.first.offsetMs})
    val winner=withContext(Dispatchers.IO) {loadWinner(context,session)}?.takeIf {result->
        result in setOf("鹅","鸭","鸭子","鹅阵营","鸭阵营") ||
            ServiceLocator.rolesRepository.all().any {it.name==result}
    }
    val roster=if(!withRoster) emptyList() else withContext(Dispatchers.IO) {
        runCatching {
            val end=session.game.endedAt ?: return@runCatching emptyList()
            LocalRoster.resolve(context,id,session.game.startedAt,end,
                ServiceLocator.rolesRepository.all().associate {it.name to it.id})
        }.getOrDefault(emptyList())
    }
    val allMoments=moments(rows,enrichedOwn,frames)
    val marks=locateMoments(allMoments,pts.ifEmpty {routeRaw}).map {mark->
        if(mark.room==null) {
            mark.copy(room=EncounterPlaces.areaAt(routeRaw,mark.moment.round,mark.moment.ms,4000))
        } else mark
    }
    val mapId=map?.id
    val tags=listOfNotNull(map?.name,session.role,session.date.toLocalDate().toString())
    // Include verified plate sightings recovered from the settlement, never the entire roster.
    val people=(observedSeats + roster.filter {player->
        player.gameId==id && player.seat in 1..15 && player.firstSeenMs.any {(r,t)->r>0 && t>=0}
    }.map {it.seat}).distinct().sorted()
    val stats=listOf("遇见" to "${people.size} 人","技能记录" to "${skills.size} 条",
        "会议" to "${maxOf(meetingCount,session.meetings)} 次")
    val rounds=(pts.map {it.round}+visible.map {it.roundIndex}).filter {it>0}.distinct().sorted()
    val gameEvents=visible.map {GooseAdapter.toGameEvent(it,id)}
    val meetingRounds=(visible.filter {it.type==EventType.MEETING_START}.map {it.roundIndex}+
        MeetingTaskRecord.history(gameEvents).map {it.event.round}+
        MeetingMarkRecord.history(gameEvents).map {it.event.round}+
        PublicVoteRecord.history(gameEvents).map {it.event.round}).filter {it>0}.distinct().sorted()
    return MatchDigest(
        session=session,
        roleId=session.game.myRole?.takeIf {ServiceLocator.rolesRepository.byId(it)!=null},
        roleName=session.role ?: session.game.myRole?.let {ServiceLocator.rolesRepository.byId(it)?.name},
        map=map,points=pts,marks=marks,rows=rows,timeline=timeline,skills=skills,
        people=people,winner=winner,roster=roster,moments=allMoments,meetingRounds=meetingRounds,rounds=rounds,
        tags=tags,stats=stats,skillRecords=rows.filter {it.category=="skills"},
        events=visible,ownEvents=enrichedOwn,
    )
}

internal fun digestSubtitle(d:MatchDigest):String=when {
    d.winner!=null -> "${d.mapName}  /  ${d.winner}获胜  /  ${d.session.date.toLocalDate()}"
    else -> d.subtitle
}

internal fun MatchDigest?.playerLabel(seat:Int):String {
    val player=this?.roster?.firstOrNull {it.seat==seat}
    return listOfNotNull("${seat}号",player?.displayName,player?.role).joinToString(" ")
}

internal fun MatchDigest?.namedText(text:String)=Regex("""(?<![0-9])(1[0-5]|[1-9]) *号""").replace(text) {
    playerLabel(it.groupValues[1].toInt())
}

// A badge can be journalled a few frames after the encounter was recorded.
internal fun List<SeatSighting>.withoutRejected(rejected:List<RoundEvent>):List<SeatSighting> {
    if(rejected.isEmpty())return this
    val targets=rejected.flatMap {e-> EncounterNote.parse(e.note)?.players.orEmpty().mapNotNull {
        it.substringBefore('号').toIntOrNull()?.let {n->Triple(e.roundIndex,n,e.offsetMs)}
    }}
    return filterNot {s->targets.any {(r,n,ms)->s.round==r && s.number==n && kotlin.math.abs(s.offsetMs-ms)<=350}}
}
