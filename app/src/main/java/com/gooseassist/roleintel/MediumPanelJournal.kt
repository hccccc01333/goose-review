package com.gooseassist.roleintel

import com.gooseassist.perception.OwnIdentityLease

data class MediumFraction(val ghosts:Int,val total:Int) {
    init {require(total in 1..16 && ghosts in 0..total)}
    fun intel()=RoleIntel("medium",IntelKind.COUNT,"幽灵 $ghosts/$total",origin=IntelOrigin.SCREEN,
        metric=SkillMetric("ghost_count","幽灵数量",ghosts,total,"人",SkillScope.ROUND))
}
object MediumFractionReader {
    fun read(lines:List<String>):MediumFraction? {
        val values=lines.mapNotNull {line->
            val normalized=line.replace(" ","").trim().replace('O','0').replace('o','0').replace('I','1').replace('l','1').replace('|','1')
            val m=Regex("^(1[0-6]|[0-9])[/／](1[0-6]|[1-9])$").matchEntire(normalized) ?: return@mapNotNull null
            runCatching {MediumFraction(m.groupValues[1].toInt(),m.groupValues[2].toInt())}.getOrNull()
        }.distinct()
        return values.singleOrNull()
    }
}

/** Two independent reads; a held result panel is not another skill activation. */
class MediumPanelJournal {
    private var scope:OwnIdentityLease?=null
    private var sequence=-1L;private var at=-1L
    private var pending:Triple<MediumFraction,Long,Long>?=null
    private var emitted:Pair<MediumFraction,Long>?=null
    private var lastValue:MediumFraction?=null
    fun observe(next:OwnIdentityLease,seq:Long,sourceAt:Long,value:MediumFraction?,useToken:Long=0):RoleIntel? {
        if(next.gameId==null || sourceAt<next.roundAnchor)return null
        if(scope!=next) {
            if(scope?.gameId!=next.gameId)lastValue=null
            scope=next;sequence=-1;at=-1;pending=null;emitted=null
        }
        if(seq<=sequence || sourceAt<=at)return null
        sequence=seq;at=sourceAt
        if(value==null) {pending=null;return null}
        val key=value to useToken
        if(emitted==key)return null
        // A result held across a meeting is old until a new use or changed fraction is observed.
        if(emitted==null && lastValue==value && useToken==0L)return null
        val old=pending;pending=Triple(value,useToken,sourceAt)
        if(old==null || old.first!=value || old.second!=useToken || sourceAt-old.third !in 80..1200)return null
        emitted=key;lastValue=value
        return value.intel()
    }
}
