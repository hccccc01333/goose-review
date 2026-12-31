package com.gooseassist.review

import org.json.JSONArray
import org.json.JSONObject

internal data class ClipMark(
    val at:Long, val frame:Int, val round:Int, val kind:String, val text:String, val seats:List<Int> = emptyList(),
    val event:String="MANUAL_NOTE", val detail:String=text
) {
    fun json()=JSONObject().put("ms",at).put("i",frame).put("r",round).put("k",kind).put("t",text)
        .put("s",JSONArray(seats))
    companion object {
        fun read(j:JSONObject):ClipMark {
            val a=j.getJSONArray("s")
            return ClipMark(j.getLong("ms"),j.getInt("i"),j.getInt("r"),j.getString("k"),j.getString("t"),List(a.length()){a.getInt(it)})
        }
    }
}

internal data class ReplayTimeline(val sources:List<String>,val length:Long,val marks:List<ClipMark>,val sampled:Int,val recorded:Boolean=false) {
    fun encode()=JSONObject().put("u",JSONArray(sources)).put("len",length).put("n",sampled).put("recorded",recorded)
        .put("marks",JSONArray().apply {marks.forEach {put(it.json())}}).toString()
    companion object {
        fun read(raw:String):ReplayTimeline {
            val obj=JSONObject(raw)
            val inputs=obj.getJSONArray("u")
            val entries=obj.getJSONArray("marks")
            return ReplayTimeline(List(inputs.length()){inputs.getString(it)},obj.getLong("len"),
                List(entries.length()){ClipMark.read(entries.getJSONObject(it))},obj.getInt("n"),obj.optBoolean("recorded",false))
        }
    }
}

// Seek often near the opening card and final score screen, with a bounded middle pass.
internal fun sampleTimes(ms:Long):List<Long> {
    require(ms in 1..14_400_000L) {"录像时长需在 4 小时内"}
    val last=(ms-150).coerceAtLeast(0)
    return buildSet {
        add(0L)
        add(last)
        for(t in 0L..minOf(12000,last) step 1000)add(t)
        for(t in last downTo maxOf(0,last-12000) step 1000)add(t)
        for(t in 0L..last step maxOf(2000L,ms/160))add(t)
    }.sorted()
}
internal fun <T> confident(values:List<T>):T? = values.groupingBy {it}.eachCount()
    .entries.singleOrNull {it.value*2>values.size}?.key

// BitmapFactory.Options.inSampleSize defaults to zero on some Android versions.
internal fun imageSampleSize(width:Int,height:Int):Int {
    require(width>0 && height>0)
    var scale=1
    while(maxOf(width,height)/scale>3200)scale*=2
    return scale
}

// A meeting map or a keyboard can look like free movement to the visual classifier.
// Only a positive action HUD can close a meeting.
internal fun meetingScreen(lines:List<String>)=lines.any {line->
    listOf("轮麦阶段","自由讨论","发言阶段","投票阶段","讨论阶段","跳过投票","已弃票","全都没有","发言中","请准备").any { it in line }
}
internal fun chapelScreen(text:String)=listOf("城市广场","法院","礼拜堂","老酒馆","议长办公室","理发店","酒厂区","治安局","彩灯区","调皮杰克")
    .count {it in text}>=3
internal fun hasActionHud(lines:List<String>) = lines.any {
    it.contains("职责:") || it.contains("职责：") || it.contains("职贵:") || it.contains("职贵：") ||
        it.contains("假装任务") || it.contains("破坏") && it.contains("所有鹅")
}

internal fun badgeScales(width:Int,height:Int):List<Int> =
    if(width>=height*1.95f)listOf(500,575,595) else listOf(500)

internal data class BadgeHit(val seat:Int,val x:Float,val y:Float)

internal fun mergeBadges(hits:List<BadgeHit>):List<Int> = hits.filter { a ->
    hits.none { b -> a.seat!=b.seat && kotlin.math.abs(a.x-b.x)<.012f && kotlin.math.abs(a.y-b.y)<.025f }
}.map {it.seat}.distinct().sorted()
