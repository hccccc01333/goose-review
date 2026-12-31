package com.gooseassist.assist

import com.gooseassist.util.TimeFmt

/** A turn prompt identifies the order only. Never attribute text by its nearest prompt. */
internal data class MeetingSpeechLog(val order:List<Int>,val phrases:List<String>,
                                     val bySeat:Map<Int,List<String>> = emptyMap()) {
    val empty get()=order.isEmpty() && phrases.isEmpty()
    val sequence get()=order.joinToString(" → ")
    companion object {
        private val prompt=Regex("""^(1[0-5]|[1-9])号\s*轮到发言.*""")
        fun read(round:Int,events:List<RoundEvent>):MeetingSpeechLog {
            val rows=events.filter { it.roundIndex==round }
            val bell=rows.firstOrNull {it.type==EventType.MEETING_START}?.wallClock
            // MEETING_END is normally filed under the next action round. A previous
            // round's close must never truncate this meeting before it even opens.
            val end=bell?.let { start ->
                events.filter { it.roundIndex in round..round+1 && it.wallClock>start &&
                    (it.type==EventType.MEETING_END || it.type==EventType.GAME_END) }.minOfOrNull {it.wallClock}
            }
            val order=mutableListOf<Int>()
            val phrases=mutableListOf<String>()
            val seen=mutableSetOf<String>()
            val bySeat=mutableMapOf<Int,MutableList<String>>()
            for(e in rows.sortedBy { it.wallClock }) {
                if(bell!=null && e.wallClock<bell || end!=null && e.wallClock>end)continue
                if(e.sourceEventId?.let { !seen.add(it) }==true)continue
                when(e.type) {
                    EventType.SPEECH -> {
                        val seat=prompt.matchEntire(e.note.trim())?.groupValues?.get(1)?.toInt() ?: continue
                        if(order.lastOrNull()!=seat)order+=seat
                    }
                    EventType.TRANSCRIPT -> {
                        val note=e.note.trim()
                        if(note.isEmpty())continue
                        val time=bell?.let {TimeFmt.mmss(e.wallClock-it)+"  "}.orEmpty()
                        phrases+=time+note
                        SpeakerStatements.attributed(note)?.let { (seat,text) ->
                            bySeat.getOrPut(seat){mutableListOf()}+=text
                        }
                    }
                    else -> Unit
                }
            }
            return MeetingSpeechLog(order,phrases,bySeat)
        }
    }
}
