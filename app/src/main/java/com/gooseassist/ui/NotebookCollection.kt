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


import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid

@Composable
internal fun NotebookRoles(rows:List<SingleGameRow>?,manual:(String)->Unit,select:(String)->Unit) {
    var faction by rememberSaveable { mutableIntStateOf(0) }
    val all=remember { ServiceLocator.rolesRepository.all().distinctBy {it.id} }
    val plays=remember(rows){ rows.orEmpty().groupBy {it.game.myRole} }
    val shown=remember(plays,faction) {
        all.filter {when(faction){0->true;4->it.id in plays;else->it.faction==listOf("","goose","duck","neutral")[faction]}}
            .sortedByDescending {plays[it.id].orEmpty().size}
    }
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
        Row(Modifier.fillMaxWidth().padding(top=18.dp),verticalAlignment=Alignment.CenterVertically){
            Headline("角色",Modifier.weight(1f),30)
            CaptionLine("已出场  ${all.count {it.id in plays}} / ${all.size}")
        }
        Choices(listOf("全部","鹅","鸭","中立","玩过"),faction){faction=it}
        if(rows==null) {LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column}
        if(shown.isEmpty()) Text("还没有已识别角色的实战记录",color=Apple.Secondary)
        LazyVerticalGrid(GridCells.Adaptive(145.dp),verticalArrangement=Arrangement.spacedBy(14.dp),
            horizontalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)) {
            items(shown.size,key={shown[it].id}) { i->
                val role=shown[i]
                val games=plays[role.id].orEmpty()
                val tint=when(role.faction) {"duck"->OrchidPaper;"neutral"->ApricotPaper;else->SkyPaper}
                Surface({if(games.isEmpty())manual(role.id) else select(role.id)},color=Color.White,shape=RoundedCornerShape(26.dp)) {
                    Column {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.22f).clip(RoundedCornerShape(26.dp)).background(tint)) {
                            val image=CareerArt(role.id,true)
                            if(image!=null)Image(image,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                            else {
                                Canvas(Modifier.fillMaxSize()){drawCircle(Color.White.copy(.33f),size.minDimension*.43f)}
                                Box(Modifier.align(Alignment.Center)){AppleRoleBadge(role.id,74.dp,framed=false)}
                            }
                            Text(when(role.faction){"goose"->"鹅";"duck"->"鸭";else->"中立"},
                                Modifier.padding(10.dp).background(tint,CircleShape).padding(horizontal=10.dp,vertical=4.dp),fontSize=11.sp,color=Ink,fontWeight=FontWeight.Bold)
                        }
                        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Headline(role.name,size=17)
                            CaptionLine(if(games.isEmpty())"0 场  ·  查看玩法" else "${games.size} 场  ·  胜率 ${rateText(games.mapNotNull {it.result})}",size=12)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotebookData(rows:List<SingleGameRow>,open:(String)->Unit,maps:()->Unit,game:(Long)->Unit,share:(LocalDate,LocalDate)->Unit) {
    var period by rememberSaveable {mutableIntStateOf(0)}
    var from by rememberSaveable {mutableStateOf<Long?>(null)}
    var to by rememberSaveable {mutableStateOf<Long?>(null)}
    var picker by rememberSaveable {mutableStateOf(false)}
    if(picker){
        val state=rememberDateRangePickerState(initialSelectedStartDateMillis=from?.times(86400000L),initialSelectedEndDateMillis=to?.times(86400000L))
        DatePickerDialog(onDismissRequest={picker=false},confirmButton={
            TextButton(enabled=state.selectedEndDateMillis!=null,onClick={
                from=state.selectedStartDateMillis?.div(86400000L);to=state.selectedEndDateMillis?.div(86400000L);period=4;picker=false
            }){Text("确定")}
        },dismissButton={TextButton({picker=false}){Text("取消")}}){DateRangePicker(state,modifier=Modifier.heightIn(max=490.dp),title=null,headline=null)}
    }
    val now=LocalDate.now()
    val first=when(period){1->now.minusDays(6);2->now.minusDays(29);3->now.withDayOfYear(1);4->LocalDate.ofEpochDay(from!!);else->rows.lastOrNull()?.date?.toLocalDate() ?: now}
    val last=if(period==4)LocalDate.ofEpochDay(to!!) else now
    val list=remember(rows,first,last) { rows.filter {it.date.toLocalDate() in first..last} }
    Choices(listOf("全部","近7天","近30天","今年","自定义"),period){if(it==4)picker=true else period=it}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        CaptionLine("$first  —  $last",Modifier.weight(1f))
        if(list.isNotEmpty()) TextButton({share(first,last)}){Text("分享这段战绩 ↗",color=Ink)}
    }
    @Composable fun score() {
    SummaryPanel(list.mapNotNull {it.result},list.size,list.sumOf {it.meetings},list.map {it.date.toLocalDate()}.distinct().size)
    }
    @Composable fun schedule() {
    if(list.isNotEmpty()) {
        val hour=list.groupingBy {it.date.hour}.eachCount()
        val peak=hour.maxBy {it.value}
        val peaks=hour.filterValues {it==peak.value}.keys
        val common=list.mapNotNull {it.mapName}.groupingBy {it}.eachCount().maxByOrNull {it.value}
        Column(Modifier.fillMaxWidth().background(Color.White,RoundedCornerShape(26.dp)).padding(19.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Headline(if(peaks.size==1)"最常在 ${peak.key} 点开局" else "开局时段",size=19)
            CaptionLine((if(peaks.size==1)"这个时段玩了 ${peak.value} 局" else "分布在 ${hour.size} 个时段")+(common?.let {"   ·   最常去 ${it.key}（${it.value} 局）"} ?: ""))
            Canvas(Modifier.fillMaxWidth().height(94.dp)){
                val unit=size.width/24
                for(h in 0..23) {
                    val height=(size.height-6.dp.toPx())*(hour[h] ?: 0)/peak.value+6.dp.toPx()
                    drawRoundRect(if(h in peaks)Ink else if(h in hour)SkyPaper else Mist,Offset(unit*(h+.14f),size.height-height),
                        Size(unit*.72f,height),CornerRadius(unit/3))
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){listOf("00","06","12","18","24").forEach { CaptionLine(it,size=11) }}
        }
    }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if(maxWidth>=720.dp && list.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(.92f),verticalArrangement=Arrangement.spacedBy(12.dp)){
                score()
                Row(Modifier.fillMaxWidth().background(Ink,RoundedCornerShape(24.dp)).padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("累计出场",Modifier.weight(1f),color=Color.White)
                    Text("${list.size} 局",fontSize=19.sp,fontWeight=FontWeight.Bold,color=ApricotPaper)
                }
            }
            Box(Modifier.weight(1.08f)){schedule()}
        } else Column(verticalArrangement=Arrangement.spacedBy(12.dp)){score();schedule()}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        DeskTile("个人战绩","统计与分享",OrchidPaper,LineGlyph.ME,Modifier.weight(1f),true){open("personal")}
        DeskTile("年度报告","按年份查看",ApricotPaper,LineGlyph.STATS,Modifier.weight(1f)){open("year")}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
        TextButton({open("multi")}){Text("多局复盘  ›")}
        TextButton(maps){Text("地图资料  ›")}
    }
    if(list.isNotEmpty()){
        Headline("这段时间 · ${list.size} 局",size=19)
        Column(Modifier.background(Color.White,RoundedCornerShape(24.dp))) {list.take(5).forEach {MatchLine(it,game,true)}}
    }
}
