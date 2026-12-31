@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gooseassist.assist.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun ResultRosterButton(gameId:Long,life:SelfLifeStatus,encounters:()->List<Moment>) {
    val context=LocalContext.current
    var show by remember(gameId){mutableStateOf(false)}
    TextButton(onClick={show=true}) {Text("赛后身份")}
    if(!show)return
    val page by produceState<android.graphics.Bitmap?>(null,gameId) {
        val loaded=withContext(Dispatchers.IO){ SettlementPage.read(context,gameId) }
        value=loaded
    }
    var preview by remember(gameId){mutableStateOf(false)}
    val image=page
    if(preview && image!=null) {
        Dialog(onDismissRequest={preview=false},properties=DialogProperties(usePlatformDefaultWidth=false)) {
            var zoom by remember {mutableFloatStateOf(1f)}
            var shift by remember {mutableStateOf(Offset.Zero)}
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                Image(image.asImageBitmap(),"本局结算原图",Modifier.fillMaxSize().pointerInput(image) {
                    detectTransformGestures {center,pan,factor,_->
                        val next=(zoom*factor).coerceIn(1f,5f)
                        val focus=center-Offset(size.width/2f,size.height/2f)
                        val pos=focus+(shift-focus)*(next/zoom)+pan
                        val dx=size.width*(next-1)/2
                        val dy=size.height*(next-1)/2
                        shift=Offset(pos.x.coerceIn(-dx,dx),pos.y.coerceIn(-dy,dy))
                        zoom=next
                    }
                }.graphicsLayer {scaleX=zoom;scaleY=zoom;translationX=shift.x;translationY=shift.y})
                FilledTonalButton(onClick={preview=false},modifier=Modifier.align(Alignment.BottomEnd).padding(12.dp)){Text("返回名单")}
            }
        }
    }
    val revision by LocalRoster.revision.collectAsState()
    val rows by produceState<List<ResultPlayer>?>(null,gameId,revision) {
        val loaded=withContext(Dispatchers.IO) {
            runCatching {
                LocalRoster.read(context,gameId)?.takeIf {it.isNotEmpty()} ?: run {
                    val game=ServiceLocator.gameRepository.games().first().first {it.id==gameId}
                    val end=game.endedAt ?: return@run emptyList<ResultPlayer>()
                    val roles=ServiceLocator.rolesRepository.all().associate {it.name to it.id}
                    val found=File(context.filesDir,"debug_sessions").listFiles().orEmpty()
                        .map {File(it,"frames.jsonl")}
                        .filter {it.isFile && it.lastModified() in end-2000..end+3600000}
                        .map {SettlementRoster(gameId,roles).replay(it,game.startedAt,end)}
                        .filter {it.isNotEmpty()}.distinct().singleOrNull().orEmpty()
                    if(found.isNotEmpty() && LocalRoster.read(context,gameId)==null)LocalRoster.save(context,gameId,found)
                    found
                }
            }.getOrDefault(emptyList())
        }
        value=loaded
    }
    val extra=rows.orEmpty().flatMap {player->
        player.firstSeenMs.mapNotNull {(round,ms)->
            if(life.isAfter(round,ms))null else Moment(round,ms,"看到 ${player.seat} 号",player.seat)
        }
    }
    val seen=(encounters()+extra).sortedWith(compareBy<Moment>{it.round}.thenBy {it.ms}).groupBy {it.seat}
    val players=rows.orEmpty().sortedByDescending {it.seat in seen}
    if(!preview)AlertDialog(onDismissRequest={show=false},title={Text("赛后身份")},text={
        Column {
            when {
                rows==null -> Text("正在整理本局结算…")
                players.isEmpty() -> Text("本局没有读到能核对号码的结算名单。")
                else -> {
                    Text("有目击记录 ${players.count {it.seat in seen}} 人 · 已读到身份 ${players.count {it.role!=null}} 人",
                        color=MaterialTheme.colorScheme.primary)
                    LazyColumn(Modifier.padding(top=8.dp).weight(1f,false)) {
                        items(players,key={it.seat}) {player->
                            Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                CareerIcon(player.roleId,36)
                                Column(Modifier.weight(1f)) {
                                    Text("${player.seat} 号  ${player.nickname ?: "昵称未读清"}",style=MaterialTheme.typography.titleSmall)
                                    seen[player.seat]?.let {events->
                                        Text("第"+events.map {it.round}.distinct().joinToString("、")+"轮见过 · 首见 "+com.gooseassist.util.TimeFmt.mmss(events.first().ms),
                                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Text(player.role ?: "身份未读清",style=MaterialTheme.typography.bodySmall)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    },dismissButton={
        if(image!=null)TextButton(onClick={preview=true}){Text("查看结算原图")}
        else Text("本局暂无原图",style=MaterialTheme.typography.bodySmall)
    },confirmButton={TextButton(onClick={show=false}){Text("关闭")}})
}
