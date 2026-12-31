@file:OptIn(ExperimentalLayoutApi::class)

package com.gooseassist.ui

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.*
import com.gooseassist.util.TimeFmt
import kotlin.math.abs

internal fun cleanPlaceName(raw:String):String =
    raw.replace(Regex("""[（(](?:同区域|推断)[^）)]*[）)]"""),"").trim().ifBlank {raw.trim()}

/**
 * Round × area encounter count matrix. Each cell counts distinct seat numbers met there in that
 * round; zero cells stay dim so the hot rows/columns read at a glance.
 */
@Composable
internal fun RoundAreaMatrixCard(rounds:List<RoundStory>) {
    val rows=remember(rounds) {rounds.filter {it.encounters.isNotEmpty()}.sortedBy {it.round}}
    val cells=remember(rows) {
        val map=mutableMapOf<Pair<Int,String>,Int>()
        rows.forEach {r->
            r.encounters.map {it.seat to cleanPlaceName(it.place)}.distinct().forEach {(seat,area)->
                map[r.round to area]=(map[r.round to area] ?: 0)+1
            }
        }
        map
    }
    val areas=remember(rows,cells) {
        cells.entries.groupBy {it.key.second}.mapValues {it.value.sumOf {cell->cell.value}}
            .entries.sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key})
            .take(6).map {it.key}
    }
    // With fewer than 3 encounter rounds / 8 encounters the matrix just repeats the round cards.
    if(rows.size<3 || cells.values.sum()<8) return
    ArtCard {
        SectionTitle("逐轮 × 区域相遇热力矩阵",eyebrow="ROUND × AREA MATRIX",trailing={
            ArtPill("${cells.values.sum()} 次相遇",Color(GooseArt.ROSE))
        })
        if(rows.isEmpty() || areas.isEmpty()) {
            Text("这一局还没有读到可按轮定位的相遇记录。",style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            return@ArtCard
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("轮次",style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold,
                        color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.width(52.dp))
                    areas.forEach {area->
                        Text(area,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold,
                            textAlign=TextAlign.Center,maxLines=1,overflow=TextOverflow.Ellipsis,
                            modifier=Modifier.width(76.dp).padding(horizontal=3.dp))
                    }
                }
                rows.forEach {r->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("第${r.round}轮",style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold,
                            color=Color(GooseArt.GOLD),modifier=Modifier.width(52.dp))
                        areas.forEach {area->
                            val count=cells[r.round to area] ?: 0
                            val bg=when {
                                count<=0 -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.42f)
                                count==1 -> Color(GooseArt.TEAL).copy(alpha=.24f)
                                count==2 -> Color(GooseArt.AMBER).copy(alpha=.32f)
                                else -> Color(GooseArt.ROSE).copy(alpha=.38f)
                            }
                            Box(Modifier.width(76.dp).padding(horizontal=3.dp).height(38.dp)
                                .clip(RoundedCornerShape(10.dp)).background(bg),contentAlignment=Alignment.Center) {
                                Text(if(count==0)"·" else count.toString(),style=MaterialTheme.typography.titleSmall,
                                    fontWeight=FontWeight.Bold,
                                    color=if(count==0) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.5f)
                                    else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
            listOf(0 to "0",1 to "1",2 to "2",3 to "3+").forEach {(level,label)->
                val bg=when(level) {
                    0 -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.55f)
                    1 -> Color(GooseArt.TEAL).copy(alpha=.34f)
                    2 -> Color(GooseArt.AMBER).copy(alpha=.4f)
                    else -> Color(GooseArt.ROSE).copy(alpha=.46f)
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(bg))
                    Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

internal enum class TimelineKind(val label:String) { SKILL("技能"), KILL("出刀"), BODY("尸体"), ENCOUNTER("相遇"), MEETING("会议") }
internal data class TimelineMarker(val timeMs:Long,val round:Int,val kind:TimelineKind,val label:String)
internal data class TimelineBand(val round:Int,val startMs:Long,val endMs:Long,val meeting:Boolean)
internal data class TimelineBucket(val startMs:Long,val endMs:Long,val count:Int)
internal data class SingleTimeline(val durationMs:Long,val bands:List<TimelineBand>,val markers:List<TimelineMarker>,
    val encounterBuckets:List<TimelineBucket> = emptyList())

/** Event band builder based on saved event wall clocks relative to game start; missing gaps stay missing. */
internal fun buildSingleTimeline(digest:MatchDigest):SingleTimeline {
    val started=digest.session.game.startedAt
    val ended=digest.session.game.endedAt ?: started
    val rawDuration=(ended-started).coerceAtLeast(1L)
    fun rel(wall:Long):Long=(wall-started).coerceIn(0L,rawDuration)
    val markers=mutableListOf<TimelineMarker>()
    digest.rows.forEach {row->
        val kind=when(row.category) {
            "skills"->TimelineKind.SKILL
            "kill"->TimelineKind.KILL
            "body"->TimelineKind.BODY
            "encounter"-> {
                if(EncounterNote.parse(row.event.note)?.kind==EncounterEventKind.LEFT) null
                else TimelineKind.ENCOUNTER
            }
            else->null
        } ?: return@forEach
        val title=row.title.takeIf {it.isNotBlank()} ?: when(kind) {
            TimelineKind.ENCOUNTER->"遇到 ${row.players.joinToString("、") {it.toString()+"号"}}"
            TimelineKind.SKILL->"技能记录"
            TimelineKind.KILL->"出刀"
            TimelineKind.BODY->"发现尸体"
            else->kind.label
        }
        val label=if(kind==TimelineKind.ENCOUNTER) title else {
            val detail=row.detail.takeIf {it.isNotBlank() && !EncounterPlaces.isUnknown(it)}
            listOfNotNull(title,detail).joinToString(" · ")
        }
        markers+=TimelineMarker(rel(row.event.wallClock),row.event.roundIndex.coerceAtLeast(1),kind,digest.namedText(label))
    }
    val meetingEvents=digest.events.filter {it.type==EventType.MEETING_START || it.type==EventType.MEETING_END}
        .sortedBy {it.wallClock}
    val duration=maxOf(rawDuration,markers.maxOfOrNull {it.timeMs} ?: 0L,1L)
    val bands=mutableListOf<TimelineBand>()
    var cursor=0L
    var round=1
    var meetingStart:Long?=null
    var meetingNo=0
    meetingEvents.forEach {event->
        val pos=(event.wallClock-started).coerceIn(0L,duration)
        if(event.type==EventType.MEETING_START) {
            if(pos>cursor) bands+=TimelineBand(round,cursor,pos,false)
            if(meetingStart==null) {
                meetingStart=pos
                meetingNo++
                markers+=TimelineMarker(pos,round,TimelineKind.MEETING,"第 $round 轮会议 #$meetingNo")
            }
            cursor=maxOf(cursor,pos)
        } else {
            val start=meetingStart
            if(start!=null && pos>=start) {
                if(pos>start) bands+=TimelineBand(round,start,pos,true)
                cursor=maxOf(cursor,pos)
                round++
                meetingStart=null
            }
        }
    }
    val pending=meetingStart
    if(pending!=null) {
        if(duration>pending) bands+=TimelineBand(round,pending,duration,true)
        cursor=maxOf(cursor,pending)
    } else if(cursor<duration) {
        bands+=TimelineBand(round,cursor,duration,false)
    }
    if(bands.isEmpty()) bands+=TimelineBand(1,0,duration,false)
    val endTime=maxOf(duration,bands.maxOfOrNull {it.endMs} ?: 0L)
    val encounterMarkers=markers.filter {it.kind==TimelineKind.ENCOUNTER}
    val bucketSize=maxOf(1L,(endTime+23)/24)
    val buckets=(0 until 24).map {i->
        val start=i*bucketSize
        val end=minOf(endTime,start+bucketSize)
        val count=if(end>start)encounterMarkers.count {m->
            m.timeMs>=start && (m.timeMs<end || (i==23 && m.timeMs==end))
        } else 0
        TimelineBucket(start,end,count)
    }
    return SingleTimeline(endTime,bands,
        markers.sortedWith(compareBy<TimelineMarker> {it.timeMs}.thenBy {it.kind.ordinal}),buckets)
}

@Composable
internal fun EventTimelineCard(digest:MatchDigest) {
    val timeline=remember(digest){buildSingleTimeline(digest)}
    val selectable=remember(timeline){timeline.markers.filter {it.kind!=TimelineKind.ENCOUNTER}}
    var selected by remember(timeline){mutableStateOf<TimelineMarker?>(null)}
    ArtCard {
        SectionTitle("单局事件时间带",eyebrow="EVENT TIMELINE",trailing={ArtPill("点按查看",Color(GooseArt.TEAL))})
            Canvas(Modifier.fillMaxWidth().height(148.dp).clip(RoundedCornerShape(14.dp))
                .background(Color(0xFFF4F8FF))
                .pointerInput(timeline) {
                    detectTapGestures {offset->
                        val pad=12.dp.toPx()
                        val usable=(size.width-2*pad).coerceAtLeast(1f)
                        val total=timeline.durationMs.coerceAtLeast(1L)
                        val t=((offset.x-pad)/usable*total).toLong().coerceIn(0L,total)
                        val threshold=maxOf(3000L,total/40)
                        selected=selectable.minByOrNull {abs(it.timeMs-t)}
                            ?.takeIf {abs(it.timeMs-t)<=threshold}
                    }
                }) {
                val pad=14.dp.toPx()
                val usable=(size.width-2*pad).coerceAtLeast(1f)
                val total=timeline.durationMs.coerceAtLeast(1L)
                fun x(ms:Long)=pad+((ms.toFloat()/total).coerceIn(0f,1f))*usable
                val bandTop=9.dp.toPx(); val bandH=22.dp.toPx()
                timeline.bands.forEachIndexed {i,band->
                    val x1=x(band.startMs);val x2=x(band.endMs)
                    if(x2-x1<1.5f) return@forEachIndexed
                    val color=when {
                        band.meeting->Color(GooseArt.VIOLET).copy(alpha=.35f)
                        i%2==0->Color(GooseArt.TEAL).copy(alpha=.20f)
                        else->Color(GooseArt.TEAL).copy(alpha=.11f)
                    }
                    drawRoundRect(color,Offset(x1,bandTop),Size(x2-x1-1.5f,bandH),CornerRadius(6.dp.toPx()))
                    if(x2-x1>28.dp.toPx()) {
                        val paint=AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            typeface=Typeface.DEFAULT_BOLD
                            textSize=9.sp.toPx()
                            textAlign=AndroidPaint.Align.CENTER
                            this.color=Color(0xFF1C1C1E).copy(alpha=.82f).toArgb()
                        }
                        val txt=if(band.meeting)"会议 · 第${band.round}轮" else "第${band.round}轮"
                        val maxWidth=(x2-x1-4.dp.toPx())
                        val fit=paint.breakText(txt,true,maxWidth,null)
                        if(fit>=2)drawContext.canvas.nativeCanvas.drawText(txt.take(fit),(x1+x2)/2f,bandTop+15.dp.toPx(),paint)
                    }
                }
                val axisY=size.height-18.dp.toPx()
                val intervalMs=listOf(15_000L,30_000L,60_000L,120_000L,180_000L,300_000L,600_000L,1_200_000L)
                    .firstOrNull {total.toDouble()/it<=4.5} ?: 1_800_000L
                val tickPaint=AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    textSize=9.sp.toPx()
                    color=Color(0xFF1C1C1E).copy(alpha=.55f).toArgb()
                    textAlign=AndroidPaint.Align.CENTER
                }
                val eventY=62.dp.toPx()
                var tick=0L
                while(tick<=total) {
                    val tx=x(tick)
                    drawLine(Color(0xFF1C1C1E).copy(alpha=.14f),Offset(tx,bandTop+bandH+4.dp.toPx()),
                        Offset(tx,axisY-8.dp.toPx()),strokeWidth=1.dp.toPx())
                    if(tick>0 && tx>pad+16.dp.toPx() && tx<size.width-pad-16.dp.toPx())
                        drawContext.canvas.nativeCanvas.drawText(TimeFmt.mmss(tick),tx,axisY+4.dp.toPx(),tickPaint)
                    tick+=intervalMs
                }
                drawLine(Color(0xFF1C1C1E).copy(alpha=.18f),Offset(pad,eventY),Offset(size.width-pad,eventY),strokeWidth=1.dp.toPx())
                // Encounters are aggregated into a 24-bin density lane instead of drawing one
                // tick per record; dense games no longer turn the bottom lane into a barcode.
                val densityBase=size.height-36.dp.toPx()
                val densityMax=26.dp.toPx()
                val maxBucket=timeline.encounterBuckets.maxOfOrNull {it.count}?.coerceAtLeast(1) ?: 1
                timeline.encounterBuckets.forEach {bucket->
                    if(bucket.count<=0)return@forEach
                    val x1=x(bucket.startMs)+1.dp.toPx()
                    val x2=x(bucket.endMs)-1.dp.toPx()
                    if(x2<=x1)return@forEach
                    val h=maxOf(3.dp.toPx(),densityMax*bucket.count/maxBucket)
                    drawRoundRect(Color(GooseArt.ROSE).copy(alpha=.46f),Offset(x1,densityBase-h),
                        Size(x2-x1,h),CornerRadius(3.dp.toPx()))
                }
                timeline.markers.forEach {marker->
                    if(marker.kind==TimelineKind.ENCOUNTER)return@forEach
                    val mx=x(marker.timeMs)
                    when(marker.kind) {
                        TimelineKind.SKILL->drawCircle(Color(GooseArt.TEAL),4.dp.toPx(),Offset(mx,eventY))
                        TimelineKind.KILL->drawCircle(Color(GooseArt.ROSE),4.6.dp.toPx(),Offset(mx,eventY))
                        TimelineKind.BODY->{
                            val s=4.dp.toPx()
                            drawPath(Path().apply {
                                moveTo(mx,eventY-s);lineTo(mx+s,eventY);lineTo(mx,eventY+s);lineTo(mx-s,eventY);close()
                            },Color(GooseArt.AMBER))
                        }
                        TimelineKind.MEETING->{
                            drawCircle(Color(GooseArt.VIOLET),4.2.dp.toPx(),Offset(mx,eventY))
                        }
                        TimelineKind.ENCOUNTER->Unit
                    }
                }
                selected?.let {marker->
                    val mx=x(marker.timeMs)
                    val my=eventY
                    drawCircle(Color(0xFF1C1C1E),9.dp.toPx(),Offset(mx,my),style=Stroke(1.8.dp.toPx()))
                    drawLine(Color(0xFF1C1C1E).copy(alpha=.5f),Offset(mx,bandTop+bandH+4.dp.toPx()),
                        Offset(mx,axisY-8.dp.toPx()),strokeWidth=1.2.dp.toPx(),pathEffect=null)
                }
        }
        val chosen=selected
        if(chosen!=null) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(Color(GooseArt.PAPER)).padding(horizontal=10.dp,vertical=7.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ArtPill("R${chosen.round} · ${TimeFmt.mmss(chosen.timeMs)}",Color(GooseArt.GOLD),filled=true)
                Text(chosen.label,style=MaterialTheme.typography.labelMedium,modifier=Modifier.weight(1f),maxLines=2,
                    overflow=TextOverflow.Ellipsis)
            }
        } else {
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            listOf(
                TimelineKind.MEETING to Color(GooseArt.VIOLET),
                TimelineKind.SKILL to Color(GooseArt.TEAL),
                TimelineKind.KILL to Color(GooseArt.ROSE),
                TimelineKind.BODY to Color(GooseArt.AMBER),
                TimelineKind.ENCOUNTER to Color(GooseArt.ROSE).copy(alpha=.46f),
            ).forEach {(kind,color)->
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                    Text(kind.label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
