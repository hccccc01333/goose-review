package com.gooseassist.roleintel

import org.json.JSONObject

enum class ScanCaptureStage { SNAPSHOT, READ_UNAVAILABLE, WINDOW_CLOSED, USE_DECLARED }
enum class ScanBoundary { FIRST_VISIBLE, MAP_REOPENED, SOURCE_GAP, PLAYER_DECLARATION, MEETING, GAME_END, ROLE_CHANGE, CAPTURE_STOP, RESET, MAP_CLOSED }

/** Window IDs describe visible feedback, not an invented count of successful skill activations. */
data class ScanCapture(val windowId: String?,val useId: String?,val stage: ScanCaptureStage,
    val observedOffsetMs: Long,val sourceSequence: Long?,val boundary: ScanBoundary?,val readerStatus: String) {
    init {
        require(observedOffsetMs>=0 && (sourceSequence==null || sourceSequence>=0) && readerStatus.isNotBlank())
        require(windowId==null || windowId.isNotBlank());require(useId==null || useId.isNotBlank())
        require(stage!=ScanCaptureStage.SNAPSHOT || windowId!=null && sourceSequence!=null)
        require(stage!=ScanCaptureStage.USE_DECLARED || useId!=null && sourceSequence==null)
    }
    fun json()=JSONObject().put("v",1).put("windowId",windowId).put("useId",useId).put("stage",stage.name)
        .put("observedOffsetMs",observedOffsetMs).put("sourceSequence",sourceSequence).put("boundary",boundary?.name)
        .put("readerStatus",readerStatus).put("exactActivationOffsetMs",JSONObject.NULL)
        .put("useEvidence",if(useId==null)"NOT_CONFIRMED" else "PLAYER_DECLARATION")
    fun intel(role: String,snapshot: LocalScanSnapshot?=null,areaAt: (Float,Float)->String?={_,_->null}): RoleIntel {
        if(stage==ScanCaptureStage.SNAPSHOT)return snapshot!!.intel(role,areaAt).copy(scanCapture=this)
        return RoleIntel(role,if(stage==ScanCaptureStage.USE_DECLARED)IntelKind.ACTION else IntelKind.SCAN,
            when(stage) {
                ScanCaptureStage.USE_DECLARED->"玩家确认一次探测使用；确认时间不是精确施放时间"
                ScanCaptureStage.READ_UNAVAILABLE->"本帧扫描读取未确认；不是0人，也不推断技能已结束"
                else->"可见扫描段结束；实际使用次数与结束时间仍需证据"
            },origin=if(stage==ScanCaptureStage.USE_DECLARED)IntelOrigin.MANUAL else IntelOrigin.DERIVED,scanCapture=this)
    }
    companion object {
        fun read(j: JSONObject?): ScanCapture?=runCatching {
            j ?: return null;require(j.getInt("v")==1)
            ScanCapture(j.optString("windowId").takeIf {it.isNotBlank()},j.optString("useId").takeIf {it.isNotBlank()},
                ScanCaptureStage.valueOf(j.getString("stage")),j.getLong("observedOffsetMs"),
                if(j.isNull("sourceSequence"))null else j.getLong("sourceSequence"),
                j.optString("boundary").takeIf {it.isNotBlank()}?.let {ScanBoundary.valueOf(it)},j.getString("readerStatus"))
        }.getOrNull()
    }
}

class ScanCaptureJournal {
    private var round=0;private var anchor=0L;private var lastAt=Long.MIN_VALUE;private var lastSeq=-1L
    private var window: String?=null;private var use: String?=null;private var pendingUse: String?=null
    private var unavailable=false;private var closedFrames=0;private var closedAt=Long.MIN_VALUE;private var uses=0
    private var nextBoundary=ScanBoundary.FIRST_VISIBLE
    @Synchronized fun reset(round: Int,anchor: Long) {
        require(round>0 && anchor>=0);this.round=round;this.anchor=anchor;lastAt=Long.MIN_VALUE;lastSeq=-1
        window=null;use=null;pendingUse=null;unavailable=false;closedFrames=0;closedAt=Long.MIN_VALUE;uses=0;nextBoundary=ScanBoundary.FIRST_VISIBLE
    }
    @Synchronized fun declareUse(at: Long): List<ScanCapture> {
        check(round>0 && at>=anchor)
        val id="scan-r$round-u${++uses}-t${at-anchor}"
        val closed=close(at,ScanBoundary.PLAYER_DECLARATION)
        lastAt=maxOf(lastAt,at) // queued pre-declaration frames cannot borrow a future player marker
        pendingUse=id;nextBoundary=ScanBoundary.PLAYER_DECLARATION
        return listOfNotNull(closed,ScanCapture(null,id,ScanCaptureStage.USE_DECLARED,at-anchor,null,ScanBoundary.PLAYER_DECLARATION,"player_marked_next_visible_scan"))
    }
    @Synchronized fun observe(at: Long,sequence: Long,mapOpen: Boolean,snapshot: LocalScanSnapshot?,status: String): List<ScanCapture> {
        if(round==0 || at<anchor || at<=lastAt || sequence<=lastSeq)return emptyList()
        val previous=lastAt;lastAt=at;lastSeq=sequence
        return buildList {
            if(window!=null && previous!=Long.MIN_VALUE && at-previous>1500) {
                close(at,ScanBoundary.SOURCE_GAP)?.let {add(it)};nextBoundary=ScanBoundary.SOURCE_GAP
            }
            if(snapshot!=null) {
                closedFrames=0;unavailable=false
                val start=if(window==null)nextBoundary else null
                if(window==null) {window="scan-r$round-w$sequence";use=pendingUse;pendingUse=null}
                add(ScanCapture(window,use,ScanCaptureStage.SNAPSHOT,at-anchor,sequence,start,status))
            } else if(window!=null) {
                if(!unavailable) {add(ScanCapture(window,use,ScanCaptureStage.READ_UNAVAILABLE,at-anchor,sequence,null,status));unavailable=true}
                if(!mapOpen) {
                    closedFrames=if(closedFrames>0 && at-closedAt<=1500)closedFrames+1 else 1;closedAt=at
                    if(closedFrames>=2) {close(at,ScanBoundary.MAP_CLOSED)?.let {add(it)};nextBoundary=ScanBoundary.MAP_REOPENED}
                }else closedFrames=0
            }
        }
    }
    @Synchronized fun close(at: Long,reason: ScanBoundary): ScanCapture? {
        val old=window ?: return null
        val row=ScanCapture(old,use,ScanCaptureStage.WINDOW_CLOSED,maxOf(0,at-anchor),lastSeq.takeIf {it>=0},reason,"window_boundary_not_skill_end")
        window=null;use=null;unavailable=false;closedFrames=0
        return row
    }
}
