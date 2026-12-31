package com.gooseassist.assist

data class CombatNote(val kind: String,val subject: String,val area: String,val evidence: String) {
    fun format()="【$kind】$subject · $area · $evidence"
    companion object {
        fun parse(note: String): CombatNote? {
            val kind=when {note.startsWith("【出刀】")->"出刀";note.startsWith("【尸体】")->"尸体";else->return null}
            val p=SpatialEvidence.text(note).removePrefix("【$kind】").split(" · ",limit=3)
            return CombatNote(kind,p[0],p.getOrElse(1){"位置未确认"},p.getOrElse(2){""})
        }
    }
}

/** Explicit own-success toast, never a ready button or cooldown reset. */
object OwnKillToast {
    fun target(lines: List<String>): Int? {
        val targets=lines.map {it.replace(" ","")}.mapNotNull {
            // The observed small game font sometimes yields 側 for 倒 in ML Kit.
            Regex("你[击擊][倒側侧]了(0?[1-9]|1[0-5])号").find(it)?.groupValues?.get(1)?.toIntOrNull()
        }.distinct()
        return targets.singleOrNull()
    }
}

class CombatEvidenceTracker {
    private val lastKill=mutableMapOf<Int,Long>()
    private data class Body(var x: Float,var y: Float,var lastAt: Long,var sequence: Long,var frames: Int=1,var emitted: Boolean=false)
    private val bodies=mutableListOf<Body>()
    private var lastSequence=-1L
    private var lastAt=Long.MIN_VALUE
    fun ownKill(atMs: Long,target: Int): Boolean {
        if(atMs-(lastKill[target] ?: Long.MIN_VALUE/2)<8000)return false
        lastKill[target]=atMs;return true
    }
    fun corpses(sequence: Long,atMs: Long,positions: List<Pair<Float,Float>>): List<Pair<Float,Float>> {
        if(sequence<=lastSequence || atMs<=lastAt)return emptyList()
        val previousSequence=lastSequence;lastSequence=sequence;lastAt=atMs
        bodies.removeAll {atMs-it.lastAt>20000};val used=mutableSetOf<Body>();val emitted=mutableListOf<Pair<Float,Float>>()
        for((x,y) in positions) {
            val b=bodies.filter {it !in used && kotlin.math.hypot((it.x-x).toDouble(),(it.y-y).toDouble())<
                if(atMs-it.lastAt<=700).06 else .05}
                .minByOrNull {kotlin.math.hypot((it.x-x).toDouble(),(it.y-y).toDouble())}
            val track=b ?: Body(x,y,atMs,sequence).also {bodies+=it}
            if(b!=null)track.frames=if(b.sequence==previousSequence && atMs-b.lastAt in 1..700)track.frames+1 else 1
            track.x=x;track.y=y;track.lastAt=atMs;track.sequence=sequence;used+=track
            if(track.frames>=2 && !track.emitted) {track.emitted=true;emitted+=x to y}
        }
        return emitted
    }
    fun reset() {lastKill.clear();bodies.clear();lastSequence=-1;lastAt=Long.MIN_VALUE}
}
