package com.gooseassist.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gooseassist.assist.EncounterEventKind
import com.gooseassist.assist.EncounterNote
import com.gooseassist.assist.GameMapBitmaps
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.RoutePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

internal enum class TerrainMode(val key:String,val label:String,val dwellUnit:Boolean) {
    DWELL("dwell","停留",true),
    ENCOUNTER("encounter","相遇",false),
    COMBAT("combat","出刀·尸体",false),
}

internal data class TerrainSeries(
    val mode:TerrainMode,
    /** round -> (gx,gy) -> value; milliseconds for DWELL, event count for the others. */
    val byRound:Map<Int,Map<Pair<Int,Int>,Long>>,
)

private fun nearestPoint(byRound:Map<Int,List<RoutePoint>>,round:Int,ms:Long):RoutePoint? {
    val list=byRound[round] ?: return null
    var lo=0;var hi=list.size-1;var best:RoutePoint?=null;var bestD=600L
    while(lo<=hi) {
        val mid=(lo+hi) ushr 1
        val p=list[mid]
        val d=abs(p.offsetMs-ms)
        if(d<bestD) {best=p;bestD=d}
        if(p.offsetMs<ms) lo=mid+1 else hi=mid-1
    }
    return best
}

/**
 * Builds the three 3D layers for one game. Dwell uses the same ≤1s same-round/segment rule as
 * the terrain; encounter and kill/body points are placed by the nearest route sample within
 * ±0.5s in the same round. Events without a nearby sample are intentionally not invented.
 */
internal fun buildTerrainSeries(digest:MatchDigest):List<TerrainSeries> {
    val points=digest.points
    val byRound=points.groupBy {it.round}.mapValues {it.value.sortedBy {p->p.offsetMs}}
    val rounds=(digest.rounds+digest.meetingRounds+points.map {it.round}).filter {it>0}.distinct().sorted()
        .ifEmpty {listOf(1)}
    val dwellByRound=linkedMapOf<Int,Map<Pair<Int,Int>,Long>>()
    rounds.forEach {round->
        val grid=dwell(byRound[round].orEmpty())
        if(grid.isNotEmpty())dwellByRound[round]=grid
    }
    val encounters=linkedMapOf<Int,MutableMap<Pair<Int,Int>,Long>>()
    val combat=linkedMapOf<Int,MutableMap<Pair<Int,Int>,Long>>()
    fun add(target:LinkedHashMap<Int,MutableMap<Pair<Int,Int>,Long>>,round:Int,p:RoutePoint?) {
        if(p==null)return
        val gx=(p.x*32).toInt().coerceIn(0,31)
        val gy=(p.y*32).toInt().coerceIn(0,31)
        val grid=target.getOrPut(round){mutableMapOf()}
        grid[gx to gy]=(grid[gx to gy] ?: 0L)+1L
    }
    digest.rows.forEach {row->
        val event=row.event
        val point=nearestPoint(byRound,event.roundIndex,event.offsetMs)
        when(row.category) {
            "encounter"->if(EncounterNote.parse(event.note)?.kind!=EncounterEventKind.LEFT) {
                add(encounters,event.roundIndex,point)
            }
            "kill","body"->add(combat,event.roundIndex,point)
        }
    }
    return listOf(
        TerrainSeries(TerrainMode.DWELL,dwellByRound),
        TerrainSeries(TerrainMode.ENCOUNTER,encounters),
        TerrainSeries(TerrainMode.COMBAT,combat),
    )
}

/**
 * Interactive 3D terrain: the map is tilted into an isometric plane and each sampled 32×32 cell
 * becomes a 3D column. Layer switch changes between dwell / encounters / kill-body; the play
 * button walks rounds one by one so the terrain builds up cumulatively.
 */
@Composable
internal fun DwellTerrain3D(
    series:List<TerrainSeries>,
    rounds:List<Int>,
    mapId:String?,
    modifier:Modifier=Modifier,
) {
    val context=LocalContext.current.applicationContext
    var bitmap by remember(mapId) {mutableStateOf<Bitmap?>(null)}
    LaunchedEffect(mapId) {
        bitmap=withContext(Dispatchers.IO) {
            if(mapId==null)null else runCatching {GameMapBitmaps.loadDisplay(context,mapId)}.getOrNull()
        }
    }
    val activeRounds=remember(rounds) {rounds.filter {it>0}.distinct().sorted().ifEmpty {listOf(1)}}
    var mode by remember {mutableStateOf(TerrainMode.DWELL)}
    var playing by remember {mutableStateOf(false)}
    var scanCount by remember {mutableStateOf(0)}
    val current=series.firstOrNull {it.mode==mode}
    LaunchedEffect(playing,mode) {
        if(playing) {
            for(i in activeRounds.indices) {
                scanCount=i+1
                delay(650)
            }
            playing=false
        }
    }
    val visibleRounds=if(playing)activeRounds.take(scanCount) else activeRounds
    val grid=remember(current,visibleRounds,playing) {
        val result=linkedMapOf<Pair<Int,Int>,Long>()
        if(current!=null) {
            val selected=visibleRounds.toSet()
            for((round,cells) in current.byRound) {
                if(round !in selected)continue
                cells.forEach {(cell,value)->result[cell]=(result[cell] ?: 0L)+value}
            }
        }
        result
    }
    val max=grid.values.maxOrNull() ?: 0L
    val emptyText=when(mode) {
        TerrainMode.DWELL->"连续定位采样不足，暂时画不出 3D 停留柱体"
        TerrainMode.ENCOUNTER->"本局没有可按路线定位的相遇记录"
        TerrainMode.COMBAT->"本局没有可按路线定位的出刀/尸体记录"
    }
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            series.forEach {item->
                val active=item.mode==mode
                Surface(
                    shape=RoundedCornerShape(30.dp),
                    color=if(active)Color(GooseArt.GOLD) else Color(0xFFF2F6FC),
                    contentColor=if(active)Color(GooseArt.INK) else Color(0xFF2C2C2E),
                    modifier=Modifier.clickable {
                        mode=item.mode
                        playing=false
                        scanCount=0
                    },
                ) {
                    Text(item.mode.label,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold,
                        modifier=Modifier.padding(horizontal=11.dp,vertical=6.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(
                shape=RoundedCornerShape(30.dp),
                color=Color(GooseArt.GOLD).copy(alpha=.18f),
                contentColor=Color(GooseArt.GOLD),
                modifier=Modifier.clickable {
                    if(playing) {
                        playing=false
                    } else {
                        scanCount=0
                        playing=true
                    }
                },
            ) {
                Text(if(playing)"逐轮播放中 ${scanCount}/${activeRounds.size}" else "▶ 逐轮播放",
                    style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold,
                    modifier=Modifier.padding(horizontal=11.dp,vertical=6.dp))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(
            Brush.linearGradient(listOf(Color(0xFFFFFFFF),Color(0xFFF3F8FF),Color(0xFFEFF5FF)))
        )) {
            val visualHeight=minOf(maxWidth*.56f,280.dp).coerceAtLeast(188.dp)
            if(max<=0L && !(mode==TerrainMode.DWELL && playing && scanCount==0)) {
                Box(Modifier.fillMaxWidth().height(visualHeight),contentAlignment=Alignment.Center) {
                    Text(emptyText,style=MaterialTheme.typography.bodySmall,color=Color(0xFF6E6E73))
                }
            } else {
                Box(Modifier.fillMaxWidth().height(visualHeight)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val designW=1080f
                        val designH=540f
                        val scale=min(size.width/designW,size.height/designH)
                        val ox=(size.width-designW*scale)/2f
                        val oy=(size.height-designH*scale)/2f
                        val canvas=drawContext.canvas.nativeCanvas
                        canvas.save()
                        canvas.translate(ox,oy)
                        canvas.scale(scale,scale)
                        val fill=Paint(Paint.ANTI_ALIAS_FLAG)
                        val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.STROKE; strokeWidth=1.6f}
                        val plane=Path().apply {
                            moveTo(540f,72f); lineTo(1010f,272f); lineTo(540f,472f); lineTo(70f,272f); close()
                        }
                        fill.style=Paint.Style.FILL
                        fill.color=argb(0x9AB8FF,26)
                        canvas.drawPath(plane,fill)
                        val map=bitmap
                        if(map!=null) {
                            val matrix=Matrix()
                            matrix.setPolyToPoly(
                                floatArrayOf(0f,0f,map.width.toFloat(),0f,0f,map.height.toFloat()),0,
                                floatArrayOf(540f,72f,1010f,272f,70f,272f),0,3,
                            )
                            val mapPaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {alpha=128}
                            canvas.drawBitmap(map,matrix,mapPaint)
                        }
                        stroke.color=argb(0x1C1C1E,30)
                        for(line in 0..32 step 4) {
                            val t=line/32f
                            val ax=540f+t*470f
                            val ay=72f+t*200f
                            val bx=540f+(t-1f)*470f
                            val by=72f+(t+1f)*200f
                            canvas.drawLine(ax,ay,bx,by,stroke)
                            val cx=540f-t*470f
                            val cy=72f+t*200f
                            val dx=540f+(1f-t)*470f
                            val dy=72f+(t+1f)*200f
                            canvas.drawLine(cx,cy,dx,dy,stroke)
                        }
                        stroke.color=argb(0x6E8FFF,85)
                        stroke.strokeWidth=2.5f
                        canvas.drawPath(plane,stroke)
                        val entries=grid.entries.filter {it.value>0}.sortedBy {it.key.first+it.key.second}
                        for((cell,value) in entries) {
                            val (gx,gy)=cell
                            val cx=gx+.5f
                            val cy=gy+.5f
                            val x=540f+(cx-cy)*470f/32f
                            val baseY=72f+(cx+cy)*200f/32f
                            val norm=(value.toFloat()/max).coerceIn(0f,1f)
                            val h=12f+126f*norm
                            val topY=baseY-h
                            val w=5.2f
                            val d=2.8f
                            val base=ramp(norm)
                            val shadow=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=argb(0x1C1C1E,40)}
                            canvas.drawOval(RectF(x-w*2.1f,baseY+d-2f,x+w*2.1f,baseY+d+5f),shadow)
                            val left=Path().apply {
                                moveTo(x-w,baseY); lineTo(x,baseY+d); lineTo(x,topY+d); lineTo(x-w,topY); close()
                            }
                            fill.color=blend(base,argb(0x1C1C1E,255),.28f)
                            canvas.drawPath(left,fill)
                            val right=Path().apply {
                                moveTo(x,baseY+d); lineTo(x+w,baseY); lineTo(x+w,topY); lineTo(x,topY+d); close()
                            }
                            fill.color=blend(base,argb(0x1C1C1E,255),.12f)
                            canvas.drawPath(right,fill)
                            val top=Path().apply {
                                moveTo(x-w,topY); lineTo(x,topY-d); lineTo(x+w,topY); lineTo(x,topY+d); close()
                            }
                            fill.color=blend(base,argb(0xFFFFFF,255),.32f)
                            canvas.drawPath(top,fill)
                            if(value==max) {
                                val glow=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    style=Paint.Style.STROKE; strokeWidth=3f; color=argb(0xFFC857,190)
                                }
                                canvas.drawOval(RectF(x-w-1f,topY-d-1f,x+w+1f,topY+d+1f),glow)
                            }
                        }
                        canvas.restore()
                    }
                    Row(Modifier.fillMaxWidth().align(Alignment.TopStart).padding(12.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Text("3D ${mode.label}热区",style=MaterialTheme.typography.labelLarge,
                            color=Color(0xFF1C1C1E),fontWeight=FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        ArtPill(
                            if(playing)"第 ${scanCount.coerceAtLeast(1)}/${activeRounds.size} 轮"
                            else if(mode.dwellUnit)"单格峰值 ${formatDwell(max)}" else "单格峰值 ${max} 次",
                            Color(GooseArt.GOLD),
                        )
                    }
                    Text(
                        when(mode) {
                            TerrainMode.DWELL->"32×32 采样格 · 柱高=同一轮连续采样累计时间（相邻点 ≤1 秒）"
                            TerrainMode.ENCOUNTER->"32×32 采样格 · 柱高=相遇次数（同轮 ±0.5 秒最近路线点）"
                            TerrainMode.COMBAT->"32×32 采样格 · 柱高=出刀/尸体次数（同轮 ±0.5 秒最近路线点）"
                        },
                        style=MaterialTheme.typography.labelSmall,color=Color(0xFF6E6E73),
                        modifier=Modifier.align(Alignment.BottomStart).padding(12.dp))
                }
            }
        }
        if(max>0L) {
            val areaTotals=linkedMapOf<String,Long>()
            for((cell,value) in grid) {
                val area=mapId?.let {GameMaps.displayArea(it,(cell.first+.5f)/32f,(cell.second+.5f)/32f)} ?: continue
                areaTotals[area]=(areaTotals[area] ?: 0L)+value
            }
            val hotspots=areaTotals.entries.sortedWith(compareByDescending<Map.Entry<String,Long>> {it.value}.thenBy {it.key}).take(3)
            if(hotspots.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("本图层热点",style=MaterialTheme.typography.labelSmall,
                        color=Color(0xFF6E6E73),fontWeight=FontWeight.Bold)
                    val colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.ROSE)
                    hotspots.forEachIndexed {i,(area,value)->
                        ArtPill("${i+1} $area ${if(mode.dwellUnit)formatDwell(value) else "${value}次"}",
                            Color(colors[i%colors.size]))
                    }
                }
            }
        }
    }
}

private fun argb(hex:Int,alpha:Int):Int=(hex and 0xFFFFFF) or (alpha shl 24)

private fun blend(a:Int,b:Int,t:Float):Int {
    val f=t.coerceIn(0f,1f)
    val ar=(a shr 24) and 0xFF
    val rr=(a shr 16) and 0xFF
    val gr=(a shr 8) and 0xFF
    val br=a and 0xFF
    val ab=(b shr 24) and 0xFF
    val rb=(b shr 16) and 0xFF
    val gb=(b shr 8) and 0xFF
    val bb=b and 0xFF
    return ((ar+(ab-ar)*f).toInt().coerceIn(0,255) shl 24) or
        ((rr+(rb-rr)*f).toInt().coerceIn(0,255) shl 16) or
        ((gr+(gb-gr)*f).toInt().coerceIn(0,255) shl 8) or
        (br+(bb-br)*f).toInt().coerceIn(0,255)
}

private fun ramp(t:Float):Int {
    val teal=argb(0x2CD4C4,255)
    val sky=argb(0x45A6FF,255)
    val violet=argb(0x9B7BFF,255)
    val gold=argb(0xFFC857,255)
    return when {
        t<.35f -> blend(teal,sky,t/.35f)
        t<.7f -> blend(sky,violet,(t-.35f)/.35f)
        else -> blend(violet,gold,(t-.7f)/.3f)
    }
}
