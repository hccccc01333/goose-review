@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gooseassist.assist.*
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

internal val SeatColorSeed=listOf(
    0xFFF7F7F4,0xFF64A4DD,0xFF36B99A,0xFFE8A6D9,0xFFF45161,0xFFF4CF62,0xFFF9A459,0xFFB39687,
    0xFF777973,0xFFAA80D5,0xFFA9E85A,0xFF9BDAED,0xFFE67CC6,0xFFB8B9B1,0xFFF2DBB5,
)
internal fun seatColor(seat:Int)=Color(SeatColorSeed[(seat-1).coerceIn(0,14)])
internal fun seatTextColor(seat:Int)=if((seat-1).coerceIn(0,14) in listOf(0,5,6,7,10,11,14)) Color(0xFF1E2421) else Color.White

@Composable
internal fun ShareStrip(onLong:()->Unit,onShort:()->Unit,label:String="分享",modifier:Modifier=Modifier) {
    Row(modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(if(label=="分享")label else "分享$label",style=MaterialTheme.typography.labelMedium,
            color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.weight(1f))
        OutlinedButton(onClick=onShort,contentPadding=PaddingValues(horizontal=12.dp)) {Text("卡片")}
        Button(onClick=onLong,contentPadding=PaddingValues(horizontal=14.dp)) {Text("长图")}
    }
}

/** 轻量路线速写：按轮分色、按时间连接；不替代可交互的路线回放。 */
@Composable
internal fun RouteSketch(points:List<RoutePoint>,marks:List<Mark>,modifier:Modifier=Modifier,
    accent:Color=Color(GooseArt.TEAL),background:Color=Color(GooseArt.INK),showLegend:Boolean=true) {
    val rounds=points.map {it.round}.distinct().sorted()
    val palette=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.LAVENDER,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(background)) {
        Box(Modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(176.dp).padding(14.dp)) {
            // 图纸网格
            val grid=18.dp.toPx()
            var x=0f
            while(x<size.width) {drawLine(Color.White.copy(alpha=.045f),Offset(x,0f),Offset(x,size.height),1f);x+=grid}
            var y=0f
            while(y<size.height) {drawLine(Color.White.copy(alpha=.045f),Offset(0f,y),Offset(size.width,y),1f);y+=grid}
            if(points.isEmpty()) return@Canvas
            val pad=10.dp.toPx()
            fun sx(v:Float)=pad+(size.width-2*pad)*v
            fun sy(v:Float)=pad+(size.height-2*pad)*v
            val colorOf=rounds.associateBy {it}.keys.associateWith {r->Color(palette[rounds.indexOf(r)%palette.size])}
            for(i in 1 until points.size) {
                val a=points[i-1];val b=points[i]
                if(a.round!=b.round || a.segment!=b.segment || b.breakBefore==true)continue
                if(kotlin.math.abs(b.offsetMs-a.offsetMs)>3500)continue
                val col=colorOf[b.round] ?: accent
                drawLine(Color.Black.copy(alpha=.5f),Offset(sx(a.x),sy(a.y)),Offset(sx(b.x),sy(b.y)),7.dp.toPx(),StrokeCap.Round)
                drawLine(col.copy(alpha=.9f),Offset(sx(a.x),sy(a.y)),Offset(sx(b.x),sy(b.y)),3.2.dp.toPx(),StrokeCap.Round)
            }
            points.filterIndexed {i,p->i==0 || points[i-1].round!=p.round}.forEach {p->
                drawCircle(Color.White,5.dp.toPx(),Offset(sx(p.x),sy(p.y)))
                drawCircle(colorOf[p.round] ?: accent,3.dp.toPx(),Offset(sx(p.x),sy(p.y)))
            }
            marks.filter {it.point!=null}.forEach {m->
                val p=m.point!!
                val col=if(m.moment.skill) Color(GooseArt.GOLD) else Color.White
                drawCircle(Color.Black.copy(alpha=.45f),8.dp.toPx(),Offset(sx(p.x),sy(p.y)))
                drawCircle(col,4.6.dp.toPx(),Offset(sx(p.x),sy(p.y)))
            }
        }
        if(points.isEmpty()) Box(Modifier.matchParentSize(),contentAlignment=Alignment.Center) {
            Text("这局没有可绘制的路线定位",color=Color.White.copy(alpha=.7f),style=MaterialTheme.typography.bodyMedium)
        }
        }
        if(showLegend && rounds.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start=12.dp,end=12.dp,bottom=12.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            rounds.take(8).forEachIndexed {i,r->
                ArtPill("第${r}轮",Color(palette[i%palette.size]))
            }
            if(rounds.size>8)Text("+${rounds.size-8}",style=MaterialTheme.typography.labelMedium,color=Color.White.copy(alpha=.65f),modifier=Modifier.padding(top=5.dp))
        }
    }
}

@Composable
internal fun SettlementPhotoCard(gameId:Long,modifier:Modifier=Modifier,height:Int=190) {
    val context=LocalContext.current.applicationContext
    val revision by LocalRoster.revision.collectAsState()
    val load by produceState<Pair<Boolean,Bitmap?>?>(null,gameId,revision) {
        val loaded=withContext(Dispatchers.IO){SettlementPage.isShowcase(context,gameId) to SettlementPage.read(context,gameId)}
        value=loaded
    }
    var full by remember(gameId){mutableStateOf(false)}
    val image=load?.second
    val label=if(load?.first==true)"胜方展示 · 非全员名单" else "赛后结算原图"
    if(image==null) {
        val placeholderHeight=if(load!=null)112 else height
        Surface(modifier.fillMaxWidth().heightIn(min=placeholderHeight.dp),shape=RoundedCornerShape(20.dp),
            color=MaterialTheme.colorScheme.surfaceContainerHigh,
            border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
            Row(Modifier.fillMaxWidth().padding(18.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                if(load==null) CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.5.dp,color=Color(GooseArt.GOLD))
                else Detective(42)
                Column(Modifier.weight(1f)) {
                    Text(if(load==null)"正在读取本局结算原图…" else "本局未保存结算原图",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
                    Text(if(load==null)"读取后会在这里显示，身份名单不受影响。"
                        else "开启采集后会保存胜方展示或结算名单。历史记录缺少原图时，仍可查看已识别的信息。",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }
    if(full) Dialog(onDismissRequest={full=false},properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            var zoom by remember(image){mutableFloatStateOf(1f)}
            var offset by remember(image){mutableStateOf(Offset.Zero)}
            Image(image.asImageBitmap(),label,Modifier.fillMaxSize().pointerInput(image){
                detectTransformGestures {center,pan,scale,_->
                    val next=(zoom*scale).coerceIn(1f,5f)
                    val focus=center-Offset(size.width/2f,size.height/2f)
                    val delta=(offset-focus)*(next/zoom)+focus+pan
                    val dx=size.width*(next-1)/2f
                    val dy=size.height*(next-1)/2f
                    offset=Offset(delta.x.coerceIn(-dx,dx),delta.y.coerceIn(-dy,dy))
                    zoom=next
                }
            }.graphicsLayer {scaleX=zoom;scaleY=zoom;translationX=offset.x;translationY=offset.y},contentScale=ContentScale.Fit)
            FilledTonalButton(onClick={full=false},modifier=Modifier.align(Alignment.BottomEnd).padding(18.dp)){Text("关闭原图")}
        }
    }
    Box(modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(20.dp)).clickable{full=true}) {
        Image(image.asImageBitmap(),"本局结算原图",Modifier.matchParentSize(),contentScale=ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.72f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            ArtPill(label,Color(GooseArt.GOLD),filled=true)
            Spacer(Modifier.height(6.dp))
            Text("点击查看原图 · 双指缩放",color=Color.White,style=MaterialTheme.typography.labelMedium)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha=.48f)).padding(8.dp)) {
            Text("放大",color=Color.White,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold)
        }
    }
}

@Composable
private fun MiniStatRow(stats:List<Pair<String,String>>,accent:Color=Color(GooseArt.TEAL)) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols=if(maxWidth>=560.dp)stats.size.coerceAtLeast(1) else if(maxWidth<300.dp)1 else 2
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            stats.chunked(cols).forEach {pair->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    pair.forEach {(label,value)->StatTile(label,value,Modifier.weight(1f),accent=accent)}
                }
            }
        }
    }
}

@Composable
private fun HighlightTimelineRow(index:Int,time:String,title:String,detail:String,
    accent:Color,iconRole:String?,isLast:Boolean,minTimeWidth:Int=70) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(11.dp)) {
        Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.width(30.dp)) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(accent),contentAlignment=Alignment.Center) {
                if(iconRole!=null) {
                    CareerIcon(iconRole,28)
                } else Text("${index+1}",color=Color(GooseArt.INK),style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Black)
            }
            if(!isLast)Box(Modifier.width(2.dp).height(42.dp).background(accent.copy(alpha=.25f)))
        }
        Column(Modifier.weight(1f).padding(bottom=if(isLast)0.dp else 10.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(time,color=accent,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Black)
                Text(title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            }
            if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun RoleHighlightContent(digest:MatchDigest,onShareLong:()->Unit,onShareShort:()->Unit,compact:Boolean=false) {
    val accent=Color(GooseArt.accent(digest.roleId))
    val accent2=Color(GooseArt.accent2(digest.roleId))
    val skillMarks=digest.skillMarks
    val skillRows=digest.rows.filter {it.category=="skills"}
    val highlightCount=(skillMarks.size+skillRows.size).let {if(it==0) 0 else it}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        ShareStrip(onLong=onShareLong,onShort=onShareShort,label="角色高光")
        ArtBanner(digest.roleId,"ROLE HIGHLIGHT · 角色高光",digest.roleName ?: "角色未识别",
            "本命角色档案  /  ${digest.mapName}  /  ${digest.session.date.toLocalDate()}",accent=accent,seed=2) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ArtPill(digest.winner?.let {"$it 获胜"} ?: "本局结算未记录",if(digest.winner!=null)Color(GooseArt.GOLD) else Color(GooseArt.MUTED))
                ArtPill("第${digest.rounds.size.coerceAtLeast(1)}局 · ${digest.marks.count {it.moment.skill}} 次技能高光",accent)
            }
        }
        MiniStatRow(digest.stats,accent)
        ArtCard(dark=true,accent=accent) {
            SectionTitle("高光节拍",eyebrow="HIGHLIGHT BEATS",trailing={
                ArtPill("${skillMarks.size+skillRows.size} 个",Color(GooseArt.GOLD))
            })
            if(skillMarks.isEmpty() && skillRows.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical=18.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    CareerIcon(digest.roleId,64)
                    Text("这局还没有读到明确的技能结果",color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.bodyMedium)
                    Text("相遇与路线仍已收进「赛后复盘」；换一局带技能记录的对局可以看到完整高光。",
                        color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                }
            } else {
                val skillList=if(skillMarks.isNotEmpty()) skillMarks.map {m->Triple(m.moment.round,m.moment.ms,m)} else skillRows.map {row->
                    val place=EncounterPlaces.areaAt(digest.points,row.event.roundIndex,row.event.offsetMs,4000)
                    Triple(row.event.roundIndex,row.event.offsetMs,Mark(Moment(row.event.roundIndex,row.event.offsetMs,highlight(row) ?: row.title,row.players.firstOrNull(),true),null,place))
                }
                skillList.take(6).forEachIndexed {i,(round,ms,m)->
                    HighlightTimelineRow(i,"R${round} · ${TimeFmt.mmss(ms)}",m.moment.text,m.room ?: "本局具体地点已随路线归位",
                        accent2,if(i==0)digest.roleId+"_skill" else null,i==skillList.take(6).lastIndex)
                }
                if(skillList.size>6)Text("另有 ${skillList.size-6} 个高光时刻，完整记录见「技能记录」页。",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
            }
        }
        if(skillRows.isNotEmpty()) {
            ArtCard(accent=accent) {
                SectionTitle("技能记录原页",eyebrow="SKILL LOG")
                skillRows.take(4).forEachIndexed {i,row->
                    Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha=.16f)),contentAlignment=Alignment.Center) {
                            Text("R${row.event.roundIndex}",color=accent,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Black)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(row.title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
                            if(row.detail.isNotBlank())Text(row.detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(TimeFmt.mmss(row.event.offsetMs),style=MaterialTheme.typography.labelMedium,color=accent,fontWeight=FontWeight.Black)
                    }
                    if(i!=minOf(3,skillRows.lastIndex))HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.6f))
                }
            }
        }
        val seen=digest.encounterMarks.groupBy {it.moment.seat}.mapValues {it.value.size}.entries.sortedByDescending {it.value}.take(5)
        if(seen.isNotEmpty()) {
            ArtCard(accent=accent) {
                SectionTitle("本局常遇玩家",eyebrow="ENCOUNTERS")
                CareerRankBars(seen.map {(seat,count)->(seat?.let {digest.playerLabel(it)} ?: "未知玩家") to count},colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.ROSE,GooseArt.VIOLET,GooseArt.SKY),
                    icon={label,_->{ SeatDot(label.substringBefore("号").toIntOrNull() ?: 1,26) }},suffix="次")
            }
        }
    }
}

@Composable
internal fun SeatDot(seat:Int,size:Int=32) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(seatColor(seat)),contentAlignment=Alignment.Center) {
        Text(seat.toString(),color=seatTextColor(seat),style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Black)
    }
}

@Composable
internal fun MatchReviewContent(digest:MatchDigest,onOpenPlayers:(()->Unit)?=null,showSettlementPhoto:Boolean=true) {
    val accent=Color(GooseArt.accent(digest.roleId))
    val context=LocalContext.current
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        MiniStatRow(digest.stats,accent)
        if(showSettlementPhoto) {
            SettlementPhotoCard(digest.session.game.id)
        }
        if(digest.roster.isNotEmpty()) {
            ArtCard(accent=accent) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    SectionTitle("赛后身份速览",eyebrow="SETTLEMENT ROSTER",modifier=Modifier.weight(1f))
                    if(onOpenPlayers!=null)TextButton(onClick=onOpenPlayers){Text("玩家档案")}
                }
                val sorted=digest.roster.sortedBy {it.seat}
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns=if(maxWidth>=510.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale<=1.35f)2 else 1
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                sorted.chunked(columns).forEach {pair->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        pair.forEach {player->
                            Surface(Modifier.weight(1f),shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceContainerLow,
                                border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
                                Row(Modifier.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    CareerIcon(player.roleId,32)
                                    Column(Modifier.weight(1f)) {
                                        Text("${player.seat}号  ${player.displayName ?: "昵称未识别"}",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Black)
                                        Text(player.role ?: "身份未读清",style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        if(pair.size<columns)Spacer(Modifier.weight(1f))
                    }
                }
                    }
                }
            }
        }
        ArtCard(accent=accent) {
            SectionTitle("这一局的时间线",eyebrow="TIMELINE",trailing={ArtPill("${digest.timeline.size} 条",accent)})
            if(digest.timeline.isEmpty()) Text("这局还没有可回放的事件。",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            digest.timeline.take(8).forEachIndexed {i,(event,text)->
                val place=EncounterPlaces.areaAt(digest.points,event.roundIndex,event.offsetMs,4000)
                val isLast=i==minOf(7,digest.timeline.lastIndex)
                HighlightTimelineRow(i,"R${event.roundIndex} · ${TimeFmt.mmss(event.offsetMs)}",digest.namedText(text),
                    listOfNotNull(place,TimeFmt.mmss(event.offsetMs)).joinToString(" · "),accent,if(i==0)digest.roleId else null,isLast)
            }
            if(digest.timeline.size>8)Text("还有 ${digest.timeline.size-8} 条记录，已保留在单局档案。",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val encounters=digest.rows.filter {it.category=="encounter" && it.players.isNotEmpty()}
        val bySeat=encounters.flatMap {row->row.players.map {it to row.event}}.groupBy({it.first},{it.second})
        if(bySeat.isNotEmpty()) {
            ArtCard(accent=accent) {
                SectionTitle("在哪儿遇见谁",eyebrow="WHERE & WHO")
                val placeRows=digest.marks.filter {it.moment.seat!=null}.mapNotNull {m->m.room?.let {m.moment.seat!! to it}}.groupingBy {it}.eachCount()
                    .entries.sortedByDescending {it.value}.take(5).map {(key,count)->"${digest.playerLabel(key.first)} · ${key.second}" to count}
                val seatRows=bySeat.entries.sortedByDescending {it.value.size}.take(6).map {(label,list)->digest.playerLabel(label) to list.size}
                if(placeRows.isNotEmpty()) {
                    Text("地点配对",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    CareerRankBars(placeRows,colors=listOf(GooseArt.VIOLET,GooseArt.TEAL,GooseArt.GOLD,GooseArt.ROSE,GooseArt.SKY),suffix="次")
                }
                Text("最常遇见",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                CareerRankBars(seatRows,colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.ROSE,GooseArt.LAVENDER,GooseArt.SKY,GooseArt.MINT),
                    icon={label,_->{SeatDot(label.substringBefore("号").toIntOrNull() ?: 1,26)}},suffix="轮")
            }
        }
    }
}
