package com.gooseassist.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import com.gooseassist.assist.RoutePoint
import com.gooseassist.util.TimeFmt

/** 角色高光 / 赛后复盘的精简分享卡：深色图鉴封面、角色立绘、路线速写与关键赛点。 */
internal class GameCardPoster(private val digest:MatchDigest,private val type:CardType):SharePoster {
    override val name get()=type.label
    override fun render(context:Context):Bitmap {
        val role=type==CardType.ROLE
        val p=PosterPaint(context,1080,1720)
        val accent=GooseArt.accent(digest.roleId).toInt()
        val accent2=GooseArt.accent2(digest.roleId).toInt()
        val cream=p.col(GooseArt.CREAM);val ink=p.col(GooseArt.INK);val gold=p.col(GooseArt.GOLD)
        val muted=p.col(GooseArt.MUTED);val paper=p.col(GooseArt.PAPER)
        p.pageBackground(accent,if(role)2 else 1)
        // 顶部角色立绘：右侧裁切，叠深色渐隐保证左侧标题可读
        p.hero(digest.roleId,380f,-25f,700f,585f,255,Paint.Align.RIGHT)
        p.gradientRect(0f,0f,1080f,655f,intArrayOf(p.col(GooseArt.INK,252),p.col(GooseArt.INK,222),p.col(GooseArt.INK,0)),
            floatArrayOf(0f,.5f,1f),0f,0f,1080f,0f)
        p.gradientRect(0f,390f,1080f,300f,intArrayOf(p.col(GooseArt.INK,0),p.col(GooseArt.INK,255)),null,0f,390f,0f,690f)
        p.text("GOOSEASSIST   /   "+if(role)"ROLE HIGHLIGHT" else "MATCH REVIEW",58f,96f,30f,p.col(accent),true,660f)
        p.pill(type.label,1022f,55f,gold,27f,true,true)
        if(role) {
            p.text(digest.roleName ?: "角色未识别",56f,236f,104f,cream,true,650f)
            p.text("${digest.mapName}  /  ${digest.session.date.toLocalDate()}  /  个人视角高光",
                62f,300f,31f,p.col(GooseArt.CREAM,205),false,640f)
            p.pill("共 ${digest.rounds.size.coerceAtLeast(1)} 轮",60f,346f,p.col(accent),27f)
            p.pill("${digest.skillMarks.size+digest.rows.count {it.category=="skills"}} 个技能高光",236f,346f,p.col(GooseArt.GOLD),27f)
        } else {
            p.text(digest.mapName,56f,236f,100f,cream,true,600f)
            p.text("${digest.roleLabel}  /  ${digest.session.date.toLocalDate()}  /  ${digest.winner?.let {"$it 获胜"} ?: "结算未记录"}",
                62f,300f,31f,p.col(GooseArt.CREAM,205),false,630f)
            p.pill(digest.winner?.let {"$it 获胜"} ?: "结算未记录",60f,346f,p.col(GooseArt.GOLD),27f)
            p.pill("共 ${digest.rounds.size.coerceAtLeast(1)} 轮",260f,346f,p.col(accent),27f)
        }
        // 三格指标
        p.roundRect(58f,450f,964f,160f,38f,paper)
        digest.stats.take(3).forEachIndexed {i,(label,value)->
            val x=90f+i*318f
            p.text(label,x,500f,27f,p.col(0xFF6C6688),false,270f)
            p.text(value,x,584f,55f,ink,true,280f)
            if(i<2)p.rect(x+272f,480f,2f,104f,p.col(0xFFE3DCC8))
        }
        // 右侧手帐印章
        p.roundRect(885f,342f,140f,104f,24f,p.col(GooseArt.GOLD,40),3f)
        p.text(if(role)"高光" else "分析",955f,406f,25f,p.col(GooseArt.GOLD),true,120f, Paint.Align.CENTER)

        if(role) drawRole(p,digest,accent,accent2)
        else drawMatch(p,digest,accent,accent2)
        p.footer()
        p.close()
        return p.bitmap
    }

    private fun drawRole(p:PosterPaint,d:MatchDigest,accent:Int,accent2:Int) {
        val cream=p.col(GooseArt.CREAM);val gold=p.col(GooseArt.GOLD);val muted=p.col(GooseArt.MUTED)
        var y=p.section(720f,"01","高光节拍","按轮次和发生顺序，把技能结果放回当时的路线里。",accent)
        class Beat(val round:Int,val ms:Long,val text:String,val place:String?)
        val beats=mutableListOf<Beat>()
        d.skillMarks.take(4).forEach {m->beats+=Beat(m.moment.round,m.moment.ms,m.moment.text,m.room)}
        if(beats.isEmpty()) d.rows.filter {it.category=="skills"}.take(4).forEach {row->
            beats+=Beat(row.event.roundIndex,row.event.offsetMs,highlight(row) ?: row.title,
                com.gooseassist.assist.EncounterPlaces.areaAt(d.points,row.event.roundIndex,row.event.offsetMs,4000))
        }
        if(beats.isEmpty()) {
            p.roundRect(58f,y,964f,126f,28f,p.col(accent,28))
            p.text("这局还没有读到明确的技能结果",86f,y+56f,34f,cream,true,890f)
            p.text("相遇、路线与赛后身份已完整保存在「单局分析」页面。",86f,y+96f,26f,muted,false,890f)
            y+=160f
        } else {
            val rowH=84f
            val timeLineX=112f
            p.line(timeLineX,y+24f,timeLineX,y+rowH*(beats.size-1)+24f,p.col(accent,70),3f)
            beats.forEachIndexed {i,b->
                val by=y+i*rowH
                p.circle(timeLineX,by+22f,20f,p.col(accent))
                p.text("${i+1}",timeLineX-7f,by+31f,24f,p.col(GooseArt.INK),true,40f)
                p.text("R${b.round}  ${TimeFmt.mmss(b.ms)}",152f,by+31f,28f,accent,true,210f,mono=true)
                p.text(b.text,360f,by+34f,36f,cream,true,390f)
                p.text(b.place ?: "地点随路线归位",768f,by+32f,25f,muted,false,252f,Paint.Align.RIGHT)
                if(i<beats.lastIndex)p.line(152f,by+61f,1022f,by+61f,p.col(GooseArt.MUTED,38),1.5f)
            }
            y+=rowH*beats.size+10f
        }
        if(y<1150f)y=1150f
        p.section(y,"02","在哪遇见谁","圆点是我的位置；柱长是本局相遇次数。",accent2)
        val cy=y+86f
        val seats=d.encounterMarks.groupBy {it.moment.seat}.mapValues {it.value.size}.entries.sortedByDescending {it.value}.take(4)
        // 左：相遇柱
        p.roundRect(58f,cy,420f,246f,28f,p.col(GooseArt.NAVY,220))
        if(seats.isEmpty()) {
            p.text("这局未记录到可确认号码的相遇",82f,cy+130f,27f,muted,false,370f)
        } else {
            val max=seats.first().value.coerceAtLeast(1)
            seats.forEachIndexed {i,e->
                val rowY=cy+52f+i*46f
                val col=when(i){0->p.col(GooseArt.TEAL);1->p.col(GooseArt.GOLD);2->p.col(GooseArt.ROSE);else->p.col(GooseArt.LAVENDER)}
                p.text("${e.key}号",84f,rowY+7f,27f,cream,true,74f)
                p.roundRect(164f,rowY-15f,200f,15f,8f,p.col(GooseArt.MUTED,45))
                p.roundRect(164f,rowY-15f,200f*e.value/max,15f,8f,col)
                p.text("${e.value} 次",376f,rowY+3f,24f,col,true,88f,Paint.Align.RIGHT)
            }
        }
        // 右：路线缩略图
        drawRouteBox(p,d.points,d.marks,502f,cy,520f,246f,accent,accent2)
        // 底部标签条
        val tagY=cy+275f
        p.roundRect(58f,if(tagY<1530f)1530f else tagY,964f,64f,24f,p.col(GooseArt.GOLD,26),2f)
        p.text("角色印象",82f,(if(tagY<1530f)1530f else tagY)+41f,27f,gold,true,140f)
        p.text(listOfNotNull(d.session.role,d.map?.name,d.winner?.let {"$it 获胜"}).joinToString("  ·  "),
            228f,(if(tagY<1530f)1530f else tagY)+41f,27f,cream,false,770f)
    }

    private fun drawMatch(p:PosterPaint,d:MatchDigest,accent:Int,accent2:Int) {
        val cream=p.col(GooseArt.CREAM);val gold=p.col(GooseArt.GOLD);val muted=p.col(GooseArt.MUTED)
        val y0=p.section(715f,"01","路线轨迹","颜色区分轮次，圆点标出相遇；完整沿途细节保留在单局路线地图。",accent)
        drawRouteBox(p,d.points,d.marks,58f,y0,964f,270f,accent,accent2)
        val y1=p.section(y0+335f,"02","关键时间线","每轮单独计时，地点来自事件发生时的路线。",accent2)
        val list=d.timeline.take(4)
        if(list.isEmpty()) {
            p.text("这局没有可回放的记录",70f,y1+26f,32f,muted,false,900f)
        } else {
            list.forEachIndexed {i,(e,text)->
                val rowY=y1+i*60f
                val place=com.gooseassist.assist.EncounterPlaces.areaAt(d.points,e.roundIndex,e.offsetMs,4000)
                p.circle(82f,rowY+8f,9f,if(i==0)gold else p.col(accent))
                p.text("R${e.roundIndex}  ${TimeFmt.mmss(e.offsetMs)}",108f,rowY+19f,27f,accent,true,206f,mono=true)
                p.text(text,330f,rowY+20f,32f,cream,true,442f)
                p.text(place ?: "本局具体地点",786f,rowY+19f,24f,muted,false,232f,Paint.Align.RIGHT)
                if(i<list.lastIndex)p.line(108f,rowY+39f,1022f,rowY+39f,p.col(GooseArt.MUTED,36),1.5f)
            }
        }
        // 底部赛后身份条
        val roster=d.roster.filter {it.role!=null}.sortedBy {it.seat}.take(5)
        val barY=1548f
        p.roundRect(58f,barY,964f,56f,22f,p.col(GooseArt.NAVY,230),2f)
        p.text(if(d.winner!=null)"${d.winner}获胜" else "赛后身份",80f,barY+36f,27f,gold,true,178f)
        if(roster.isEmpty()) {
            p.text("本局结算名单未读到 · 玩家档案已保留相遇号码",252f,barY+36f,25f,cream,false,750f)
        } else {
            var rx=252f
            roster.forEach {player->
                val label="${player.seat}号 ${player.role}"
                val w=p.measure(label,23f,true)+25f
                if(rx+w<1004f) {
                    p.pill(label,rx,barY+9f,p.col(GooseArt.accent(player.roleId)),22f)
                    rx+=w+8f
                }
            }
        }
    }

    private fun drawRouteBox(p:PosterPaint,points:List<RoutePoint>,marks:List<Mark>,
        x:Float,y:Float,w:Float,h:Float,accent:Int,accent2:Int) {
        val palette=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.LAVENDER,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,238),2f)
        p.canvas.save()
        val clip=android.graphics.Path().apply {addRoundRect(x+2,y+2,x+w-2,y+h-2,28f,28f,android.graphics.Path.Direction.CW)}
        p.canvas.clipPath(clip)
        // 图纸格
        var gx=x+18f
        while(gx<x+w) {p.line(gx,y+8f,gx,y+h-8f,p.col(0xFFFFFFFF,18),1.4f);gx+=34f}
        var gy=y+18f
        while(gy<y+h) {p.line(x+8f,gy,x+w-8f,gy,p.col(0xFFFFFFFF,18),1.4f);gy+=34f}
        // 角落装饰光圈
        p.circle(x+w*.82f,y+h*.28f,95f,p.col(accent,25))
        p.circle(x+w*.82f,y+h*.28f,58f,p.col(accent,30))
        if(points.isNotEmpty()) {
            val pad=18f
            fun sx(v:Float)=x+pad+(w-2*pad)*v
            fun sy(v:Float)=y+pad+(h-2*pad)*v
            val rounds=points.map {it.round}.distinct().sorted()
            val roundColor=rounds.mapIndexed {i,r->r to p.col(palette[i%palette.size])}.toMap()
            for(i in 1 until points.size) {
                val a=points[i-1];val b=points[i]
                if(a.round!=b.round || a.segment!=b.segment || b.breakBefore==true)continue
                if(kotlin.math.abs(b.offsetMs-a.offsetMs)>3500)continue
                val col=roundColor[b.round] ?: accent
                p.line(sx(a.x),sy(a.y),sx(b.x),sy(b.y),p.col(GooseArt.INK,150),8f)
                p.line(sx(a.x),sy(a.y),sx(b.x),sy(b.y),col,3.6f)
            }
            points.filterIndexed {i,q->i==0 || points[i-1].round!=q.round}.forEach {q->
                p.circle(sx(q.x),sy(q.y),7f,p.col(GooseArt.INK),0f)
                p.circle(sx(q.x),sy(q.y),4.5f,roundColor[q.round] ?: accent)
            }
            marks.filter {it.point!=null}.forEach {m->
                val q=m.point!!
                p.circle(sx(q.x),sy(q.y),8.5f,p.col(GooseArt.INK,200))
                p.circle(sx(q.x),sy(q.y),5f,if(m.moment.skill)accent2 else p.col(GooseArt.CREAM))
            }
        } else {
            p.text("本局没有可绘制的路线定位",x+40f,y+h*.54f,30f,p.col(GooseArt.MUTED),false,w-80f)
        }
        p.canvas.restore()
        p.text("路线仅为本人视角定位记录",x+w-24f,y+h-22f,22f,p.col(GooseArt.MUTED,200),false,330f,Paint.Align.RIGHT)
    }
}
