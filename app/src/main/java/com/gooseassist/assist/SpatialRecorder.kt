package com.gooseassist.assist

import com.gooseassist.perception.*
import kotlin.math.abs

/** Source-frame geometry and map poses meet here; display completion time never
 * substitutes for observation time. No default self seat or fixed map scale. */
class SpatialRecorder(private val locations: RouteLocationTimeline,private val onScale: (ProjectionScale)->Unit) {
    private data class Frame(val at: Long,val badges: List<FastBadge>,val round: Int,val anchor: Long,val image: EvidenceImage?)
    private data class Pending(val frame: Frame,val motion: SceneDisplacement,val self: Int)
    private val frames=ArrayDeque<Frame>();private val pending=ArrayDeque<Pending>()
    private val calibrator=ProjectionCalibrator();private var latestPoseAt=0L
    private var mapId=GameMaps.UNKNOWN
    private var self: Int?=null
    fun frame(result: FastBadgeResult,selfNumber: Int?,round: Int,anchor: Long) {
        self=selfNumber
        val f=Frame(result.frameAt,result.badges,round,anchor,result.image);frames.addLast(f);while(frames.size>256)frames.removeFirst()
        if(selfNumber!=null)result.motion?.let {pending.addLast(Pending(f,it,selfNumber));while(pending.size>24)pending.removeFirst()}
        drain()
    }
    fun position(point: RoutePoint) {
        if(mapId!=point.mapId) {calibrator.reset();pending.clear();mapId=point.mapId}
        latestPoseAt=point.capturedAt;drain()
    }
    private fun drain() {
        while(pending.isNotEmpty()) {
            val p=pending.first();if(latestPoseAt<p.frame.at)return
            pending.removeFirst()
            val before=locations.near(p.motion.fromAt,p.frame.round,75) ?: continue
            val after=locations.near(p.frame.at,p.frame.round,75) ?: continue
            val old=p.motion.previousGrounds[p.self] ?: continue
            val now=p.frame.badges.singleOrNull {it.number==p.self}?.ground ?: continue
            calibrator.observe(before,after,old,now,p.motion.dx,p.motion.dy)?.let(onScale)
        }
    }
    private fun nearest(at: Long,round: Int)=frames.filter {it.round==round && abs(it.at-at)<=60}.minByOrNull {abs(it.at-at)}
    /** 目标贴近本人时，self 徽章可能被遮挡 1–2 帧；只回看很短的一段，绝不借用远处姿态。 */
    private fun selfGround(at: Long,round: Int): ScreenGround? {
        val self=self ?: return null
        val direct=frames.filter {it.round==round && abs(it.at-at)<=60}.minByOrNull {abs(it.at-at)}
            ?.badges?.singleOrNull {it.number==self}?.ground
        if(direct!=null)return direct
        return frames.filter {it.round==round && it.at<=at && at-it.at<=250}
            .sortedByDescending {it.at}
            .firstNotNullOfOrNull {frame->frame.badges.singleOrNull {it.number==self}?.ground}
    }
    private fun evidence(at: Long,round: Int,anchor: Long,target: ScreenGround?,own: ScreenGround?): SpatialEvidence {
        val pose=locations.near(at,round,150)
        return SpatialEvidence(own,target,pose?.x,pose?.y,pose?.let {abs(it.capturedAt-at)} ?: 0,calibrator.current(),offsetMs=(at-anchor).coerceAtLeast(0),mapId=pose?.mapId ?: GameMaps.UNKNOWN)
    }
    fun encounter(at: Long,round: Int,anchor: Long,number: Int): SpatialEvidence {
        val f=nearest(at,round)
        val photo=frames.asSequence().filter {frame->
            frame.round==round && frame.anchor==anchor && frame.image!=null && abs(frame.at-at)<=350 &&
                frame.badges.any {it.number==number}
        }.minByOrNull {abs(it.at-at)}?.image
        return evidence(at,round,anchor,f?.badges?.singleOrNull {it.number==number}?.ground,selfGround(at,round)).copy(image=photo)
    }
    /** Body midpoint from a fresh, identified own badge and visible feet. No screen-center guess. */
    fun ownBodyCenter(at: Long,round: Int,anchor: Long): Pair<Float,Float>? {
        val self=self ?: return null
        val frame=nearest(at,round)?.takeIf {it.anchor==anchor} ?: return null
        val badge=frame.badges.singleOrNull {it.number==self} ?: return null
        val foot=badge.ground?.takeIf {it.visibleFeet} ?: return null
        return foot.x to (foot.y+badge.y)/2
    }
    fun corpse(at: Long,round: Int,anchor: Long,ground: ScreenGround): SpatialEvidence =
        evidence(at,round,anchor,ground,selfGround(at,round))
    fun ownKill(at: Long,round: Int,anchor: Long,target: Int): SpatialEvidence {
        // Brief occlusion while approaching a target must not erase its last
        // observed geometry. A later body still needs the independent, tight
        // spatial match and a recent explicit own-kill confirmation.
        val f=frames.lastOrNull {it.round==round && it.at<=at && at-it.at<=5000 && it.badges.any {b->b.number==target && b.ground!=null}}
        val related=f?.let {evidence(it.at,round,it.anchor,it.badges.singleOrNull {b->b.number==target}?.ground,selfGround(it.at,round))}
        return evidence(at,round,anchor,null,null).copy(relatedTarget=related)
    }
    fun reset() {frames.clear();pending.clear();calibrator.reset();latestPoseAt=0;self=null;mapId=GameMaps.UNKNOWN}
    /** Preserve normal-view calibration while discarding geometry across a vision change. */
    fun discardFrames() {frames.clear();pending.clear();latestPoseAt=0;self=null}
}
