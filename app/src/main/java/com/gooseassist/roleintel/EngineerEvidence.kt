package com.gooseassist.roleintel

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** Circle geometry belongs to its screenshot. A failed map fit must never fall back to self position. */
data class EngineerCircle(val x: Float, val y: Float, val radius: Float, val score: Float) {
    init { require(listOf(x,y,radius,score).all { it.isFinite() } && x>=0 && y>=0 && radius>0 && score in 0f..1f) }
    fun json()=JSONObject().put("x",x).put("y",y).put("radius",radius).put("score",score)
}

data class EngineerRange(val sourceWidth: Int,val sourceHeight: Int,val circles: List<EngineerCircle>,val mapFit: ScanMapFit?) {
    init {
        require(sourceWidth in 1..4096 && sourceHeight in 1..4096 && circles.size in 1..15)
        require(circles.all { it.x-it.radius>=0 && it.y-it.radius>=0 && it.x+it.radius<sourceWidth && it.y+it.radius<sourceHeight })
    }
    val mapId get()=mapFit?.let {if(it.mapId==com.gooseassist.assist.GameMaps.SHIP)"mother_goose_reference_v2" else it.mapId}
    // This reference is a single deck; unknown/unregistered maps retain an unknown floor.
    val floorId get()=if(mapFit?.mapId==com.gooseassist.assist.GameMaps.SHIP)"single_deck" else null
    fun contains(x: Float,y: Float): Boolean? {
        val fit=mapFit ?: return null
        val determinant=fit.a*fit.d-fit.b*fit.c
        val px=x*fit.width-fit.tx;val py=y*fit.height-fit.ty
        val sx=(fit.d*px-fit.b*py)/determinant;val sy=(-fit.c*px+fit.a*py)/determinant
        return circles.any { hypot(sx-it.x,sy-it.y)<=it.radius }
    }
    fun json()=JSONObject().put("reader","engineer-range-candidate-v1").put("space","source_image_pixels")
        .put("sourceWidth",sourceWidth).put("sourceHeight",sourceHeight).put("circles",JSONArray(circles.map {it.json()}))
        .put("mapId",mapId).put("floorId",floorId).put("mapFit",mapFit?.json())
    companion object {
        fun read(j: JSONObject?): EngineerRange?=runCatching {
            j ?: return null
            require(j.getString("reader")=="engineer-range-candidate-v1" && j.getString("space")=="source_image_pixels")
            val c=j.getJSONArray("circles")
            EngineerRange(j.getInt("sourceWidth"),j.getInt("sourceHeight"),(0 until c.length()).map {i->c.getJSONObject(i).let {
                EngineerCircle(it.getDouble("x").toFloat(),it.getDouble("y").toFloat(),it.getDouble("radius").toFloat(),it.getDouble("score").toFloat())
            }},j.optJSONObject("mapFit")?.let { ScanMapFit.read(it) })
        }.getOrNull()
    }
}

enum class EngineerStage { ALERT_OBSERVED, RANGE_CANDIDATE, CLOSED }
enum class EngineerClose { NEXT_ALERT, MEETING, GAME_END, ROLE_CHANGE, RESET, CAPTURE_STOP }

/** Alert observation is an upper observation boundary, never the hidden exact sabotage activation time. */
data class EngineerEvidence(
    val episodeId: String,val stage: EngineerStage,val observedOffsetMs: Long,val sourceSequence: Long,
    val alertObservedOffsetMs: Long?,val previousClearOffsetMs: Long?,val range: EngineerRange?=null,
    val closeReason: EngineerClose?=null,val rangeWasObserved: Boolean=false,val reminderDelivered: Boolean=false,
) {
    init {
        require(episodeId.isNotBlank() && observedOffsetMs>=0 && sourceSequence>=0)
        require(alertObservedOffsetMs==null || alertObservedOffsetMs in 0..observedOffsetMs)
        require(previousClearOffsetMs==null || alertObservedOffsetMs!=null && previousClearOffsetMs in 0..alertObservedOffsetMs)
        require((stage==EngineerStage.RANGE_CANDIDATE)==(range!=null))
        require((stage==EngineerStage.CLOSED)==(closeReason!=null))
    }
    fun json()=JSONObject().put("episodeId",episodeId).put("stage",stage.name)
        .put("observedOffsetMs",observedOffsetMs).put("sourceSequence",sourceSequence)
        .put("eventOffsetMs",JSONObject.NULL).put("alertObservedOffsetMs",alertObservedOffsetMs)
        .put("previousClearOffsetMs",previousClearOffsetMs).put("range",range?.json())
        .put("closeReason",closeReason?.name).put("rangeWasObserved",rangeWasObserved).put("reminderDelivered",reminderDelivered)
    fun intel(): RoleIntel {
        val result=when(stage) {
            EngineerStage.ALERT_OBSERVED->"画面出现紧急事件提示；请打开地图查看本次工程师范围"
            EngineerStage.RANGE_CANDIDATE->"记录${range!!.circles.size}个红圈；${range.mapFit?.let {com.gooseassist.assist.GameMaps.find(it.mapId)?.name} ?: "保留原图，地图未定位"}"
            EngineerStage.CLOSED->if(rangeWasObserved)"本次记录结束，红圈候选可回看" else "本次记录结束，未观察到可保存的红圈；不代表没有出现红圈"
        }
        return RoleIntel("engineer",IntelKind.SABOTAGE,result,origin=when(stage) {
            EngineerStage.ALERT_OBSERVED->IntelOrigin.SCREEN
            EngineerStage.RANGE_CANDIDATE->IntelOrigin.VISION_MODEL
            EngineerStage.CLOSED->IntelOrigin.DERIVED
        },engineer=this)
    }
    companion object {
        fun read(j: JSONObject?): EngineerEvidence?=runCatching {
            j ?: return null
            EngineerEvidence(j.getString("episodeId"),EngineerStage.valueOf(j.getString("stage")),j.getLong("observedOffsetMs"),j.getLong("sourceSequence"),
                if(j.isNull("alertObservedOffsetMs"))null else j.getLong("alertObservedOffsetMs"),
                if(j.isNull("previousClearOffsetMs"))null else j.getLong("previousClearOffsetMs"),EngineerRange.read(j.optJSONObject("range")),
                j.optString("closeReason").takeIf {it.isNotBlank()}?.let {EngineerClose.valueOf(it)},j.getBoolean("rangeWasObserved"),j.optBoolean("reminderDelivered"))
        }.getOrNull()
    }
}

/** Two new observations, not two reads of cached text. Missing/blocked frames never prove a clear screen. */
class EngineerJournal {
    private var round=0;private var anchor=0L;private var latestAt=Long.MIN_VALUE;private var latestSequence=-1L
    private var pending: Pair<Long,Long>?=null;private var clearCount=0;private var clearAt=Long.MIN_VALUE;private var lastClear: Long?=null
    private var alertVisible=false;private var current: EngineerEvidence?=null;private var lastRange: EngineerRange?=null
    @Synchronized fun reset(round: Int,anchor: Long) {
        require(round>0 && anchor>=0);this.round=round;this.anchor=anchor;latestAt=Long.MIN_VALUE;latestSequence=-1
        pending=null;clearCount=0;clearAt=Long.MIN_VALUE;lastClear=null;alertVisible=false;current=null;lastRange=null
    }
    @Synchronized fun observe(at: Long,sequence: Long,alert: Boolean?,range: EngineerRange?,confirmedAlert:Boolean=false): List<EngineerEvidence> {
        if(round==0 || at<anchor || at<=latestAt || sequence<=latestSequence)return emptyList()
        latestAt=at;latestSequence=sequence
        val offset=at-anchor
        return buildList {
            if(alert!=null && range==null)lastRange=null // a later map opening is another observation, even at the same range
            when(alert) {
                null->{pending=null;clearCount=0}
                false->{pending=null;clearCount=if(clearCount>0 && at-clearAt<=1500)clearCount+1 else 1;clearAt=at
                    if(clearCount>=2) {alertVisible=false;lastClear=offset}}
                true->{
                    clearCount=0
                    if(!alertVisible) {
                        val old=pending
                        if(!confirmedAlert && (old==null || at-old.first>1500))pending=at to sequence
                        else {
                            current?.let {add(it.copy(stage=EngineerStage.CLOSED,observedOffsetMs=offset,sourceSequence=sequence,range=null,closeReason=EngineerClose.NEXT_ALERT))}
                            val first=if(confirmedAlert)at to sequence else old!!
                            val e=EngineerEvidence("engineer-r$round-s${first.second}",EngineerStage.ALERT_OBSERVED,offset,sequence,first.first-anchor,lastClear)
                            current=e;lastRange=null;add(e);alertVisible=true;pending=null
                        }
                    }
                }
            }
            if(range!=null) {
                val e=current ?: EngineerEvidence("engineer-r$round-orphan-s$sequence",EngineerStage.RANGE_CANDIDATE,offset,sequence,null,null,range).also {current=it}
                // Only materially changed geometry creates another saved observation; map jitter is not a new sabotage.
                if(!sameRange(lastRange,range)) {
                    val row=e.copy(stage=EngineerStage.RANGE_CANDIDATE,observedOffsetMs=offset,sourceSequence=sequence,range=range,closeReason=null,rangeWasObserved=true)
                    current=row;lastRange=range;add(row)
                }
            }
        }
    }
    @Synchronized fun close(at: Long,reason: EngineerClose): EngineerEvidence? {
        val e=current ?: return null
        current=null;lastRange=null;pending=null;alertVisible=false
        return e.copy(stage=EngineerStage.CLOSED,observedOffsetMs=maxOf(at-anchor,e.observedOffsetMs),range=null,closeReason=reason)
    }
    private fun sameRange(a: EngineerRange?,b: EngineerRange): Boolean {
        if(a==null || a.circles.size!=b.circles.size || a.mapId!=b.mapId)return false
        // Without independent registration, screen movement cannot be treated as the same world range.
        val af=a.mapFit ?: return a.sourceWidth==b.sourceWidth && a.sourceHeight==b.sourceHeight && a.circles.zip(b.circles).all {(x,y)->hypot(x.x-y.x,x.y-y.y)<2 && kotlin.math.abs(x.radius-y.radius)<2}
        val bf=b.mapFit ?: return false
        val remaining=b.circles.toMutableList()
        return a.circles.all {x->
            val p=af.project(x.x,x.y) ?: return@all false
            val r=x.radius*hypot(af.a,af.c)/af.width
            val i=remaining.indexOfFirst {y->bf.project(y.x,y.y)?.let {q->hypot((p.first-q.first).toDouble(),(p.second-q.second).toDouble())<.005 && kotlin.math.abs(r-y.radius*hypot(bf.a,bf.c)/bf.width)<.005}==true}
            if(i<0)false else {remaining.removeAt(i);true}
        }
    }
}

object EngineerAlertReader {
    // Current client's C_BattleEventTips_UrgentEvent. No matching a generic 破坏 button or task instruction.
    fun read(lines: List<String>): Boolean=lines.any {it.replace(" ","").trim() == "触发紧急事件"}
}
