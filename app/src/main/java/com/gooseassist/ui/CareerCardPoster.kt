package com.gooseassist.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import java.time.LocalDate
import kotlin.math.*

/** 个人战绩 / 年度报告的分享卡：与战绩中心页面共用 CareerStats、色板和图表结构。 */
internal class CareerCardPoster(private val stats:CareerStats,private val type:CardType,private val longForm:Boolean):SharePoster {
    override val name get()=type.label

    override fun render(context:Context):Bitmap {
        val year=type==CardType.YEAR
        val height=when {
            longForm -> 3340
            year -> 1820
            else -> 1700
        }
        val p=PosterPaint(context,1080,height)
        val accent=GooseArt.accent(stats.favoriteRole?.roleId).toInt()
        val cream=p.col(GooseArt.CREAM);val gold=p.col(GooseArt.GOLD);val muted=p.col(GooseArt.MUTED);val paper=p.col(GooseArt.PAPER)
        p.pageBackground(accent,if(year)5 else 4)
        p.hero(stats.favoriteRole?.roleId,330f,-30f,760f,600f,255,Paint.Align.RIGHT)
        p.gradientRect(0f,0f,1080f,650f,intArrayOf(p.col(GooseArt.INK,252),p.col(GooseArt.INK,218),p.col(GooseArt.INK,0)),
            floatArrayOf(0f,.5f,1f),0f,0f,1080f,0f)
        p.gradientRect(0f,380f,1080f,310f,intArrayOf(p.col(GooseArt.INK,0),p.col(GooseArt.INK,255)),null,0f,380f,0f,690f)
        p.text("GOOSEASSIST   /   "+if(year)"ANNUAL REPORT" else "PERSONAL FILE",58f,96f,30f,p.col(accent),true,660f)
        p.pill(type.label,1022f,55f,gold,27f,true,true)
        p.text(if(year)"${stats.start.year} · 我的鹅鸭杀" else "我的鹅鸭杀档案",54f,232f,if(year)82f else 88f,cream,true,790f)
        p.text("${stats.start}  —  ${stats.end}   /   已结束对局",62f,296f,30f,p.col(GooseArt.CREAM,205),false,660f)
        p.pill("${stats.total} 局",60f,336f,p.col(GooseArt.GOLD),27f)
        p.pill("${stats.activeDays} 天",190f,336f,p.col(GooseArt.TEAL),27f)
        p.pill("胜率 ${stats.winRateText}",312f+("${stats.activeDays}".length-1)*15f,336f,p.col(GooseArt.ROSE),27f)
        if(stats.favoriteRole!=null)p.pill(stats.favoriteRole.name,490f+("${stats.activeDays}".length-1)*15f,336f,p.col(GooseArt.LAVENDER),27f)
        // 四格统计
        p.roundRect(58f,448f,964f,138f,34f,paper)
        val tiles=listOf("归档对局" to "${stats.total}","活跃天数" to "${stats.activeDays}","参加会议" to "${stats.meetings}","最长连玩" to "${stats.longestStreak} 天")
        tiles.forEachIndexed {i,(label,value)->
            val x=82f+i*238f
            p.text(label,x,496f,25f,p.col(0xFF6C6688),false,210f)
            p.text(value,x,568f,42f,p.col(GooseArt.INK),true,214f)
            if(i<3)p.rect(x+208f,480f,2f,82f,p.col(0xFFE3DCC8))
        }
        // 场上手帐印章
        p.roundRect(882f,334f,144f,104f,24f,p.col(GooseArt.GOLD,38),3f)
        p.text(if(year)"年度图鉴" else "个人图鉴",954f,392f,25f,p.col(GooseArt.GOLD),true,126f,Paint.Align.CENTER)
        if(!longForm) {
            if(year) drawShortYear(p,accent) else drawShortPersonal(p,accent)
        } else {
            if(year) drawLongYear(p,accent) else drawLongPersonal(p,accent)
        }
        p.footer("仅含本人视角记录  /  已隐藏昵称  /  ${if(year)"${stats.start.year} 年" else "${stats.start}—${stats.end}"}")
        p.close()
        return p.bitmap
    }

    private fun drawShortPersonal(p:PosterPaint,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val gold=p.col(GooseArt.GOLD);val muted=p.col(GooseArt.MUTED)
        drawHeatPanel(p,stats,58f,612f,964f,176f,accent,"出勤日历")
        drawFactionPanel(p,stats,58f,814f,464f,274f,accent)
        drawRadarPanel(p,stats,558f,814f,464f,274f,accent)
        drawRolePanel(p,stats,58f,1114f,964f,240f,3,accent)
        drawMapPanel(p,stats,58f,1380f,964f,168f,3,accent)
    }

    private fun drawShortYear(p:PosterPaint,accent:Int) {
        drawHeatPanel(p,stats,58f,612f,964f,176f,accent,"年度日历")
        drawColumnsPanel(p,stats.months,58f,814f,464f,282f,accent,"十二个月",listOf("1","2","3","4","5","6","7","8","9","10","11","12"))
        drawPolarPanel(p,stats.hours,558f,814f,464f,282f,accent,"开局时钟")
        drawRolePanel(p,stats,58f,1122f,964f,252f,4,accent)
        drawBalancePanel(p,stats,58f,1400f,964f,220f,accent)
    }

    private fun drawLongPersonal(p:PosterPaint,accent:Int) {
        drawHeatPanel(p,stats,58f,612f,964f,214f,accent,"出勤日历")
        drawFactionPanel(p,stats,58f,856f,464f,310f,accent)
        drawRadarPanel(p,stats,558f,856f,464f,310f,accent)
        drawRolePanel(p,stats,58f,1192f,964f,452f,8,accent)
        drawMapPanel(p,stats,58f,1670f,964f,328f,7,accent)
        drawBalancePanel(p,stats,58f,2024f,964f,238f,accent)
        drawRecentPanel(p,stats,58f,2288f,964f,500f,accent)
        drawClosingBand(p,stats,58f,2814f,964f,252f,accent)
    }

    private fun drawLongYear(p:PosterPaint,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        drawHeatPanel(p,stats,58f,612f,964f,214f,accent,"年度日历")
        drawColumnsPanel(p,stats.months,58f,856f,464f,326f,accent,"十二个月",listOf("1","2","3","4","5","6","7","8","9","10","11","12"))
        drawPolarPanel(p,stats.hours,558f,856f,464f,326f,accent,"开局时钟")
        drawRolePanel(p,stats,58f,1208f,964f,430f,8,accent)
        drawMapPanel(p,stats,58f,1664f,964f,320f,7,accent)
        drawBalancePanel(p,stats,58f,2010f,964f,236f,accent)
        // 年度之最两列
        p.roundRect(58f,2272f,964f,252f,32f,p.col(GooseArt.NAVY,230),2f)
        p.text("年度之最",86f,2322f,35f,cream,true,300f)
        val bestDay=stats.bestDay?.let {"${it.monthValue}月${it.dayOfMonth}日"} ?: "—"
        val bestMonth=stats.months.indices.maxByOrNull {stats.months[it]}?.takeIf {stats.months[it]>0}?.let {"${it+1}月 · ${stats.months[it]}局"} ?: "—"
        val bestHour=stats.favoriteHour?.let {"%02d:00".format(it)} ?: "—"
        val topWinner=stats.winners.firstOrNull()?.let {"${it.name} · ${it.count}次"} ?: "—"
        val entries=listOf("最活跃的一天" to "$bestDay · ${stats.bestDayCount}局","最活跃的月份" to bestMonth,
            "最常开局时段" to bestHour,"最常读到的胜方" to topWinner,
            "最长连续出勤" to "${stats.longestStreak} 天","点亮地图" to "${stats.uniqueMaps} / 7 张")
        entries.forEachIndexed {i,(label,value)->
            val col=i%2;val row=i/2
            val x=86f+col*458f;val yy=2374f+row*44f
            p.circle(x+8f,yy-8f,6f,p.col(listOf(GooseArt.GOLD,GooseArt.TEAL,GooseArt.LAVENDER,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT)[i%6]))
            p.text(label,x+24f,yy,25f,muted,false,180f)
            p.text(value,x+430f,yy,25f,cream,true,230f,Paint.Align.RIGHT)
        }
        drawRecentPanel(p,stats,58f,2548f,964f,330f,accent)
        drawClosingBand(p,stats,58f,2902f,964f,200f,accent)
    }

    // ---- 基础图形面板 ----
    private fun drawHeatPanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,accent:Int,title:String) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text(title,x+26f,y+46f,31f,cream,true,260f)
        p.text("最长连玩 ${stats.longestStreak} 天  ·  单日最多 ${stats.bestDayCount} 局",x+w-26f,y+45f,24f,p.col(GooseArt.GOLD),true,450f,Paint.Align.RIGHT)
        val days=stats.days
        if(days.isEmpty())return
        val leading=days.first().first.dayOfWeek.value-1
        val cols=(leading+days.size+6)/7
        val left=x+38f;val top=y+74f;val availW=w-76f;val availH=h-108f
        val gap=3.5f
        val cell=minOf(22f,(availW-gap*(cols-1))/cols,(availH-gap*6)/7f)
        val gridW=cols*cell+(cols-1)*gap
        val startX=left+((availW-gridW)/2f).coerceAtLeast(0f)
        val max=days.maxOf {it.second}.coerceAtLeast(1)
        for(i in 0 until cols)for(j in 0..6) {
            val idx=i*7+j-leading
            val count=days.getOrNull(idx)?.second ?: continue
            val col=when {
                count==0 -> p.col(GooseArt.MUTED,40)
                else -> p.col(GooseArt.TEAL,(70+185*count/max).coerceAtMost(255))
            }
            p.roundRect(startX+i*(cell+gap),top+j*(cell+gap),cell,cell,3.4f,col)
        }
        // 月份刻度
        val months=days.map {it.first.monthValue}.distinct()
        if(months.size>1) {
            var last="";var lastTickX=-999f
            days.forEachIndexed {idx,(day,_)->
                if("${day.monthValue}"!=last) {
                    last="${day.monthValue}"
                    val col=(leading+idx)/7
                    val tx=startX+col*(cell+gap)
                    if(col<cols && tx-lastTickX>56f) {
                        p.text("${day.monthValue}月",tx,top+7*(cell+gap)+20f,17f,p.col(GooseArt.MUTED,210),false,52f)
                        lastTickX=tx
                    }
                }
            }
        }
    }

    private fun drawFactionPanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text("阵营罗盘",x+24f,y+46f,31f,cream,true,300f)
        p.text("身份出场",x+w-24f,y+44f,23f,muted,false,200f,Paint.Align.RIGHT)
        val slices=listOf(GooseArt.TEAL to (stats.factions["goose"] ?: 0),GooseArt.DUCK_RED to (stats.factions["duck"] ?: 0),
            GooseArt.GOLD to (stats.factions["neutral"] ?: 0))
        val cx=x+w/2f;val cy=y+126f;val r=min(w,h)*.25f
        donut(p,cx,cy,r,slices,stats.knownRoleGames.toString(),"已识别角色",p.col(GooseArt.CREAM),p.col(GooseArt.MUTED))
        val labels=listOf("goose" to "鹅阵营", "duck" to "鸭阵营", "neutral" to "中立")
        labels.forEachIndexed {i,(key,label)->
            val lx=x+38f+i*((w-76f)/3f)
            p.circle(lx+8f,y+h-48f,7f,p.col(GooseArt.factionColor(key)))
            p.text("$label ${stats.factions[key] ?: 0}",lx+22f,y+h-39f,23f,cream,false,130f)
        }
        p.text("${stats.knownRoleGames} / ${stats.total} 局读到职业",x+w/2f,y+h-12f,20f,muted,false,w-40f,Paint.Align.CENTER)
    }

    private fun drawRadarPanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text("玩家六维",x+24f,y+46f,31f,cream,true,300f)
        val axes=listOf("出勤" to (stats.activeDays/max(1,stats.days.size.coerceAtMost(30)).toFloat()).coerceIn(.08f,1f),
            "稳定" to (stats.longestStreak/12f).coerceIn(.08f,1f),
            "角色" to (stats.roles.size/8f).coerceIn(.08f,1f),
            "探索" to (stats.uniqueMaps/7f).coerceIn(.08f,1f),
            "胜率" to (stats.winRate ?: .3f).coerceIn(.08f,1f),
            "会议" to (stats.meetings.toFloat()/(stats.total*2f).coerceAtLeast(1f)).coerceIn(.08f,1f))
        radar(p,x+w/2f,y+h*.55f,min(w,h)*.31f,axes,accent,cream,muted)
    }

    private fun drawColumnsPanel(p:PosterPaint,values:List<Int>,x:Float,y:Float,w:Float,hh:Float,accent:Int,title:String,labels:List<String>) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,hh,30f,p.col(GooseArt.NAVY,225),2f)
        p.text(title,x+24f,y+46f,31f,cream,true,260f)
        if(values.isEmpty())return
        val max=values.maxOrNull()?.coerceAtLeast(1) ?: 1
        val left=x+34f;val right=x+w-34f;val top=y+82f;val bottom=y+hh-62f
        val slot=(right-left)/values.size
        val bar=minOf(slot*.52f,32f)
        for(k in 1..3) {
            val yy=bottom-(bottom-top)*k/4f
            p.line(left,yy,right,yy,p.col(GooseArt.MUTED,38),1.5f)
        }
        values.forEachIndexed {i,n->
            val cx=left+slot*(i+.5f)
            val bh=(bottom-top)*n/max
            val col=if(n==max && n>0)p.col(GooseArt.GOLD) else p.col(accent,230)
            if(n==0)p.roundRect(cx-bar/2,bottom-4f,bar,4f,3f,p.col(GooseArt.MUTED,70))
            else p.roundRect(cx-bar/2,bottom-bh,bar,bh,bar*.32f,col)
            if(labels.getOrNull(i)!=null && values.size<=12)p.text(labels[i],cx,bottom+27f,21f,muted,false,slot,Paint.Align.CENTER)
            if(n>0 && values.size<=12)p.text("$n",cx,bottom-bh-9f,21f,p.col(GooseArt.CREAM),true,slot,Paint.Align.CENTER)
        }
    }

    private fun drawPolarPanel(p:PosterPaint,hours:List<Int>,x:Float,y:Float,w:Float,h:Float,accent:Int,title:String) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text(title,x+24f,y+46f,31f,cream,true,260f)
        val vals=if(hours.size==24)hours else hours+List(24-hours.size){0}
        val max=vals.maxOrNull()?.coerceAtLeast(1) ?: 1
        val cx=x+w/2f;val cy=y+h*.57f;val outer=min(w,h)*.29f;val inner=outer*.45f
        for(i in 1..3)p.circle(cx,cy,inner+(outer-inner)*i/3f,p.col(GooseArt.MUTED,50),2f)
        for(i in 0 until 24) {
            val a=Math.toRadians(i*15.0-90.0)
            val v=vals[i];val len=if(v==0)inner+4f else inner+(outer-inner)*v/max
            p.line(cx+cos(a).toFloat()*inner,cy+sin(a).toFloat()*inner,cx+cos(a).toFloat()*len,cy+sin(a).toFloat()*len,
                if(v==max && v>0)p.col(GooseArt.GOLD) else p.col(accent,(if(v==0)70 else 225)),if(v==0)2.2f else 7f)
            if(i%6==0)p.text("%02d".format(i),cx+cos(a).toFloat()*(outer+23f),cy+sin(a).toFloat()*(outer+23f)+8f,20f,muted,false,52f,Paint.Align.CENTER)
        }
        p.text("%02d:00".format(vals.indices.maxByOrNull {vals[it]} ?: 0),cx,cy+10f,29f,cream,true,120f,Paint.Align.CENTER)
    }

    private fun drawRolePanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,maxRows:Int,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text(if(stats.start.year==stats.end.year && stats.days.size>300)"角色图鉴" else "本命角色图鉴",x+24f,y+46f,31f,cream,true,340f)
        p.text("识别 ${stats.knownRoleGames}/${stats.total} 局",x+w-24f,y+44f,23f,muted,false,250f,Paint.Align.RIGHT)
        val rows=stats.roles.take(maxRows)
        if(rows.isEmpty()) {
            p.text("还没有读到明确的职业",x+28f,y+104f,27f,muted,false,w-56f)
            return
        }
        val max=rows.first().count.coerceAtLeast(1)
        val rowH=(h-86f)/maxRows.coerceAtLeast(1)
        val avatarR=minOf(23f,rowH*.36f)
        val titleSize=minOf(27f,rowH*.62f)
        val barH=minOf(13f,rowH*.32f)
        rows.forEachIndexed {i,role->
            val ry=y+80f+i*rowH
            p.portrait(role.roleId,x+62f,ry+rowH*.42f,avatarR,p.col(GooseArt.accent(role.roleId),170))
            p.text(role.name,x+102f,ry+rowH*.55f,titleSize,cream,true,206f)
            val bx=x+320f;val bw=w-450f
            p.roundRect(bx,ry+rowH*.38f,bw,barH,barH*.5f,p.col(GooseArt.MUTED,45))
            p.roundRect(bx,ry+rowH*.38f,bw*role.count/max,barH,barH*.5f,p.col(GooseArt.accent(role.roleId)))
            p.text("${role.count} 局",x+w-26f,ry+rowH*.55f,titleSize,cream,true,92f,Paint.Align.RIGHT)
        }
    }

    private fun drawMapPanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,maxRows:Int,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text("地图足迹",x+24f,y+46f,31f,cream,true,300f)
        p.text("${stats.uniqueMaps} / 7 张地图",x+w-24f,y+44f,23f,muted,false,230f,Paint.Align.RIGHT)
        val rows=stats.maps.take(maxRows)
        if(rows.isEmpty()) {p.text("尚未识别到地图",x+28f,y+100f,27f,muted,false,w-56f);return}
        val max=rows.first().count.coerceAtLeast(1)
        val rowH=(h-82f)/maxRows.coerceAtLeast(1)
        val textSize=minOf(26f,rowH*.58f)
        val barH=minOf(13f,rowH*.34f)
        val colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.VIOLET,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT,GooseArt.AMBER)
        rows.forEachIndexed {i,m->
            val ry=y+76f+i*rowH
            p.circle(x+42f,ry+rowH*.42f,minOf(9f,rowH*.28f),p.col(colors[i%colors.size]))
            p.text(m.name,x+64f,ry+rowH*.55f,textSize,cream,true,270f)
            val bx=x+360f;val bw=w-474f
            p.roundRect(bx,ry+rowH*.38f,bw,barH,barH*.5f,p.col(GooseArt.MUTED,45))
            p.roundRect(bx,ry+rowH*.38f,bw*m.count/max,barH,barH*.5f,p.col(colors[i%colors.size]))
            p.text("${m.count} 局",x+w-26f,ry+rowH*.55f,textSize,cream,true,92f,Paint.Align.RIGHT)
        }
    }

    private fun drawBalancePanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text("胜负手账",x+24f,y+46f,31f,cream,true,300f)
        p.text("只看已读到的公开结算",x+w-24f,y+44f,23f,muted,false,310f,Paint.Align.RIGHT)
        donut(p,x+126f,y+h*.62f,min(74f,h*.34f),
            listOf(GooseArt.TEAL to stats.wins,GooseArt.ROSE to stats.losses,0xFF5A4D7E to stats.unknownResults),
            stats.winRateText,"胜率",cream,muted)
        val lines=listOf("胜局" to stats.wins,"负局" to stats.losses,"未记录" to stats.unknownResults,
            "档案对局" to stats.total)
        val cx=x+w*.37f
        lines.forEachIndexed {i,(label,value)->
            val yy=y+82f+i*((h-98f)/4f)
            p.text(label,cx,yy,25f,muted,false,160f)
            p.text("$value 局",x+w-26f,yy,26f,cream,true,150f,Paint.Align.RIGHT)
        }
    }

    private fun drawRecentPanel(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,225),2f)
        p.text("最近对局长卷",x+24f,y+46f,31f,cream,true,320f)
        p.text("${stats.total} 局归档",x+w-24f,y+44f,23f,muted,false,220f,Paint.Align.RIGHT)
        val list=stats.games.sortedByDescending {it.date}.take(10)
        if(list.isEmpty()){p.text("还没有归档对局",x+28f,y+100f,27f,muted,false,w-56f);return}
        val rowH=(h-78f)/list.size.coerceAtLeast(1)
        list.forEachIndexed {i,g->
            val yy=y+80f+i*rowH
            p.text("%02d/%02d  %02d:%02d".format(g.date.monthValue,g.date.dayOfMonth,g.date.hour,g.date.minute),
                x+26f,yy+rowH*.55f,23f,muted,false,190f,mono=true)
            p.portrait(g.roleId,x+248f,yy+rowH*.42f,rowH*.27f,null)
            p.text(g.role ?: "角色未识别",x+286f,yy+rowH*.56f,25f,cream,true,150f)
            p.text(g.map ?: "地图未识别",x+452f,yy+rowH*.56f,23f,muted,false,220f)
            val won=outcomeOf(g,emptyMap())
            val res=g.winner?.let {"$it 胜"} ?: "未记录"
            p.text(res,x+w-24f,yy+rowH*.58f,22f,if(g.winner!=null)p.col(GooseArt.GOLD) else p.col(GooseArt.MUTED),true,160f,Paint.Align.RIGHT)
            if(i<list.lastIndex)p.line(x+26f,yy+rowH-4f,x+w-26f,yy+rowH-4f,p.col(GooseArt.MUTED,36),1.4f)
        }
    }

    private fun drawClosingBand(p:PosterPaint,stats:CareerStats,x:Float,y:Float,w:Float,h:Float,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED)
        p.roundRect(x,y,w,h,32f,p.col(accent,36),2f)
        p.hero(stats.favoriteRole?.roleId,x+w-320f,y+2f,300f,h-4f,220,Paint.Align.RIGHT)
        p.text("下一局，继续把故事写进图鉴。",x+32f,y+h*.42f,36f,cream,true,w-330f)
        val quote=when(stats.favoriteFaction) {
            "goose" -> "鹅阵营 · 把线索拼成真相"
            "duck" -> "鸭阵营 · 每一步都藏在夜色里"
            "neutral" -> "中立 · 只按自己的规则赢"
            else -> "每一声鹅叫，都有迹可循"
        }
        p.text(quote,x+32f,y+h*.68f,26f,p.col(GooseArt.GOLD),false,w-330f)
        p.text("GOOSEASSIST  ·  鹅鸭杀档案",x+32f,y+h-24f,21f,muted,true,420f,mono=true)
    }

    // ---- 图形原语 ----
    private fun donut(p:PosterPaint,cx:Float,cy:Float,r:Float,slices:List<Pair<Long,Int>>,centerTop:String,centerBottom:String,cream:Int,muted:Int) {
        val total=slices.sumOf {it.second}
        val stroke=r*.23f
        val rect=android.graphics.RectF(cx-r,cy-r,cx+r,cy+r)
        var start=-90f
        if(total==0)p.arc(cx-r,cy-r,cx+r,cy+r,-90f,359f,p.col(GooseArt.MUTED,80),stroke)
        slices.filter {it.second>0}.forEach {(col,n)->
            val sweep=n.toFloat()/total*360f
            p.arc(cx-r,cy-r,cx+r,cy+r,start+1.2f,(sweep-2.4f).coerceAtLeast(1f),p.col(col),stroke)
            start+=sweep
        }
        p.text(centerTop,cx,cy+7f,37f,cream,true,2*r*.9f,Paint.Align.CENTER)
        p.text(centerBottom,cx,cy+34f,20f,muted,false,2*r*.9f,Paint.Align.CENTER)
    }

    private fun radar(p:PosterPaint,cx:Float,cy:Float,r:Float,axes:List<Pair<String,Float>>,accent:Int,cream:Int,muted:Int) {
        if(axes.size<3)return
        val n=axes.size
        fun pt(i:Int,radius:Float):Pair<Float,Float> {
            val a=Math.toRadians(-90.0+i*360.0/n)
            return (cx+cos(a).toFloat()*radius) to (cy+sin(a).toFloat()*radius)
        }
        for(level in 1..4) {
            val path=android.graphics.Path()
            for(i in 0 until n) {val (x,y)=pt(i,r*level/4f);if(i==0)path.moveTo(x,y) else path.lineTo(x,y)}
            path.close();p.canvas.drawPath(path,Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.STROKE;strokeWidth=2f;color=p.col(GooseArt.MUTED,58)})
        }
        for(i in 0 until n) {
            val (x,y)=pt(i,r)
            p.line(cx,cy,x,y,p.col(GooseArt.MUTED,58),1.6f)
            val (lx,ly)=pt(i,r+26f)
            p.text(axes[i].first,lx,ly+8f,22f,muted,false,90f,Paint.Align.CENTER)
        }
        val data=android.graphics.Path()
        for(i in 0 until n) {val (x,y)=pt(i,r*axes[i].second.coerceIn(.08f,1f));if(i==0)data.moveTo(x,y) else data.lineTo(x,y)}
        data.close()
        p.canvas.drawPath(data,Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.FILL;color=p.col(accent,90)})
        p.canvas.drawPath(data,Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.STROKE;strokeWidth=4.2f;color=p.col(accent)})
        for(i in 0 until n) {
            val (x,y)=pt(i,r*axes[i].second.coerceIn(.08f,1f))
            p.circle(x,y,6f,p.col(GooseArt.GOLD));p.circle(x,y,2.6f,cream)
        }
    }
}
