package com.gooseassist.perception

import kotlin.math.hypot

/** Main-thread only. A different camera subject is neither a seat change nor death.
 * Retain closed spans for delayed map reads and the end-of-round solver. */
class FollowedView {
    private var first:FastBadge?=null
    private var since=0L
    private var last=-1L
    private var count=0
    private var held=false
    private var pausedAt:Long?=null
    private val closed=mutableListOf<LongRange>()

    // Digit-only sightings (notably a recovered 9) are not camera-subject evidence.
    fun observeIdentity(at:Long,self:Int?,badges:List<FastBadge>):Boolean =
        observe(at,self,badges.filterNot { it.encounterOnly })

    fun reset() { closed.clear();pausedAt=null;first=null;last=-1L;count=0 }
    fun blocked(at:Long)=pausedAt?.let {at>=it}==true || closed.any {at in it}
    fun endRound(at:Long) {
        pausedAt?.let {closed.add(it until at)}
        pausedAt=null;first=null;count=0;last=at
    }
    fun observe(at:Long,self:Int?,badges:List<FastBadge>):Boolean {
        if(at<=last)return blocked(at)
        val near=badges.filter {
            it.paletteConfirmed && (it.encounterOnly || it.confidence>=.90f) &&
                it.x in .39f.. .49f && it.y in .39f.. .485f && it.width in .024f.. .049f
        }
        // A visible own badge can release an existing pause even in an overlap.
        val b=if(pausedAt!=null && self!=null && near.any {it.number==self})
            near.singleOrNull {it.number==self} else near.singleOrNull()
        if(self==null || b==null || (b.number!=self && badges.any {it.number==self})) {
            if (self!=null && badges.isEmpty() && at-last<=150) return blocked(at)
            first=null;count=0;last=at
            return blocked(at)
        }
        val origin=first
        val shift=if(origin==null) Double.MAX_VALUE else hypot((b.x-origin.x)*800.0,(b.y-origin.y)*500.0)
        // A following camera drifts on turns. First require a held centre, then
        // tolerate a short pan, never a player simply passing across the screen.
        if(origin==null || origin.number!=b.number || at-last>750 || shift>30 ||
            (!held && shift>9) || (b.number==self && shift>9)) {
            first=b;since=at;count=0;held=false
        } else if(at-since>=120 && shift<=9)held=true
        count++;last=at
        if(pausedAt==null && b.number!=self && held && count>=3 && at-since>=450) {
            pausedAt=since
        } else if(pausedAt!=null && b.number==self && count>=2 && at-since>=60) {
            closed.add(pausedAt!! until at);pausedAt=null
        }
        return blocked(at)
    }
}
