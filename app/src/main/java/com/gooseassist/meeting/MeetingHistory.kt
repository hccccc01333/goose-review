package com.gooseassist.meeting

import com.gooseassist.data.UserDataFiles

import com.gooseassist.capture.OcrLine
import java.io.File
import org.json.JSONObject
import kotlin.math.abs

/** Read-only projection. Never write reconstructed turns into the live meeting archive. */
internal object MeetingHistory {
    const val REPLAY="archived_screen_ocr"
    private data class Key(val path:String,val length:Long,val modified:Long,val id:Long,val start:Long,val end:Long)
    private val cache=object:LinkedHashMap<Key,List<MeetingSessionRecord>>(16,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Key,List<MeetingSessionRecord>>)=size>20
    }
    private fun read(file:File,id:Long,start:Long,end:Long):List<MeetingSessionRecord> {
        val key=Key(file.path,file.length(),file.lastModified(),id,start,end)
        synchronized(cache){cache[key]?.let {return it}}
        val records=file.useLines {replay(it,id,start,end)}
        synchronized(cache){cache[key]=records}
        return records
    }

    fun load(root:File,id:Long,start:Long,end:Long?):List<MeetingSessionRecord> {
        val live=MeetingSessionStore.load(UserDataFiles(root).meetings,id)
        if(end==null || end<=start)return live
        val matches=File(root,"debug_sessions").listFiles().orEmpty().asSequence()
            .map {File(it,"frames.jsonl")}.filter {it.isFile && it.lastModified() in end-2000..end+3600000}
            .mapNotNull {file->runCatching {read(file,id,start,end)}.getOrNull()?.takeIf {it.isNotEmpty()}}
            .take(2).toList().singleOrNull() ?: return live
        val recovered=matches.associateBy {it.scope.meetingIndex}
        val original=live.associateBy {it.scope.meetingIndex}
        return (original.keys+recovered.keys).sorted().map {index->
            val saved=original[index] ?: return@map recovered.getValue(index)
            val replayed=recovered[index]
            if(saved.allTurns().isEmpty() && replayed!=null && replayed.allTurns().isNotEmpty())
                saved.copy(turns=replayed.turns,source=REPLAY)
            else saved
        }
    }

    fun replay(lines:Sequence<String>,id:Long,start:Long,end:Long):List<MeetingSessionRecord> {
        var active=false
        val trackers=mutableMapOf<Int,MeetingSessionTracker>()
        var rawRound=0
        var round=0
        var origin=0L
        var ballotAt:Long?=null
        for(line in lines) {
            val f=JSONObject(line)
            val wall=f.optLong("wallClock")
            if(wall<start-1500)continue
            if(wall>end+2000)break
            val before=f.optString("phaseBefore")
            val after=f.optString("phaseAfter")
            if(before=="IDLE" && after=="ROUND") {
                if(active || abs(wall-start)>1500)return emptyList()
                active=true
            }
            if(!active)continue
            if(before in setOf("ROUND","MEETING") && after in setOf("IDLE","ENDED")) {
                if(abs(wall-end)>2000)return emptyList()
                return trackers.values.mapNotNull {it.finalRecord()?.copy(source=REPLAY)}
                    .filter {it.allTurns().isNotEmpty() || it.opening!=null || it.vote!=null || it.outcome!=null}
            }
            if(after!="MEETING" || !f.optBoolean("recordingEnabled"))continue
            val observed=f.optInt("round")
            if(observed !in 1..99 || observed<rawRound)continue
            val at=f.optLong("captureElapsedMs",wall)
            if(observed!=rawRound) {
                rawRound=observed
                round=maxOf(round+1,observed)
                origin=at
                ballotAt=null
            }
            if(!f.optBoolean("stateOcrRefreshed") || at<origin)continue
            val seq=f.optLong("captureSequence")
            val raw=f.optJSONArray("stateOcr") ?: continue
            val boxes=(0 until raw.length()).mapNotNull {i->
                val item=raw.optJSONObject(i) ?: return@mapNotNull null
                val b=item.optJSONArray("box") ?: return@mapNotNull null
                OcrLine(item.optString("text"),b.optInt(0),b.optInt(1),b.optInt(2),b.optInt(3))
            }
            fun parse()=MeetingOcrParser.parse(boxes,f.optInt("imageWidth"),f.optInt("imageHeight"),
                ParseContext(selfSeat=f.optInt("selfNumber").takeIf {it in 1..15},frameSeq=seq,atMs=at-origin))
            var obs=parse()
            if(obs.occluded || obs.phase==MeetingPhase.UNKNOWN)continue
            // Older captures sometimes stayed in MEETING across a whole movement phase.
            if(obs.phase in setOf(MeetingPhase.BALLOT_REVEAL,MeetingPhase.RESULT))ballotAt=at
            if(ballotAt?.let {at-it>=5000}==true &&
                obs.phase in setOf(MeetingPhase.OPENING,MeetingPhase.ROLL_CALL)) {
                round++
                origin=at
                ballotAt=null
                obs=parse()
            }
            trackers.getOrPut(round){MeetingSessionTracker()}.observe(MeetingScope(id,round),obs,at-origin,seq)
        }
        return emptyList()
    }
}
