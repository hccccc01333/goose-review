package com.gooseassist.assist

import com.gooseassist.data.UserDataFiles

import android.content.Context
import com.gooseassist.capture.OcrLine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow

internal data class ResultPlayer(val gameId:Long,val seat:Int,val nickname:String?,val roleId:String?,val role:String?,
    val firstSeenMs:Map<Int,Long> = emptyMap(),val candidateName:String?=null) {
    val displayName get()=nickname ?: candidateName?.let {"$it（待确认）"}
}

/** Only the three-column classic results grid. Never interpret badge-like OCR prefixes as seats. */
internal class SettlementRoster(private val gameId:Long,private val roles:Map<String,String>) {
    val meetingNames=com.gooseassist.meeting.MeetingCardNames()
    private val hints=mutableMapOf<Int,MutableSet<String>>()
    private val firstSeen=mutableMapOf<Pair<Int,String>,MutableMap<Int,Long>>()
    fun plate(seat:Int?,name:String?,self:Int?,round:Int,offset:Long) {
        hint(seat,name)
        if(self==null || self !in 1..15 || seat==null || seat==self || name==null ||
            name !in hints[seat].orEmpty() || round !in 1..100 || offset<0)return
        val seen=firstSeen.getOrPut(seat to name){mutableMapOf()}
        seen[round]=minOf(offset,seen[round] ?: Long.MAX_VALUE)
    }
    private val showcase=mutableMapOf<String,MutableList<String>>()
    private var lastShowcase=-1L
    fun observeShowcase(sequence:Long,width:Int,boxes:List<OcrLine>):List<ResultPlayer> {
        if(sequence<=lastShowcase)return emptyList()
        lastShowcase=sequence
        WinnerShowcase.pairs(boxes,width,roles.keys).forEach {(name,job)->
            showcase.getOrPut(name){mutableListOf()}.add(job)
        }
        return showcase.mapNotNull {(name,votes)->
            val normalized=name.lowercase()
            val seat=hints.filterValues {values->values.any {it.replace('丟','丢').lowercase()==normalized}}
                .keys.singleOrNull() ?: return@mapNotNull null
            val observed=hints.getValue(seat).filter {it.replace('丟','丢').lowercase()==normalized}
            val display=observed.singleOrNull() ?: observed.singleOrNull {it==name} ?: return@mapNotNull null
            val job=vote(votes) ?: return@mapNotNull null
            ResultPlayer(gameId,seat,display,roles[job],job,firstSeen[seat to display].orEmpty().toMap())
        }.groupBy {it.seat}.values.mapNotNull {it.singleOrNull()}
    }
    private val names=mutableMapOf<Int,MutableList<String>>()
    private val jobs=mutableMapOf<Int,MutableList<String>>()
    private var last=-1L
    private var size=0
    private var frames=0
    private val mode=Regex("""经典[-·—一]?(\d{1,2})人""")
    fun hint(seat:Int?,name:String?) {
        if(seat==null || seat !in 1..15 || name==null || name.length !in 2..24 || name=="null")return
        val set=hints.getOrPut(seat){mutableSetOf()}
        if(set.size<32)set.add(name.trim())
    }

    private fun vote(values:List<String>?):String? {
        val counts=values.orEmpty().groupingBy {it}.eachCount()
        return counts.filterValues {it>=2 && it*2>values.orEmpty().size}.keys.singleOrNull()
    }

    // Keep uncertain OCR separate from verified player identities.
    private fun candidate(values:List<String>?):String? {
        val ranked=values.orEmpty().groupingBy {it}.eachCount().entries.sortedByDescending {it.value}
        val best=ranked.firstOrNull() ?: return null
        return best.key.takeIf {best.value>=3 && best.value>(ranked.getOrNull(1)?.value ?: 0)}
    }

    fun observe(sequence:Long,width:Int,boxes:List<OcrLine>):List<ResultPlayer>? {
        if(sequence<=last || width<=0 || frames>=24)return null
        val lines=boxes.map {it.text}
        if(!SettlementPage.hasRoster(lines) || !SettlementPage.aligned(boxes,width))return null
        val count=lines.mapNotNull {mode.find(it.replace(" ",""))?.groupValues?.get(1)?.toIntOrNull()}.singleOrNull() ?: return null
        if(count !in 5..15 || size!=0 && count!=size)return null
        val cells=mutableMapOf<Int,MutableSet<String>>()
        val labels=mutableMapOf<Int,MutableSet<String>>()
        for(box in boxes) {
            val x=box.left*1280.0/width
            val y=box.top*1280.0/width
            val col=((x-460)/246).toInt()
            val row=((y-84)/81).toInt()
            val seat=row*3+col+1
            if(row !in 0..4 || col !in 0..2 || seat !in 1..count)continue
            val dx=x-460-col*246
            val dy=y-97-row*81
            val text=box.text.trim()
            if(abs(dy)<=10 && dx in 50.0..160.0) {
                val raw=text.replaceFirst(Regex("""^[-(]+(?=[@©①-⑳])"""),"")
                    .replaceFirst(Regex("""^[①-⑳0O]。\s*"""),"").replaceFirst(Regex("""^(?:[O0-9][)]?\s+|[(:.]*[@©①-⑳]\)?|[O0](?=[一-龥]))\s*"""),"")
                val name=hints[seat].orEmpty().singleOrNull {
                    raw.replace(" ","")==it || raw.replace(" ","")=="O"+it
                } ?: raw
                if(name.length in 1..24 && name !in setOf("已离开","逃跑"))cells.getOrPut(seat){mutableSetOf()}.add(name)
            } else if(dy in 15.0..36.0 && dx in 4.0..143.0) {
                val role=SettlementRoleText.match(text,roles.keys) ?: continue
                labels.getOrPut(seat){mutableSetOf()}.add(role)
            }
        }
        if(cells.size<count/2 || labels.size<2)return null
        last=sequence
        size=count
        frames++
        cells.forEach {(seat,set)->set.singleOrNull()?.let { names.getOrPut(seat){mutableListOf()}.add(it) }}
        labels.forEach {(seat,set)->set.singleOrNull()?.let { jobs.getOrPut(seat){mutableListOf()}.add(it) }}
        return result()
    }

    fun completeGrid(rows:List<ResultPlayer>):List<ResultPlayer> {
        if(rows.isEmpty())return rows
        val known=rows.associateBy {it.seat}
        return (1..size).map {known[it] ?: ResultPlayer(gameId,it,null,null,null)}
    }
    // Use only explicitly aligned result rows. Do not assume a meeting claim identifies a player.
    fun imported():List<ResultPlayer> {
        fun stable(values:List<String>?):String? {
            val groups=values.orEmpty().groupingBy {it}.eachCount()
            return groups.entries.singleOrNull {it.value*2>values.orEmpty().size}?.key
        }
        return (1..size).map { seat->
            val role=stable(jobs[seat])
            ResultPlayer(gameId,seat,stable(names[seat]),roles[role],role)
        }
    }
    fun result():List<ResultPlayer> {
        val verified=meetingNames.verified()
        val stable=names.mapValues {(seat,values)->
            val confirmed=verified[seat]
            vote(values.map { raw ->
                if(confirmed!=null && raw.trimEnd(',', '，')==confirmed)confirmed else raw
            })
        }
        verified.forEach { (seat,name) -> hint(seat,name) }
        val anchors=stable.mapNotNull {(seat,name)->
            if(name==null || stable.values.count {it==name}!=1)null
            else {
                val candidates=hints.filterValues {name in it}.keys.toMutableSet()
                if(meetingNames.confirms(seat,name))candidates.add(seat)
                candidates.singleOrNull()?.let {seat to it}
            }
        }
        if(anchors.size<2 || anchors.any {it.first!=it.second})return emptyList()
        return (1..size).mapNotNull {seat->
            val name=stable[seat] ?: verified[seat]?.takeIf { value ->
                stable.values.none { it==value } && (names[seat].isNullOrEmpty() || value in names[seat].orEmpty())
            }
            val role=vote(jobs[seat]) ?: name?.takeIf {stable.values.count {n->n==name}==1}?.let {vote(showcase[it])}
            val possible=if(name==null)candidate(names[seat]) else null
            if(name==null && role==null && possible==null)null else ResultPlayer(gameId,seat,name,roles[role],role,
                if(name!=null && stable.values.count {it==name}==1)firstSeen[seat to name].orEmpty().toMap() else emptyMap(),possible)
        }
    }

    /** No result page (e.g. early exit). Keep candidates separate from verified
     * roles and settlement identities, and never invent the missing grid size. */
    fun meetingCandidates()=meetingNames.verified().map { (seat,name)->
        ResultPlayer(gameId,seat,null,null,null,candidateName=name)
    }.sortedBy {it.seat}

    fun replay(file:File,start:Long,end:Long):List<ResultPlayer> {
        var active=false
        var closed=false
        var previousIdle:Long?=null
        var previousAction:Long?=null
        file.useLines {stream->
            for(line in stream) {
                val f=runCatching {JSONObject(line)}.getOrNull() ?: continue
                val wall=f.optLong("wallClock")
                if(wall<start-2500)continue
                if(wall>end+60000)break
                val before=f.optString("phaseBefore")
                val after=f.optString("phaseAfter")
                // A fast transition may complete between two slow OCR samples.
                // Still require a nearby idle sample and the exact saved start/end anchors.
                val adjacentStart=before=="ROUND" && after=="ROUND" &&
                    previousIdle?.let { wall-it in 1..2500 }==true && f.optInt("round")==1
                previousIdle=wall.takeIf {after=="IDLE"}
                if((before=="IDLE" && after=="ROUND") || adjacentStart) {
                    if(closed)break
                    if(active || abs(wall-start)>(if(adjacentStart) 2000 else 1500))return emptyList()
                    active=true
                }
                if(!active)continue
                // A fast transition can also close the game between two OCR reads.
                // Require adjacent samples straddling this database end, never a later lobby.
                val adjacentEnd=after=="IDLE" && before=="IDLE" && wall-end in 0..2000 &&
                    previousAction?.let {end-it in 0..2000 && wall-it in 1..2500}==true
                if(after=="ROUND" || after=="MEETING")previousAction=wall
                if(!closed && (adjacentEnd || before in setOf("MEETING","ROUND") && after in setOf("IDLE","ENDED"))) {
                    if(abs(wall-end)>2000)return emptyList()
                    closed=true
                }
                if(!closed) {
                    if(after=="MEETING" && f.optBoolean("stateOcrRefreshed") && f.optBoolean("recordingEnabled")) {
                        val raw=f.optJSONArray("stateOcr") ?: continue
                        val board=(0 until raw.length()).mapNotNull { i ->
                            val entry=raw.optJSONObject(i) ?: return@mapNotNull null
                            val box=entry.optJSONArray("box") ?: return@mapNotNull null
                            OcrLine(entry.optString("text"),box.optInt(0),box.optInt(1),box.optInt(2),box.optInt(3))
                        }
                        meetingNames.observe(f.optLong("captureSequence"),minOf(1280,f.optInt("imageWidth")),board)
                        continue
                    }
                    hint(f.optInt("selfNumber"),f.optString("selfName"))
                    if(before!="ROUND" || after!="ROUND" || !f.optBoolean("timerRunning") ||
                        !f.optBoolean("recordingEnabled") || f.optBoolean("modalBlocked") || f.optBoolean("mapObscured"))continue
                    val plates=f.optJSONArray("plates") ?: continue
                    for(i in 0 until plates.length())plates.optJSONObject(i)?.let {
                        plate(it.optInt("number"),it.optString("name"),f.optInt("selfNumber"),f.optInt("round"),f.optLong("timerMs",-1))
                    }
                } else if(f.optBoolean("stateOcrRefreshed")) {
                    val items=f.optJSONArray("stateOcr") ?: continue
                    val boxes=(0 until items.length()).mapNotNull {i->
                        val entry=items.optJSONObject(i) ?: return@mapNotNull null
                        val b=entry.optJSONArray("box") ?: return@mapNotNull null
                        OcrLine(entry.optString("text"),b.optInt(0),b.optInt(1),b.optInt(2),b.optInt(3))
                    }
                    observe(f.optLong("captureSequence"),minOf(1280,f.optInt("imageWidth")),boxes)
                }
            }
        }
        if(!closed)return emptyList()
        return completeGrid(result()).ifEmpty { meetingCandidates() }
    }
}

/** Preserve existing roles, including corrections made on versions without a source flag. */
internal object RosterMerge {
    fun fill(saved:List<ResultPlayer>,incoming:List<ResultPlayer>):List<ResultPlayer> {
        val bySeat=saved.associateBy {it.seat}.toMutableMap()
        for(next in incoming) {
            val old=bySeat[next.seat]
            if(old==null){bySeat[next.seat]=next;continue}
            require(old.gameId==next.gameId)
            if(old.nickname!=null && next.nickname!=null && old.nickname!=next.nickname)continue
            val keep=old.roleId!=null || old.role!=null
            bySeat[next.seat]=old.copy(nickname=old.nickname ?: next.nickname,
                candidateName=old.candidateName ?: next.candidateName,
                firstSeenMs=next.firstSeenMs+old.firstSeenMs,
                roleId=if(keep)old.roleId else next.roleId,role=if(keep)old.role else next.role)
        }
        return bySeat.values.sortedBy {it.seat}
    }
}

internal object LocalRoster {
    /** 结算名单或结算原图变化时递增；页面用它在 OCR 稍后落盘时刷新档案与分享卡。 */
    val revision=MutableStateFlow(0L)
    private fun prefs(context:Context)=context.getSharedPreferences("match_rosters",Context.MODE_PRIVATE)
    fun forget(context:Context,id:Long) {
        SettlementPage.forget(context,id)
        prefs(context).edit().remove(id.toString()).remove("grid_$id").apply()
        revision.value=revision.value+1
    }
    @Synchronized fun save(context:Context,id:Long,rows:List<ResultPlayer>) {
        store(context,id,RosterMerge.fill(raw(context,id).orEmpty(),rows))
    }
    @Synchronized fun fillGrid(context:Context,id:Long,count:Int,rows:List<ResultPlayer>) {
        require(count in 5..15 && rows.all {it.gameId==id && it.seat in 1..count})
        store(context,id,RosterMerge.fill(raw(context,id).orEmpty(),rows),count)
    }
    private fun store(context:Context,id:Long,rows:List<ResultPlayer>,count:Int?=null) {
        val data=JSONArray()
        rows.forEach {r->require(r.gameId==id)
            data.put(JSONObject().put("gameId",id).put("seat",r.seat).put("nickname",r.nickname).put("candidateName",r.candidateName)
                .put("firstSeenMs",JSONObject(r.firstSeenMs.mapKeys { it.key.toString() }))
                .put("roleId",r.roleId).put("role",r.role))}
        val value=data.toString()
        val p=prefs(context)
        if(p.getString(id.toString(),null)==value && (count==null || p.getInt("grid_$id",0)==count))return
        val editor=p.edit().putString(id.toString(),value)
        if(count!=null)editor.putInt("grid_$id",count)
        editor.apply()
        revision.value=revision.value+1
    }
    @Synchronized fun updateRole(context:Context,id:Long,seat:Int,roleId:String?,roleName:String?) {
        val rows=raw(context,id).orEmpty().toMutableList()
        val index=rows.indexOfFirst {it.seat==seat}
        if(index>=0)rows[index]=rows[index].copy(roleId=roleId,role=roleName)
        else rows+=ResultPlayer(id,seat,null,roleId,roleName)
        store(context,id,rows.sortedBy {it.seat})
    }
    @Synchronized fun read(context:Context,id:Long):List<ResultPlayer>? {
        // Keep the original entry on disk, including any manual notes outside the confirmed grid.
        val limit=prefs(context).getInt("grid_$id",15)
        return raw(context,id)?.filter {it.seat in 1..limit}
    }
    private fun raw(context:Context,id:Long):List<ResultPlayer>? {
        val data=JSONArray(prefs(context).getString(id.toString(),null) ?: return null)
        return (0 until data.length()).map {i->
            val r=data.getJSONObject(i)
            require(r.getLong("gameId")==id)
            fun field(key:String)=r.optString(key).ifBlank {null}
            val times=r.optJSONObject("firstSeenMs") ?: return null
            ResultPlayer(id,r.getInt("seat"),field("nickname"),field("roleId"),field("role"),
                times.keys().asSequence().associate {it.toInt() to times.getLong(it)},field("candidateName"))
        }
    }
    /** Reads the saved settlement roster first; for older games only, replays a matching capture archive. */
    fun resolve(context:Context,id:Long,startedAt:Long,endedAt:Long?,rolesByName:Map<String,String>):List<ResultPlayer> {
        val cached=read(context,id).orEmpty()
        val end=endedAt ?: return cached
        if(cached.size>=5 && cached.all {it.nickname!=null && it.roleId!=null})return cached
        val key="archive_v7_${id}_$end"
        if(prefs(context).getBoolean(key,false))return cached
        val meetings=com.gooseassist.meeting.MeetingSessionStore.load(UserDataFiles(context.filesDir).meetings,id)
        val found=File(context.filesDir,"debug_sessions").listFiles().orEmpty()
            .map {File(it,"frames.jsonl")}
            .filter {it.isFile && it.lastModified() in end-2000..end+3600000}
            .map {file->
                val reader=SettlementRoster(id,rolesByName)
                meetings.forEach {record->record.observedSeatNames.forEach { (seat,name)->reader.hint(seat,name) }}
                reader.replay(file,startedAt,end)
            }
            .filter {it.isNotEmpty()}.distinct().singleOrNull().orEmpty()
        synchronized(this) {
            val current=read(context,id).orEmpty()
            if(found.isEmpty())return current
            val prior=current.associateBy {it.seat}
            val merged=found.map {fresh->
                val old=prior[fresh.seat] ?: return@map fresh
                if(old.nickname!=null && fresh.nickname!=null && old.nickname!=fresh.nickname)return@map old
                old.copy(nickname=old.nickname ?: fresh.nickname,
                    candidateName=old.candidateName ?: fresh.candidateName,
                    roleId=old.roleId ?: fresh.roleId,role=old.role ?: fresh.role,
                    firstSeenMs=fresh.firstSeenMs+old.firstSeenMs)
            }+current.filter {old->found.none {it.seat==old.seat}}
            val ordered=merged.sortedBy {it.seat}
            if(ordered!=current)save(context,id,ordered)
            prefs(context).edit().putBoolean(key,true).apply()
            return read(context,id).orEmpty()
        }
    }
}
