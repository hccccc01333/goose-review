package com.gooseassist.assist

import org.json.JSONArray
import org.json.JSONObject

/** A screenshot observation is not a confirmed encounter, role claim or faction. */
data class RecallCard(val kind:RecallKind, val primary:EvidenceImage, val frames:List<EvidenceImage>,
                      val seats:Set<Int>, val nearby:Set<Int>, val target:Int?, val seconds:Int?,
                      val repeated:Set<Int> = emptySet(), val frameSeats:Map<Long,Set<Int>> = emptyMap(),
                      val specialView:Boolean = false) {
    fun forViewer(self:Int?):RecallCard? {
        if(self==null)return this
        val others=seats-self
        if(kind==RecallKind.SIGHTING && others.isEmpty() || kind==RecallKind.MARK && target==self)return null
        return copy(seats=others,nearby=nearby-self,repeated=repeated-self,
            frameSeats=frameSeats.mapValues { it.value-self })
    }
    fun title(self:Int?):String {
        val subject=target?.takeUnless { it==self }?.let { "${it}号 · " }.orEmpty()
        val timer=seconds?.let { " · ${it}秒" }.orEmpty()
        return subject+kind.label+timer
    }
    fun detail(self:Int?):String {
        val same=seats.filter { it!=self }.sorted()
        val extra=nearby.filter { it!=self && it !in same }.sorted()
        return buildList {
            if (specialView) add("特殊视野 · 距离未知")
            val supported = same.filter { it in repeated }
            if (supported.isNotEmpty()) add("重复读到 "+supported.joinToString("、"))
            val candidates = same - supported.toSet()
            if (candidates.isNotEmpty()) add("本帧候选 "+candidates.joinToString("、"))
            if (extra.isNotEmpty()) add("邻近帧另见 "+extra.joinToString("、"))
            if (kind==RecallKind.MARK) add("白鹅图标，阵营未确认")
            if (self==null && same.isNotEmpty()) add("可能含本人")
        }.joinToString(" · ").ifBlank { "点开核对原图" }
    }
    fun note(self:Int?):String {
        val data=JSONObject().put("v",1).put("kind",kind.name).put("at",primary.sourceAt)
            .put("images",JSONArray(frames.map { it.json() })).put("seats",JSONArray(seats))
            .put("nearby",JSONArray(nearby)).put("target",target).put("seconds",seconds)
        if (repeated.isNotEmpty()) data.put("repeated", JSONArray(repeated.intersect(seats)))
        if (specialView) data.put("specialView", true)
        if (frameSeats.isNotEmpty()) data.put("frameSeats", JSONArray(frames.map { JSONArray(frameSeats[it.sourceAt].orEmpty()) }))
        return "【回忆】"+title(self)+" · "+detail(self)+PREFIX+data
    }
    companion object {
        private const val PREFIX="\n@recall:"
        fun read(note:String):RecallCard? {
            if(!note.startsWith("【回忆】") || !note.contains(PREFIX))return null
            return runCatching {
                val data=JSONObject(note.substringAfter(PREFIX).substringBefore('\n'))
                if(data.getInt("v")!=1)return null
                val array=data.getJSONArray("images")
                if(array.length() !in 1..8)return null
                val frames=(0 until array.length()).map { EvidenceImage.read(array.getJSONObject(it)) ?: return null }
                val primary=frames.singleOrNull { it.sourceAt==data.getLong("at") } ?: return null
                if(frames.any { it.round!=primary.round || it.path.substringBeforeLast('/')!=primary.path.substringBeforeLast('/') })return null
                fun numbers(a:JSONArray?) = if (a==null) emptySet() else run {
                    (0 until minOf(15,a.length())).map { a.optInt(it) }.filter { it in 1..15 }.toSet()
                }
                fun seats(key:String) = numbers(data.getJSONArray(key))
                val byFrame = data.optJSONArray("frameSeats")?.takeIf { it.length()==frames.size }?.let { rows ->
                    frames.indices.associate { i -> frames[i].sourceAt to numbers(rows.optJSONArray(i)) }
                }.orEmpty()
                RecallCard(RecallKind.valueOf(data.getString("kind")),primary,frames,seats("seats"),seats("nearby"),
                    data.optInt("target").takeIf { it in 1..15 },data.optInt("seconds").takeIf { it in 1..60 },
                    numbers(data.optJSONArray("repeated")).intersect(seats("seats")),byFrame,data.optBoolean("specialView"))
            }.getOrNull()
        }
    }
}

/** Reproject only this game's recall notes. Never rewrite the original archived evidence. */
fun List<RoundEvent>.recallForSeat(self:Int?):List<RoundEvent> {
    if(self==null || self !in 1..15)return this
    return mapNotNull { event ->
        val card=RecallCard.read(event.note) ?: return@mapNotNull event
        val corrected=card.forViewer(self) ?: return@mapNotNull null
        event.copy(note=corrected.note(self))
    }
}
