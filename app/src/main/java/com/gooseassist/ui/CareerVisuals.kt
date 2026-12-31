package com.gooseassist.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.*
import com.gooseassist.R

internal fun Long.artColor()=Color(this)
internal fun Long.artColor(alpha:Float)=Color(this).copy(alpha=alpha)

@Composable
internal fun ArtBackdrop(modifier:Modifier=Modifier,accent:Color=Color(GooseArt.VIOLET),seed:Int=0) {
    Canvas(modifier) {
        drawRect(Color(GooseArt.INK))
        drawRect(Brush.linearGradient(listOf(Color(GooseArt.NAVY),Color(GooseArt.PLUM).copy(alpha=.92f),Color(GooseArt.INK))))
        val w=size.width;val h=size.height
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha=.38f),Color.Transparent),
            center=Offset(w*(.78f+.04f*(seed%3)),h*.28f),radius=w*.62f),radius=w*.62f,center=Offset(w*(.78f+.04f*(seed%3)),h*.28f))
        // 手账网点与斜切纸带
        val step=18.dp.toPx()
        var x=w*.56f
        while(x<w) { var y=step*.4f;while(y<h) {
            val fade=(1f-(x/w*.55f)).coerceIn(0f,1f)
            drawCircle(Color.White.copy(alpha=.10f*fade),1.3.dp.toPx(),Offset(x,y));y+=step
        };x+=step }
        rotate(-18f,Offset(w*.6f,h*.5f)) {
            drawRect(accent.copy(alpha=.13f),Offset(w*.36f,-h*.2f),Size(w*.18f,h*1.4f))
            drawRect(Color.White.copy(alpha=.06f),Offset(w*.58f,-h*.2f),Size(w*.035f,h*1.4f))
        }
        // 星芒
        repeat(7) {i->
            val sx=w*(.5f+.07f*i)+((seed*37+i*13)%40).dp.toPx()*.3f
            val sy=h*(.12f+.24f*(i%3))
            val r=(4f+ (i%3)*2.4f).dp.toPx()
            drawLine(Color(GooseArt.GOLD).copy(alpha=.75f),Offset(sx-r,sy),Offset(sx+r,sy),1.6.dp.toPx(),StrokeCap.Round)
            drawLine(Color(GooseArt.GOLD).copy(alpha=.75f),Offset(sx,sy-r),Offset(sx,sy+r),1.6.dp.toPx(),StrokeCap.Round)
        }
        // 地图等高线
        repeat(3) {i->
            val p=Path()
            var y=0f
            while(y<=h) {
                val px=w*(.64f+i*.1f)+sin(y/h*5f+i*.8f)*w*.045f
                if(y==0f)p.moveTo(px,y) else p.lineTo(px,y)
                y+=6.dp.toPx()
            }
            drawPath(p,accent.copy(alpha=.16f),style=Stroke(1.2.dp.toPx()))
        }
    }
}

/** 浅色页面头：角色文字标记嵌在右侧，文字与标签保持编辑式排版。 */
@Composable
internal fun ArtBanner(
    roleId:String?,
    kicker:String,
    title:String,
    subtitle:String,
    modifier:Modifier=Modifier,
    accent:Color=Color(GooseArt.accent(roleId)),
    art:Boolean=true,
    seed:Int=0,
    footer:@Composable ColumnScope.()->Unit = {},
) {
    val showArt = art && roleId != null
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
        val compact = maxWidth < 560.dp
        when {
            !showArt -> ArtBannerCopy(kicker, title, subtitle, accent, footer, Modifier.fillMaxWidth())
            compact -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ArtBannerCopy(kicker, title, subtitle, accent, footer, Modifier.fillMaxWidth())
                Box(
                    Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(18.dp)),
                ) {
                    RoleArtImage(roleId, Modifier.matchParentSize(), settle = true)
                }
            }
            else -> Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                ArtBannerCopy(kicker, title, subtitle, accent, footer, Modifier.weight(1f))
                Box(
                    Modifier.width(260.dp).height(160.dp).clip(RoundedCornerShape(18.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)),
                ) {
                    RoleArtImage(roleId, Modifier.matchParentSize(), settle = true)
                }
            }
        }
    }
}

@Composable
private fun ArtBannerCopy(
    kicker: String,
    title: String,
    subtitle: String,
    accent: Color,
    footer: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(18.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(accent))
            Text(
                kicker.uppercase(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                letterSpacing = 1.1.sp,
            )
        }
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        footer()
    }
}

@Composable
internal fun ArtPill(text:String,color:Color=Color(GooseArt.GOLD),filled:Boolean=false) {
    Surface(shape=RoundedCornerShape(10.dp),
        color=if(filled)color else color.copy(alpha=.085f),
        contentColor=if(filled)Color.White else color,
        border=null) {
        Text(text,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Medium,
            modifier=Modifier.padding(horizontal=8.dp,vertical=4.dp),maxLines=1)
    }
}

@Composable
internal fun SectionTitle(title:String,eyebrow:String?=null,modifier:Modifier=Modifier,trailing:@Composable RowScope.()->Unit={}) {
SectionHeading(title, eyebrow, modifier, trailing)
}

@Composable
internal fun ArtCard(modifier:Modifier=Modifier,dark:Boolean=false,accent:Color=Color(GooseArt.VIOLET),
    content:@Composable ColumnScope.()->Unit) {
    Surface(modifier=modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),
        color=if(dark)Color(GooseArt.CREAM) else MaterialTheme.colorScheme.surface,
        contentColor=MaterialTheme.colorScheme.onSurface,
        shadowElevation=0.dp) {
        Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    }
}

@Composable
internal fun StatTile(label:String,value:String,modifier:Modifier=Modifier,accent:Color=Color(GooseArt.TEAL),dark:Boolean=false) {
    Surface(modifier=modifier,shape=RoundedCornerShape(16.dp),
        color=MaterialTheme.colorScheme.surface,
        border=BorderStroke(1.dp,if(dark)accent.copy(alpha=.24f) else MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(label,color=MaterialTheme.colorScheme.onSurfaceVariant,
                style=MaterialTheme.typography.labelSmall,maxLines=2)
            Text(value,color=MaterialTheme.colorScheme.onSurface,
                style=MaterialTheme.typography.titleLarge,maxLines=2)
        }
    }
}

/** 窄屏自动折成 2×2，避免四个指标在同一行被压到只剩几个字。 */
@Composable
internal fun StatTilesGrid(items:List<Pair<String,String>>,colors:List<Long>,modifier:Modifier=Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val textScale=androidx.compose.ui.platform.LocalDensity.current.fontScale
        val columns=if(maxWidth<210.dp*textScale)1 else 2
        if(maxWidth>=560.dp*textScale.coerceAtLeast(1f)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                items.forEachIndexed {i,(label,value)->
                    StatTile(label,value,Modifier.weight(1f),Color(colors[i%colors.size]))
                }
            }
        } else Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            items.chunked(columns).forEach {pair->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    pair.forEachIndexed {j,(label,value)->
                        StatTile(label,value,Modifier.weight(1f),Color(colors[(items.indexOf(pair.first())+j)%colors.size]))
                    }
                    if(pair.size<columns && items.size%2==0)Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** 手账式日历热图：8 周内每格一天，颜色越亮对局越密。 */
@Composable
internal fun CareerHeatmap(days:List<Pair<LocalDate,Int>>,modifier:Modifier=Modifier,accent:Color=Color(GooseArt.TEAL),dark:Boolean=false) {
    if(days.isEmpty())return
    val truncated=days.size>371
    val shown=if(truncated)days.takeLast(371) else days
    val max=shown.maxOf {it.second}.coerceAtLeast(1)
    val first=shown.first().first
    val leading=(first.dayOfWeek.value-1)
    val total=leading+shown.size
    val cols=(total+6)/7
    val labels=listOf("一","二","三","四","五","六","日")
    val labelColor=MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap=3.dp
        val showDays=cols<=16
        val labelWidth=if(showDays)14.dp else 0.dp
        val rawCell=(maxWidth-labelWidth-(if(showDays)gap else 0.dp)-gap*(cols-1))/cols
        val dense=cols>24
        val denseCell=if(12.dp*cols+gap*(cols-1)<=maxWidth)12.dp else 10.dp
        val cell=if(dense)denseCell else rawCell.coerceIn(1.dp,18.dp)
        val gridWidth=cell*cols+gap*(cols-1)
        val scrollable=dense && gridWidth>maxWidth
        val gridHeight=cell*7+gap*6
        Column {
            Row(Modifier.height(16.dp).fillMaxWidth(),
                horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                Text("${first.monthValue}月",style=MaterialTheme.typography.labelSmall,color=labelColor)
                val last=shown.last().first
                if(last.monthValue!=first.monthValue)Text("${last.monthValue}月",style=MaterialTheme.typography.labelSmall,color=labelColor)
            }
            Box(Modifier.fillMaxWidth().then(if(scrollable)Modifier.horizontalScroll(rememberScrollState()) else Modifier)) {
                Row(horizontalArrangement=Arrangement.spacedBy(gap)) {
                    if(showDays)Column(verticalArrangement=Arrangement.spacedBy(gap)) {
                        labels.forEach {label->
                            Box(Modifier.height((cell*1.2f).coerceAtLeast(9.dp)),contentAlignment=Alignment.Center) {
                                Text(label,style=MaterialTheme.typography.labelSmall,color=labelColor,lineHeight=9.sp)
                            }
                        }
                    }
                    Canvas(Modifier.width(gridWidth).height(gridHeight)) {
                        val gapPx=gap.toPx();val cellW=cell.toPx();val cellH=cell.toPx()
                        for(i in 0 until cols)for(j in 0..6) {
                            val idx=i*7+j-leading
                            val count=shown.getOrNull(idx)?.second
                            val color=when {
                                count==null -> Color.Transparent
                                count==0 -> Color(GooseArt.LINE).copy(alpha=.38f)
                                else -> accent.copy(alpha=(.28f+.72f*count/max).coerceIn(.28f,1f))
                            }
                            if(count!=null) drawRoundRect(color,Offset(i*(cellW+gapPx),j*(cellH+gapPx)),Size(cellW,cellH),
                                cornerRadius=androidx.compose.ui.geometry.CornerRadius(3.dp.toPx().coerceAtMost(cellW*.4f)))
                        }
                    }
                }
            }
            val note=listOfNotNull(if(scrollable)"左右滑动查看全年" else null,if(truncated)"仅显示最近 371 天" else null).joinToString(" · ")
            if(note.isNotEmpty())Text(note,style=MaterialTheme.typography.labelSmall,color=labelColor)
        }
    }
}

/** 通用圆角柱状图，支持标记峰值，不画无意义的 3D。 */
@Composable
internal fun CareerColumns(values:List<Int>,labels:List<String>,modifier:Modifier=Modifier,
    accent:Color=Color(GooseArt.TEAL),highlight:Color=Color(GooseArt.GOLD),height:Dp=120.dp,
    valueColor:Color=MaterialTheme.colorScheme.onSurfaceVariant,
    peakColor:Color=MaterialTheme.colorScheme.onSurface) {
    if(values.isEmpty())return
    val max=values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val valueArgb=valueColor.toArgb()
    val peakArgb=peakColor.toArgb()
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val slot=size.width/values.size
            val bar=minOf(slot*.54f,22.dp.toPx())
            val bottom=size.height-2.dp.toPx()
            listOf(.25f,.5f,.75f).forEach {frac->
                val y=bottom-(bottom-6.dp.toPx())*frac
                drawLine(Color(GooseArt.MUTED).copy(alpha=.16f),Offset(0f,y),Offset(size.width,y),1.dp.toPx())
            }
            values.forEachIndexed {i,n->
                val x=slot*(i+.5f)
                val h=if(n==0) 3.dp.toPx() else (bottom-8.dp.toPx())*n/max
                drawRoundRect(if(n==max && n>0)highlight else accent.copy(alpha=if(n==0).22f else .94f),
                    Offset(x-bar/2,bottom-h),Size(bar,h),cornerRadius=androidx.compose.ui.geometry.CornerRadius(bar*.36f))
                if(n>0 && values.size<=14) {
                    drawContext.canvas.nativeCanvas.drawText(n.toString(),x,
                        (bottom-h-4.dp.toPx()).coerceAtLeast(10.dp.toPx()),
                        android.graphics.Paint().apply {color=if(n==max)peakArgb else valueArgb
                            textSize=9.sp.toPx();textAlign=android.graphics.Paint.Align.CENTER;isFakeBoldText=true})
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            labels.forEachIndexed {i,label->
                if(values.size<=12 || i%max(1,values.size/6)==0)
                    Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
            }
        }
    }
}

/** 圆环占比图，中心可放主指标。 */
@Composable
internal fun CareerDonut(slices:List<Pair<Long,Int>>,modifier:Modifier=Modifier,
    centerTop:String="",centerBottom:String="",centerColor:Color=MaterialTheme.colorScheme.onSurface,
    centerSubColor:Color=MaterialTheme.colorScheme.onSurfaceVariant) {
    val total=slices.sumOf {it.second}.coerceAtLeast(1)
    Box(modifier.aspectRatio(1f),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val stroke=17.dp.toPx()
            var start=-90f
            val gap=if(slices.count {it.second>0}>1) 3.4f else 0f
            slices.filter {it.second>0}.forEach {(col,n)->
                val sweep=n.toFloat()/total*360f-gap
                drawArc(Color(col),start+gap/2,sweep.coerceAtLeast(.8f),false,
                    Offset(stroke/2,stroke/2),Size(size.width-stroke,size.height-stroke),style=Stroke(stroke,cap=StrokeCap.Round))
                start+=n.toFloat()/total*360f
            }
            if(slices.sumOf {it.second}==0) drawArc(Color(GooseArt.LINE).copy(alpha=.4f),-90f,359f,false,
                Offset(stroke/2,stroke/2),Size(size.width-stroke,size.height-stroke),style=Stroke(stroke,cap=StrokeCap.Round))
        }
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            if(centerTop.isNotEmpty()) Text(centerTop,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Black,color=centerColor)
            if(centerBottom.isNotEmpty()) Text(centerBottom,style=MaterialTheme.typography.labelSmall,color=centerSubColor)
        }
    }
}

/** 24 小时极坐标玫瑰图。用于年度报告和个人战绩的“什么时候开局”。 */
@Composable
internal fun CareerPolarHours(hours:List<Int>,modifier:Modifier=Modifier,accent:Color=Color(GooseArt.TEAL),
    highlight:Color=Color(GooseArt.GOLD),labels:List<String>?=null,
    labelColor:Color=MaterialTheme.colorScheme.onSurfaceVariant) {
    if(hours.isEmpty())return
    val values=if(hours.size==24)hours else hours+List(24-hours.size){0}
    val max=values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val labelArgb=labelColor.toArgb()
    Box(modifier.fillMaxWidth().height(230.dp),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(18.dp)) {
            val cx=size.width/2;val cy=size.height/2
            val inner=min(size.width,size.height)*.20f
            val outer=min(size.width,size.height)*.44f
            repeat(4) {i->
                val r=inner+(outer-inner)*(i+1)/4f
                drawCircle(Color(GooseArt.MUTED).copy(alpha=.20f),r,Offset(cx,cy),style=Stroke(1.dp.toPx()))
            }
            for(i in 0 until 24) {
                val angle=Math.toRadians(i*15.0-90.0)
                val v=values[i]
                val len=inner+6.dp.toPx()+(outer-inner)*v/max
                val x1=cx+cos(angle).toFloat()*inner;val y1=cy+sin(angle).toFloat()*inner
                val x2=cx+cos(angle).toFloat()*len;val y2=cy+sin(angle).toFloat()*len
                drawLine(if(v==max && v>0)highlight else accent.copy(alpha=if(v==0).25f else .9f),Offset(x1,y1),Offset(x2,y2),
                    if(v==0)2.dp.toPx() else 5.5.dp.toPx(),StrokeCap.Round)
                if(i%6==0) {
                    drawContext.canvas.nativeCanvas.drawText("%02d".format(i),cx+cos(angle).toFloat()*(outer+14.dp.toPx())-10.dp.toPx(),
                        cy+sin(angle).toFloat()*(outer+15.dp.toPx())+4.dp.toPx(),
                        android.graphics.Paint().apply {color=labelArgb;textSize=10.sp.toPx()})
                }
            }
        }
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            val peak=values.indices.maxByOrNull {values[it]} ?: 0
            Text("%02d:00".format(peak),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Black)
            Text("最常开局",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 五维雷达图：活跃、角色广度、地图广度、结算胜率、会议参与。 */
@Composable
internal fun CareerRadar(axes:List<Pair<String,Float>>,modifier:Modifier=Modifier,
    accent:Color=Color(GooseArt.TEAL),highlight:Color=Color(GooseArt.GOLD),
    labelColor:Color=MaterialTheme.colorScheme.onSurface.copy(alpha=.72f)) {
    if(axes.size<3)return
    val values=axes.map {it.second.coerceIn(.08f,1f)}
    val labelArgb=labelColor.toArgb()
    Box(modifier.fillMaxWidth().height(220.dp),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cx=size.width/2;val cy=size.height/2+3.dp.toPx()
            val radius=min(size.width,size.height)*.34f
            val n=axes.size
            fun point(i:Int,r:Float):Offset {
                val a=(-90f+i*360f/n)*PI/180f
                return Offset(cx+cos(a).toFloat()*r,cy+sin(a).toFloat()*r)
            }
            for(level in 1..4) {
                val p=Path()
                for(i in 0 until n) {val pt=point(i,radius*level/4f);if(i==0)p.moveTo(pt.x,pt.y) else p.lineTo(pt.x,pt.y)}
                p.close();drawPath(p,Color(GooseArt.MUTED).copy(alpha=.22f),style=Stroke(1.dp.toPx()))
            }
            for(i in 0 until n) {
                drawLine(Color(GooseArt.MUTED).copy(alpha=.25f),Offset(cx,cy),point(i,radius),1.dp.toPx())
                val label=point(i,radius+21.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(axes[i].first,label.x,label.y+4.dp.toPx(),
                    android.graphics.Paint().apply {color=labelArgb;textSize=10.sp.toPx();textAlign=android.graphics.Paint.Align.CENTER;isFakeBoldText=true})
            }
            val data=Path()
            for(i in 0 until n) {val pt=point(i,radius*values[i]);if(i==0)data.moveTo(pt.x,pt.y) else data.lineTo(pt.x,pt.y)}
            data.close()
            drawPath(data,accent.copy(alpha=.28f))
            drawPath(data,accent,style=Stroke(2.2.dp.toPx()))
            for(i in 0 until n) {
                val pt=point(i,radius*values[i])
                drawCircle(if(values[i]>=.98f)highlight else accent,4.5.dp.toPx(),pt)
                drawCircle(Color.White,1.8.dp.toPx(),pt)
            }
        }
    }
}

/** 横向排行榜，标签 + 渐变条 + 次数，适合角色、地图、区域与胜方统计。 */
@Composable
internal fun CareerRankBars(
    rows:List<Pair<String,Int>>,
    modifier:Modifier=Modifier,
    colors:List<Long> = listOf(GooseArt.TEAL,GooseArt.VIOLET,GooseArt.AMBER,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT),
    icon:(String,Int)->@Composable (() -> Unit)? = {_,_->null},
    suffix:String="局",
) {
    CareerRanking(
        rows = rows.map { RankRow(it.first, it.second.toString(), suffix) },
        modifier = modifier,
        colors = colors,
        icon = icon,
    )
}

/** 分段占比条，例如鹅/鸭/中立。 */
@Composable
internal fun CareerStackedBar(segments:List<Pair<Long,Int>>,modifier:Modifier=Modifier,height:Dp=12.dp) {
    val total=segments.sumOf {it.second}
    Row(modifier.fillMaxWidth().height(height).clip(CircleShape),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
        if(total==0) Spacer(Modifier.fillMaxWidth().fillMaxHeight().background(Color(GooseArt.LINE).copy(alpha=.5f)))
        else segments.forEach {(col,n)->if(n>0) Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(Color(col)) )}
    }
}

/** 轻量趋势折线，带面积与终点标签。 */
@Composable
internal fun CareerTrend(values:List<Int>,modifier:Modifier=Modifier,accent:Color=Color(GooseArt.TEAL)) {
    if(values.isEmpty())return
    val max=values.maxOrNull()?.coerceAtLeast(1) ?: 1
    Canvas(modifier.fillMaxWidth().height(64.dp)) {
        if(values.size==1) {drawCircle(accent,5.dp.toPx(),Offset(size.width/2,size.height/2));return@Canvas}
        val dx=size.width/(values.size-1)
        fun y(v:Int)=size.height-8.dp.toPx()-(size.height-16.dp.toPx())*v/max
        val path=Path().apply {moveTo(0f,y(values[0]));values.drop(1).forEachIndexed {i,v->lineTo((i+1)*dx,y(v))}}
        val fill=Path().apply {addPath(path);lineTo(size.width,size.height);lineTo(0f,size.height);close()}
        drawPath(fill,Brush.verticalGradient(listOf(accent.copy(alpha=.36f),Color.Transparent)))
        drawPath(path,accent,style=Stroke(2.4.dp.toPx(),cap=StrokeCap.Round))
        values.forEachIndexed {i,v->drawCircle(if(i==values.lastIndex)Color(GooseArt.GOLD) else accent,if(i==values.lastIndex)4.5.dp.toPx() else 2.4.dp.toPx(),Offset(i*dx,y(v)))}
    }
}

/** 角色展示条：头像、名字、对局数和小段彩色柱。 */
@Composable
internal fun RoleShowcaseRow(role:RoleTally,max:Int,accent:Color=Color(GooseArt.accent(role.roleId)),onClick:(()->Unit)?=null) {
    Surface(onClick={onClick?.invoke()},enabled=onClick!=null,color=Color.Transparent,shape=RoundedCornerShape(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            CareerIcon(role.roleId,42)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(role.name,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text("${role.count} 局",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(role.faction!=null) ArtPill(factionLabel(role.faction).replace("阵营",""),Color(GooseArt.factionColor(role.faction)).copy(alpha=.95f),filled=false)
        }
    }
}
