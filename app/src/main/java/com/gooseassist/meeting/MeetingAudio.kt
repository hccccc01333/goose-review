package com.gooseassist.meeting

/** All times use the same monotonic clock. Each instance belongs to exactly one meeting. */
internal class SpeakerTimeline {
    private val hints=java.util.TreeMap<Long,Int?>()
    private val names=mutableMapOf<Int,MutableList<String>>()
    private val gap=mutableListOf<Pair<Long,List<String>>>()
    private var previous:Pair<Long,Int>?=null
    @Synchronized fun observe(ms:Long,seat:Int?,roll:Boolean=true,labels:List<com.gooseassist.capture.OcrLine> = emptyList()) {
        val number=seat?.takeIf {roll && it in 1..15}
        hints[ms]=number
        if(!roll){gap.clear();previous=null;return}
        val titles=labels.filter {
            (it.left+it.right)/2 in 885..992 && (it.top+it.bottom)/2 in 89..135 &&
                it.text.trim().length in 2..22 && ':' !in it.text && '：' !in it.text
        }.map {it.text.trim().replace('丟','丢')}.filter {it.first().isLetterOrDigit()}
            .distinctBy {it.lowercase()}
        if(number==null) {
            if(previous!=null)gap.add(ms to titles)
            return
        }
        val values=titles.map {it.removePrefix("$number ").trim()}.distinctBy {it.lowercase()}
        if(values.isNotEmpty())names.getOrPut(number){mutableListOf()}.addAll(values)
        val last=previous
        val known=name(number)
        if(last!=null && last.second==number && ms-last.first in 1..3400 &&
            known!=null && gap.isNotEmpty()) {
            val seen=gap.map {it.second}.filter {it.isNotEmpty()}
            val hits=seen.count {frame->frame.any {it.equals(known,true)}}
            val consistent=hits>0 && (hits==seen.size || hits>=2 && hits*2>=seen.size &&
                seen.all {frame->frame.any {it.equals(known,true) ||
                    known.length>=5 && it.length==known.length && it.zip(known).count {p->p.first!=p.second}==1}})
            if(consistent &&
                seen.flatten().none {candidate->names.any {(n,other)->n!=number && candidate in other}})
                gap.forEach {hints[it.first]=number}
        }
        gap.clear()
        previous=ms to number
    }
    @Synchronized fun name(seat:Int):String? {
        val votes=names[seat] ?: return null
        val ranked=votes.groupBy {it.lowercase()}.values.sortedByDescending {it.size}
        val winner=ranked.firstOrNull() ?: return null
        val second=ranked.getOrNull(1)?.size ?: 0
        if(winner.size<2 || winner.size<=second || (winner.size*2<=votes.size &&
            (winner.size<4 || winner.size<second+2 || winner.size*7<votes.size)))return null
        val text=winner.groupingBy {it}.eachCount().maxByOrNull {it.value}!!.key
        return text.takeUnless {names.any {(other,values)->other!=seat && values.any {it.equals(text,true)}}}
    }
    @Synchronized fun at(ms:Long):Int? {
        val before=hints.floorEntry(ms)
        val after=hints.higherEntry(ms)
        val nearest=listOfNotNull(before,after).minByOrNull {kotlin.math.abs(it.key-ms)} ?: return null
        val seat=nearest.value ?: return null
        // A matching prompt on each side covers a slow OCR interval. Do not
        // extend a lone observation, an interruption or an actual switch.
        if(before?.value==seat && after?.value==seat && after.key-before.key<=2600)return seat
        if(kotlin.math.abs(nearest.key-ms)>1000)return null
        val neighbors=listOfNotNull(hints.lowerEntry(nearest.key),hints.higherEntry(nearest.key))
        if(neighbors.none {it.value==seat && kotlin.math.abs(it.key-nearest.key)<=2000})return null
        // A different prompt can arrive between two captured frames.
        if(before!=null && after!=null && before.value!=after.value &&
            before.value!=null && after.value!=null && ms>before.key)return null
        return seat
    }
}

internal data class AudioPhrase(val seat:Int?,val start:Long,val end:Long,val pcm:FloatArray)
internal class MeetingAudio(private val timeline:SpeakerTimeline,private val emit:(AudioPhrase)->Unit) {
    private val samples=FloatArray(16000*10)
    private var length=0
    private var start=0L
    private var speaker:Int?=null
    private var lastVoice=0L
    private var voiced=0
    // 20 ms of mono 16 kHz PCM. Never use numbers mentioned in the audio as speaker IDs.
    fun accept(ms:Long,block:ShortArray) {
        require(block.size==320)
        val seat=timeline.at(ms)
        if(length>0 && (seat!=speaker || ms-start>=10000 || length+320>samples.size))flush()
        var energy=0.0
        for(s in block)energy+=s.toDouble()*s
        val active=energy/block.size>=180.0*180.0
        if(active){lastVoice=ms;voiced++}
        if(!active && length==0)return
        if(length==0){start=ms;speaker=seat}
        for(s in block)samples[length++]=s/32768f
        if(ms-lastVoice>=1000)flush()
    }
    fun flush() {
        if(voiced>=10)emit(AudioPhrase(speaker,start,lastVoice+20,samples.copyOf(length+3200)))
        length=0
        voiced=0
    }
}

/** A contradictory explicit self-introduction can invalidate a prompt, never reassign it. */
internal object SpeechCheck {
    private val numerals=listOf("零","一","二","三","四","五","六","七","八","九","十","十一","十二","十三","十四","十五")
    private val introduction=Regex("""(?:我是|我这边是|本人是)(1[0-5]|[1-9]|十[一二三四五]?|[一二三四五六七八九])号""")
    fun seat(candidate:Int?,text:String):Int? {
        if(candidate==null || candidate !in 1..15)return null
        val conflicts=introduction.findAll(text.replace(" ","")).any {
            val value=it.groupValues[1]
            (value.toIntOrNull() ?: numerals.indexOf(value))!=candidate
        }
        return candidate.takeUnless {conflicts}
    }
}
