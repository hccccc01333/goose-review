package com.gooseassist.roleintel

import com.gooseassist.assist.ProjectionScale
import com.gooseassist.assist.RoutePoint
import com.gooseassist.perception.OwnIdentityLease

/** Independent source-frame confirmation; state never crosses a game or round boundary. */
class RoleVisualJournal {
    private var scope: OwnIdentityLease?=null
    private var role: String?=null
    private var sequence=Long.MIN_VALUE
    private var lastAt=Long.MIN_VALUE
    private var target: Int?=null
    private var targetAt=Long.MIN_VALUE
    private var previousArrow: Pair<Long,TrackingArrow>?=null
    private var lastRayAt=Long.MIN_VALUE
    private var segment=0
    private var interrupted=false
    private val pending=mutableMapOf<Int,Pair<Long,String>>()
    private val emitted=mutableSetOf<Pair<Int,String>>()
    fun reset() {scope=null;role=null;sequence=Long.MIN_VALUE;lastAt=Long.MIN_VALUE;target=null;targetAt=Long.MIN_VALUE;previousArrow=null;lastRayAt=Long.MIN_VALUE;segment=0;interrupted=false;pending.clear();emitted.clear()}
    private fun enter(next: OwnIdentityLease, nextRole: String) {
        if(scope!=next || role!=nextRole) {reset();scope=next;role=nextRole}
    }
    fun mark(scope: OwnIdentityLease, number: Int, at: Long) {
        if(scope.gameId==null || number !in 1..15 || at<scope.roundAnchor)return
        enter(scope,"tracker")
        if(at<targetAt)return
        if(target!=number) {previousArrow=null;lastRayAt=Long.MIN_VALUE;segment++;interrupted=false}
        target=number;targetAt=at
    }
    fun observe(next: OwnIdentityLease, roleId: String, sourceSequence: Long, at: Long, now: Long,
                arrow: TrackingArrow?, marks: List<DetectiveMark>, self: Int?, bodyX: Float?=null, bodyY: Float?=null,
                pose: RoutePoint?=null, scale: ProjectionScale?=null): List<RoleIntel> {
        // Recorded source time is authoritative. A background OCR worker can finish over one second later.
        val maxAge=if(roleId=="tracker")2500L else 1000L
        if(next.gameId==null || at<next.roundAnchor || now-at !in 0..maxAge || self==null || roleId !in setOf("tracker","detective"))return emptyList()
        enter(next,roleId)
        if(sourceSequence<=sequence || at<=lastAt)return emptyList()
        sequence=sourceSequence;lastAt=at
        if(roleId=="tracker") {
            val before=previousArrow
            val accepted=arrow?.takeIf {it.valid && (it.colourCheckedFor==null || it.colourCheckedFor==target)}
            previousArrow=accepted?.let {at to it}
            fun gap(reason: String): List<RoleIntel> {
                if(lastRayAt==Long.MIN_VALUE || interrupted)return emptyList()
                interrupted=true;segment++
                return listOf(RoleIntel("tracker",IntelKind.TRACK,"跟踪箭头未确认 · 保留末次观测，不延伸方位线",
                    target=target,origin=IntelOrigin.SCREEN,
                    trackerGap=TrackerGap(sourceSequence,lastRayAt-next.roundAnchor,at-next.roundAnchor,reason)))
            }
            if(accepted==null)return gap("ARROW_UNCONFIRMED")
            // A marked target plus a separately verified nose/colour/unique
            // silhouette is already a source observation. Intermittent edge
            // visibility must not require two consecutive lucky detections.
            val directed=accepted.heading!=null && target!=null && accepted.colourCheckedFor==target
            if(target==self || before==null && !directed)return emptyList()
            val interruption=if(before!=null && at-before.first>500)gap("SOURCE_GAP") else emptyList()
            // Sparse frames may establish a new instantaneous direction, never a continuous target path.
            if(before!=null && at-before.first>1800 && !directed)return interruption
            // Each pixel read already passes independent shape/color/uniqueness
            // checks. Both players move, so edge-to-edge displacement is not a
            // player identity gate and must not suppress a new valid bearing.
            if(before!=null && at-before.first<1)return emptyList()
            if(lastRayAt!=Long.MIN_VALUE && at-lastRayAt<250)return emptyList()
            lastRayAt=at;interrupted=false
            val bearing=TrackerBearing(sourceSequence,at-next.roundAnchor,accepted,
                TrackerRay.project(at,accepted,bodyX,bodyY,pose,scale),segment)
            return interruption + RoleIntel("tracker",IntelKind.TRACK,if(bearing.ray==null)"跟踪箭头已记录 · 地图方位待定位" else "跟踪方位线 · 距离未知，非目标路线",
                target=target,origin=IntelOrigin.SCREEN,bearing=bearing)
        }
        val current=marks.groupBy {it.number}.filter { (n,rows)->n in 1..15 && n!=self && rows.size==1 && rows.single().key=="WHITE_GOOSE_MARK" && rows.single().score>=.88f }.mapValues {it.value.single()}
        pending.keys.retainAll(current.keys)
        return current.mapNotNull { (n,mark)->
            val old=pending[n];pending[n]=at to mark.key
            if(old==null || old.second!=mark.key || at-old.first !in 80..700 || !emitted.add(n to mark.key))return@mapNotNull null
            RoleIntel("detective",IntelKind.CHECK,"可见查验标记：白色鹅头像（按原图记录，未推断阵营）",n,origin=IntelOrigin.SCREEN)
        }
    }
}
