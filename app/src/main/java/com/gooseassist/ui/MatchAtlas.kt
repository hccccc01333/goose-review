package com.gooseassist.ui

import android.content.Context
import android.graphics.*
import com.gooseassist.assist.*
import com.gooseassist.util.TimeFmt
import java.time.LocalDate
import kotlin.math.*

internal class MatchAtlas(val card:StoryPoster,val roleId:String?=null,val map:GameMap?=null,
    val points:List<RoutePoint> = emptyList(),val marks:List<Mark> = emptyList(),
    val games:List<ReportGame> = emptyList()):SharePoster {
    override val name get()=card.name+"长图"
    override fun render(context:Context)=AtlasCanvas(context,this).render()
}

private class AtlasCanvas(val context:Context,val report:MatchAtlas) {
    val card=report.card
    val games=report.games
    val history=games.isNotEmpty()
    val height=if(history)3920 else 5520
    val output=Bitmap.createBitmap(1080,height,Bitmap.Config.ARGB_8888)
    val c=Canvas(output)
    val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val white=0xfffff2d8.toInt()
    val muted=0xffb9afd2.toInt()
    val black=0xff17142f.toInt()
    val hot=0xffff9a45.toInt()
    val role=report.roleId ?: games.mapNotNull {it.roleId}.groupingBy {it}.eachCount().maxByOrNull {it.value}?.key
    val accent=when(role) {
        "tracker","detector"->0xff81fac0
        "medium","astral","luciddreamer"->0xffd3a4ff
        "duck","vigilante","sheriff"->0xffff9866
        "birdwatcher","goose"->0xffffdf6d
        else->0xff62ebeb
    }.toInt()
    val palette=listOf(accent,0xff65dcff.toInt(),0xffd4a3ff.toInt(),0xffbaf785.toInt(),0xffff738e.toInt(),0xfffaf8e8.toInt())
    val points=report.points
    val marks=report.marks
    val rounds=spans(points,marks.map {it.moment})
    val duration=rounds.sumOf {it.duration}.coerceAtLeast(1)
    val seats=marks.mapNotNull {it.moment.seat}.distinct().sorted()
    val map=report.map?.takeIf {points.isNotEmpty() && com.gooseassist.BuildConfig.HAS_VISION}?.let {profile->
        if(profile.id!=GameMaps.SHIP)context.assets.open(profile.referenceAsset).use {BitmapFactory.decodeStream(it)}
        else {
            val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
            context.assets.open(profile.referenceAsset).use {BitmapFactory.decodeStream(it,null,bounds)}
            val clean=context.assets.open("vision/mother_goose_display.png").use {BitmapFactory.decodeStream(it)}
            val target=Bitmap.createBitmap(bounds.outWidth,bounds.outHeight,Bitmap.Config.ARGB_8888)
            val transform=Matrix().apply {setValues(floatArrayOf(.961619826f,.0027885f,46.922702f,
                -.0027885f,.961619826f,13.20921f,0f,0f,1f))}
            Canvas(target).drawBitmap(clean,transform,Paint(Paint.FILTER_BITMAP_FLAG))
            clean.recycle();target
        }
    }
    val sprites=mutableMapOf<String,Bitmap?>()
    fun alpha(color:Int,a:Int)=(color and 0xffffff) or (a shl 24)
    fun paint(color:Int,width:Float=0f):Paint {
        p.shader=null;p.color=color;p.style=if(width>0)Paint.Style.STROKE else Paint.Style.FILL;p.strokeWidth=width
        return p
    }
    fun text(value:String,x:Int,y:Int,size:Int,col:Int=white,w:Int=1020-x,mono:Boolean=false) {
        paint(col);p.typeface=Typeface.create(if(mono)"monospace" else "sans-serif",if(size>=36)Typeface.BOLD else Typeface.NORMAL)
        p.textSize=size.toFloat()
        val fit=p.measureText(value)
        if(fit>w)p.textSize*=w/fit
        c.drawText(value,x.toFloat(),y.toFloat(),p)
    }
    fun line(x:Float,y:Float,x2:Float,y2:Float,col:Int,width:Float=2f)=c.drawLine(x,y,x2,y2,paint(col,width))
    fun dot(x:Float,y:Float,r:Float,col:Int)=c.drawCircle(x,y,r,paint(col))
    fun gradient(y:Int,h:Int,from:Int,to:Int) {
        paint(white).shader=LinearGradient(0f,y.toFloat(),0f,(y+h).toFloat(),from,to,Shader.TileMode.CLAMP)
        c.drawRect(0f,y.toFloat(),1080f,(y+h).toFloat(),p)
    }
    fun hero(id:String?,y:Int,h:Int,opacity:Int=255) {
        if(id==null)return
        val b=sprites.getOrPut("header:$id") {context.rolePortrait(id,true)} ?: return
        c.save();c.clipRect(0,y,1080,y+h)
        val scale=max(1080f/b.width,h.toFloat()/b.height)
        val w=b.width*scale;val bh=b.height*scale
        c.drawBitmap(b,null,RectF(540-w/2,y+(h-bh)/2,540+w/2,y+(h+bh)/2),paint(alpha(white,opacity)))
        if(y==0) {
            paint(white).shader=LinearGradient(0f,0f,910f,0f,intArrayOf(black,alpha(black,197),alpha(black,5)),floatArrayOf(0f,.44f,1f),Shader.TileMode.CLAMP)
            c.drawRect(0f,0f,1080f,h.toFloat(),p)
        } else gradient(y,h/2,black,alpha(black,0))
        gradient(y+h/2,h/2+1,alpha(black,0),black)
        c.restore();b.recycle()
    }
    fun sprite(id:String?,x:Int,y:Int,r:Int):Boolean {
        if(id==null)return false
        if(!sprites.containsKey(id))sprites[id]=context.rolePortrait(id)
        val b=sprites[id] ?: return false
        dot(x.toFloat(),y.toFloat(),r.toFloat(),white)
        c.save();c.clipPath(Path().apply {addCircle(x.toFloat(),y.toFloat(),r.toFloat(),Path.Direction.CW)})
        c.drawBitmap(b,null,Rect(x-r,y-r,x+r,y+r),paint(white));c.restore()
        c.drawCircle(x.toFloat(),y.toFloat(),r.toFloat(),paint(accent,2f))
        return true
    }
    fun heading(y:Int,n:String,title:String,caption:String) {
        line(60f,y-64f,1020f,y-64f,alpha(muted,62))
        line(60f,y-64f,158f,y-64f,accent,6f)
        text(n,60,y,36,accent,90,true);text(title,165,y,49)
        text(caption,62,y+56,28,muted)
    }
    fun render():Bitmap {
        c.drawColor(black)
        gradient(0,640,alpha(accent,48),alpha(black,0))
        // A continuous topographic margin runs from the cover into the final section.
        for(i in 0..13) {
            val path=Path()
            for(y in 0..height step 8) {
                val x=1015f+i*8+((sin(y*.005+i*.056)+cos(y*.009))*65).toFloat()
                if(y==0)path.moveTo(x,0f) else path.lineTo(x,y.toFloat())
            }
            c.drawPath(path,paint(alpha(accent,32),1.6f))
        }
        hero(role,0,545)
        if(!history) {
            hero(role,2530,360,85)
            hero(role,4300,315,64)
        } else {
            val second=games.mapNotNull {it.roleId}.groupingBy {it}.eachCount().entries.sortedByDescending {it.value}.firstOrNull {it.key!=role}
            hero(second?.key,2270,340,65)
        }
        text("GOOSEASSIST   /   "+if(history)"ARCHIVE" else "MATCH",60,93,29,accent,540,true)
        c.drawRect(796f,46f,1030f,113f,paint(alpha(black,210)))
        text(card.name,835,93,31,white,185)
        text(when {
            history -> card.title
            card.type==CardType.ROLE -> card.title.substringBefore(" · ")
            else -> report.map?.name ?: card.title
        },56,240,102,white,if(history)670 else 620)
        text(if(!history && card.type==CardType.MATCH && report.map!=null)card.subtitle.substringAfter("  /  ") else card.subtitle,62,315,35,white,580)
        if(!sprite(role,936,395,56)) {
            for(i in 0..35)c.drawArc(892f,342f,990f,440f,i*10f,7f,false,paint(if(i%3==0)accent else muted,9f))
        }
        card.stats.forEachIndexed {i,s->
            val x=62+i*288
            text(s.first,x,419,30,muted);text(s.second,x,501,61,white,285)
        }
        if(history)archive() else match()
        line(60f,height-134f,1020f,height-134f,alpha(accent,120))
        text("GOOSEASSIST",60,height-61,35,accent,360,true)
        text("仅含本人视角记录   /   已隐藏昵称",471,height-62,28,muted,550)
        sprites.values.forEach {it?.recycle()};map?.recycle()
        return output
    }
    fun match() {
        heading(675,"01","行动路线","颜色区分轮次，沿箭头逐渐变亮。圆点标出相遇时我的位置。")
        val bitmap=map
        if(bitmap!=null) {
            val scale=min(976f/bitmap.width,845f/bitmap.height)
            val w=bitmap.width*scale;val h=bitmap.height*scale
            val left=(1080-w)/2;val top=1193-h/2
            c.drawBitmap(bitmap,null,RectF(left,top,left+w,top+h),paint(alpha(white,158)))
            val geo=MapAreaMasks.geometry(report.map!!.id)
            val labels=mutableListOf<RectF>()
            for((name,at) in MapRooms.labels(report.map.id)) {
                val x=left+w*at.first;val y=top+h*at.second
                val half=name.length*12f+9
                val box=RectF(x-half,y-18,x+half,y+18)
                if(labels.any {RectF.intersects(it,box)} || points.any {abs(it.x*w+left-x)<half+5 && abs(it.y*h+top-y)<28})continue
                labels+=box
                c.drawRoundRect(box,7f,7f,paint(alpha(black,186)))
                text(name,(x-half+9).toInt(),y.toInt()+8,24,white,(2*half-18).toInt())
            }
            val index=rounds.mapIndexed {i,r->r.round to i}.toMap()
            val links=points.zipWithNext().filter {(a,b)->a.round==b.round && a.segment==b.segment &&
                b.breakBefore!=true && b.offsetMs-a.offsetMs in 1..1500 && geo?.clear(a.x,a.y,b.x,b.y)==true}
            for(pass in 0..1) {
                var travel=0f
                for((a,b) in links) {
                    val i=index.getValue(a.round)
                    val col=palette[i%palette.size]
                    val x=left+a.x*w;val y=top+a.y*h;val dx=(b.x-a.x)*w;val dy=(b.y-a.y)*h
                    val d=hypot(dx,dy)
                    line(x,y,x+dx,y+dy,if(pass==0)alpha(black,210) else alpha(col,125+(130*b.offsetMs/rounds[i].duration).toInt()),if(pass==0)13f else 6f)
                    if(pass==1 && d>0) {
                        travel+=d
                        if(travel>128 && d>1) {
                            travel=0f
                            for(sign in listOf(-1,1))line(x,y,x-13*dx/d+sign*8*dy/d,y-13*dy/d-sign*8*dx/d,white,4f)
                        }
                    }
                }
            }
            points.filterIndexed {i,b->i==0 || points[i-1].segment!=b.segment || points[i-1].round!=b.round}.forEach {b->
                dot(left+b.x*w,top+b.y*h,5f,palette[index.getValue(b.round)%palette.size])
            }
            marks.filter {it.moment.seat!=null}.forEach {m->m.point?.let {
                dot(left+w*it.x,top+h*it.y,12f,black);dot(left+w*it.x,top+h*it.y,8f,white)
            }}
        } else text("这局没有可定位的路线",62,1050,44,muted)
        rounds.take(12).forEachIndexed {i,r->
            val x=65+i%6*160;val y=1686+i/6*48
            dot(x+9f,y-10f,9f,palette[i%6]);text("第${r.round}轮",x+31,y,27,white,121)
        }
        lanes()
        relations()
        terrain()
        heading(4590,"05",if(card.type==CardType.ROLE)"技能时刻" else "关键时刻","各轮单独计时，地点来自事件发生时的本人位置。")
        val list=if(card.type==CardType.ROLE)marks.filter {it.moment.skill} else marks.sortedBy {if(it.moment.seat==null)0 else 1}
        val selected=list.take(6).sortedWith(compareBy<Mark>{it.moment.round}.thenBy {it.moment.ms})
        selected.forEachIndexed {i,m->
            val e=m.moment;val y=4750+i*87
            text("R${e.round}  "+TimeFmt.mmss(e.ms),62,y,31,accent,225,true)
            if(!e.skill || !sprite(role?.plus("_skill"),323,y-12,27))dot(323f,y-12f,9f,if(e.skill)hot else accent)
            text(e.text,385,y,35,white,390);text(m.room.orEmpty(),790,y,28,muted,225)
        }
        if(selected.size<=3)hero(role,4980,330,170)
        text(card.rows.firstOrNull {it.first=="赛后结算"}?.second ?: "共记录 ${list.size} 个时刻，展示其中 ${selected.size} 个",62,5320,40,accent,940)
    }
    fun lanes() {
        heading(1870,"02","相遇与技能","竖线分隔轮次，横轴累加各轮已记录的行动时间，不含会议。")
        val lanes=(if(marks.any {it.moment.skill})listOf(0) else emptyList())+seats
        val stride=min(115f,610f/lanes.size.coerceAtLeast(1))
        val x0=185f;val span=817f
        fun time(t:Long)=x0+span*t/duration
        var last=-100f
        rounds.forEach {r->
            val x=time(r.start)
            line(x,2030f,x,2030f+stride*lanes.size,alpha(muted,80))
            if(x-last>86 && x<955) {text("R${r.round}",x.toInt(),2012,27,muted,76,true);last=x}
        }
        lanes.forEachIndexed {i,n->
            val y=2030f+stride*(i+.5f)
            text(if(n==0)"技能" else "$n 号",64,y.toInt()+10,27,if(n==0)hot else white)
            line(x0,y,1004f,y,alpha(muted,70))
            marks.filter {if(n==0)it.moment.skill else it.moment.seat==n}.forEach {m->
                val j=rounds.indexOfFirst {it.round==m.moment.round}
                val x=time(rounds[j].start+m.moment.ms)
                if(n!=0 || !sprite(role?.plus("_skill"),x.toInt(),y.toInt(),18)) {
                    dot(x,y,17f,alpha(palette[j%6],50));dot(x,y,9f,if(n==0)hot else palette[j%6])
                }
            }
        }
        if(seats.isEmpty())text("未记录到可确认的相遇号码",65,2290,33,muted)
        val axisY=2045+(stride*lanes.size).toInt()
        for(k in 0..4)text(TimeFmt.mmss(duration*k/4),154+k*200,axisY+28,24,muted,91,true)
        if(lanes.size<=3) {
            val skill=marks.firstOrNull {it.moment.skill}
            if(skill!=null) {
                sprite(role?.plus("_skill"),133,2510,60)
                text("第${skill.moment.round}轮   "+TimeFmt.mmss(skill.moment.ms),230,2492,32,accent)
                text(skill.moment.text,230,2560,52)
            }
        }
    }
    fun relations() {
        heading(2850,"03","在哪里遇见谁","连线从玩家号码指向我当时所在的区域，越粗代表相遇次数越多。")
        val pairs=marks.mapNotNull {m->m.moment.seat?.let {s->m.room?.let {s to it}}}.groupingBy {it}.eachCount()
        val rooms=pairs.keys.map {it.second}.distinct().sortedByDescending {room->pairs.filterKeys {it.second==room}.values.sum()}.take(8)
        val ids=pairs.keys.filter {it.second in rooms}.map {it.first}.distinct().sorted()
        if(ids.isEmpty()) { text("缺少与目击时间匹配的房间定位",64,3180,37,muted);return }
        fun y(i:Int,n:Int)=if(ids.size<=3)3145f+380*(i+.5f)/n else 2995f+536*(i+.5f)/n
        fun x(y:Float)=245f-80f*sin((y-2995)*PI.toFloat()/536)
        pairs.forEach {(k,v)->
            val j=rooms.indexOf(k.second);if(j<0)return@forEach
            val a=y(ids.indexOf(k.first),ids.size);val b=y(j,rooms.size)
            c.drawPath(Path().apply {moveTo(x(a),a);cubicTo(495f,3263f,505f,3263f,985-x(b),b)},paint(alpha(palette[j%6],150),min(32f,4f+5f*v)))
        }
        ids.forEachIndexed {i,s->val a=y(i,ids.size);dot(x(a),a,10f,white);text("$s 号",x(a).toInt()-96,a.toInt()+10,27)}
        rooms.forEachIndexed {j,s->val a=y(j,rooms.size);val l=985-x(a);dot(l,a,12f,palette[j%6]);text(s,l.toInt()+27,a.toInt()+9,27,white,986-l.toInt())}
        val linked=pairs.filterKeys {it.second in rooms}.values.sum()
        text("已定位 $linked 次   /   共 ${marks.count {it.moment.seat!=null}} 次相遇",62,3575,29,muted)
        if(ids.size<=3) {
            val names=marks.filter {it.moment.seat!=null && it.room in rooms}.take(3)
            names.forEachIndexed {i,m->
                val a=68+i*320
                text("R${m.moment.round}  "+TimeFmt.mmss(m.moment.ms),a,3040,30,accent,280,true)
                text("${m.moment.seat} 号  ·  ${m.room}",a,3094,35,white,283)
            }
        }
    }
    fun terrain() {
        heading(3740,"04","停留热区","柱高代表格内累计停留时间，超过 1 秒的采样间隔不计入。")
        val grid=dwell(points)
        val max=grid.values.maxOrNull() ?: 0L
        val image=map
        if(max==0L || image==null) {text("连续定位不足，暂时无法计算停留时长",64,4090,36,muted);return}
        val matrix=Matrix()
        matrix.setPolyToPoly(floatArrayOf(0f,0f,image.width.toFloat(),0f,0f,image.height.toFloat()),0,
            floatArrayOf(540f,3970f,1010f,4170f,70f,4170f),0,3)
        c.drawBitmap(image,matrix,paint(alpha(white,130)))
        grid.entries.sortedBy {it.key.first+it.key.second}.forEach {(k,v)->
            val x=540f+(k.first-k.second)*470f/32;val y=3970f+(k.first+k.second+1)*200f/32
            val h=190f*v/max
            val col=if(v>max*.62)hot else accent
            line(x,y,x,y-h,alpha(col,185),12f)
            line(x-6,y-h,x+6,y-h,white,3f)
        }
        text("单格最长   %.1f 秒".format(max/1000f),62,4430,32,hot)
    }
    fun archive()=drawArchive()
}

internal fun dwell(points:List<RoutePoint>):Map<Pair<Int,Int>,Long> {
    val grid=mutableMapOf<Pair<Int,Int>,Long>()
    points.zipWithNext().forEach { (a,b)->
        val dt=b.offsetMs-a.offsetMs
        if(dt in 1..1000 && a.round==b.round && a.segment==b.segment && a.mapId==b.mapId && b.breakBefore!=true) {
            val key=(a.x*32).toInt().coerceIn(0,31) to (a.y*32).toInt().coerceIn(0,31)
            grid[key]=(grid[key]?:0L)+dt
        }
    }
    return grid
}

private fun AtlasCanvas.drawArchive() {
    val year=card.type==CardType.YEAR
    val counts=games.groupingBy {it.date.toLocalDate()}.eachCount()
    val focus=counts.maxByOrNull {it.value}!!
    heading(668,"01",if(year)"年度日历" else "开局时段",if(year)"从正上方顺时针阅读，每条细线代表一天，越长代表开局越多。" else "从午夜顺时针阅读，每一格代表一小时。")
    val date=games.first().date.toLocalDate().withDayOfYear(1)
    val values=if(year)List(date.lengthOfYear()){counts[date.plusDays(it.toLong())]?:0} else List(24){h->games.count {it.date.hour==h}}
    val peak=values.max().coerceAtLeast(1)
    val cx=540f;val cy=1225f
    for(i in 0..3)c.drawCircle(cx,cy,220f+i*56,paint(alpha(muted,66),2f))
    for((i,v) in values.withIndex()) {
        val a=2*PI*i/values.size-PI/2;val dx=cos(a).toFloat();val dy=sin(a).toFloat()
        val len=if(v==0)233f else 249f+139f*v/peak
        line(cx+220*dx,cy+220*dy,cx+len*dx,cy+len*dy,if(v==0)alpha(muted,100) else if(v==peak)hot else accent,if(year)3f else 24f)
        val day=date.plusDays(i.toLong())
        if(if(year)day.dayOfMonth==1 else i%2==0) {
            val label=if(year)"${day.monthValue}月" else "%02d".format(i)
            text(label,(cx+434*dx).toInt()-25,(cy+434*dy).toInt()+10,27,muted,76)
        }
    }
    text(if(year)"最活跃的一天" else "最常开局时段",445,1155,31,muted)
    text(if(year)"%02d / %02d".format(focus.key.monthValue,focus.key.dayOfMonth) else "%02d:00".format(values.indexOf(peak)),421,1252,65,white,245,true)
    text("$peak 局",487,1328,37,hot)
    heading(1820,"02","常用职业","只统计有明确角色记录的对局，按场次排列。")
    val roles=games.filter {it.role!=null}.groupBy {it.role!!}.entries.sortedByDescending {it.value.size}.take(5)
    roles.forEachIndexed {i,(name,rows)->
        val y=1978+i*94
        if(!sprite(rows.first().roleId,100,y,34))text("%02d".format(i+1),65,y+10,29,muted)
        text(name,158,y+13,33,white,200)
        line(385f,y.toFloat(),888f,y.toFloat(),alpha(muted,48),14f)
        line(385f,y.toFloat(),385f+503f*rows.size/roles.first().value.size,y.toFloat(),palette[i],14f)
        text("${rows.size} 局",918,y+10,29,white,105)
    }
    if(roles.isEmpty())text("尚未记录到职业",65,2060,35,muted)
    heading(2530,"03","对局流向","每局计一次。末列显示公开获胜方，未记录的结果单列。")
    val columns=flowColumns(games)
    data class Node(val name:String,val y:Float,val h:Float,val ids:Set<Int>,val color:Int)
    val scale=646f/games.size
    val nodes=columns.map {values->
        var top=2780f
        values.indices.groupBy {values[it]}.entries.sortedWith(compareBy<Map.Entry<String,List<Int>>> {it.key=="未记录"}.thenByDescending {it.value.size})
            .mapIndexed {i,(label,ids)->
                Node(label,top,ids.size*scale,ids.toSet(),if(label=="未记录")muted else palette[i%6]).also {top+=it.h+56f}
            }
    }
    fun x(i:Int)=70f+305*i
    for(j in 0..2) {
        val right=nodes[j+1]
        val ys=right.map {it.y}.toMutableList()
        for(a in nodes[j]) {
            var y=a.y
            right.forEachIndexed {i,b->
                val size=a.ids.count {it in b.ids}*scale
                if(size<=0)return@forEachIndexed
                val z=ys[i];val l=x(j)+14;val r=x(j+1)
                val band=Path().apply {
                    moveTo(l,y);cubicTo(l+130,y,r-130,z,r,z);lineTo(r,z+size)
                    cubicTo(r-130,z+size,l+130,y+size,l,y+size);close()
                }
                c.drawPath(band,paint(alpha(a.color,if(a.name=="未记录")40 else 105)))
                ys[i]+=size;y+=size
            }
        }
    }
    nodes.forEachIndexed {j,list->
        val l=x(j)
        text(listOf("地图","职业","阵营","获胜方")[j],if(j==3)900 else l.toInt(),2690,34,accent)
        for(n in list) {
            c.drawRect(l,n.y,l+14,n.y+max(2f,n.h),paint(n.color))
            val tx=if(j==3)790 else l.toInt()
            val y=n.y.toInt()-13
            val label="${n.name}  ${n.ids.size}"
            c.drawRect(tx-5f,y-33f,tx+215f,y+8f,paint(alpha(black,225)))
            text(label,tx,y,27,white,213)
        }
    }
}
