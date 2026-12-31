package com.gooseassist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gooseassist.R
import com.gooseassist.assist.ServiceLocator
import java.time.*
import java.time.format.DateTimeFormatter


import com.gooseassist.assist.GameMapBitmaps
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MatchHighlights(digest:MatchDigest,open:(String)->Unit) {
    val players=remember(digest){buildPlayerDossiers(digest)}
    val byRound=remember(digest) { digest.points.groupBy {it.round} }
    val context=LocalContext.current.applicationContext
    val image by produceState<ImageBitmap?>(null,digest.map?.id) {
        value=withContext(Dispatchers.IO) {
            digest.map?.id?.let {runCatching {GameMapBitmaps.loadDisplay(context,it)?.asImageBitmap()}.getOrNull()}
        }
    }
    @Composable fun route() {
        Surface({open("route")},color=SkyPaper,shape=RoundedCornerShape(26.dp),modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Headline("行动路线",Modifier.weight(1f),19)
                    CaptionLine("回放  ↗",color=Ink)
                }
                val map=image
                Box(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF253551)),contentAlignment=Alignment.Center) {
                    if(map==null || byRound.isEmpty()) Text(if(byRound.isEmpty())"本局没有路线记录" else digest.mapName,color=Color.White)
                    else Canvas(Modifier.fillMaxSize()){
                        val scale=minOf(size.width/map.width,size.height/map.height)
                        val w=map.width*scale
                        val h=map.height*scale
                        val dx=(size.width-w)/2
                        val dy=(size.height-h)/2
                        drawImage(map,dstOffset=IntOffset(dx.toInt(),dy.toInt()),dstSize=IntSize(w.toInt(),h.toInt()),filterQuality=FilterQuality.Medium)
                        drawRect(Ink.copy(.22f))
                        // Thumbnail shows the samples themselves. No interpolated lines over gaps.
                        byRound.values.forEachIndexed { i,points ->
                            val color=listOf(Color(0xFFFFDD68),Color(0xFF76F6EA),OrchidPaper,Color.White)[i%4]
                            val samples=points.asSequence().filterIndexed {j,_->j%maxOf(points.size/1800,1)==0}
                                .map {Offset(dx+w*it.x,dy+h*it.y)}.toList()
                            drawPoints(samples,PointMode.Points,Ink.copy(.6f),4.dp.toPx(),StrokeCap.Round)
                            drawPoints(samples,PointMode.Points,color,2.3.dp.toPx(),StrokeCap.Round)
                        }
                    }
                }
                CaptionLine("${byRound.size} 轮路线   ·   遇见 ${digest.people.size} 人",color=Ink)
            }
        }
    }
    @Composable fun roster() {
        Surface({open("players")},color=Color.White,shape=RoundedCornerShape(26.dp),modifier=Modifier.fillMaxWidth()){
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Headline("赛后结算",Modifier.weight(1f),19)
                    CaptionLine("全部  ↗",color=Ink)
                }
                Column(Modifier.fillMaxWidth().heightIn(min=160.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    players.take(3).forEach {p-> NotebookPlayer(p) }
                    if(players.isEmpty())Text("这局没有读到结算名单",color=Apple.Secondary)
                }
                CaptionLine("已知身份 ${players.count {it.role!=null}} 人   ·   已知昵称 ${digest.roster.count {it.nickname!=null}} 人")
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()){
        if(maxWidth>=620.dp) Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){
            Box(Modifier.weight(1.1f)){route()}
            Box(Modifier.weight(1f)){roster()}
        } else Column(verticalArrangement=Arrangement.spacedBy(14.dp)){route();roster()}
    }
}

@Composable
internal fun NotebookPlayer(p:PlayerDossier) {
    Row(Modifier.fillMaxWidth().heightIn(min=49.dp).background(Mist,RoundedCornerShape(16.dp))
        .padding(horizontal=10.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
        Text(p.seat.toString().padStart(2,'0'),color=Apple.Secondary,fontSize=12.sp,fontWeight=FontWeight.SemiBold)
        if(p.roleId!=null) AppleRoleBadge(p.roleId,34.dp,framed=false)
        CaptionLine(p.nickname ?: "昵称未知",Modifier.weight(1f),color=Ink,size=14)
        Text(p.role ?: "身份未知",Modifier.background(when(p.faction){"goose"->SkyPaper;"duck"->OrchidPaper;"neutral"->ApricotPaper;else->Color.White},CircleShape)
            .padding(horizontal=9.dp,vertical=4.dp),fontSize=12.sp,color=Ink,maxLines=1)
    }
}
