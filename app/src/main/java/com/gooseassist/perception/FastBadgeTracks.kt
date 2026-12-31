package com.gooseassist.perception

data class BadgeTrackObservation(val number: Int,val x: Float,val y: Float,val atMs: Long,val firstAtMs: Long,
    val screenDx: Float,val screenDy: Float)

/** Distinct source frames, bounded association, and explicit self identity; no nickname reuse. */
class FastBadgeTracks {
    private data class Seen(val badge: FastBadge,val at: Long,val firstAt: Long,val count: Int,val dx:Float,val dy:Float)
    private val tracks=mutableMapOf<Int,Seen>()
    private var lastSequence=-1L
    var selfNumber: Int?=null
        private set
    fun observe(sequence: Long,atMs: Long,badges: List<FastBadge>,boundSelf: Int?=null): List<BadgeTrackObservation> {
        // A fresh authoritative binding must replace a provisional seat even when
        // this observation itself is late. Never expose the old seat to callers.
        if(boundSelf!=null && boundSelf!=selfNumber) {
            selfNumber=boundSelf
            tracks.clear()
        }
        if(sequence<=lastSequence)return emptyList();lastSequence=sequence
        // Own seat is supplied by a same-frame own-nickname / model-badge match.
        // Red ink can identify an ally too, so it never establishes self identity.
        val output=mutableListOf<BadgeTrackObservation>()
        // Proximity to the own avatar never establishes self identity.
        val grouped=badges.filter {it.number!=selfNumber}.groupBy {it.number}
        val others=grouped.values.mapNotNull { candidates ->
            candidates.singleOrNull() ?: run {
                val prior=tracks[candidates.first().number] ?: return@run null
                // Resolve a duplicate only against an established and still nearby track.
                if(prior.count<2 || atMs-prior.at !in 1..220) return@run null
                candidates.singleOrNull { it.paletteConfirmed && !it.redName &&
                    kotlin.math.hypot(it.x-prior.badge.x,it.y-prior.badge.y)<.055f }
            }
        }
        for(badge in others) {
            val before=tracks[badge.number]?.takeIf {
                val close=it.count>=2 && !it.badge.redName && !badge.redName &&
                    kotlin.math.hypot(badge.x-it.badge.x,badge.y-it.badge.y)<.075f
                val dx=badge.x-it.badge.x
                val dy=badge.y-it.badge.y
                val distance=kotlin.math.hypot(dx,dy)
                // A camera pan can move an established plate >18% across a missed frame.
                // Require measured motion in the same direction, not a predicted position.
                val previousMotion=kotlin.math.hypot(it.dx,it.dy)
                val moving=it.count>=2 && atMs-it.at in 90..360 && distance<.24f &&
                    previousMotion>=.012f && dx*it.dx+dy*it.dy>=.80f*distance*previousMotion &&
                    !it.badge.redName && !badge.redName && it.badge.paletteConfirmed && badge.paletteConfirmed &&
                    grouped[badge.number]?.size==1
                moving || (atMs-it.at in 1..(if(close) 550L else 300L) && distance<.18f)
            }
            val next=Seen(badge,atMs,before?.firstAt ?: atMs,(before?.count ?: 0)+1,
                badge.x-(before?.badge?.x ?: badge.x),badge.y-(before?.badge?.y ?: badge.y))
            tracks[badge.number]=next
            if(next.count>=2 && selfNumber!=null && badge.number!=selfNumber && !badge.redName)output+=BadgeTrackObservation(badge.number,badge.x,badge.y,atMs,next.firstAt,
                next.dx,next.dy)
        }
        tracks.entries.removeAll {atMs-it.value.at>2000}
        return output
    }
    fun reset() {tracks.clear();lastSequence=-1;selfNumber=null}
}
