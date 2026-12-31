package com.gooseassist.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.gooseassist.roleintel.*
import com.gooseassist.util.TimeFmt
import kotlin.math.hypot
import kotlin.math.abs

internal fun scanTimeLabel(ms: Long)=String.format(java.util.Locale.ROOT,"%02d:%02d.%03d",ms/60000,(ms/1000)%60,ms%1000)

@Composable
fun ScanSelectionRow(selected: Boolean,label: String,onSelect: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=selected,role=Role.Checkbox,onValueChange=onSelect),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked=selected,onCheckedChange=null)
        Text("加入对比 · $label",Modifier.padding(start=8.dp))
    }
}

/** The same production component is exercised by the offline Android visual probe. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ScanComparisonPanel(selected: List<ScanSample>,onClear: ()->Unit,onEvidence: (ScanSample)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val clear: @Composable ()->Unit = {TextButton(onClick=onClear,enabled=selected.isNotEmpty(),colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("清空选择",maxLines=1,softWrap=false)}}
            if(maxWidth<380.dp)Column {
                Text("扫描对比 · 已选${selected.size}/6",style=MaterialTheme.typography.titleMedium)
                clear()
            }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                Text("扫描对比 · 已选${selected.size}/6",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                clear()
            }
        }
        Text("选择同一轮的2—6张快照。匿名点保留候选；点数变化不代表死亡。",style=MaterialTheme.typography.bodySmall)
        val result=remember(selected) {if(selected.size>=2)runCatching {ScanComparison.compare(selected)} else null}
        if(result?.isFailure==true)Text(result.exceptionOrNull()?.message ?: "请重新选择快照",color=MaterialTheme.colorScheme.error)
        val pairs=result?.getOrNull().orEmpty()
        if(pairs.isEmpty())return@Column
        var pairIndex by remember(selected.map {it.event.id}) {mutableIntStateOf(0)}
        var menu by remember {mutableStateOf(false)}
        val pair=pairs[pairIndex.coerceIn(pairs.indices)]
        Box {
            OutlinedButton(onClick={menu=true},Modifier.heightIn(min=48.dp),colors=ButtonDefaults.outlinedButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("切换对比 ${pairIndex+1}/${pairs.size}")}
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {pairs.forEachIndexed {i,p->
                DropdownMenuItem(text={Text("${scanTimeLabel(p.before.event.offsetMs)} → ${scanTimeLabel(p.after.event.offsetMs)}")},onClick={pairIndex=i;menu=false})
            }}
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Text("A ${scanTimeLabel(pair.before.event.offsetMs)}")
            Text("B ${scanTimeLabel(pair.after.event.offsetMs)}")
        }
        FlowRow(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            TextButton(onClick={onEvidence(pair.before)},enabled=pair.before.intel.image!=null,colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("A 原图")}
            TextButton(onClick={onEvidence(pair.after)},enabled=pair.after.intel.image!=null,colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurface)) {Text("B 原图")}
        }
        Text(when {
            pair.numbered->"A空心点、B实心点为两次快照；虚线只连接相同号码标签的端点，不是实际路线。"
            pair.before.snapshot.markerStyle!=pair.after.snapshot.markerStyle->"其中一次只有匿名图样。号码只属于显示它的那一帧，不能给匿名点补认身份。"
            else->"A空心点、B实心点为两次快照。A1、B1仅是各帧的点序号；不表示同一个人。"
        },style=MaterialTheme.typography.bodySmall)
        val aNumbers=pair.before.snapshot.points.mapNotNull {it.number}.sorted();val bNumbers=pair.after.snapshot.points.mapNotNull {it.number}.sorted()
        if(aNumbers.isNotEmpty() || bNumbers.isNotEmpty())Text("号码标签候选 · A：${aNumbers.joinToString("、").ifEmpty {"匿名"}}；B：${bNumbers.joinToString("、").ifEmpty {"匿名"}}",style=MaterialTheme.typography.bodySmall)
        Text("点选A或使用下方按钮查看序号与候选。地图重点标注选中点。",style=MaterialTheme.typography.bodySmall)
        var pointIndex by remember(pair.before.event.id,pair.after.event.id) {mutableStateOf<Int?>(if(pair.numbered)pair.beforePoints.firstOrNull()?.index else null)}
        ScanCompareMap(pair,pointIndex) {pointIndex=it}
        if(pair.before.snapshot.overlaps.isNotEmpty() || pair.after.snapshot.overlaps.isNotEmpty())
            Text("A有${pair.before.snapshot.overlaps.size}组重叠，B有${pair.after.snapshot.overlaps.size}组重叠；框内人数未知，不参与点的对应。",style=MaterialTheme.typography.bodySmall)
        val region=pair.json().getJSONArray("regionalDetections")
        Text("区域图样变化",fontWeight=FontWeight.SemiBold)
        Text((0 until region.length()).joinToString("；") {i->region.getJSONObject(i).let {"${it.getString("area")} ${it.getInt("beforeDetected")} → ${it.getInt("afterDetected")}"}})
        Text("0表示未读到该区域的清晰图样，不是0名玩家。",style=MaterialTheme.typography.bodySmall)
        Text("查看A中的一个点",fontWeight=FontWeight.SemiBold)
        if(pair.beforePoints.isEmpty())Text("A没有可逐点比较的清晰位置；重叠或配准信息请核对原图。")
        // Native chips provide keyboard/TalkBack access as well as tapping the plotted point.
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {pair.beforePoints.forEach {point->
            FilterChip(selected=pointIndex==point.index,onClick={pointIndex=point.index},label={Text(if(point.number==null)"A${point.index+1}" else "A ${point.number}号")})
        }}
        pointIndex?.let {index->pair.beforePoints.firstOrNull {it.index==index}?.let {start->
            val candidates=pair.candidates(index)
            Text(if(pair.numbered)"B中相同号码标签的候选位置" else "B中的候选终点（按直线距离排序，最近者不是身份）",style=MaterialTheme.typography.bodyMedium)
            if(candidates.isEmpty())Text(if(pair.numbered)"B没有可比较的同号码位置，可能未读到或未能配准；不据此判断死亡或离开。" else "B没有清晰候选终点，可能处于重叠组或未被读出；不据此判断死亡或离开。")
            candidates.forEach {end->
                val dx=(end.x-start.x)*pair.before.snapshot.mapFit.width;val dy=(end.y-start.y)*pair.before.snapshot.mapFit.height
                val direction=if(abs(dx)<3 && abs(dy)<3)"位置接近" else (if(dy< -3)"上" else if(dy>3)"下" else "")+(if(dx< -3)"左" else if(dx>3)"右" else "")
                Text("${if(end.number==null)"B${end.index+1}" else "B ${end.number}号"} · ${end.area ?: "区域未知"} · $direction · 直线位移约地图宽度的${(hypot(dx,dy)/pair.before.snapshot.mapFit.width*100).toInt()}%",style=MaterialTheme.typography.bodySmall)
            }
        }}
        Text("端点差不证明中间走法；重叠、遮挡、技能位移和识别误差仍需核对原图。",style=MaterialTheme.typography.bodySmall)
        HorizontalDivider()
    }
}

@Composable
private fun ScanCompareMap(pair: ScanPairComparison,chosen: Int?,onChoose: (Int)->Unit) {
    val context=LocalContext.current
    if (!com.gooseassist.BuildConfig.HAS_VISION) return
    val map=remember(context) {context.assets.open("vision/mother_goose_display.png").use {BitmapFactory.decodeStream(it)}}
    // The same calibrated display-to-reference transform already used by RouteMapView.
    val mapTransform=remember {android.graphics.Matrix().apply {setValues(floatArrayOf(.961619826f,.0027885f,46.922702f,-.0027885f,.961619826f,13.20921f,0f,0f,1f))}}
    val background=MaterialTheme.colorScheme.surfaceVariant
    val beforeColor=MaterialTheme.colorScheme.primary;val afterColor=MaterialTheme.colorScheme.tertiary
    val fontSize=with(LocalDensity.current) {MaterialTheme.typography.labelMedium.fontSize.toPx()}
    Canvas(Modifier.widthIn(max=680.dp).fillMaxWidth().aspectRatio(1540f/1090)
        .semantics {contentDescription="两张扫描快照的地图对比；A空心点，B实心点。也可以使用下方按钮选择点。"}
        .pointerInput(pair.before.event.id,pair.after.event.id) {detectTapGestures {tap->
            pair.beforePoints.minByOrNull {hypot(tap.x-it.x*size.width,tap.y-it.y*size.height)}
                ?.takeIf {hypot(tap.x-it.x*size.width,tap.y-it.y*size.height)<28.dp.toPx()}?.let {onChoose(it.index)}
        }}) {
        drawRect(background)
        drawContext.canvas.nativeCanvas.apply {
            save();scale(size.width/1540f,size.height/1090f);concat(mapTransform)
            drawBitmap(map,0f,0f,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG));restore()
        }
        val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {textSize=fontSize;typeface=android.graphics.Typeface.DEFAULT_BOLD}
        val outer=minOf(8.dp.toPx(),size.width*.016f)
        fun pos(point: ScanPairPoint)=Offset(point.x*size.width,point.y*size.height)
        if(pair.numbered)pair.beforePoints.filter {chosen==null || it.index==chosen}.forEach {a->pair.candidates(a.index).singleOrNull()?.let {b->
            drawLine(beforeColor,pos(a),pos(b),minOf(2.dp.toPx(),outer*.18f),pathEffect=PathEffect.dashPathEffect(floatArrayOf(outer*.7f,outer*.5f)))
        }}
        fun overlaps(sample: ScanSample,color: Color) {sample.snapshot.overlaps.forEach {box->
            val corners=listOf(box.left to box.top,(box.left+box.width) to box.top,(box.left+box.width) to (box.top+box.height),box.left to (box.top+box.height))
                .mapNotNull {(x,y)->sample.snapshot.mapFit.project(x.toFloat(),y.toFloat())}
            if(corners.size==4)drawPath(androidx.compose.ui.graphics.Path().apply {
                moveTo(corners[0].first*size.width,corners[0].second*size.height)
                corners.drop(1).forEach {(x,y)->lineTo(x*size.width,y*size.height)};close()
            },color.copy(alpha=.75f),style=Stroke(2.dp.toPx()))
        }}
        overlaps(pair.before,beforeColor);overlaps(pair.after,afterColor)
        fun dots(points: List<ScanPairPoint>,color: Color,prefix: String) {points.forEach {p->
            val at=pos(p);drawCircle(Color.White,outer,at);drawCircle(Color.Black,outer,at,style=Stroke(outer*.12f))
            if(prefix=="A")drawCircle(color,outer*.875f,at,style=Stroke(outer*.25f)) else drawCircle(color,outer*.5f,at)
            if(prefix=="A" && chosen==p.index)drawCircle(Color.Black,outer*1.3f,at,style=Stroke(outer*.2f))
            val targets=chosen?.let {pair.candidates(it)}.orEmpty()
            val unmatchedAfter=if(pair.numbered)pair.afterPoints.filter {b->pair.beforePoints.none {it.number==b.number}} else emptyList()
            val showUnmatched=prefix=="B" && unmatchedAfter.size<=3 && p in unmatchedAfter
            if(!showUnmatched && if(prefix=="A")chosen!=p.index else chosen==null || targets.none {it.index==p.index} || !pair.numbered && targets.size>3)return@forEach
            val label=if(p.number==null)"$prefix${p.index+1}" else "$prefix ${p.number}号"
            val labelX=if(prefix=="A")at.x-9.dp.toPx()-paint.measureText(label) else at.x+9.dp.toPx()
            paint.style=android.graphics.Paint.Style.STROKE;paint.strokeWidth=3.dp.toPx();paint.color=android.graphics.Color.WHITE
            drawContext.canvas.nativeCanvas.drawText(label,labelX,at.y-5.dp.toPx(),paint)
            paint.style=android.graphics.Paint.Style.FILL;paint.color=android.graphics.Color.BLACK
            drawContext.canvas.nativeCanvas.drawText(label,labelX,at.y-5.dp.toPx(),paint)
        }}
        dots(pair.beforePoints,beforeColor,"A");dots(pair.afterPoints,afterColor,"B")
    }
}
