package com.gooseassist.roleintel

import com.gooseassist.capture.OcrLine

/** A changing objective counter is evidence of progress, not a guessed skill target. */
internal class CuckooProgress {
    private val objective=Regex("""^[|]?职[责贵責][:：]产下.{1,8}的蛋[(（]([0-9]{1,2})/([1-9][0-9]?)[)）]$""")
    private var gameId=0L
    private var lastAt=-1L
    private var pending:Pair<Int,Int>?=null
    private var published:Pair<Int,Int>?=null

    fun observe(game:Long,at:Long,width:Int,lines:List<OcrLine>):RoleIntel? {
        if(game<=0 || width<=0)return null
        if(gameId!=game) {gameId=game;lastAt=-1;pending=null;published=null}
        if(at<=lastAt)return null
        val value=lines.mapNotNull { line ->
            if(line.left !in 0..width/5 || line.top !in 0..width/10)return@mapNotNull null
            val match=objective.matchEntire(line.text.replace(" ","")) ?: return@mapNotNull null
            val n=match.groupValues[1].toInt()
            val total=match.groupValues[2].toInt()
            if(n>total || published?.second?.let { it!=total }==true)null else n to total
        }.distinct().singleOrNull() ?: return null
        val verified=pending==value && at-lastAt in 250..6500
        pending=value
        lastAt=at
        if(!verified || value==published)return null
        published=value
        return RoleIntel("cuckoo",IntelKind.PROGRESS,"产蛋进度 ${value.first}/${value.second}",
            origin=IntelOrigin.SCREEN,metric=SkillMetric("eggs","产蛋进度",value.first,value.second,"枚",SkillScope.GAME))
    }
}
