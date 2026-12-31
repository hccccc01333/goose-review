package com.gooseassist.review

import kotlin.math.roundToInt

internal const val MAX_RECORD_MS=90*60*1000L
internal const val FRAME_GAP_MS=600L

internal fun captureSize(width:Int,height:Int):Pair<Int,Int> {
    require(width>0 && height>0)
    val factor=minOf(1.0,2560.0/maxOf(width,height),kotlin.math.sqrt(4096000.0/(width.toDouble()*height)))
    return (width*factor).roundToInt().coerceAtLeast(1) to (height*factor).roundToInt().coerceAtLeast(1)
}

// The local reviewer, settings and notification shade must not become evidence.
internal fun gameplayText(lines:List<String>):Boolean {
    val text=lines.joinToString(" ")
    if(listOf("对局手记","启动记录","结束记录","复盘时间线","导入对局","身份标注","GOOSECLUB").any {it in text})return false
    val hud=hasActionHud(lines) && listOf("淘汰","任务","阵营","破坏","存活","技能","鹅","鸭").any {it in text}
    val card=listOf("你的角色","你的身份","获胜条件","你是").any {it in text} &&
        listOf("阵营","鹅","鸭","中立","职责").any {it in text}
    val discussion=meetingScreen(lines) && listOf("发言","投票","轮麦","弃票","讨论").any {it in text}
    val result=("对局奖励" in text || "全场最佳" in text || "获胜" in text) &&
        listOf("再来一局","阵营","经典","轮抽","全场最佳","对局奖励","获胜").count {it in text}>=2
    return hud || card || discussion || result || chapelScreen(text) || ("对局奖励" in text && "复盘" in text)
}

internal class SettlementGate {
    private var hits=0
    private var start=0L
    fun observe(at:Long,aligned:Boolean):Boolean {
        if(!aligned){hits=0;return false}
        if(hits++==0)start=at
        return hits>=3 && at-start>=1600
    }
}

internal fun canKeepShot(bytes:Long,free:Long,priority:Boolean):Boolean =
    free>=128L*1024*1024 && bytes<(if(priority)144L else 120L)*1024*1024

internal fun safeShotName(value:String)=Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg").matches(value)

// Strict fallback: only explicit seat labels in the play field, never a bare number or a timer.
internal fun visibleNumbers(boxes:List<com.gooseassist.capture.OcrLine>,width:Int,height:Int):List<Int> {
    if(width<=0 || height<=0)return emptyList()
    val seat=Regex("""^([1-9]|1[0-5])号(?:玩家)?$""")
    return boxes.mapNotNull { b ->
        val x=(b.left+b.right)*.5f/width
        val y=(b.top+b.bottom)*.5f/height
        if(x !in .16f.. .84f || y !in .18f.. .82f)return@mapNotNull null
        seat.matchEntire(b.text.replace(" ",""))?.groupValues?.get(1)?.toIntOrNull()
    }.distinct().sorted()
}
