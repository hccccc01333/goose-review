@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.gooseassist.R
import com.gooseassist.assist.RoundRecap
import com.gooseassist.assist.TaskCountEstimate
import com.gooseassist.util.TimeFmt
import kotlinx.coroutines.*
import java.io.File

// Only public counts, seat numbers, map areas and round-relative times cross this boundary.
internal data class CardLook(val seat:Int,val time:Long,val place:String,val others:List<Int>)
internal interface SharePoster {
    val name:String
    fun render(context:Context):Bitmap
}
internal data class MeetingCard(val round:Int,val looks:List<CardLook>,val task:TaskCountEstimate?,
    val votes:Map<Int,Int>,val abstain:Int?,val start:Long?):SharePoster {
    override val name get()="第${round}轮复盘卡"
    override fun render(context:Context):Bitmap {
        val bitmap=Bitmap.createBitmap(1080,1440,Bitmap.Config.ARGB_8888)
        val c=Canvas(bitmap)
        val ink=0xff143929.toInt()
        val green=0xff356843.toInt()
        val gold=0xffffcf67.toInt()
        val paper=0xfffff8e8.toInt()
        val muted=0xff596e61.toInt()
        val p=Paint(Paint.ANTI_ALIAS_FLAG)
        fun box(x:Int,y:Int,w:Int,h:Int,r:Int,color:Int) {
            p.color=color
            c.drawRoundRect(x.toFloat(),y.toFloat(),(x+w).toFloat(),(y+h).toFloat(),r.toFloat(),r.toFloat(),p)
        }
        fun text(s:String,x:Int,y:Int,size:Int,color:Int,bold:Boolean=false,width:Int=1020-x) {
            p.color=color
            p.textSize=size.toFloat()
            p.typeface=if(bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            val label=android.text.TextUtils.ellipsize(s,android.text.TextPaint(p),width.toFloat(),android.text.TextUtils.TruncateAt.END)
            c.drawText(label.toString(),x.toFloat(),y.toFloat(),p)
        }
        c.drawColor(ink)
        box(34,34,1012,1372,46,paper)
        box(34,34,1012,364,46,green)
        text("GOOSEASSIST    /    鹅鸭杀手游",92,116,34,gold,true)
        text("第${round}轮会议手记",88,228,78,Color.WHITE,true,670)
        text(start?.let { "本轮 ${TimeFmt.mmss(it)}  开会" } ?: "我的视角  ·  本轮回顾",94,304,38,paper)
        context.getDrawable(R.drawable.review_note)?.mutate()?.apply {
            setBounds(745,74,994,323)
            draw(c)
        }
        box(75,352,930,180,30,Color.WHITE)
        val total=votes.values.sum()+(abstain ?: 0)
        listOf("目击人数" to looks.size.takeIf { it>0 }?.let { "${it}人" },
            "任务进度" to task?.text()?.removePrefix("任务")?.replace(" ",""),
            "读到票数" to total.takeIf { votes.isNotEmpty() || abstain!=null }?.let { "${it}票" }
        ).forEachIndexed { i,(label,value) ->
            val x=116+i*310
            text(label,x,416,31,muted)
            text(value ?: "—",x,490,47,ink,true,250)
            if(i<2) box(x+239,396,2,94,1,0xffe6e7d9.toInt())
        }
        val ordered=looks.sortedByDescending { it.time }
        val bars=(votes.map { "${it.key}号" to it.value } + listOfNotNull(abstain?.let { "弃票" to it })).sortedByDescending { it.second }
        val maxRows=if(bars.isEmpty()) 6 else 3
        if(ordered.isNotEmpty()) {
            text("最后目击",92,617,46,ink,true)
            text(if(ordered.size>maxRows) "最近 ${maxRows} 人" else "从近到远",806,610,30,muted)
            ordered.take(maxRows).forEachIndexed { i,row ->
                val y=696+i*102
                box(95,y-50,78,78,39,if(i==0)gold else 0xffdceacb.toInt())
                text(row.seat.toString(),if(row.seat<10)122 else 111,y+2,39,ink,true)
                text(TimeFmt.mmss(row.time),208,y+2,40,green,true)
                text(row.place,390,y+2,38,ink,true,if(row.others.isEmpty())580 else 300)
                if(row.others.isNotEmpty()) text("同屏 "+row.others.joinToString("、") { "${it}号" },704,y,29,muted)
            }
        }
        if(bars.isNotEmpty()) {
            val top=if(ordered.isEmpty()) 615 else 710+minOf(3,ordered.size)*102
            val limit=(1275-top)/73
            text("公开票数",92,top,43,ink,true)
            if(bars.size>limit) text("仅展示前 ${limit} 项",748,top,30,muted)
            bars.take(limit).forEachIndexed { i,(seat,count) ->
                val y=top+73*(i+1)
                text(seat,98,y,34,ink)
                box(234,y-25,570,18,9,0xffe0e6d5.toInt())
                box(234,y-25,(570L*count/bars.first().second.coerceAtLeast(1)).toInt(),18,9,green)
                text("${count}票",865,y,34,ink,true)
            }
        }
        val last=ordered.firstOrNull()
        if(start!=null && last!=null && start>=last.time &&
            (bars.isEmpty() && ordered.size<=5 || bars.size<=3 && ordered.size==1)) {
            val gap=(start-last.time)/1000
            box(88,1148,904,124,26,0xffe4ebd6.toInt())
            text("会前回看",120,1224,34,green,true)
            text("最后看到 ${last.seat} 号时，距开会${if(gap==0L) "不到1秒" else "约${gap}秒"}",306,1224,34,ink,true,650)
        }
        box(88,1307,904,2,1,0xffd7dbc9.toInt())
        text("GooseAssist",92,1371,40,green,true)
        text("只记录我看到的这一局",635,1367,31,muted)
        return bitmap
    }
}

@Composable
internal fun MeetingCardButton(round:Int,recap:RoundRecap?,task:TaskCountEstimate?,
                              votes:Map<Int,Int>,abstain:Int?,start:Long?) {
    var preview by remember { mutableStateOf<MeetingCard?>(null) }
    OutlinedButton(onClick={
        preview=MeetingCard(round,recap?.looks.orEmpty().map { look ->
            CardLook(look.seen.number,look.seen.offsetMs,
                look.seen.area.takeUnless { it.contains("未确认") || it.isBlank() } ?: "地点未知",look.others)
        },task,votes,abstain,start)
    }) { Text("分享复盘卡") }
    preview?.let { SharePreview(it) { preview=null } }
}

@Composable
internal fun SharePreview(card:SharePoster,close:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val bitmap by produceState<Bitmap?>(null,card) {
        val rendered=withContext(Dispatchers.Default) { card.render(context) }
        value=rendered
    }
    val scaled by produceState<Bitmap?>(null,bitmap) {
        val src=bitmap
        val result=when {
            src==null -> null
            src.height<=4096 -> src
            else -> withContext(Dispatchers.Default) {
                Bitmap.createScaledBitmap(src,src.width*3840/src.height,3840,true)
            }
        }
        value=result
    }
    var busy by remember { mutableStateOf(false) }
    fun notifyUser(message:String)=Toast.makeText(context,message,Toast.LENGTH_SHORT).show()
    fun write(image:Bitmap,saveTo:android.net.Uri?) {
        if(busy)return
        busy=true
        scope.launch {
            try {
                val file=withContext(Dispatchers.IO) {
                    val out=if(saveTo==null) {
                        val dir=File(context.cacheDir,"shared_cards").apply { mkdirs() }
                        File.createTempFile("GooseAssist-",".png",dir)
                    } else null
                    val stream=out?.outputStream() ?: checkNotNull(context.contentResolver.openOutputStream(checkNotNull(saveTo)))
                    stream.use { check(image.compress(Bitmap.CompressFormat.PNG,100,it)) }
                    out
                }
                if(file==null) notifyUser("复盘卡已保存")
                else {
                    val uri=FileProvider.getUriForFile(context,context.packageName+".cards",file)
                    val intent=Intent(Intent.ACTION_SEND).apply {
                        type="image/png"
                        putExtra(Intent.EXTRA_STREAM,uri)
                        clipData=ClipData.newRawUri("GooseAssist",uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent,"分享复盘卡"))
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { notifyUser("图片导出失败，请重试") }
            finally { busy=false }
        }
    }
    val saver=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if(uri!=null) bitmap?.let { write(it,uri) }
    }
    Dialog(onDismissRequest={ if(!busy) close() }) {
        Surface(shape=MaterialTheme.shapes.large) {
            Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text(card.name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    TextButton(onClick=close,enabled=!busy) { Text("关闭") }
                }
                val image=bitmap
                val preview=scaled
                if(image==null || preview==null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    val height=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
                    if(image.height>image.width*2) {
                        Box(Modifier.fillMaxWidth().height((height*.61f).dp).verticalScroll(rememberScrollState())) {
                            Image(preview.asImageBitmap(),card.name,Modifier.fillMaxWidth().aspectRatio(image.width.toFloat()/image.height))
                        }
                    } else Image(preview.asImageBitmap(),card.name,Modifier.fillMaxWidth().height((height*.59f).dp))
                    Row(Modifier.fillMaxWidth().padding(top=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick={saver.launch("GooseAssist-${card.name}.png")},enabled=!busy,modifier=Modifier.weight(1f)) { Text("保存图片") }
                        Button(onClick={write(image,null)},enabled=!busy,modifier=Modifier.weight(1f)) { Text("分享图片") }
                    }
                }
            }
        }
    }
}
