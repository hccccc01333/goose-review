@file:OptIn(ExperimentalLayoutApi::class)

package com.gooseassist.ui

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.GameMapBitmaps
import com.gooseassist.assist.GameMaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

internal data class MapHeatLayer(
    val mapId:String?,
    val mapName:String,
    val gameCount:Int,
    val dwell:Map<Pair<Int,Int>,Long>,
)

private data class MapHotspot(val area:String,val ms:Long,val cx:Float,val cy:Float)

/**
 * Multi-game dwell is aggregated per map and then per named room. The map is no longer used as a
 * blurred 32×32 cloud: only the top rooms get numbered markers and a ranked bar list, so the page
 * answers “which room on this map do I keep spending time in”.
 */
@Composable
internal fun MultiRouteHeatCard(layers:List<MapHeatLayer>) {
    ArtCard {
        SectionTitle("常去区域",trailing={
            ArtPill("按地图查看",Color(GooseArt.TEAL))
        })
        if(layers.isEmpty()) {
            Text("所选对局没有同时保存地图与连续路线采样的记录；不同地图不混到同一张图。",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            return@ArtCard
        }
        var selectedId by remember(layers) {mutableStateOf(layers.first().mapId)}
        val selected=layers.firstOrNull {it.mapId==selectedId} ?: layers.first()
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            layers.forEach {layer->
                val active=layer.mapId==selected.mapId
                Surface(onClick={selectedId=layer.mapId},shape=RoundedCornerShape(13.dp),
                    color=if(active)Color(GooseArt.GOLD).copy(alpha=.16f) else MaterialTheme.colorScheme.surface,
                    contentColor=if(active)Color(GooseArt.GOLD) else MaterialTheme.colorScheme.onSurface,
                    border=BorderStroke(1.dp,if(active)Color(GooseArt.GOLD) else MaterialTheme.colorScheme.outlineVariant)) {
                    Row(Modifier.padding(horizontal=10.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("${layer.mapName} · ${layer.gameCount}局",style=MaterialTheme.typography.labelSmall,
                            fontWeight=FontWeight.Bold,maxLines=1)
                    }
                }
            }
        }
        val hotspots=remember(selected) {
            data class Acc(var ms:Long=0L,var wx:Float=0f,var wy:Float=0f)
            val acc=linkedMapOf<String,Acc>()
            selected.dwell.forEach {(cell,value)->
                val area=selected.mapId?.let {GameMaps.displayArea(it,(cell.first+.5f)/32f,(cell.second+.5f)/32f)} ?: return@forEach
                val a=acc.getOrPut(area){Acc()}
                a.ms+=value
                a.wx+=(cell.first+.5f)*value
                a.wy+=(cell.second+.5f)*value
            }
            acc.entries.map { (area,a)->
                MapHotspot(area,a.ms,if(a.ms>0)a.wx/a.ms/32f else .5f,if(a.ms>0)a.wy/a.ms/32f else .5f)
            }.sortedWith(compareByDescending<MapHotspot> {it.ms}.thenBy {it.area}).take(4)
        }
        val context=LocalContext.current.applicationContext
        var bitmap by remember(selected.mapId) {mutableStateOf<ImageBitmap?>(null)}
        LaunchedEffect(selected.mapId) {
            bitmap=withContext(Dispatchers.IO) {
                selected.mapId?.let {id->runCatching {GameMapBitmaps.loadDisplay(context,id)?.asImageBitmap()}.getOrNull()}
            }
        }
        Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF4F8FF))) {
            val image=bitmap
            if(image==null) {
                Box(Modifier.fillMaxWidth().height(300.dp),contentAlignment=Alignment.Center) {
                    Text("正在读取 ${selected.mapName} 地图…",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if(hotspots.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(300.dp),contentAlignment=Alignment.Center) {
                    Text("有路线采样，但采样格没有归属到已识别房间。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Canvas(Modifier.fillMaxWidth().height(300.dp)) {
                    val scale=min(size.width/image.width,size.height/image.height)
                    val dw=image.width*scale;val dh=image.height*scale
                    val dx=(size.width-dw)/2f;val dy=(size.height-dh)/2f
                    drawImage(image,filterQuality=FilterQuality.High,
                        dstOffset=IntOffset(dx.toInt(),dy.toInt()),dstSize=IntSize(dw.toInt(),dh.toInt()))
                    drawRect(Color(0xFFF4F8FF).copy(alpha=.28f),Offset(dx,dy),Size(dw,dh))
                    val colors=listOf(Color(GooseArt.TEAL),Color(GooseArt.GOLD),Color(GooseArt.VIOLET),Color(GooseArt.ROSE))
                    val nc=drawContext.canvas.nativeCanvas
                    val radius=13.dp.toPx()
                    val labelPaint=AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                        typeface=Typeface.DEFAULT_BOLD
                        textSize=10.5.sp.toPx()
                        color=Color.White.toArgb()
                    }
                    val bgPaint=AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {color=Color(0xD90A122A).toArgb()}
                    val numberPaint=AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                        typeface=Typeface.DEFAULT_BOLD
                        textSize=11.sp.toPx()
                        color=Color.White.toArgb()
                        textAlign=AndroidPaint.Align.CENTER
                    }
                    hotspots.forEachIndexed {i,h->
                        val cx=(dx+h.cx.coerceIn(0f,1f)*dw).coerceIn(dx+radius+3.dp.toPx(),dx+dw-radius-3.dp.toPx())
                        val cy=(dy+h.cy.coerceIn(0f,1f)*dh).coerceIn(dy+radius+3.dp.toPx(),dy+dh-radius-3.dp.toPx())
                        val color=colors[i%colors.size]
                        drawCircle(color,radius+2.dp.toPx(),Offset(cx,cy))
                        drawCircle(Color.White,radius+2.dp.toPx(),Offset(cx,cy),style=Stroke(1.5.dp.toPx()))
                        drawCircle(color,radius,Offset(cx,cy))
                        nc.drawText("${i+1}",cx,cy-(numberPaint.ascent()+numberPaint.descent())/2f,numberPaint)
                        val label="${h.area} ${formatDwell(h.ms)}"
                        val tw=labelPaint.measureText(label)
                        val gap=radius+6.dp.toPx()
                        val minLabelX=dx+4.dp.toPx()
                        val maxLabelX=(dx+dw-tw-4.dp.toPx()).coerceAtLeast(minLabelX)
                        val lx=(if(cx+gap+tw<=dx+dw-4.dp.toPx())cx+gap else cx-gap-tw).coerceIn(minLabelX,maxLabelX)
                        val minLabelY=dy+4.dp.toPx()
                        val maxLabelY=(dy+dh-23.dp.toPx()).coerceAtLeast(minLabelY)
                        val labelTop=(cy-11.dp.toPx()).coerceIn(minLabelY,maxLabelY)
                        nc.drawRoundRect(lx-4.dp.toPx(),labelTop,lx+tw+4.dp.toPx(),labelTop+20.dp.toPx(),6.dp.toPx(),6.dp.toPx(),bgPaint)
                        nc.drawText(label,lx,labelTop+15.dp.toPx(),labelPaint)
                    }
                    drawRect(Color(0xFF1C1C1E).copy(alpha=.12f),Offset(dx,dy),Size(dw,dh),style=Stroke(1.4.dp.toPx()))
                }
            }
        }
        val total=hotspots.sumOf {it.ms}
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("${selected.mapName} · ${selected.gameCount} 局有采样 · 展示 ${hotspots.size} 个房间热点",
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.weight(1f))
            if(total>0L)ArtPill("前4合计 ${formatDwell(total)}",Color(GooseArt.GOLD))
        }
        if(hotspots.isNotEmpty()) {
            CareerRanking(rows = hotspots.map { RankRow(it.area, formatDwell(it.ms)) })
        }
    }
}
