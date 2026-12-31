package com.gooseassist.assist

import com.gooseassist.harness.events.GameEvent
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

data class TaskCountEstimate(val minimum:Int,val maximum:Int,val estimated:Boolean=true) {
    init {require(minimum>=0 && maximum>=minimum)}
    fun text()="任务${if(estimated)"约" else ""} ${if(minimum==maximum)"$minimum" else "$minimum–$maximum"} 个"
}

/** The reference collages are cropped at different scales. Use the actual meeting
 * track for normal 40-task games. Without its end, only report low chart readings. */
object TaskCountReference {
    fun estimate(width:Int,height:Int,trackWidth:Int?=null):TaskCountEstimate? {
        if(width<=0 || height<4)return null
        val ratio=width.toDouble()/height
        if(trackWidth!=null) {
            if(trackWidth.toDouble()/height !in 10.0..14.0 || width>trackWidth || ratio<.15)return null
            val n=(40.0*width/trackWidth).roundToInt().coerceIn(1,40)
            return TaskCountEstimate(n,n)
        }
        if(ratio !in .15..3.10)return null
        val n=(ratio/.30).roundToInt().coerceIn(1,10)
        return TaskCountEstimate(n,n)
    }
}
data class TaskProgressSample(val count:TaskCountEstimate?,val fillWidth:Int,val fillHeight:Int) {
    init {require(fillWidth>=0 && fillHeight>0)}
    fun text()=count?.text() ?: "任务进度已记录 · 数量待核对"
}
data class MeetingTaskRecord(val game:Long,val round:Int,val sample:TaskProgressSample,val sourceAt:Long,val image:EvidenceImage?=null) {
    fun note():String="【任务进度】${sample.text()}\n@task-progress:"+JSONObject().put("v",1).put("gameId",game).put("round",round)
        .put("minimum",sample.count?.minimum).put("maximum",sample.count?.maximum).put("estimated",sample.count?.estimated)
        .put("fillWidth",sample.fillWidth).put("fillHeight",sample.fillHeight).put("sourceAt",sourceAt)
        .put("method",if(sample.count?.estimated==false)"VISIBLE_NUMBER_OR_EMPTY_BAR" else "MEETING_FILL_20261215")
        .put("image",image?.json()).toString()

    companion object {
        const val PREFIX="\n@task-progress:"
        fun read(note:String):MeetingTaskRecord?=runCatching {
            if(!note.contains(PREFIX))return null
            val j=JSONObject(note.substringAfter(PREFIX).substringBefore('\n'))
            if(j.optInt("v")!=1)return null
            val game=j.getLong("gameId");val round=j.getInt("round")
            val width=j.getInt("fillWidth");val height=j.getInt("fillHeight")
            val minimum=if(j.isNull("minimum"))null else j.getInt("minimum")
            val maximum=if(j.isNull("maximum"))null else j.getInt("maximum")
            val count=if(minimum==null || maximum==null)null else TaskCountEstimate(minimum,maximum,
                j.optBoolean("estimated",true))
            val image=if(j.isNull("image"))null else EvidenceImage.read(j.getJSONObject("image"))
            MeetingTaskRecord(game,round,TaskProgressSample(count,width,height),j.getLong("sourceAt"),image)
        }.getOrNull()

        fun history(events:List<GameEvent>):List<MeetingTaskEntry> =
            events.mapNotNull { event->read(event.note)?.let {MeetingTaskEntry(event,it)} }
                .sortedWith(compareBy<MeetingTaskEntry> {it.event.round}.thenBy {it.event.offsetMs}
                    .thenBy {it.event.wallClock}.thenBy {it.event.id})
    }
}

data class MeetingTaskEntry(val event:GameEvent,val record:MeetingTaskRecord)
class MeetingTaskJournal {
    private var game:Long?=null;private var round=0;private var seq=-1L;private var at=-1L
    private var pending:Pair<TaskProgressSample,Long>?=null
    private var confirmations=0
    private val saved=mutableMapOf<Int,MeetingTaskRecord>()
    fun observe(gameId:Long,meeting:Int,sequence:Long,sourceAt:Long,sample:TaskProgressSample?):MeetingTaskRecord? {
        if(gameId<=0 || meeting<=0)return null
        if(game!=gameId) {game=gameId;saved.clear();round=0}
        if(round!=meeting) {round=meeting;seq=-1;at=-1;pending=null}
        if(sequence<=seq || sourceAt<=at)return null
        seq=sequence;at=sourceAt
        if(sample==null) {pending=null;return null}
        val old=pending
        // Frequent matching samples must not keep moving the confirmation clock.
        if(old!=null && sourceAt-old.second<150 && same(old.first,sample))return null
        pending=sample to sourceAt
        if(old==null || sourceAt-old.second !in 150..4000 || !same(old.first,sample)) {
            confirmations=1
            return null
        }
        confirmations++
        // A one-pixel height change must not emit the same count over and over.
        val previous=saved[meeting]?.sample
        // A cropped bar cannot erase an established reading. Give downward corrections
        // an extra frame to distinguish task-bar animation from a genuine revision.
        val baseline=previous?.count
        if(baseline!=null && sample.count==null)return null
        if(baseline!=null && sample.count!=null && sample.count.estimated &&
            sample.count.maximum<baseline.minimum && confirmations<3)return null
        if(previous!=null && (if(sample.count!=null) previous.count==sample.count else same(previous,sample)))return null
        return MeetingTaskRecord(gameId,meeting,sample,sourceAt).also {saved[meeting]=it;if(saved.size>30)saved.remove(saved.keys.min())}
    }
    fun latest(gameId:Long?,meeting:Int)=saved[meeting]?.takeIf {game==gameId}
    fun detail(record:MeetingTaskRecord):String {
        val previous=saved.filterKeys {it<record.round}.maxByOrNull {it.key}?.value?.sample?.count
        val count=record.sample.count
        if(count==null)return "原图已保存"
        if(previous==null)return if(count.estimated)"按任务进度对照图估算" else "游戏画面读数"
        val low=count.minimum-previous.maximum;val high=count.maximum-previous.minimum
        return if(low<0)"进度变化待核对" else "较上轮${if(count.estimated || previous.estimated)"约" else ""}增加 ${if(low==high)"$low" else "$low–$high"} 个"
    }
    private fun same(a:TaskProgressSample,b:TaskProgressSample)=a.count==b.count &&
        (abs(a.fillWidth-b.fillWidth)<=1 && abs(a.fillHeight-b.fillHeight)<=1 ||
            abs(a.fillWidth.toDouble()/a.fillHeight-b.fillWidth.toDouble()/b.fillHeight)<.07)
}
