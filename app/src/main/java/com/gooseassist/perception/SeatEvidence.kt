package com.gooseassist.perception

import com.gooseassist.capture.OcrLine
import kotlin.math.abs

/** Bounded history of actual digit reads. Two independent, geometrically consistent
 * frames may bridge a detector miss on the source frame of a slow nickname read. */
class SeatEvidence {
    private data class Sample(val at:Long,val badges:List<FastBadge>)
    private val recent=ArrayDeque<Sample>()

    @Synchronized fun add(at:Long,badges:List<FastBadge>) {
        if(recent.lastOrNull()?.at?.let {it>=at}==true)return
        recent.addLast(Sample(at,badges.filter {it.paletteConfirmed && (!it.encounterOnly || it.number==9)}))
        while(recent.size>300 || at-recent.first().at>6000)recent.removeFirst()
    }
    private data class OwnRead(val at:Long,val anchor:Long,val name:String,val number:Int)
    private var own:OwnRead?=null
    private var dark:OwnRead?=null
    @Synchronized fun clear() { recent.clear(); own=null; dark=null }

    /** Only called after a unique profile nickname, scene and same-frame badge match.
     * A second independent OCR capture can corroborate a digit missed by the fast model. */
    @Synchronized fun repeatedOwn(at:Long,anchor:Long,name:String,badge:FastBadge):Boolean {
        if(at<anchor || name.isBlank() || !badge.paletteConfirmed || badge.redName || badge.number !in 1..15)return false
        val previous=own
        if(previous!=null && at<=previous.at)return false
        own=OwnRead(at,anchor,name,badge.number)
        return previous!=null && previous.anchor==anchor && previous.name==name &&
            previous.number==badge.number && at-previous.at in 180..8000
    }
    /** Exact full name, optionally preceded by one valid seat. The OCR prefix
     * cannot establish identity by itself, especially on a dark palette. */
    fun early(at:Long,anchor:Long,profile:String,lines:List<com.gooseassist.capture.OcrLine>,
              width:Int,height:Int):FastBadge? {
        if(width<=0 || height<=0 || profile.length<3 || at<anchor)return null
        val row=lines.singleOrNull { OwnNameEvidence.matches(profile,it.text) } ?: return null
        val x=row.left.toFloat()/width
        val y=(row.top+row.bottom)/2f/height
        if(x !in .39f.. .60f || y !in .29f.. .53f)return null
        if(row.text.trim()==profile)return adjacent(at,anchor,x,y)?.takeIf {
            !it.redName && it.paletteConfirmed && it.confidence>=.9f
        }
        if(!row.text.trim().endsWith(profile))return null
        val prefix=row.text.trim().removeSuffix(profile).trim()
        if(prefix !in (1..15).map { it.toString() })return null
        return merged(at,anchor,profile,row.text,x,y)?.takeUnless { it.redName }
    }

    // OCR may include the digit inside the nickname box. Require two independent
    // central model reads of that exact digit, with no competing central badge.
    @Synchronized fun merged(at:Long,anchor:Long,profile:String,text:String,left:Float,y:Float):FastBadge? {
        if(at<anchor || profile.trim().length<3 || left !in .38f..52f/100 || y !in .29f..49f/100)return null
        val suffix=text.trim().removeSuffix(profile.trim())
        if(suffix==text.trim())return null
        val seat=suffix.trim().toIntOrNull()?.takeIf {it in 1..15} ?: return null
        val hits=recent.filter {it.at>=anchor && abs(it.at-at)<=450}.mapNotNull { sample ->
            val candidates=sample.badges.filter { !it.redName && (it.confidence>=.8f || it.number==9 && it.encounterOnly) &&
                it.x in .38f..52f/100 && abs(it.x-left)<=.055f && abs(it.y-y)<=.045f }
            if(candidates.size>1)return null
            candidates.singleOrNull()
        }
        if(hits.size<2 || hits.any {it.number!=seat})return null
        val best=hits.maxBy {it.confidence}
        if(hits.count { !it.encounterOnly }>=2)return best
        // A dark 9 is a palette recovery, not an independent digit prediction.
        // It needs two separate full nickname+digit OCR observations as well.
        if(seat!=9 || hits.size<3)return null
        val prior=dark
        if(prior!=null && at<=prior.at)return null
        dark=OwnRead(at,anchor,profile,seat)
        return best.takeIf {prior!=null && prior.anchor==anchor && prior.name==profile && at-prior.at in 250..12000}
    }

    @Synchronized fun adjacent(at:Long,anchor:Long,left:Float,y:Float):FastBadge? {
        val hits=recent.filter {it.at>=anchor && abs(it.at-at)<=180}
            .mapNotNull { sample->
                val nearby=sample.badges.filter { !it.encounterOnly && it.x in (left-.10f)..(left+.035f) && abs(it.y-y)<.025f }
                if(nearby.size>1)return null
                OwnBadgeBinding.match(nearby,left,y)?.takeIf {abs(it.y-y)<=.016f}
            }
        if(hits.size<2 || hits.any {it.number!=hits.first().number})return null
        return hits.maxBy {it.confidence}
    }

    companion object {
        /** Only the own card carries the current role suffix. Never read chat or the vote panel. */
        fun meetingSeat(lines:List<OcrLine>,width:Int,name:String?,role:String?):Int? {
            if(width<=0 || name.isNullOrBlank() || role.isNullOrBlank())return null
            return lines.mapNotNull {line->
                val text=line.text.replace(" ","").replace('－','-').replace('—','-')
                if(!text.endsWith("-"+role) || !OwnNameEvidence.matches(name,text.removeSuffix("-"+role)))return@mapNotNull null
                val x=line.left*1280f/width
                val y=(line.top+line.bottom)*640f/width
                val col=(0..2).singleOrNull {x-96-it*209.92f in -8f..45f} ?: return@mapNotNull null
                val row=(0..4).singleOrNull {abs(y-66-it*90.4f)<=10} ?: return@mapNotNull null
                row*3+col+1
            }.distinct().singleOrNull()
        }
    }
}
