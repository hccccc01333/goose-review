package com.gooseassist.assist

import com.gooseassist.data.GameAreas
import com.gooseassist.meeting.SpeechCheck

/** Read only explicit words by the attributed speaker. No inference about role, intent or location. */
internal object SpeakerStatements {
    private val header=Regex("""^(1[0-5]|[1-9])号(?:[·\s][^：:]+)?[：:](.+)$""")
    private val chinese=listOf("零","一","二","三","四","五","六","七","八","九","十","十一","十二","十三","十四","十五")
    private const val seat="(1[0-5]|[1-9]|十[一二三四五]?|[一二三四五六七八九])号"
    private val companion=Regex("^我(?:这轮|本轮|刚才)?(?:和|跟)"+seat+"(?:一起|同行|在一起)")
    private val suspect=Regex("^我(?:这轮|本轮)?怀疑"+seat)
    private val saw=Regex("^(?:看见|遇到|碰到|看到)了?"+seat+"(?:当时"+seat+"也在场)?$")
    private val position=Regex("^我(?:这一轮|这轮|本轮|刚才|刚刚)?(一直|全程)?在(.+)")
    private val identity=Regex("^我(?:的身份是|这把是|是一个|是个|是|玩的是|跳)(.+)")
    private val parts=Regex("[，。！；,;!]|(?<=[号走])(?=我(?:是|在|跟|和|怀疑))")
    private val uncertain=listOf("如果","假如","他说","她说","可能","好像","不是","没在","不在","吗","还是","？","?","不确定","没看清","也许")
    private val mentions=listOf(companion to "自述同行",suspect to "怀疑")
    private val areas=(GameAreas.ALL+"广场").distinct().sortedByDescending {it.length}

    fun attributed(note:String):Pair<Int,String>? {
        val match=header.matchEntire(note.substringBefore('\n').trim()) ?: return null
        val body=match.groupValues[2].trim()
        val speaker=SpeechCheck.seat(match.groupValues[1].toInt(),body) ?: return null
        return if(body.isEmpty())null else speaker to body
    }

    fun highlights(seatNumber:Int,phrases:List<String>,roleNames:List<String>):List<String> {
        val labels=linkedSetOf<String>()
        fun mention(token:String,label:String) {
            val n=token.toIntOrNull() ?: chinese.indexOf(token)
            if(n in 1..15 && n!=seatNumber)labels+="$label${n}号"
        }
        for(phrase in phrases)for(part in phrase.replace(" ","").split(parts)) {
            if(part.isBlank() || uncertain.any {it in part})continue
            val role=identity.find(part)?.groupValues?.get(1)
            if(role!=null && role in roleNames)labels+="自报$role"
            val location=position.find(part)
            if(location!=null) {
                val text=location.groupValues[2]
                val area=areas.firstOrNull {text.startsWith(it)} ?: continue
                val rest=text.removePrefix(area)
                if(rest.isEmpty() || listOf("做任务","看见","遇到","碰到","看到","待着").any {rest.startsWith(it)})
                    labels+="自述"+location.groupValues[1]+"在"+area
                saw.matchEntire(rest)?.let {
                    mention(it.groupValues[1],"自述见到")
                    mention(it.groupValues[2],"自述同场")
                }
            }
            for((pattern,label) in mentions)
                pattern.find(part)?.let {mention(it.groupValues[1],label)}
        }
        return labels.toList()
    }
}
