package com.gooseassist.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gooseassist.assist.*
import com.gooseassist.util.TimeFmt
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun TrendGlyph(color:Color) {
    Canvas(Modifier.size(23.dp)) {
        val dots=listOf(.1f to .72f,.4f to .36f,.64f to .55f,.9f to .16f).map {Offset(size.width*it.first,size.height*it.second)}
        dots.zipWithNext().forEach {(a,b)->drawLine(color,a,b,2.dp.toPx())}
        dots.forEach {drawCircle(color,2.4.dp.toPx(),it)}
    }
}

private val Night=Color(0xff102b31)
private val Mint=Color(0xff86f0c4)
private val Amber=Color(0xffffc66b)

internal data class ActivitySummary(val games:List<Session>,val start:LocalDate,val end:LocalDate,
    val days:Int,val buckets:List<Int>,val favorite:Session?,val favoriteCount:Int)

internal fun activitySummary(archive:List<Session>,days:Int,today:LocalDate):ActivitySummary {
    val past=archive.filter {it.game.endedAt!=null && !it.date.toLocalDate().isAfter(today)}
    val end=if(days==0)past.maxOfOrNull {it.date.toLocalDate()} ?: today else today
    val start=if(days==0)past.minOfOrNull {it.date.toLocalDate()} ?: end else end.minusDays(days-1L)
    val list=past.filter {it.date.toLocalDate()>=start}.sortedByDescending {it.date}
    val span=ChronoUnit.DAYS.between(start,end).toInt()+1
    val bins=IntArray(minOf(30,span))
    list.forEach {bins[(ChronoUnit.DAYS.between(start,it.date.toLocalDate())*bins.size/span).toInt()]++}
    val favorite=list.filter {it.role!=null}.groupBy {it.role}.values.maxByOrNull {it.size}
    return ActivitySummary(list,start,end,list.distinctBy {it.date.toLocalDate()}.size,bins.toList(),favorite?.firstOrNull(),favorite?.size ?: 0)
}

private val careerImages=object:android.util.LruCache<String,ImageBitmap>(20*1024*1024) {
    override fun sizeOf(key:String,value:ImageBitmap)=value.width*value.height*4
}

@Composable
internal fun CareerArt(id:String?,hero:Boolean=false):ImageBitmap? {
    val context=LocalContext.current.applicationContext
    return key(id,hero) {
        val cacheKey="$id:$hero"
        val bitmap by produceState<ImageBitmap?>(careerImages.get(cacheKey)) {
            if(value!=null)return@produceState
            if(id==null)return@produceState
            value=withContext(Dispatchers.IO) {
                val art = context.rolePortrait(id, hero)?.asImageBitmap()
                art?.also {careerImages.put(cacheKey,it)}
            }
        }
        bitmap
    }
}

@Composable
internal fun CareerIcon(id:String?,size:Int=40) {
    RoleLabelBadge(id ?: "goose", size.dp)
}

@Composable
internal fun ArchiveDashboard(archive:List<Session>,open:(Long)->Unit) {
    if(archive.isEmpty())return
    var period by androidx.compose.runtime.saveable.rememberSaveable {mutableIntStateOf(7)}
    val today=LocalDate.now()
    val a=remember(archive,period,today){activitySummary(archive,period,today)}
    val favorite=a.favorite
    val latest=a.games.firstOrNull()
    val art=CareerArt(favorite?.game?.myRole,true)
    val top=a.buckets.maxOrNull()?.coerceAtLeast(1) ?: 1
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            TrendGlyph(MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            Text("对局概览",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                listOf(7,30,0).forEach {n->
                    val active=n==period
                    Box(Modifier.clip(RoundedCornerShape(24.dp)).background(if(active)MaterialTheme.colorScheme.primary else Color.Transparent)
                        .clickable {period=n}.heightIn(min=40.dp).padding(horizontal=12.dp),contentAlignment=Alignment.Center) {
                        Text(if(n==0)"全部" else "$n 天",style=MaterialTheme.typography.labelLarge,
                            color=if(active)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide=maxWidth>=560.dp
            @Composable fun cover(m:Modifier) {
                Box(m.clip(RoundedCornerShape(20.dp)).background(Night)) {
                    if(art!=null)Image(art,null,Modifier.matchParentSize(),contentScale=ContentScale.Crop,alignment=Alignment.CenterEnd)
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to Night,.46f to Night.copy(alpha=.84f),1f to Night.copy(alpha=.03f))))
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent,1f to Night.copy(alpha=.93f))))
                    Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(if(period==0)"全部归档" else "近 $period 天",color=Mint,style=MaterialTheme.typography.labelLarge)
                        Text("${a.games.size} 局",fontWeight=FontWeight.Black,fontSize=36.sp,color=Color.White)
                        Text("活跃 ${a.days} 天   ·   会议 ${a.games.sumOf {it.meetings}} 次",color=Color.White,style=MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        if(favorite!=null) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                            CareerIcon(favorite.game.myRole,32)
                            Text("常玩${favorite.role}  ·  ${a.favoriteCount} 局",color=Color.White,style=MaterialTheme.typography.titleSmall)
                        } else Text(if(latest==null)"这段时间没有对局" else "还没有明确的角色记录",color=Color.White)
                    }
                }
            }
            @Composable fun chart(m:Modifier) {
                Surface(modifier=m,shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                        val daily=a.buckets.size.toLong()>ChronoUnit.DAYS.between(a.start,a.end)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                            Text(if(daily)"每日对局" else "对局趋势",style=MaterialTheme.typography.titleSmall)
                            if(latest!=null)Text(if(daily)"单日最多 $top 局" else "共 ${a.games.size} 局",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
                        }
                        val ink=MaterialTheme.colorScheme.primary
                        val grid=MaterialTheme.colorScheme.outlineVariant
                        Canvas(Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription=a.buckets.joinToString("，") { "$it 局" } }) {
                            val step=size.width/a.buckets.size
                            val width=minOf(step*.58f,18.dp.toPx())
                            a.buckets.forEachIndexed {i,n->
                                val x=(i+.5f)*step
                                val bottom=size.height-width/2
                                drawLine(grid.copy(alpha=.48f),Offset(x,bottom),Offset(x,width/2),width,StrokeCap.Round)
                                if(n>0)drawLine(if(n==top)Color(0xffe99b33) else ink,Offset(x,bottom),Offset(x,bottom-(size.height-width)*n/top),width,StrokeCap.Round)
                            }
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            listOf(a.start,a.end).forEach {date->Text("${date.monthValue}/${date.dayOfMonth}",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        }
                        if(latest!=null)Row(Modifier.fillMaxWidth().clickable {open(latest.game.id)}.heightIn(min=38.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text("回看最近一局",color=ink,style=MaterialTheme.typography.titleSmall,modifier=Modifier.weight(1f))
                            Text(latest.role.orEmpty(),style=MaterialTheme.typography.labelMedium)
                            Icon(Icons.Default.KeyboardArrowRight,null,tint=ink)
                        }
                    }
                }
            }
            if(wide)Row(horizontalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.height(IntrinsicSize.Min)) {
                cover(Modifier.weight(1f).fillMaxHeight());chart(Modifier.weight(1f).fillMaxHeight())
            } else Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {cover(Modifier.fillMaxWidth());chart(Modifier.fillMaxWidth())}
        }
        if(a.games.isNotEmpty())RoleBreakdown(a.games,open)
    }
}

internal data class RoundFinding(val headline:String,val moments:List<Moment>,val index:Int)

internal fun roundFinding(events:List<Moment>):RoundFinding? {
    val data=events.filter {it.seat!=null || it.skill}.sortedBy {it.ms}
    if(data.isEmpty())return null
    val groups=data.filter {it.seat!=null}.groupBy {it.seat}
    val top=groups.values.maxByOrNull {it.size}
    val target=if(top!=null && top.size>1)top.last() else data.lastOrNull {it.skill} ?: data.last()
    val headline=when {
        top!=null && top.size>1 -> "本轮遇到 ${target.seat} 号 ${top.size} 次"
        target.skill -> target.text
        else -> "本轮看到 ${groups.size} 名玩家"
    }
    return RoundFinding(headline,data,data.indexOf(target))
}

@Composable
internal fun RoundAnalysis(finding:RoundFinding,duration:Long,playhead:Long,seek:(Long)->Unit) {
    val data=finding.moments
    val index=data.indexOfFirst {it.ms==playhead}.takeIf {it>=0} ?: finding.index
    val total=duration.coerceAtLeast(1)
    val mint=Color(0xFF2E8B6E)
    val amber=Color(0xFFB26A00)
    val ink=Color(0xFF1C1C1E)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFF4F8FF))
        .border(0.5.dp,Color(0xFFDCE6F5),RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            TrendGlyph(mint)
            Text(finding.headline,color=ink,style=MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Text("● 目击 ${data.count {it.seat!=null}} 次",style=MaterialTheme.typography.labelMedium,color=mint)
            Text("◆ 技能 ${data.count {it.skill}} 次",style=MaterialTheme.typography.labelMedium,color=amber)
        }
        Canvas(Modifier.fillMaxWidth().height(44.dp).pointerInput(data,total) {
            detectTapGestures {pos->
                val pad=7.dp.toPx()
                val ms=(pos.x-pad)/(size.width-2*pad).coerceAtLeast(1f)*total
                data.minByOrNull {kotlin.math.abs(it.ms-ms)}?.let {seek(it.ms)}
            }
        }) {
            val pad=7.dp.toPx()
            fun x(t:Long)=pad+(size.width-2*pad)*t.coerceIn(0,total)/total
            val cy=size.height/2
            drawLine(Color(0x331C1C1E),Offset(pad,cy),Offset(size.width-pad,cy),2.dp.toPx())
            drawLine(ink,Offset(x(playhead),0f),Offset(x(playhead),size.height),1.dp.toPx())
            data.forEachIndexed {i,m->
                val col=if(m.skill)amber else mint
                val pt=Offset(x(m.ms),cy)
                if(i==index)drawCircle(col.copy(alpha=.25f),10.dp.toPx(),pt)
                if(m.skill) {
                    val r=6.dp.toPx()
                    drawPath(Path().apply {moveTo(pt.x,cy-r);lineTo(pt.x+r,cy);lineTo(pt.x,cy+r);lineTo(pt.x-r,cy);close()},col)
                } else drawCircle(col,4.dp.toPx(),pt)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            (listOf(data[finding.index])+data.filter {it!=data[finding.index]}).forEach {m->
                val active=m.ms==playhead
                Row(Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if(active)Color(0xFFDDF2EA) else Color.White)
                    .border(0.5.dp,if(active)mint.copy(alpha=.35f) else Color(0xFFE5E7EB),RoundedCornerShape(10.dp))
                    .clickable {seek(m.ms)}.heightIn(min=44.dp).padding(horizontal=10.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(TimeFmt.mmss(m.ms),color=if(m.skill)amber else mint,style=MaterialTheme.typography.labelLarge)
                    Text(m.text,color=ink,style=MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun RoleBreakdown(games:List<Session>,open:(Long)->Unit) {
    val groups=remember(games) {
        games.filter {it.role!=null && it.game.myRole!=null}
            .groupBy {it.game.myRole!!}.entries.sortedByDescending {it.value.size}
    }
    val counts=remember(groups) {groups.groupBy {ServiceLocator.rolesRepository.byId(it.key)?.faction}
        .mapValues {(_,entries)->entries.sumOf {it.value.size}}}
    val known=groups.sumOf {it.value.size}
    if(known==0)return
    var expanded by remember(games){mutableStateOf(false)}
    Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("职业分布",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                Text("已识别 $known / ${games.size} 局",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val labels=listOf("鹅","鸭","中立")
            val colors=listOf(Color(0xff40869D),Color(0xffCE694E),Color(0xffBE8A30))
            val values=listOf("goose","duck","neutral").map {counts[it] ?: 0}
            Row(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                values.forEachIndexed {i,n->if(n>0)Spacer(Modifier.weight(n.toFloat()).fillMaxHeight().background(colors[i]))}
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                labels.forEachIndexed {i,label->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Spacer(Modifier.size(9.dp).background(colors[i],CircleShape))
                        Text("  $label  ${values[i]} 局",style=MaterialTheme.typography.labelLarge)
                    }
                }
            }
            HorizontalDivider()
            groups.take(if(expanded)groups.size else 3).forEach {entry->
                val newest=entry.value.first()
                Row(Modifier.fillMaxWidth().clickable {open(newest.game.id)}.heightIn(min=48.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    CareerIcon(entry.key,36)
                    Text(newest.role.orEmpty(),Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    Text("${entry.value.size} 局",style=MaterialTheme.typography.labelLarge)
                    Text("最近一局 ›",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                }
            }
            if(groups.size>3)TextButton(onClick={expanded=!expanded},modifier=Modifier.align(Alignment.CenterHorizontally)) {
                Text(if(expanded)"收起" else "查看全部 ${groups.size} 个职业")
            }
        }
    }
}
