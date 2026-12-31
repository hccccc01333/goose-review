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


internal val monthDay:DateTimeFormatter=DateTimeFormatter.ofPattern("M月d日")
private val minute=DateTimeFormatter.ofPattern("HH:mm")
internal fun rateText(results:List<Boolean>):String =
    if(results.isEmpty()) "—" else "${Math.round(100.0*results.count {it}/results.size)}%"

internal fun matchHistory(rows:List<SingleGameRow>,query:String,range:Int,now:LocalDate):List<SingleGameRow> {
    val start=when(range){1->now;2->now.minusDays(6);3->now.minusDays(29);else->LocalDate.MIN}
    val term=query.trim()
    return rows.filter { r->
        r.game.training==(range==4) && !r.date.toLocalDate().isBefore(start) &&
            (term.isEmpty() || (r.names+listOfNotNull(r.roleName,r.mapName,r.seat?.let {"${it}号"})).any {it.contains(term,true)})
    }
}

@Composable
internal fun MatchLine(row:SingleGameRow,open:(Long)->Unit,withDate:Boolean=false) {
    Row(Modifier.fillMaxWidth().clickable {open(row.game.id)}.heightIn(min=78.dp)
        .padding(horizontal=15.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(row.game.myRole!=null) AppleRoleBadge(row.game.myRole,48.dp)
        else Box(Modifier.size(48.dp).background(Mist,CircleShape),contentAlignment=Alignment.Center) {
            GlyphIcon(LineGlyph.MAP,tint=Apple.Secondary,modifier=Modifier.size(23.dp))
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Headline(listOfNotNull(row.roleName ?: row.mapName ?: "对局",row.seat?.let {"${it}号"}).joinToString("  ·  "),size=16)
            CaptionLine(listOfNotNull(if(withDate)row.date.format(monthDay) else null,row.date.format(minute),
                row.mapName.takeIf {row.roleName!=null},row.rounds.takeIf {it>0}?.let {"${it}轮"}).joinToString("  "),size=12)
        }
        val (result,fg,bg)=when(row.result){
            true->Triple("胜利",WinInk,Color(0xFFDDF6ED))
            false->Triple("失败",LossInk,Color(0xFFFFE5EA))
            null->Triple(if(row.game.training)"训练" else "未知",Apple.Secondary,Mist)
        }
        Text(result,Modifier.background(bg,CircleShape).padding(horizontal=10.dp,vertical=6.dp),color=fg,fontSize=12.sp,fontWeight=FontWeight.Bold)
        GlyphIcon(LineGlyph.ARROW,tint=Apple.Secondary,modifier=Modifier.size(14.dp))
    }
}

@Composable
internal fun Choices(labels:List<String>,selected:Int,pick:(Int)->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val narrow=maxWidth<430.dp
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(if(narrow)5.dp else 8.dp)) {
        labels.forEachIndexed { i,s->
            Surface({pick(i)},shape=CircleShape,color=if(i==selected)Ink else Mist) {
                Text(s,Modifier.padding(horizontal=if(narrow)10.dp else 16.dp,vertical=11.dp),color=if(i==selected)Color.White else Ink,fontSize=if(narrow)13.sp else 14.sp,fontWeight=FontWeight.Medium)
            }
        }
    }
    }
}

@Composable
internal fun SingleGameHubScreen(onOpenGame:(Long)->Unit) {
    var query by rememberSaveable {mutableStateOf("")}
    var range by rememberSaveable {mutableIntStateOf(0)}
    val training=range==4
    val rows=if(training)rememberNotebook(true)?.rows else LocalNotebook.current?.rows
    val now=LocalDate.now()
    val filtered=remember(rows,query,range,now){
        matchHistory(rows.orEmpty(),query,range,now)
    }
    val groups=remember(filtered){filtered.groupBy {it.date.toLocalDate()}}
    val results=filtered.mapNotNull {it.result}
    val state=rememberLazyListState()
    LaunchedEffect(range,query){ if(state.firstVisibleItemIndex>0)state.scrollToItem(0) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal=18.dp)){
        val wide=maxWidth>=740.dp
        @Composable fun filters(){
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Headline("战绩",Modifier.weight(1f),30)
                    CaptionLine(if(rows==null)"读取中" else "${filtered.size} 局")
                }
                Spacer(Modifier.height(16.dp))
                Choices(listOf("全部","今天","近7天","近30天","训练"),range){range=it}
                Spacer(Modifier.height(16.dp))
                if(!training && rows!=null) {
                    SummaryPanel(results,filtered.size,filtered.sumOf {it.meetings},groups.size)
                    Spacer(Modifier.height(14.dp))
                }
                TextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,
                    placeholder={Text("搜索昵称、角色、号码或地图",fontSize=14.sp)},
                    trailingIcon={if(query.isNotEmpty())TextButton({query=""}){Text("清空")}},
                    shape=CircleShape,colors=TextFieldDefaults.colors(unfocusedContainerColor=Color.White,
                    focusedContainerColor=Color.White,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent))
                if(filtered.isEmpty()) Text(when {rows==null->"正在读取战绩…";query.isNotBlank()->"没找到匹配的对局";else->"这段时间没有记录"},
                    Modifier.padding(vertical=28.dp),color=Apple.Secondary)
            }
        @Composable fun matches(modifier:Modifier) {
            LazyColumn(modifier,state=state,contentPadding=PaddingValues(vertical=18.dp)) {
            if(!wide)item{filters()}
            groups.forEach { (date,day)->
                item(key=date.toString()) {
                    Row(Modifier.fillMaxWidth().padding(top=if(wide && date==groups.keys.first())8.dp else 22.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically) {
                        Headline(when(date){now->"今天";now.minusDays(1)->"昨天";else->if(date.year==now.year)date.format(monthDay) else date.toString()},Modifier.weight(1f),18)
                        val known=day.mapNotNull {it.result}
                        CaptionLine(if(known.isEmpty())"${day.size} 局" else "${known.count {it}} 胜  ${known.count {!it}} 负   ·   ${day.size} 局")
                    }
                }
                itemsIndexed(day,key={_,r->r.game.id}) {index,row->
                    val t=if(index==0)24.dp else 0.dp
                    val b=if(index==day.lastIndex)24.dp else 0.dp
                    Column(Modifier.clip(RoundedCornerShape(t,t,b,b)).background(Color.White)){
                        MatchLine(row,onOpenGame)
                        if(index<day.lastIndex) HorizontalDivider(Modifier.padding(start=76.dp),color=Mist)
                    }
                }
            }
            }
        }
        if(wide) Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(26.dp)){
            Column(Modifier.weight(.9f).verticalScroll(rememberScrollState()).padding(vertical=18.dp)){
                filters()
                if(!training && !rows.isNullOrEmpty()) {
                    val roles=rows.filter {it.roleName!=null}.groupBy {it.roleName!!}.entries.sortedByDescending {it.value.size}
                    if(roles.isNotEmpty()){
                        Spacer(Modifier.height(24.dp))
                        Headline("常玩角色",size=19)
                        Spacer(Modifier.height(12.dp))
                        roles.take(4).forEachIndexed {i,entry->
                            val bg=listOf(OrchidPaper,ApricotPaper,SkyPaper,Color.White)[i]
                            Row(Modifier.fillMaxWidth().padding(bottom=8.dp).clip(CircleShape).background(bg)
                                .clickable {query=if(query==entry.key)"" else entry.key}.padding(10.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.size(42.dp).background(Color.White,CircleShape),contentAlignment=Alignment.Center){
                                    AppleRoleBadge(entry.value.first().game.myRole,34.dp,framed=false)
                                }
                                Headline(entry.key,Modifier.weight(1f),16)
                                CaptionLine("${entry.value.size} 场",color=Ink)
                                GlyphIcon(LineGlyph.ARROW,tint=Ink,modifier=Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
            matches(Modifier.weight(1.1f).fillMaxHeight())
        } else matches(Modifier.fillMaxSize())
    }
}

@Composable
internal fun SummaryPanel(results:List<Boolean>,total:Int,meetings:Int,days:Int) {
    val wins=results.count {it}
    Row(Modifier.fillMaxWidth().background(SkyPaper,RoundedCornerShape(28.dp)).padding(20.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(18.dp)) {
        Box(Modifier.size(92.dp),contentAlignment=Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(5.dp)) {
                drawCircle(Color.White.copy(.7f),style=Stroke(7.dp.toPx()))
                if(wins>0)drawArc(Ink,-90f,360f*wins/results.size,false,style=Stroke(7.dp.toPx(),cap=StrokeCap.Round))
            }
            Column(horizontalAlignment=Alignment.CenterHorizontally){
                Headline(rateText(results),size=22)
                CaptionLine("胜率",color=Ink,size=11)
            }
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Headline("${wins} 胜   ${results.size-wins} 负",size=21)
            CaptionLine("${days} 天  ·  ${meetings} 次会议",color=Ink)
            CaptionLine(if(results.size==total)"共 $total 局" else "${total-results.size} 局胜负未知",color=Color(0xFF33466F),size=12)
        }
    }
}
