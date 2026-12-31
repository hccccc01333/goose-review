package com.gooseassist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gooseassist.assist.*
import com.gooseassist.data.db.AppDatabase
import com.gooseassist.review.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

@Composable
internal fun SunnyReviewScreen(gameId:Long,onBack:()->Unit,onOpenDeep:(Long)->Unit) {
    val ctx=LocalContext.current.applicationContext
    val db=remember {AppDatabase.get(ctx)}
    val game by remember(gameId){db.gameDao().gameById(gameId)}.collectAsState(null)
    var engine by remember(gameId){mutableStateOf(false)}
    val timeline by produceState<ReplayTimeline?>(null,gameId,game?.endedAt) {
        val saved=game ?: return@produceState
        if(saved.endedAt==null)return@produceState
        val raw=withContext(Dispatchers.IO){db.gameDao().source(gameId)}
        if(raw!=null)value=withContext(Dispatchers.IO){ReplayTimeline.read(raw)}
        else {
            engine=true
            // Late vote, speech and skill records can finish writing after the capture stops.
            db.eventDao().eventsOf(gameId).collectLatest { events ->
                value=withContext(Dispatchers.IO) {loadEngineTimeline(ctx,saved,events)}
            }
        }
    }
    val row=rememberSunnyRows().find {it.row.game.id==gameId}
    val revision by LocalRoster.revision.collectAsState()
    val players=remember(gameId,revision){LocalRoster.read(ctx,gameId).orEmpty().associateBy {it.seat}}
    val seats=ctx.getSharedPreferences("confirmed_game_seats",0)
    val manual=ctx.getSharedPreferences("review_manual",0)
    val mine=seats.getInt(gameId.toString(),0)
    val roles=ServiceLocator.rolesRepository
    val scope=rememberCoroutineScope()
    var edit by rememberSaveable(gameId){mutableIntStateOf(-1)}
    var selected by rememberSaveable(gameId){mutableIntStateOf(0)}
    var preview by remember(gameId){mutableStateOf<ClipMark?>(null)}
    val myRole=game?.myRole
    val grid=ctx.getSharedPreferences("match_rosters",0).getInt("grid_$gameId",0)
    val count=maxOf(game?.playerCount?.takeIf {it in 5..15} ?: grid.takeIf {it in 5..15} ?: 15, players.keys.maxOrNull() ?: 0)
    if(edit>=0) {
        val n=edit
        var search by remember(n){mutableStateOf("")}
        var self by remember(n){mutableStateOf(n==mine && n>0)}
        val options=remember(search){roles.all().filter {search.trim() in it.name}}
        val current=if(n==0)myRole else players[n]?.roleId
        fun save(role:String?) {
            edit=-1
            scope.launch {
                if(n==0 || self) {
                    db.gameDao().setMyRole(gameId,role)
                    if(n>0)seats.edit().putInt(gameId.toString(),n).apply()
                    manual.edit().putBoolean("$gameId-0",true).apply()
                }
                if(n>0 && !self && n==mine)seats.edit().remove(gameId.toString()).apply()
                val slot=if(n==0)mine else n
                if(slot>0) {
                    manual.edit().putBoolean("$gameId-$slot",true).apply()
                    LocalRoster.updateRole(ctx,gameId,slot,role,roles.byId(role)?.name)
                } else LocalRoster.revision.value++
            }
        }
        AlertDialog(onDismissRequest={edit=-1},title={Text(if(n==0)"标注本人身份" else "$n 号 · 标注身份")},text={
            Column {
                if(n>0)Row(Modifier.fillMaxWidth().clickable {self=!self},verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(self,{self=it})
                    Text("这是我的号码")
                }
                OutlinedTextField(search,{search=it},singleLine=true,placeholder={Text("搜索角色名称")},modifier=Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f,false).heightIn(max=330.dp)) {
                    items(options,key={it.id}) {role->
                        Row(Modifier.fillMaxWidth().clickable {save(role.id)}.padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                            SunnyRoleImage(role.id,Modifier.size(34.dp))
                            Text(role.name,Modifier.weight(1f).padding(start=10.dp),color=Sunny.Ink)
                            if(role.id==current)Text("当前",color=Sunny.Blue)
                        }
                    }
                }
            }
        },confirmButton={TextButton(onClick={edit=-1}) {Text("取消")}},
            dismissButton={TextButton(onClick={save(null)}) {Text("设为未知")}})
    }
    val data=timeline
    if(data!=null)preview?.let {m->ReviewFrame(data,m){preview=null}}
    SunnyBackdrop {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",tint=Sunny.Ink)}
                Text("单局复盘",fontSize=17.sp,fontWeight=FontWeight.Black,modifier=Modifier.weight(1f))
                Surface(onClick={onOpenDeep(gameId)},shape=RoundedCornerShape(22.dp),color=Sunny.Ink) {
                    Text("详细分析  ↗",Modifier.padding(horizontal=14.dp,vertical=10.dp),fontSize=13.sp,color=Color.White)
                }
            }
            if(game==null || data==null) {
                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
            } else BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
                val wide=maxWidth>=760.dp
                @Composable fun header() {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(25.dp)).background(Sunny.Blue).clickable {edit=0}.padding(18.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("第 $gameId 局   /   "+(row?.row?.mapName ?: "地图待确认"),color=Color.White,fontSize=13.sp)
                            Text((if(mine>0)"$mine 号 · " else "")+(roles.byId(myRole)?.name ?: "标注本人身份"),fontSize=22.sp,
                                fontWeight=FontWeight.Black,color=Color.White,modifier=Modifier.padding(vertical=6.dp))
                            Text(((row?.winner ?: ctx.getSharedPreferences("public_settlements",0).getString(gameId.toString(),null))?.let {"${it}获胜"} ?: "胜负未知")+"   ·   "+(if(data.length>0)com.gooseassist.util.TimeFmt.mmss(data.length) else "${data.sources.size} 张截图")+"   ·   点此修改",
                                color=Sunny.Lemon,fontSize=12.sp)
                        }
                        if(myRole!=null)SunnyRoleImage(myRole,Modifier.size(72.dp))
                    }
                }
                @Composable fun roster() {
                    Column(Modifier.fillMaxWidth().background(Sunny.Card,RoundedCornerShape(22.dp)).padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        Text("身份标注   ${players.values.count {it.roleId!=null}} / $count",color=Sunny.Ink,fontWeight=FontWeight.Black,fontSize=17.sp)
                        Text(if(game?.playerCount==0)"人数未知，预留 15 个座位。黄色为手动标注。" else "点号码修改或绑定本人。黄色为手动标注。",fontSize=12.sp,color=Sunny.Muted)
                        for(group in (1..count).chunked(3))Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            for(n in group) {
                                val player=players[n]
                                val color=if(manual.getBoolean("$gameId-$n",false))Sunny.Lemon else if(player?.roleId!=null)Sunny.BlueSoft else Sunny.Bg
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(color).clickable {edit=n}.padding(horizontal=8.dp,vertical=7.dp)) {
                                    Text("$n 号"+(if(mine==n)" · 我" else player?.nickname?.let {" · $it"}.orEmpty()),maxLines=1,overflow=TextOverflow.Ellipsis,color=Sunny.Ink,fontSize=11.sp)
                                    Text(player?.role ?: "待确认",fontSize=14.sp,fontWeight=FontWeight.Bold,color=if(player?.roleId==null)Sunny.Muted else Sunny.Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                                }
                            }
                            repeat(3-group.size){Spacer(Modifier.weight(1f))}
                        }
                    }
                }
                val entries=if(selected==0)data.marks else data.marks.filter {selected in it.seats}
                @Composable fun notes(mod:Modifier,stack:Boolean) {
                    LazyColumn(mod,verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=26.dp)) {
                        if(stack) {item {header()};item {roster()}}
                        item {
                            Text("复盘时间线",fontWeight=FontWeight.Black,fontSize=19.sp,color=Sunny.Ink)
                            Text(if(engine)"${data.marks.size} 条记录 · ${data.sources.size} 张原图 · 号码可筛选" else "已读取 ${data.sampled} 帧 · 同场为画面中可见号码，点记录核对原图。",fontSize=12.sp,color=Sunny.Muted)
                            val filter=data.marks.flatMap {it.seats}.distinct().sorted()
                            if(filter.isNotEmpty())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                                for(n in listOf(0)+filter)FilterChip(selected==n,{selected=n},{Text(if(n==0)"全部" else "$n 号")})
                            }
                        }
                        items(entries) {mark->
                            Surface(onClick={preview=mark},enabled=!data.recorded || mark.frame>=0,shape=RoundedCornerShape(17.dp),color=Sunny.Card) {
                                Row(Modifier.fillMaxWidth().padding(13.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Column(Modifier.width(74.dp)) {
                                        Text(if(data.length>0)com.gooseassist.util.TimeFmt.mmss(mark.at) else "图 ${mark.frame+1}",color=Sunny.Blue,fontWeight=FontWeight.ExtraBold,fontSize=15.sp)
                                        Text(if(engine)"第${mark.round}轮 · ${mark.kind}" else mark.kind,color=Sunny.Muted,fontSize=12.sp)
                                    }
                                    Text(mark.text,Modifier.weight(1f),color=Sunny.Ink,fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                                    Text(if(data.recorded && mark.frame<0)"仅文字" else "›",color=Sunny.Blue,fontSize=21.sp)
                                }
                            }
                        }
                    }
                }
                if(wide)Row(horizontalArrangement=Arrangement.spacedBy(15.dp)) {
                    Column(Modifier.weight(1.05f).verticalScroll(rememberScrollState()).padding(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        header()
                        roster()
                    }
                    notes(Modifier.weight(1f),false)
                } else notes(Modifier.fillMaxSize(),true)
            }
        }
    }
}

@Composable private fun ReviewFrame(data:ReplayTimeline,mark:ClipMark,close:()->Unit) {
    val app=LocalContext.current.applicationContext
    var position by remember(mark){mutableLongStateOf(mark.at)}
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.fillMaxSize().background(Sunny.Ink).systemBarsPadding().padding(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(mark.kind+" · "+mark.text,Modifier.weight(1f),color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton(onClick=close){Text("关闭",color=Sunny.Lemon)}
            }
            key(position) {
                val frame by produceState<Result<android.graphics.Bitmap?>?>(null,position) {
                    value=withContext(Dispatchers.IO){runCatching {loadMark(app,data,mark.copy(at=position))}}
                }
                Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
                    val photo=frame?.getOrNull()
                    if(frame==null)CircularProgressIndicator()
                    else if(photo==null)Text(if(data.recorded)"此事件没有可用截图，文字记录已保留。" else "原片已移动、无法解码或读取授权已失效。身份标注仍保留。",color=Color.White)
                    else {
                        var zoom by remember {mutableFloatStateOf(1f)}
                        var shift by remember {mutableStateOf(Offset.Zero)}
                        Image(photo.asImageBitmap(),"查看原画面",Modifier.fillMaxSize().pointerInput(Unit) {
                            detectTransformGestures {_,pan,scale,_->
                                zoom=(zoom*scale).coerceIn(1f,6f)
                                val dx=size.width*(zoom-1)/2
                                val dy=size.height*(zoom-1)/2
                                shift=Offset((shift.x+pan.x).coerceIn(-dx,dx),(shift.y+pan.y).coerceIn(-dy,dy))
                            }
                        }.graphicsLayer {scaleX=zoom;scaleY=zoom;translationX=shift.x;translationY=shift.y})
                    }
                }
            }
            if(data.length>0 && !data.recorded) {
                var seek by remember(position){mutableFloatStateOf(position.toFloat())}
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={position=(position-1000).coerceAtLeast(0)}){Text("−1 秒",color=Color.White)}
                    Slider(seek,{seek=it},Modifier.weight(1f),valueRange=0f..maxOf(1f,data.length.toFloat()-1),onValueChangeFinished={position=seek.toLong()})
                    Text(com.gooseassist.util.TimeFmt.mmss(seek.toLong()),fontSize=13.sp,color=Color.White)
                    TextButton(onClick={position=(position+1000).coerceAtMost(data.length-1)}){Text("+1 秒",color=Color.White)}
                }
            }
        }
    }
}
