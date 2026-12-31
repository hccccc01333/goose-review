package com.gooseassist.ui

import com.gooseassist.data.UserDataFiles

import android.content.Context
import com.gooseassist.assist.*
import java.time.LocalDateTime
import java.io.File
import org.json.JSONObject

internal data class Moment(val round:Int,val ms:Long,val text:String,val seat:Int?=null,val skill:Boolean=false)
internal data class Mark(val moment:Moment,val point:RoutePoint?,val room:String?)
internal data class ReportGame(val date:LocalDateTime,val roleId:String?,val role:String?,val faction:String?,
    val map:String?,val winner:String?,val meetings:Int)
internal data class RoundSpan(val round:Int,val duration:Long,val start:Long)

internal fun spans(points:List<RoutePoint>,events:List<Moment>):List<RoundSpan> {
    val ends=sortedMapOf<Int,Long>()
    fun add(r:Int,t:Long) {if(r>0 && t>=0)ends[r]=maxOf(ends[r]?:0,t)}
    points.forEach {add(it.round,it.offsetMs)}
    events.forEach {add(it.round,it.ms)}
    var t=0L
    return ends.map { (r,end)->RoundSpan(r,end.coerceAtLeast(1000),t).also { t+=it.duration } }
}

internal fun locateMoments(events:List<Moment>,points:List<RoutePoint>):List<Mark> {
    val rounds=points.groupBy {it.round}.mapValues {it.value.sortedBy {p->p.offsetMs}}
    return events.map { m ->
        val list=rounds[m.round].orEmpty()
        val idx=list.binarySearchBy(m.ms){it.offsetMs}.let {if(it<0)-it-1 else it}
        val p=listOfNotNull(list.getOrNull(idx),list.getOrNull(idx-1)).minByOrNull {kotlin.math.abs(it.offsetMs-m.ms)}
            ?.takeIf {kotlin.math.abs(it.offsetMs-m.ms)<=500}
        Mark(m,p,p?.let {GameMaps.displayArea(it.mapId,it.x,it.y) })
    }
}

internal fun moments(rows:List<PreparedRecord>,own:List<RoundEvent>,frames:List<SeatSighting>):List<Moment> {
    val result=mutableListOf<Moment>()
    rows.forEach {row->
        val e=row.event
        highlight(row)?.let {result+=Moment(e.roundIndex,e.offsetMs,it,skill=true)}
        if(row.category=="encounter" && EncounterNote.parse(e.note)?.kind!=EncounterEventKind.LEFT)
            row.players.filter {it in 1..15}.forEach {result+=Moment(e.roundIndex,e.offsetMs,"遇到 $it 号",it)}
    }
    val seen=result.map {it.round to it.seat}.toSet()
    frames.filter {it.number in 1..15}.groupBy {it.round to it.number}.filterKeys {it !in seen}.values.forEach {group->
        val f=group.minBy {it.offsetMs}
        result+=Moment(f.round,f.offsetMs,"看到 ${f.number} 号",f.number)
    }
    own.filter {it.type==EventType.MEETING_START}.distinctBy {it.roundIndex}.forEach {
        result+=Moment(it.roundIndex,it.offsetMs,"召开会议")
    }
    return result.filter {it.ms>=0 && it.round>0}.distinct().sortedWith(compareBy<Moment>{it.round}.thenBy {it.ms})
}

private fun archivedMap(context:Context,id:Long):GameMap?=runCatching {
    val manifest=File(UserDataFiles(context.filesDir).routeDirectory(id),"game_$id.json")
    val obj=JSONObject(manifest.readText())
    require(obj.getLong("gameId")==id)
    val name=obj.getString("file")
    require(name.matches(Regex("route_[a-fA-F0-9-]+[.]jsonl")))
    val file=File(manifest.parentFile,name)
    val prefs=context.getSharedPreferences("route_first_map_v1",Context.MODE_PRIVATE)
    val version="$name:${file.length()}:${file.lastModified()}:"
    val cached=prefs.getString(id.toString(),null)
    val key=if(cached!=null && cached.startsWith(version))cached.removePrefix(version) else {
        val first=file.bufferedReader().use {r->r.readLine()?.let {JSONObject(it).optString("mapId")}} ?: return@runCatching null
        prefs.edit().putString(id.toString(),version+first).apply()
        first
    }
    GameMaps.find(key)
}.getOrNull()

internal fun reportSessions(context:Context,games:List<com.gooseassist.data.db.GameEntity>,
    totals:List<com.gooseassist.data.db.GameTotals>):List<Session> {
    val roles=ServiceLocator.rolesRepository.all().associateBy {it.id}
    val index=totals.associateBy {it.gameId}

    return games.mapNotNull {g->
        val stat=index[g.id] ?: return@mapNotNull null
        if(g.endedAt==null)return@mapNotNull null
        val date=java.time.Instant.ofEpochMilli(g.startedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        val id=g.myRole
        val meetings=com.gooseassist.meeting.MeetingHistory.load(context.filesDir,g.id,g.startedAt,g.endedAt)
        Session(g.copy(myRole=id),date,roles[id]?.name,maxOf(stat.meetings,meetings.size),stat.hasSkills>0)
    }
}

internal fun summaryGames(context:Context,sessions:List<Session>,year:Int?):List<ReportGame> {
    val prefs=context.getSharedPreferences("public_settlements",Context.MODE_PRIVATE)
    val roles=ServiceLocator.rolesRepository.all().associateBy {it.id}
    val winners=roles.values.map {it.name}.toSet()+setOf("鹅","鸭","鸭子","鹅阵营","鸭阵营")
    return sessions.filter {it.game.endedAt!=null && (year==null || it.date.year==year)}.map {s->
        val id=s.game.id
        val role=roles[s.game.myRole]?.takeIf {s.role!=null}
        val map=context.getSharedPreferences("import_maps",0).getString(id.toString(),null) ?: archivedMap(context,id)?.name
        ReportGame(s.date,role?.id,role?.name,when(role?.faction){"goose"->"鹅";"duck"->"鸭";"neutral"->"中立";else->null},
            map,prefs.getString(id.toString(),null)?.takeIf {it in winners},s.meetings)
    }
}

internal fun flowColumns(games:List<ReportGame>):List<List<String>> {
    val fields=listOf<(ReportGame)->String?>({it.map},{it.role},{it.faction},{it.winner})
    return fields.map {get->
        val names=games.mapNotNull(get).groupingBy {it}.eachCount().entries.sortedByDescending {it.value}.take(5).map {it.key}
        games.map {g->get(g)?.let { if(it in names)it else "其他" } ?: "未记录"}
    }
}

/** Public settlement winner for an ended game: current pref first, then matching legacy captures. */
internal fun loadWinner(context:Context,session:Session):String? {
    val game=session.game
    val end=game.endedAt ?: return null
    val prefs=context.getSharedPreferences("public_settlements",Context.MODE_PRIVATE)
    val key=game.id.toString()
    prefs.getString(key,null)?.let {return it}
    val roles=ServiceLocator.rolesRepository.all().map {it.name}.toSet()
    val files=File(context.filesDir,"debug_sessions").listFiles().orEmpty()
        .map {File(it,"frames.jsonl")}.filter {it.isFile && it.lastModified() in end-2000..end+3600000}
    val result=files.mapNotNull {file->
        runCatching {SettlementWinner.replay(file,game.startedAt,end,roles)}.getOrNull()
    }.distinct().singleOrNull() ?: return null
    prefs.edit().putString(key,result).apply()
    return result
}
