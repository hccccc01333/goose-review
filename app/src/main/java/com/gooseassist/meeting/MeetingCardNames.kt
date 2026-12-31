package com.gooseassist.meeting

import com.gooseassist.capture.OcrLine
import com.gooseassist.data.GameAreas
import kotlin.math.abs

/** Independent OCR frames in the fixed 3-column board or an explicit numbered vote notice.
 * The notice associates a player and a seat only. It says nothing about the vote target. */
class MeetingCardNames {
    private val cells=mutableMapOf<Int,MutableMap<String,Int>>()
    private val notices=mutableMapOf<Int,MutableMap<String,Int>>()
    private val headers=mutableMapOf<String,Int>()
    private var last=-1L
    private val notice=Regex("""^[|「]?\s*(1[0-5]|[1-9])号(.{2,24})玩家已投票$""")

    fun observe(seq:Long,width:Int,boxes:List<OcrLine>) {
        if(width<=0 || seq<=last)return
        last=seq
        val board=mutableMapOf<Int,MutableSet<String>>()
        val speakers=mutableSetOf<String>()
        val votes=mutableMapOf<Int,MutableSet<String>>()
        for(b in boxes) {
            val x=b.left*1280f/width
            val y=(b.top+b.bottom)*640f/width
            val name=b.text.trim()
            if(x in 800f..820f && y in 160f..705f && name.length in 2..24 &&
                (b.bottom-b.top)*1280f/width in 9f..18f && !name.contains("已投票")) speakers+=name
            if(x in 780f..895f) {
                val m=notice.matchEntire(name) ?: continue
                val raw=m.groupValues[2].trim()
                if(raw !in GameAreas.ALL)votes.getOrPut(m.groupValues[1].toInt()){mutableSetOf()}.add(raw)
                continue
            }
            val col=(0..2).singleOrNull { x-96-it*209.92f in -10f..52f } ?: continue
            val row=(0..4).singleOrNull { abs(y-66-it*90.4f)<=12 } ?: continue
            if(name.length !in 2..24 || name in GameAreas.ALL || '-' in name || name.none { it.isLetter() })continue
            board.getOrPut(row*3+col+1){mutableSetOf()}.add(name)
        }
        fun count(entries:Map<Int,Set<String>>,target:MutableMap<Int,MutableMap<String,Int>>) {
            for((seat,values) in entries) {
                val name=values.singleOrNull() ?: continue
                val counts=target.getOrPut(seat){mutableMapOf()}
                if(counts.size<64 || name in counts)counts[name]=(counts[name] ?: 0)+1
            }
        }
        if(board.size>=4) {
            count(board,cells)
            for(s in speakers)if(headers.size<256 || s in headers)headers[s]=(headers[s] ?: 0)+1
        }
        count(votes,notices)
    }

    /** A name-only exile caption provides a second source for a suffix.
     * Demand several distinct badge OCR artifacts on exactly one board cell. */
    fun forExile(name:String?):Map<Int,String> {
        val result=verified()
        val target=name?.trim()?.takeIf {it.length>=4 && it !in GameAreas.ALL} ?: return result
        if(target in result.values)return result
        val candidates=cells.filterValues { reads ->
            val variants=reads.filterKeys { raw -> raw.endsWith(target) &&
                raw.removeSuffix(target) in badgeArtifacts }.filterValues {it>=3}
            variants.size>=3 && variants.values.sum()>=12 && variants.values.sum()*2>reads.values.sum()
        }
        val seat=candidates.keys.singleOrNull() ?: return result
        if(seat in result || cells.any { (s,reads)-> s!=seat && reads.keys.any {it.endsWith(target)} })return result
        return result+(seat to target)
    }

    companion object {
        internal val badgeArtifacts=setOf("圃","圓","圖","国","區","面","@")
    }

    /** Only a repeated exact result name on the same card can anchor the grid.
     * A majority is not required here because the independent result grid voted too. */
    fun confirms(seat:Int,name:String):Boolean {
        if(name.length<3 || name in GameAreas.ALL)return false
        val matching=cells.filterValues { (it[name] ?: 0)>=3 }
        return matching.keys.singleOrNull()==seat && cells.none { (s,values)->s!=seat && name in values }
    }

    fun verified():Map<Int,String> {
        val result=mutableMapOf<Int,String>()
        for((seat,reads) in cells) {
            val voted=notices[seat].orEmpty().filter { (name,count) ->
                val numbered=reads.filterKeys { raw ->
                    raw.replace(" ","").removePrefix("(")=="0$seat$name"
                }.values.sum()
                count>=3 && ((reads[name] ?: 0)>=2 || (headers[name] ?: 0)>=3 || numbered>=2)
            }
            // A badge can be merged into the first glyph. Never strip it without a second
            // exact name source. The vote feed contributes no vote counts or targets.
            val number=listOf("","一","二","三","四","五","六","七","八","九","十","十一","十二","十三","十四","十五")[seat]
            val supported=headers.filter { (name,count) -> count>=3 && name.length>=3 &&
                (reads[name] ?: 0)+(reads["0"+name] ?: 0)+(reads[number+name] ?: 0) >= 4 &&
                ((reads[name] ?: 0)>=3 || (reads["0"+name] ?: 0)>=2 && (reads[number+name] ?: 0)>=2)
            }
            val candidate=when {
                voted.isNotEmpty() || supported.isNotEmpty() -> (voted.keys+supported.keys).singleOrNull()
                else -> reads.filterValues {it>=4 && it*2>reads.values.sum()}.keys.singleOrNull()
            } ?: continue
            if(candidate.first() in "0@|()①②③④⑤⑥⑦⑧⑨" || candidate.length<2)continue
            val normalized=normalizeSeatName(candidate)
            if(cells.any { (other,names)-> other!=seat && names.keys.any {normalizeSeatName(it)==normalized} })continue
            result[seat]=candidate
        }
        return result
    }
}
