package com.gooseassist.roleintel

data class ViewIconMatch(val key: String, val score: Double, val margin: Double, val left: Int, val top: Int, val size: Int, val gray: Boolean = false) {
    val reliable get() = score >= (if(gray) .90 else .85) && margin >= .10
}
data class ViewModeTransition(val roleId: String, val mode: VisionMode, val firstAt: Long, val confirmedAt: Long)

/** A caption has meaning only next to the matching skill icon, never elsewhere in a task window. */
object ViewControlReader {
    fun supports(roleId: String?) = roleId in setOf("astral", "birdwatcher")
    fun read(roleId: String?, icon: ViewIconMatch?, captions: List<String>): VisionMode? {
        if(icon == null || !icon.reliable)return null
        val words=captions.map {it.replace(" ","").trim()}.toSet()
        return when(roleId) {
            "astral" -> if(icon.key!="astral" || ("出窍" in words)==("返回" in words)) null
                else if("返回" in words)VisionMode.ASTRAL else VisionMode.NORMAL
            "birdwatcher" -> when {
                "观察" in words && "取消" in words -> null
                icon.key=="birdwatch_on" && "观察" in words -> VisionMode.NORMAL
                icon.key=="birdwatch_off" && "取消" in words -> VisionMode.BIRDWATCH
                else -> null
            }
            else -> null
        }
    }
}

/** Confirmation uses distinct source frames; missing/late input never means 'returned to normal'. */
class ViewControlTracker {
    private var role: String?=null
    private var candidate: VisionMode?=null
    private var firstAt=0L
    private var lastAt=Long.MIN_VALUE
    private var lastSequence=Long.MIN_VALUE
    private var missedExit=false
    fun observe(roleId: String?, sequence: Long, at: Long, mode: VisionMode?, current: VisionPolicy): ViewModeTransition? {
        if(at<current.since || sequence<=lastSequence || at<=lastAt)return null
        if(role!=roleId || at-lastAt>900 || firstAt<current.since) {candidate=null;role=roleId}
        lastSequence=sequence;lastAt=at
        // One occluded frame may separate two explicit return buttons.
        // The missing observation never confirms or timestamps an exit.
        if(roleId=="birdwatcher" && current.mode==VisionMode.BIRDWATCH && candidate==VisionMode.NORMAL) {
            if(mode==null && !missedExit && at-firstAt<=450) {missedExit=true;return null}
            if(missedExit && at-firstAt>450)candidate=null
        }
        missedExit=false
        if(mode==null || !ViewControlReader.supports(roleId)) {candidate=null;return null}
        if(mode!=candidate) {candidate=mode;firstAt=at;return null}
        if(at-firstAt<100 || mode==current.mode)return null
        val result=ViewModeTransition(roleId!!,mode,firstAt,at)
        candidate=null
        return result
    }
}
