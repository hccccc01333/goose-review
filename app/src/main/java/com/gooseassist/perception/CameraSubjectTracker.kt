package com.gooseassist.perception

import kotlin.math.abs
import kotlin.math.hypot

/** The camera follows the avatar body, not the left edge of its nickname or a fixed seat colour. */
class CameraSubjectTracker {
    private data class Candidate(val badge: FastBadge, val body: ScreenGround, val at: Long, val sequence: Long)
    private var lease: OwnIdentityLease? = null
    private var pending: Candidate? = null
    private var latestSequence = Long.MIN_VALUE
    private var latestAt = Long.MIN_VALUE
    private val cameraFrames=ArrayDeque<Pair<Long,List<FastBadge>>>()
    private var followed:Pair<Int,Long>?=null

    fun reset() { lease=null; pending=null; latestSequence=Long.MIN_VALUE; latestAt=Long.MIN_VALUE;cameraFrames.clear();followed=null }

    fun observe(scope: OwnIdentityLease, sequence: Long, at: Long, badges: List<FastBadge>,
                allowed: Boolean, motion: SceneDisplacement? = null): Int? {
        if (lease != scope) { reset(); lease=scope }
        if (sequence<=latestSequence || at<=latestAt || at<scope.roundAnchor) return null
        latestSequence=sequence; latestAt=at
        if (!allowed) { pending=null;cameraFrames.clear();followed=null;return null }
        val from=motion?.let {m->cameraFrames.firstOrNull {it.first==m.fromAt}?.second}
        cameraFrames.addLast(at to badges.toList())
        while(cameraFrames.size>80 || cameraFrames.firstOrNull()?.let {at-it.first>1800}==true)cameraFrames.removeFirst()
        if(motion!=null && from!=null && at-motion.fromAt in 100..900 && hypot(motion.dx.toDouble(),motion.dy.toDouble())>=6) {
            val followers=badges.filter {b->
                val old=from.singleOrNull {it.number==b.number}
                val dx=if(old==null)Float.POSITIVE_INFINITY else (b.x-old.x)*800
                val dy=if(old==null)Float.POSITIVE_INFINITY else (b.y-old.y)*500
                b.number in 1..15 && b.confidence>=.99f && old?.confidence?.let {it>=.99f}==true &&
                    b.x in .36f.. .52f && b.y in .32f.. .46f && hypot(dx.toDouble(),dy.toDouble())<=4 &&
                    hypot((dx-motion.dx).toDouble(),(dy-motion.dy).toDouble())>=4
            }.groupBy {it.number}.values.mapNotNull {it.singleOrNull()}
            val next=followers.singleOrNull()?.number
            val prior=followed
            followed=next?.let {it to at}
            if(next!=null && prior?.first==next && prior.second==motion.fromAt)return next
        }
        if(badges.isEmpty()) {
            if(pending?.let {at-it.at>1800}==true)pending=null
            return null
        }
        val before=pending
        val candidates=badges.groupBy {it.number}.values.mapNotNull {it.singleOrNull()}.filter { b ->
            val g=b.ground
            val bodyNow=g!=null && g.visibleFeet && g.errorPixels<=8 && g.x in .455f.. .545f &&
                g.y in .52f.. .66f && g.y-b.y in .085f.. .25f
            val continued=g==null && before!=null && before.badge.number==b.number && at-before.at<=1800 &&
                hypot((b.x-before.badge.x)*800.0,(b.y-before.badge.y)*500.0)<=4
            b.number in 1..15 && b.confidence>=.985f && b.width in .017f.. .055f &&
                b.x in .28f.. .55f && b.y in .28f.. .49f && (bodyNow || continued)
        }
        // Two overlapping avatars are ambiguous even if one badge is slightly closer to centre.
        val current=candidates.singleOrNull()
        pending=if(current==null)null else if(before!=null && before.badge.number==current.number && at-before.at<60)before
            else Candidate(current,current.ground ?: before!!.body,at,sequence)
        if (current==null || before==null || current.number!=before.badge.number || at-before.at !in 60..1800) return null
        val a=before.body; val b=current.ground ?: a
        if (hypot((a.x-b.x)*800.0,(a.y-b.y)*500.0)>7 || abs(current.y-before.badge.y)>.018f) return null
        // When a measured camera displacement exists, the followed subject must not simply move with the scenery.
        if (motion!=null && motion.fromAt==before.at && hypot(motion.dx.toDouble(),motion.dy.toDouble())>=4) {
            val dx=(current.x-before.badge.x)*800; val dy=(current.y-before.badge.y)*500
            if (hypot((dx-motion.dx).toDouble(),(dy-motion.dy).toDouble())<2.5) return null
        }
        return current.number
    }
}
