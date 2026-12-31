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


import androidx.compose.ui.semantics.*

internal val SkyPaper=Color(0xFFA6BFFC)
internal val OrchidPaper=Color(0xFFE7B5F9)
internal val ApricotPaper=Color(0xFFFFBA71)
internal val Ink=Color(0xFF10101B)
internal val Mist=Color(0xFFF2F3F8)
internal val WinInk=Color(0xFF11694E)
internal val LossInk=Color(0xFFB2374D)

@Composable
internal fun CaptionLine(s:String,modifier:Modifier=Modifier,color:Color=Apple.Secondary,size:Int=13) {
    Text(s,modifier,color=color,fontSize=size.sp,lineHeight=(size+6).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
}
@Composable
internal fun Headline(s:String,modifier:Modifier=Modifier,size:Int=23) {
    Text(s,modifier,fontSize=size.sp,fontWeight=FontWeight.Bold,lineHeight=(size+8).sp,
        color=Ink,letterSpacing=(-0.45).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
}
@Composable
internal fun IconPuck(icon:LineGlyph,label:String,onClick:()->Unit,dark:Boolean=false) {
    Surface(onClick,shape=CircleShape,color=if(dark)Ink else Color.White,modifier=Modifier.size(48.dp).semantics {contentDescription=label},
        border=if(dark)null else BorderStroke(1.dp,Apple.Separator)) {
        Box(contentAlignment=Alignment.Center){GlyphIcon(icon,tint=if(dark)Color.White else Ink,modifier=Modifier.size(21.dp))}
    }
}
@Composable
private fun NotebookHomeLegacy(running:Boolean,name:String?,status:String,onToggle:()->Unit,onTab:(Int)->Unit,
    onMe:()->Unit,onTools:()->Unit,onGame:(Long)->Unit) {
    val records=LocalNotebook.current?.rows
    val today=LocalDate.now()
    var day by rememberSaveable {mutableStateOf<Long?>(null)}
    val recent=if(day==null) records else records?.filter {it.date.toLocalDate().toEpochDay()==day}
    BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        val wide=maxWidth>=720.dp
        val space=if(wide)24.dp else 18.dp
        val tall=if(wide)(maxHeight-246.dp).coerceIn(348.dp,510.dp) else if(maxHeight<680.dp)274.dp else 308.dp
        @Composable fun feature() {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(34.dp)).background(SkyPaper)
                .padding(top=22.dp,bottom=20.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Headline(if(running)"正在记录这一局" else "准备好开一局了吗？",size=if(wide)27 else 22)
                Text(status,Modifier.padding(horizontal=12.dp,vertical=4.dp),fontSize=13.sp,color=Color(0xFF283858))
                Image(painterResource(R.drawable.review_note),null,Modifier.fillMaxWidth().height(tall-133.dp),contentScale=ContentScale.Fit)
                Surface(onToggle,color=Ink,shape=CircleShape,modifier=Modifier.heightIn(min=54.dp)) {
                    Row(Modifier.padding(horizontal=24.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(10.dp).background(if(running)ApricotPaper else SkyPaper,CircleShape))
                        Text(if(running)"停止辅助" else "开启辅助",color=Color.White,fontWeight=FontWeight.Bold,fontSize=16.sp)
                        GlyphIcon(LineGlyph.ARROW,tint=Color.White,modifier=Modifier.size(16.dp))
                    }
                }
            }
            if(running) {Spacer(Modifier.height(12.dp));AppleCard { MeetingSpeechControls() }}
        }
        @Composable fun week() {
            Row(Modifier.fillMaxWidth().background(Color.White,RoundedCornerShape(28.dp)).padding(horizontal=6.dp,vertical=12.dp)) {
                for (ago in 6 downTo 0) {
                    val date=today.minusDays(ago.toLong())
                    val n=records?.count {it.date.toLocalDate()==date} ?: 0
                    val selected=day==date.toEpochDay()
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable{
                        day=if(selected)null else date.toEpochDay()
                    },horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        CaptionLine(if(ago==0)"今天" else "周"+"一二三四五六日"[date.dayOfWeek.value-1],size=12)
                        val bg=when {selected -> SkyPaper;ago==0 -> ApricotPaper;n>0 -> Ink;else -> Mist}
                        Box(Modifier.size(33.dp).background(bg,CircleShape),contentAlignment=Alignment.Center) {
                            Text(date.dayOfMonth.toString(),color=if(bg==Ink)Color.White else Ink,fontWeight=FontWeight.Bold,fontSize=14.sp)
                        }
                        Box(Modifier.size(4.dp).background(if(n>0)Ink else Color.Transparent,CircleShape))
                    }
                }
            }
        }
        @Composable fun library() {
            Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Headline(day?.let {LocalDate.ofEpochDay(it).format(monthDay)+"的对局"} ?: "最近对局",Modifier.weight(1f),19)
                    TextButton(onClick={onTab(1)}){Text("全部战绩  ›",color=Ink)}
                }
                if(recent.isNullOrEmpty()) {
                    Text(if(records==null)"正在读取战绩…" else if(day!=null)"这天没有实战记录" else "完成一局实战后，在这里回看路线和结算。",
                        Modifier.fillMaxWidth().background(Color.White,RoundedCornerShape(22.dp)).padding(22.dp),color=Apple.Secondary)
                } else Column(Modifier.clip(RoundedCornerShape(26.dp)).background(Color.White)) {
                    recent.take(if(wide)4 else 2).forEachIndexed { i,r->
                        if(i!=0)HorizontalDivider(Modifier.padding(start=76.dp),color=Mist)
                        MatchLine(r,onGame,true)
                    }
                }
            }
        }
        @Composable fun shortcuts() {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                DeskTile("角色图鉴",if(records==null)"浏览角色" else "已玩 ${records.mapNotNull {it.game.myRole}.distinct().size} 个",OrchidPaper,
                    LineGlyph.GRID,Modifier.weight(1f),true){onTab(2)}
                DeskTile("数据报告",if(records==null)"查看报告" else "累计 ${records.size} 局",ApricotPaper,LineGlyph.STATS,Modifier.weight(1f)){onTab(3)}
            }
        }
        Column(Modifier.widthIn(max=1150.dp).fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal=space,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Surface(onMe,shape=CircleShape,color=SkyPaper,modifier=Modifier.size(48.dp)){
                    RoleLabelBadge("goose",48.dp,framed=false)
                }
                Column(Modifier.weight(1f)) {
                    Headline(name?.takeIf {it.isNotBlank()}?.let {"你好，$it"} ?: "GooseAssist",size=21)
                    CaptionLine(today.format(DateTimeFormatter.ofPattern("M月d日  EEEE",java.util.Locale.CHINA)))
                }
                IconPuck(LineGlyph.TOOLS,"工具",onTools)
            }
            if(wide) Row(horizontalArrangement=Arrangement.spacedBy(space)) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(16.dp)){feature();week()}
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)){shortcuts();library()}
            } else {feature();week();shortcuts();library()}
        }
    }
}

@Composable
internal fun NotebookHome(running:Boolean,name:String?,status:String,onToggle:()->Unit,onTab:(Int)->Unit,
    onMe:()->Unit,onGame:(Long)->Unit,onImport:()->Unit,stage:com.gooseassist.review.RecordStage) {
    SunnyHomeScreen(running, name, status, onToggle, onTab, onMe, onGame,onImport,stage)
}

@Composable
internal fun DeskTile(title:String,detail:String,bg:Color,icon:LineGlyph,modifier:Modifier,art:Boolean=false,open:()->Unit) {
    Surface(open,modifier=modifier,shape=RoundedCornerShape(26.dp),color=bg) {
        Box(Modifier.fillMaxWidth().heightIn(min=144.dp)) {
            if(art) {
                CareerArt("detective")?.let {Image(it,null,Modifier.align(Alignment.BottomEnd).offset(14.dp,12.dp).size(76.dp))}
            } else Canvas(Modifier.align(Alignment.BottomEnd).size(64.dp,74.dp)) {
                listOf(.28f,.62f,.45f,.9f).forEachIndexed {i,h->
                    val x=size.width*(.13f+i*.23f)
                    drawLine(Ink.copy(alpha=.55f),Offset(x,size.height),Offset(x,size.height*(1-h)),6.dp.toPx(),StrokeCap.Round)
                }
            }
            Column(Modifier.padding(15.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Box(Modifier.size(36.dp).background(Ink,CircleShape),contentAlignment=Alignment.Center){
                        GlyphIcon(icon,tint=Color.White,modifier=Modifier.size(18.dp))
                    }
                    GlyphIcon(LineGlyph.ARROW,tint=Ink,modifier=Modifier.size(18.dp))
                }
                Spacer(Modifier.height(18.dp))
                Headline(title,size=17)
                CaptionLine(detail,color=Ink,size=12)
            }
        }
    }
}
