package com.gooseassist.assist

import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** A victory banner names the winning side, not necessarily the local player. */
class SettlementWinner(private val roles:Set<String>) {
    private var lastSequence=-1L
    private var lastAt=-1L
    private var candidate:String?=null
    private var anchored=false
    private var emitted=false

    fun observe(sequence:Long,at:Long,lines:List<String>):String? {
        if(emitted || sequence<=lastSequence || at<=lastAt)return null
        lastSequence=sequence
        val name=banner(lines)?.takeIf { it in roles || it in setOf("鹅","鸭","鸭子","鹅阵营","鸭阵营") } ?: return null
        val context=hasContext(lines)
        val confirmed=candidate==name && at-lastAt in 150..6000 && (anchored || context)
        candidate=name
        anchored=context
        lastAt=at
        if(!confirmed)return null
        emitted=true
        return name
    }

    companion object {
        private val win=Regex("""^[【\[]?([一-龥]{1,10})[^一-龥]{0,4}获胜了[！!。]?$""")
        private val ocrWinner=mapOf("拍" to "鹅", "鵝" to "鹅", "鴨" to "鸭", "鸦" to "鸭")
        fun banner(lines:List<String>):String? {
            val compact=lines.map { it.replace(" ","") }
            val matched=compact.mapNotNull {
                win.matchEntire(it)?.groupValues?.get(1)?.let { raw ->
                    val fixed=ocrWinner[raw] ?: raw
                    fixed.takeIf { it in setOf("鹅","鸭") || it.length>=2 }
                }
            }.distinct()
            if(matched.size==1)return matched.single()
            // The victory animation can lose the stylised 胜利 glyph; the eliminated-side
            // subline is a stable public result and names the winning side unambiguously.
            val text=compact.joinToString(" ")
            return when {
                "所有鸭子出局" in text -> "鹅"
                "所有鹅出局" in text -> "鸭"
                else -> null
            }
        }
        fun hasContext(lines:List<String>)=lines.any { line ->
            listOf("全场最佳","对局奖励","所有鸭子出局","所有鹅出局","存活到最后","点击任意处关闭","抵达半数").any { it in line.replace(" ","") }
        }
        fun confirmedPage(lines:List<String>)=banner(lines)!=null && hasContext(lines)

        /** Old debug archives only. Both start and end transitions must match the saved game. */
        fun replay(file:File,start:Long,end:Long,roles:Set<String>):String? {
            val detector=SettlementWinner(roles)
            var active=false
            var closed=false
            file.useLines { stream ->
                for(line in stream) {
                    val frame=runCatching { JSONObject(line) }.getOrNull() ?: continue
                    val wall=frame.optLong("wallClock")
                    if(wall<start-1500)continue
                    if(wall>end+60000)break
                    val before=frame.optString("phaseBefore")
                    val after=frame.optString("phaseAfter")
                    if(before=="IDLE" && after=="ROUND") {
                        if(active || abs(wall-start)>1500)return null
                        active=true
                    }
                    if(!active)continue
                    if(before in setOf("MEETING","ROUND") && after in setOf("IDLE","ENDED") && abs(wall-end)<=2000) closed=true
                    if(!closed || !frame.optBoolean("stateOcrRefreshed"))continue
                    val boxes=frame.optJSONArray("stateOcr") ?: continue
                    val lines=(0 until boxes.length()).mapNotNull { boxes.optJSONObject(it)?.optString("text") }
                    detector.observe(frame.optLong("captureSequence"),wall,lines)?.let { return it }
                }
            }
            return null
        }
    }
}
