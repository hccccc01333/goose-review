package com.gooseassist.assist

import java.io.File
import org.json.JSONObject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

data class SeatSighting(val round: Int,val offsetMs: Long,val number: Int,val spatial: SpatialEvidence,
    val sameFrame: List<Int>? = null, val togetherMs: Map<Int,Long> = emptyMap()) {
    fun json()=JSONObject().put("round",round).put("offsetMs",offsetMs).put("number",number).put("spatial",spatial.json()).apply {
        sameFrame?.let { put("with",org.json.JSONArray(it)) }
        if(togetherMs.isNotEmpty())put("togetherMs",JSONObject(togetherMs.mapKeys { it.key.toString() }))
    }
    companion object {fun read(j: JSONObject): SeatSighting?=runCatching {
        val spatial=SpatialEvidence.read("\n@spatial:"+j.getJSONObject("spatial")) ?: return null
        SeatSighting(j.getInt("round"),j.getLong("offsetMs"),j.getInt("number"),spatial,
            j.optJSONArray("with")?.let { a -> (1..15).filter { n -> (0 until minOf(15,a.length())).any { a.optInt(it)==n } } },
            j.optJSONObject("togetherMs")?.let { o -> (1..15).associateWith { o.optLong(it.toString()) }.filterValues { it in 1..j.getLong("offsetMs") } }.orEmpty()).takeIf {it.round>0 && it.number in 1..15 && it.offsetMs>=0}
    }.getOrNull()}
}

/** One sample per second plus each final visible source frame. No event-log spam. */
class ReviewJournal(routeFile: File) {
    private val file=File(routeFile.parentFile,"sightings_"+routeFile.name.removePrefix("route_").removeSuffix(".jsonl")+".jsonl")
    private val queue=Channel<SeatSighting>(256)
    private val latest=mutableMapOf<Pair<Int,Int>,SeatSighting>();private val written=mutableMapOf<Pair<Int,Int>,Long>()
    private val history=ArrayDeque<SeatSighting>()
    init {CoroutineScope(SupervisorJob()+Dispatchers.IO).launch {file.bufferedWriter().use {out->
        for(s in queue) {out.append(s.json().toString()).append('\n');out.flush()}
    }}}
    private val visibility = FrameVisibility()
    fun observeFrame(round:Int, at:Long, seats:Set<Int>, spatial:(Int)->SpatialEvidence) {
        visibility.frame(round,at,seats)
        for(n in seats) observe(SeatSighting(round,at,n,spatial(n),seats.filter { it!=n }.sorted(),visibility.totals(n)))
        departed(round,at,seats)
    }
    fun recover(row:SeatSighting):Boolean {
        val key=row.round to row.number
        if(!row.spatial.recovered || row.spatial.image==null || key in latest || key in written)return false
        write(row)
        return key in written
    }
    fun observe(row: SeatSighting) {
        val key=row.round to row.number;val old=latest[key]
        if(old!=null && row.offsetMs<=old.offsetMs)return
        val current=row
        latest[key]=current
        // A group may disperse between the regular one-second samples. Preserve the
        // newly observed combination on one actual frame, never stitch across gaps.
        val gap=row.offsetMs-(written[key] ?: -1000)
        val joined=gap>=180 && !row.sameFrame.isNullOrEmpty() &&
            row.sameFrame.any {it !in old?.sameFrame.orEmpty()}
        if(gap>=1000 || joined)write(current)
    }
    fun departed(round: Int,offsetMs: Long,visible: Set<Int>) {
        latest.values.filter {it.round==round && it.number !in visible && offsetMs-it.offsetMs>=300}.forEach(::write)
    }
    private fun write(row: SeatSighting) {
        val key=row.round to row.number;if((written[key] ?: -1)>=row.offsetMs)return
        if(queue.trySend(row).isSuccess) {written[key]=row.offsetMs;history.addLast(row);while(history.size>30000)history.removeFirst()}
    }
    fun snapshot()=(history.toList()+latest.values).distinctBy {Triple(it.round,it.offsetMs,it.number)}
    fun flush() {latest.values.forEach(::write)}
    fun close() {flush();queue.close()}
}
