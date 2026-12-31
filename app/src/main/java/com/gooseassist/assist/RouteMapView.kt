package com.gooseassist.assist

import android.content.Context
import android.graphics.*
import android.view.*
import com.gooseassist.util.TimeFmt
import kotlin.math.*

/** Shared map for meeting review and saved games. Coordinates remain observed; gaps are never joined. */
class RouteMapView(context: Context): View(context) {
    var onEventSelected: ((Long)->Unit)?=null
    private val density=resources.displayMetrics.density
    private fun dp(value: Float)=value*density
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val path=Path()
    private val pathForKnife=Path()
    private val bearingPath=Path()
    private val bearingOrigins=Path()
    private var bearings=emptyList<TrackerRayMarker>()
    private var inference: TrackerInference?=null
    private val candidatePath=Path()
    private val examplePath=Path()
    private val directionPath=Path()
    private val exampleMeasure=PathMeasure()
    private val directionPosition=FloatArray(2)
    private val directionTangent=FloatArray(2)
    private val routeInk=0xFF7BEAFF.toInt()
    private val routeOutline=0xFF09252D.toInt()
    private val legendBox=RectF()
    private val legendProbe=RectF()
    private val inferenceRouteBounds=RectF()
    private val endpointBox=RectF()
    private val startEndpointBox=RectF()
    private fun sp(value: Float)=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,value,resources.displayMetrics)
    private var inferenceDash: DashPathEffect?=null
    private var bearingDash: DashPathEffect?=null
    private var dashScale=-1f
    private fun refreshDashes() {
        val s=scale();if(s<=0 || s==dashScale)return
        dashScale=s
        inferenceDash=DashPathEffect(floatArrayOf(dp(16f)/s,dp(5f)/s),0f)
        bearingDash=DashPathEffect(floatArrayOf(dp(7f)/s,dp(4f)/s),0f)
        refreshDirections()
    }
    private fun refreshDirections() {
        directionPath.reset()
        val s=scale();if(s<=0)return
        exampleMeasure.setPath(examplePath,false)
        var count=0
        do {
            var distance=dp(26f)/s
            while(distance<exampleMeasure.length-dp(10f)/s && count<160) {
                if(exampleMeasure.getPosTan(distance,directionPosition,directionTangent)) {
                    val tx=directionTangent[0];val ty=directionTangent[1]
                    val x=directionPosition[0];val y=directionPosition[1]
                    val length=dp(5f)/s;val wing=dp(3.5f)/s
                    directionPath.moveTo(x-tx*length-ty*wing,y-ty*length+tx*wing)
                    directionPath.lineTo(x+tx*length,y+ty*length)
                    directionPath.lineTo(x-tx*length+ty*wing,y-ty*length-tx*wing)
                }
                count++;distance+=dp(46f)/s
            }
        }while(count<160 && exampleMeasure.nextContour())
    }
    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {super.onSizeChanged(w,h,oldw,oldh);refreshDashes()}
    private var mapDescription=""
    fun setInference(value: TrackerInference?) {
        val accepted=value?.takeIf {it.round==round && it.graph.grid.mapId==mapId}
        contentDescription=mapDescription+(accepted?.let {"。${it.caption}"} ?: "")
        if(inference===accepted)return
        inference=accepted;candidatePath.reset();examplePath.reset();directionPath.reset()
        val map=bitmap
        if(accepted!=null && map!=null) {
            val graph=accepted.graph
            val a=graph.grid.reference(0f,0f);val b=graph.grid.reference(graph.cellSize,graph.cellSize)
            val rx=abs(b.x-a.x)*map.width*.53f;val ry=abs(b.y-a.y)*map.height*.53f
            val displayed=accepted.result.displayCandidates
            var node=displayed.nextSetBit(0)
            while(node>=0) {
                val x=graph.referenceX[node]*map.width;val y=graph.referenceY[node]*map.height
                candidatePath.addRect(x-rx,y-ry,x+rx,y+ry,Path.Direction.CW)
                node=displayed.nextSetBit(node+1)
            }
            var previous: Int?=null
            accepted.result.displayLinks.forEach {link->link.forEachIndexed {i,id->
                val x=graph.referenceX[id]*map.width;val y=graph.referenceY[id]*map.height
                if(i==0 && previous!=id)examplePath.moveTo(x,y) else if(previous!=id)examplePath.lineTo(x,y)
                previous=id
            }}
        }
        refreshDirections()
        invalidate()
    }
    private val cleanMap=runCatching {context.assets.open("vision/mother_goose_display.png").use {BitmapFactory.decodeStream(it)}}.getOrNull()
    private val cleanToReference=Matrix().apply {setValues(floatArrayOf(.961619826f,.0027885f,46.922702f,
        -.0027885f,.961619826f,13.20921f,0f,0f,1f))}
    private var bitmap: Bitmap?=null
    private var points=emptyList<RoutePoint>()
    private var markers=emptyList<RouteSeatMarker>()
    private var combatMarkers=emptyList<RouteCombatMarker>()
    private var combatHits=emptyList<Pair<RouteCombatMarker,PointF>>()
    private var playback=false
    private var positionGap=false
    private var hits=emptyList<Pair<RouteSeatMarker,PointF>>()
    private var round=0
    private var mapId=GameMaps.UNKNOWN
    private var zoom=1f;private var panX=0f;private var panY=0f
    private var lastX=0f;private var lastY=0f;private var moved=false
    private var selected: String?=null
    var showRoute=true
        set(value) {field=value;invalidate()}
    var compact=false
    var trackingMode=false
    var showEncounters=true
        set(value) {field=value;invalidate()}
    private val scaler=ScaleGestureDetector(context,object: ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val map=bitmap ?: return false
            val old=scale();val oldX=(width-map.width*old)/2+panX;val oldY=(height-map.height*old)/2+panY
            val fx=(detector.focusX-oldX)/old;val fy=(detector.focusY-oldY)/old
            zoom=(zoom*detector.scaleFactor).coerceIn(1f,5f)
            val next=scale();panX=detector.focusX-(width-map.width*next)/2-fx*next
            panY=detector.focusY-(height-map.height*next)/2-fy*next
            moved=true;clampPan();refreshDashes();invalidate();return true
        }
    })
    init {setBackgroundColor(0xFF101A17.toInt());isClickable=true;isFocusable=true}
    fun setRoute(round: Int,map: Bitmap?,points: List<RoutePoint>,markers: List<RouteSeatMarker>,combat: List<RouteCombatMarker> = emptyList(),
        playback: Boolean=false,positionGap: Boolean=false,bearings: List<TrackerRayMarker> = emptyList(),mapId: String=GameMaps.SHIP) {
        if(this.round!=round || this.mapId!=mapId) {zoom=1f;panX=0f;panY=0f;selected=null;inference=null;candidatePath.reset();examplePath.reset()}
        this.mapId=mapId
        if(bitmap!==map) {inference=null;candidatePath.reset();examplePath.reset()}
        this.round=round;bitmap=map.takeIf {GameMaps.find(mapId)!=null && points.all {it.mapId==mapId}}
        this.points=points;this.markers=markers.filter {it.mapId==mapId};combatMarkers=combat.filter {it.mapId==mapId};this.playback=playback;this.positionGap=positionGap
        this.bearings=bearings.filter {it.ray.mapId==mapId};bearingPath.reset();bearingOrigins.reset()
        hits=emptyList();combatHits=emptyList()
        if(map!=null)this.bearings.forEach {b->
            bearingPath.moveTo(b.ray.x*map.width,b.ray.y*map.height);bearingPath.lineTo(b.ray.endX*map.width,b.ray.endY*map.height)
            bearingOrigins.addCircle(b.ray.x*map.width,b.ray.y*map.height,map.width*.002f,Path.Direction.CW)
        }
        path.reset()
        val routeGeometry=MapAreaMasks.geometry(mapId)
        if(map!=null)points.forEachIndexed {index,p ->
            val x=p.x*map.width;val y=p.y*map.height
            val before=points.getOrNull(index-1)
            if(before==null || before.segment!=p.segment || routeGeometry?.clear(before.x,before.y,p.x,p.y)==false)
                path.moveTo(x,y) else path.lineTo(x,y)
        }
        mapDescription=if(map==null)"第${round}轮尚无可靠地图定位，角色与目击记录仍可查看" else
            "第${round}轮路线，${markers.size}条带编号相遇，${bearings.size}条跟踪方位线，方位线不代表目标真实路线。双指缩放，拖动地图，点击号码查看时间和地点。"
        contentDescription=mapDescription+(inference?.let {"。${it.caption}"} ?: "")
        refreshDashes()
        invalidate()
    }
    fun select(markerId: String) {selected=markerId;invalidate()}
    private fun scale(): Float=bitmap?.let {min(width.toFloat()/it.width,height.toFloat()/it.height)*zoom} ?: 1f
    private fun clampPan() {
        val map=bitmap ?: return;val s=scale()
        panX=panX.coerceIn(-max(0f,(map.width*s-width)/2)-dp(12f),max(0f,(map.width*s-width)/2)+dp(12f))
        panY=panY.coerceIn(-max(0f,(map.height*s-height)/2)-dp(12f),max(0f,(map.height*s-height)/2)+dp(12f))
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val map=bitmap ?: run {
            paint.style=Paint.Style.FILL;paint.typeface=Typeface.DEFAULT;paint.textAlign=Paint.Align.CENTER
            paint.color=0xFFF2F6F0.toInt();paint.textSize=16f*resources.displayMetrics.scaledDensity
            paint.textSize=(if(compact)11f else 16f)*resources.displayMetrics.scaledDensity
            canvas.drawText("等待地图定位",width/2f,height/2f-paint.fontSpacing/2,paint)
            paint.textAlign=Paint.Align.LEFT
            return
        }
        val s=scale();if(s<=0)return
        val ox=(width-map.width*s)/2+panX;val oy=(height-map.height*s)/2+panY
        canvas.save();canvas.translate(ox,oy);canvas.scale(s,s)
        paint.style=Paint.Style.FILL;paint.alpha=255
        if(mapId==GameMaps.SHIP) {canvas.save();canvas.concat(cleanToReference);canvas.drawBitmap(cleanMap ?: map,0f,0f,paint);canvas.restore()}
        else canvas.drawBitmap(map,0f,0f,paint)
        if(mapId!=GameMaps.SHIP) {
            val labels=MapRooms.labels(mapId)
            if(labels.isNotEmpty()) {
                paint.style=Paint.Style.FILL;paint.typeface=Typeface.DEFAULT_BOLD;paint.textAlign=Paint.Align.CENTER
                paint.textSize=map.width*.034f
                for((name,at) in labels) {
                    val lx=at.first*map.width;val ly=at.second*map.height
                    paint.style=Paint.Style.STROKE;paint.strokeWidth=map.width*.005f;paint.color=Color.BLACK
                    canvas.drawText(name,lx,ly,paint)
                    paint.style=Paint.Style.FILL;paint.color=Color.WHITE
                    canvas.drawText(name,lx,ly,paint)
                }
                paint.typeface=Typeface.DEFAULT;paint.textAlign=Paint.Align.LEFT
            }
        }
        val showingInference=inference?.result?.frames?.isNotEmpty()==true
        if(showingInference) {
            paint.style=Paint.Style.FILL;paint.color=0x480B1814
            canvas.drawRect(0f,0f,map.width.toFloat(),map.height.toFloat(),paint)
            paint.color=0x55C8ACFF;canvas.drawPath(candidatePath,paint)
        }
        if(bearings.isNotEmpty()) {
            paint.style=Paint.Style.STROKE;paint.color=if(showingInference)0x4869D8EC else 0x7069D8EC;paint.strokeWidth=dp(1f)/s
            canvas.drawPath(bearingPath,paint)
            bearings.lastOrNull {it.highlighted}?.ray?.let {last->
                paint.color=0xFFE4EF92.toInt();paint.strokeWidth=dp(2f)/s
                paint.pathEffect=bearingDash
                canvas.drawLine(last.x*map.width,last.y*map.height,last.endX*map.width,last.endY*map.height,paint)
                paint.pathEffect=null
            }
        }
        if(showRoute && points.isNotEmpty()) {
            paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
            paint.color=Color.BLACK;paint.strokeWidth=dp(6f)/s;canvas.drawPath(path,paint)
            paint.color=0xFFFFD54A.toInt();paint.strokeWidth=dp(3f)/s;canvas.drawPath(path,paint)
        }
        if(showingInference) {
            paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
            paint.pathEffect=inferenceDash
            paint.color=routeOutline;paint.strokeWidth=dp(9f)/s;canvas.drawPath(examplePath,paint)
            paint.color=routeInk;paint.strokeWidth=dp(5f)/s;canvas.drawPath(examplePath,paint)
            paint.pathEffect=null
            paint.color=routeOutline;paint.strokeWidth=dp(5f)/s;canvas.drawPath(directionPath,paint)
            paint.color=Color.WHITE;paint.strokeWidth=dp(2.2f)/s;canvas.drawPath(directionPath,paint)
            inference?.takeIf {!it.result.stationaryFocus.isEmpty}?.let {value->
                value.result.displayExample.lastOrNull()?.let {sample->
                    val x=value.graph.referenceX[sample.node]*map.width;val y=value.graph.referenceY[sample.node]*map.height
                    paint.style=Paint.Style.FILL;paint.color=routeOutline;canvas.drawCircle(x,y,dp(7f)/s,paint)
                    paint.color=routeInk;canvas.drawCircle(x,y,dp(4.5f)/s,paint)
                }
            }
        }
        if(trackingMode && bearings.isNotEmpty()) {
            paint.style=Paint.Style.FILL;paint.color=0xB0FFD54A.toInt();canvas.drawPath(bearingOrigins,paint)
            val last=bearings.last();val ray=last.ray
            val x=ray.x*map.width;val y=ray.y*map.height
            val dx=(ray.endX-ray.x)*map.width;val dy=(ray.endY-ray.y)*map.height;val length=hypot(dx,dy)
            if(length>0) {
                val ux=dx/length;val uy=dy/length;val reach=min(dp(32f)/s,length*.7f)
                val tx=x+ux*reach;val ty=y+uy*reach;val wing=dp(4f)/s
                paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(2f)/s;paint.color=0xFFFFD54A.toInt()
                canvas.drawLine(x,y,tx,ty,paint)
                canvas.drawLine(tx,ty,tx-ux*wing*2-uy*wing,ty-uy*wing*2+ux*wing,paint)
                canvas.drawLine(tx,ty,tx-ux*wing*2+uy*wing,ty-uy*wing*2-ux*wing,paint)
            }
            paint.style=Paint.Style.FILL;paint.color=0xFF101A17.toInt();canvas.drawCircle(x,y,dp(6f)/s,paint)
            paint.color=0xFFFFD54A.toInt();canvas.drawCircle(x,y,dp(3.5f)/s,paint)
        }
        canvas.restore();paint.style=Paint.Style.FILL
        if(showingInference && !compact)drawInferenceLabels(canvas,map,s,ox,oy)
        if(trackingMode && !compact)bearings.lastOrNull()?.let {last->
            val x=ox+last.ray.x*map.width*s;val y=oy+last.ray.y*map.height*s
            val label="本人 ${TimeFmt.mmss(last.offsetMs)}"
            paint.textSize=sp(12f);paint.typeface=Typeface.DEFAULT_BOLD;paint.textAlign=Paint.Align.LEFT
            val left=(x-paint.measureText(label)-dp(12f)).coerceIn(dp(4f),max(dp(4f),width-paint.measureText(label)-dp(6f)))
            val baseline=(y-dp(10f)).coerceIn(dp(20f),height-dp(8f))
            paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(4f);paint.color=0xFF101A17.toInt();canvas.drawText(label,left,baseline,paint)
            paint.style=Paint.Style.FILL;paint.color=0xFFFFD54A.toInt();canvas.drawText(label,left,baseline,paint);paint.typeface=Typeface.DEFAULT
        }
        if(!compact)bearings.lastOrNull()?.let {last->
            paint.color=0xF0203A2D.toInt();canvas.drawRoundRect(dp(8f),height-dp(42f),minOf(width-dp(8f),dp(340f)),height-dp(6f),dp(6f),dp(6f),paint)
            paint.color=0xFFF8F6EE.toInt();paint.textSize=sp(12f)
            val status=if(last.highlighted)"跟踪方向" else "上次方向"
            canvas.drawText("${last.target?.let {"${it}号"} ?: "目标"}· ${TimeFmt.mmss(last.offsetMs)} · $status",dp(16f),height-dp(19f),paint)
        }
        if(showRoute && !trackingMode && points.isNotEmpty()) {
            for((label,p) in listOf("起" to points.first(),(if(positionGap)"末次定位" else if(playback)"当前" else "止") to points.last())) {
                val x=ox+p.x*map.width*s;val y=oy+p.y*map.height*s
                paint.color=0xFF101A17.toInt();canvas.drawCircle(x,y,dp(8f),paint)
                paint.textAlign=Paint.Align.LEFT;paint.textSize=sp(12f);paint.color=0xFFFFD54A.toInt()
                canvas.drawText(label,x+dp(10f),y,paint)
            }
        }
        val placed=mutableListOf<Pair<RouteSeatMarker,PointF>>();val radius=dp(15f)
        if(showEncounters)for(marker in markers) {
            val anchor=PointF(ox+marker.x*map.width*s,oy+marker.y*map.height*s)
            if(anchor.x !in -radius..(width+radius) || anchor.y !in -radius..(height+radius))continue
            val offsets=(-2..2).flatMap {x -> (-2..2).map {y -> x*2.2f to y*2.2f}}
                .sortedBy {it.first*it.first+it.second*it.second}
            val center=offsets.map {PointF((anchor.x+it.first*radius).coerceIn(radius,width-radius),(anchor.y+it.second*radius).coerceIn(radius,height-radius))}
                .firstOrNull {p -> placed.none {hypot((p.x-it.second.x).toDouble(),(p.y-it.second.y).toDouble())<radius*2.05}} ?: anchor
            if(hypot(center.x-anchor.x,center.y-anchor.y)>dp(2f)) {
                paint.color=Color.WHITE;paint.strokeWidth=dp(1f);canvas.drawLine(anchor.x,anchor.y,center.x,center.y,paint)
                canvas.drawCircle(anchor.x,anchor.y,dp(2f),paint)
            }
            paint.color=Color.BLACK;canvas.drawCircle(center.x,center.y,radius+dp(2f),paint)
            val color=badgeColor(marker.color);paint.color=color;canvas.drawCircle(center.x,center.y,radius,paint)
            paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(if(selected==marker.id)3f else 1f);paint.color=Color.WHITE
            paint.pathEffect=if(marker.approximate)DashPathEffect(floatArrayOf(dp(3f),dp(2f)),0f) else null
            canvas.drawCircle(center.x,center.y,radius,paint);paint.pathEffect=null;paint.style=Paint.Style.FILL
            val label=if(marker.approximate)"≈${marker.number}" else marker.number.toString()
            paint.textSize=sp(if(marker.approximate)11f else 14f);paint.typeface=Typeface.DEFAULT_BOLD
            paint.color=if(Color.red(color)*.299+Color.green(color)*.587+Color.blue(color)*.114>155)Color.BLACK else Color.WHITE
            paint.textAlign=Paint.Align.CENTER
            canvas.drawText(label,center.x,center.y-(paint.ascent()+paint.descent())/2,paint)
            placed+=marker to center
        }
        val combatPlaced=mutableListOf<Pair<RouteCombatMarker,PointF>>()
        for(marker in combatMarkers) {
            val anchor=PointF(ox+marker.x*map.width*s,oy+marker.y*map.height*s)
            if(anchor.x !in -radius..(width+radius) || anchor.y !in -radius..(height+radius))continue
            val occupied=placed.map {it.second}+combatPlaced.map {it.second}
            // Keep crowded labels close to their true anchor. A vertical stack
            // could push a body icon into another room even with a leader line.
            val offsets=listOf(0f to 0f,0f to -2.2f,-2.2f to 0f,2.2f to 0f,0f to 2.2f,
                -1.6f to -1.6f,1.6f to -1.6f,-1.6f to 1.6f,1.6f to 1.6f)
            val center=offsets.map {PointF(anchor.x+it.first*radius,anchor.y+it.second*radius)}.firstOrNull {p->
                p.x in radius..(width-radius) && p.y in radius..(height-radius) && occupied.none {hypot(p.x-it.x,p.y-it.y)<radius*2}} ?: anchor
            paint.color=Color.WHITE;paint.strokeWidth=dp(1f)
            if(hypot(center.x-anchor.x,center.y-anchor.y)>dp(2f))canvas.drawLine(anchor.x,anchor.y,center.x,center.y,paint)
            canvas.drawCircle(anchor.x,anchor.y,dp(2.5f),paint)
            paint.color=if(marker.kind=="出刀")0xFFBD720B.toInt() else if(marker.confirmed)0xFFA93232.toInt() else 0xFF71504D.toInt()
            canvas.drawRoundRect(center.x-radius,center.y-radius,center.x+radius,center.y+radius,dp(4f),dp(4f),paint)
            paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(2f);paint.color=Color.WHITE
            if(marker.kind=="尸体") {
                canvas.drawLine(center.x-dp(6f),center.y-dp(6f),center.x+dp(6f),center.y+dp(6f),paint)
                canvas.drawLine(center.x+dp(6f),center.y-dp(6f),center.x-dp(6f),center.y+dp(6f),paint)
            } else {
                pathForKnife.reset();pathForKnife.moveTo(center.x-dp(6f),center.y+dp(7f));pathForKnife.lineTo(center.x+dp(7f),center.y-dp(7f))
                pathForKnife.lineTo(center.x+dp(4f),center.y+dp(1f));pathForKnife.lineTo(center.x-dp(1f),center.y+dp(3f))
                canvas.drawPath(pathForKnife,paint)
            }
            paint.style=Paint.Style.FILL
            combatPlaced+=marker to center
        }
        combatHits=combatPlaced
        hits=placed;paint.typeface=Typeface.DEFAULT;paint.textAlign=Paint.Align.LEFT
        markers.firstOrNull {it.id==selected}?.let {marker ->
            paint.color=0xED101A17.toInt();val box=RectF(dp(8f),dp(8f),min(width-dp(8f),dp(300f)),dp(67f))
            canvas.drawRoundRect(box,dp(6f),dp(6f),paint)
            paint.color=Color.WHITE;paint.textSize=sp(14f)
            canvas.drawText("${marker.number}号 · ${TimeFmt.mmss(marker.offsetMs)} · ${marker.area}",dp(17f),dp(31f),paint)
            paint.color=0xFFD1DED7.toInt();paint.textSize=sp(11f)
            canvas.drawText(if(marker.approximate)"目标位置约 · 根据角色画面换算" else "目标脚下位置 · ${marker.color ?: "颜色未确认"}",dp(17f),dp(52f),paint)
        }
        combatMarkers.firstOrNull {it.id==selected}?.let {marker->
            paint.color=0xED101A17.toInt();canvas.drawRoundRect(RectF(dp(8f),dp(8f),min(width-dp(8f),dp(330f)),dp(70f)),dp(6f),dp(6f),paint)
            paint.color=Color.WHITE;paint.textSize=sp(14f);canvas.drawText("${TimeFmt.mmss(marker.offsetMs)} · ${marker.label}",dp(17f),dp(31f),paint)
            paint.textSize=sp(11f);canvas.drawText("${marker.area} · ${if(marker.kind=="出刀")"本人出刀位置" else if(marker.approximate)"尸体位置约" else "尸体位置"}",dp(17f),dp(53f),paint)
        }
    }
    private fun drawInferenceLabels(canvas: Canvas,map: Bitmap,s: Float,ox: Float,oy: Float) {
        val value=inference ?: return
        val samples=value.result.displayExample
        if(samples.isEmpty())return
        paint.pathEffect=null;paint.typeface=Typeface.DEFAULT;paint.textAlign=Paint.Align.LEFT
        fun endpoint(first: Boolean,box: RectF) {
            val sample=if(first)samples.first() else samples.last()
            val x=ox+value.graph.referenceX[sample.node]*map.width*s
            val y=oy+value.graph.referenceY[sample.node]*map.height*s
            if(x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) {box.setEmpty();return}
            val label=if(!value.result.stationaryFocus.isEmpty)"${value.target}号 · 可能位置 ${TimeFmt.mmss(sample.offsetMs)}" else "目标推测${if(first)"起点" else "终点"} ${TimeFmt.mmss(sample.offsetMs)}"
            paint.textSize=sp(12f)
            val boxWidth=min(width-dp(16f),paint.measureText(label)+dp(18f));val boxHeight=paint.fontSpacing+dp(12f)
            val left=(x+dp(16f)).coerceIn(dp(8f),max(dp(8f),width-dp(8f)-boxWidth))
            var top=if(first)y+dp(14f) else y-dp(14f)-boxHeight
            top=top.coerceIn(dp(8f),max(dp(8f),height-dp(8f)-boxHeight))
            box.set(left,top,left+boxWidth,top+boxHeight)
            if(!first && RectF.intersects(box,startEndpointBox)) {
                val next=(y+dp(16f)).coerceIn(dp(8f),max(dp(8f),height-dp(8f)-boxHeight))
                box.offsetTo(left,next)
            }
            paint.style=Paint.Style.FILL;paint.color=routeOutline
            canvas.drawCircle(x,y,dp(if(first)8f else 10f),paint)
            paint.style=Paint.Style.STROKE;paint.color=routeInk;paint.strokeWidth=dp(2.5f)
            canvas.drawCircle(x,y,dp(if(first)6f else 8f),paint)
            paint.style=Paint.Style.FILL;paint.color=Color.WHITE;canvas.drawCircle(x,y,dp(2.5f),paint)
            paint.color=0xF509252D.toInt();canvas.drawRoundRect(box,dp(6f),dp(6f),paint)
            paint.color=0xFFE9FCFF.toInt();drawFittedText(canvas,label,box.left+dp(9f),box.top+dp(6f)-paint.fontMetrics.top,boxWidth-dp(18f))
        }
        startEndpointBox.setEmpty()
        if(value.result.stationaryFocus.isEmpty)endpoint(true,startEndpointBox)
        endpoint(false,endpointBox)
        // Selected evidence takes priority over the overview legend in this corner.
        if(markers.any {it.id==selected} || combatMarkers.any {it.id==selected})return
        val compact=width<dp(420f) || height<dp(280f)
        val stationary=!value.result.stationaryFocus.isEmpty
        val exampleLabel=if(stationary)"推测位置" else if(compact)"推测" else "目标推测"
        val rangeLabel=if(!value.result.stationaryFocus.isEmpty)"可能范围" else "当前范围"
        paint.textSize=sp(12f)
        val rowHeight=max(dp(22f),paint.fontSpacing+dp(6f))
        val rowWidth=dp(62f)+paint.measureText(exampleLabel+rangeLabel)
        val boxWidth=if(compact)min(width-dp(24f),dp(136f)) else
            min(width-dp(24f),max(dp(214f),min(dp(300f),rowWidth+dp(24f))))
        if(boxWidth<dp(120f))return
        val stacked=rowWidth>boxWidth-dp(24f)
        val titleSize=if(compact)12f else 14f
        paint.textSize=sp(titleSize);val titleHeight=paint.fontSpacing+dp(4f)
        paint.textSize=sp(11f);val footHeight=paint.fontSpacing+dp(2f)
        val boxHeight=dp(if(compact)16f else 22f)+titleHeight+rowHeight*(if(stacked)2 else 1)+(if(compact)0f else footHeight)
        examplePath.computeBounds(inferenceRouteBounds,true)
        inferenceRouteBounds.set(ox+inferenceRouteBounds.left*s,oy+inferenceRouteBounds.top*s,
            ox+inferenceRouteBounds.right*s,oy+inferenceRouteBounds.bottom*s)
        inferenceRouteBounds.inset(-dp(13f),-dp(13f))
        legendBox.setEmpty()
        // Try all corners; never cover the route or its endpoint labels.
        for(slot in 0..3) {
            val corner=if(compact)(slot+2)%4 else slot
            val left=if(corner%2==0)dp(12f) else width-dp(12f)-boxWidth
            val top=if(corner<2)dp(12f) else height-dp(if(bearings.isEmpty())12f else 54f)-boxHeight
            legendProbe.set(left,top,left+boxWidth,top+boxHeight)
            if(top<dp(8f) || RectF.intersects(legendProbe,inferenceRouteBounds) ||
                RectF.intersects(legendProbe,startEndpointBox) || RectF.intersects(legendProbe,endpointBox))continue
            legendBox.set(legendProbe);break
        }
        // Full semantics also remain in the adjacent caption and accessibility text.
        if(legendBox.isEmpty)return
        paint.style=Paint.Style.FILL;paint.color=0xF0203A2D.toInt();canvas.drawRoundRect(legendBox,dp(10f),dp(10f),paint)
        val left=legendBox.left+dp(12f)
        paint.color=0xFFF8F6EE.toInt();paint.typeface=Typeface.DEFAULT_BOLD;paint.textSize=sp(titleSize)
        val title=if(compact)"跟踪 ${value.target}号" else "跟踪 ${value.target}号"
        val titleY=legendBox.top+dp(9f)-paint.fontMetrics.top
        drawFittedText(canvas,title,left,titleY,boxWidth-dp(24f))
        paint.typeface=Typeface.DEFAULT;paint.textSize=sp(12f)
        val rowY=legendBox.top+dp(10f)+titleHeight+rowHeight*.5f
        paint.color=routeInk;paint.strokeWidth=dp(3f);paint.strokeCap=Paint.Cap.ROUND
        if(stationary)canvas.drawCircle(left+dp(10f),rowY,dp(4f),paint)
        else {
            canvas.drawLine(left,rowY,left+dp(20f),rowY,paint)
            canvas.drawLine(left+dp(15f),rowY-dp(4f),left+dp(20f),rowY,paint)
            canvas.drawLine(left+dp(15f),rowY+dp(4f),left+dp(20f),rowY,paint)
        }
        paint.color=0xFFE9FCFF.toInt();canvas.drawText(exampleLabel,left+dp(28f),rowY-(paint.ascent()+paint.descent())/2,paint)
        val rangeX=if(stacked)left else left+dp(44f)+paint.measureText(exampleLabel)
        val rangeY=if(stacked)rowY+rowHeight else rowY
        paint.color=0xFFC8ACFF.toInt();canvas.drawRoundRect(rangeX,rangeY-dp(5f),rangeX+dp(10f),rangeY+dp(5f),dp(2f),dp(2f),paint)
        paint.color=0xFFF0E7FF.toInt();canvas.drawText(rangeLabel,rangeX+dp(18f),rangeY-(paint.ascent()+paint.descent())/2,paint)
        if(compact)return
        paint.textSize=sp(11f);paint.color=0xFFCEDED1.toInt()
        drawFittedText(canvas,if(stationary)"最近方位持续汇聚" else "范围随观测更新",left,legendBox.bottom-dp(9f)-paint.descent(),boxWidth-dp(24f))
    }
    private fun drawFittedText(canvas: Canvas,text: String,x: Float,y: Float,available: Float) {
        if(paint.measureText(text)<=available)canvas.drawText(text,x,y,paint)
        else {
            val length=paint.breakText(text,true,max(0f,available-paint.measureText("…")),null)
            canvas.drawText(text.take(length)+"…",x,y,paint)
        }
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if(bitmap==null)return false
        scaler.onTouchEvent(event)
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {lastX=event.x;lastY=event.y;moved=false;parent?.requestDisallowInterceptTouchEvent(true)}
            MotionEvent.ACTION_MOVE -> {
                if(!scaler.isInProgress && event.pointerCount==1) {
                    val dx=event.x-lastX;val dy=event.y-lastY
                    if(hypot(dx,dy)>dp(2f))moved=true
                    panX+=dx;panY+=dy;clampPan();invalidate()
                }
                lastX=event.x;lastY=event.y
            }
            MotionEvent.ACTION_UP -> {
                if(!moved) {
                    selected=(hits.map {it.first.id to it.second}+combatHits.map {it.first.id to it.second})
                        .minByOrNull {hypot(it.second.x-event.x,it.second.y-event.y)}
                        ?.takeIf {hypot(it.second.x-event.x,it.second.y-event.y)<=dp(24f)}?.first
                    performClick();invalidate()
                    (markers.firstOrNull {it.id==selected}?.eventId ?: combatMarkers.firstOrNull {it.id==selected}?.eventId)?.let {onEventSelected?.invoke(it)}
                }
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
    override fun performClick(): Boolean {super.performClick();return true}
    companion object {
        fun badgeColor(color: String?): Int=when(color) {
            "红"->0xFFE65A54;"蓝"->0xFF3D8BE5;"绿"->0xFF62BD7B;"黄"->0xFFF3CA4F
            "橙"->0xFFF39747;"紫"->0xFFA67BD8;"粉"->0xFFED9FCA;"白"->0xFFF4F4E9
            "黑"->0xFF31363F;"青"->0xFF4FCBD2;"棕"->0xFF936B4F
            "浅绿"->0xFFA1ED45;"浅蓝"->0xFF8BD4F0;"玫红"->0xFFE442B2;"灰"->0xFF9F9D95;"米黄"->0xFFF6DDB4
            else->0xFF65756F
        }.toInt()
    }
}
