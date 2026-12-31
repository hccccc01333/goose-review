package com.gooseassist.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import com.gooseassist.util.TimeFmt
import kotlin.math.max

internal data class SummaryBar(val label:String,val value:String,val fraction:Float)
internal data class SummaryBarSection(val title:String,val caption:String,val rows:List<SummaryBar>)
internal data class SummaryCardData(
    val kind:String,
    val eyebrow:String,
    val title:String,
    val subtitle:String,
    val heroRoleId:String?,
    val accent:Long,
    val pills:List<Pair<String,Long>>,
    val stats:List<Pair<String,String>>,
    val sections:List<SummaryBarSection>,
    val notesTitle:String,
    val notes:List<String>,
    val footer:String,
)

/** 多局汇总（角色高光 / 多局复盘）分享卡：与战绩中心页面共用 RoleSummary / MultiSummary 与色板。 */
internal class SummaryCardPoster(
    private val data:SummaryCardData,
    private val longForm:Boolean,
    override val name:String,
):SharePoster {
    override fun render(context:Context):Bitmap {
        val shownNotes=data.notes.let {if(longForm)it.take(14) else it.take(5)}
        val sections=data.sections.let {if(longForm)it else it.take(1)}
        val coverH=560f
        val statsY=coverH-112f
        val firstPanelY=statsY+164f
        val panelH=if(longForm)360f else 330f
        val sectionsCount=if(sections.isEmpty())1 else sections.size
        var cursor=firstPanelY+sectionsCount*panelH+(sectionsCount-1)*18f+22f
        val notesH=max(if(longForm)340f else 300f,140f+shownNotes.size*58f)
        val height=(cursor+notesH+140f).toInt()
        val p=PosterPaint(context,1080,height)
        val accent=data.accent.toInt()
        val cream=p.col(GooseArt.CREAM);val gold=p.col(GooseArt.GOLD)
        p.pageBackground(accent,if(data.kind=="多局复盘")7 else 2)
        p.hero(data.heroRoleId ?: "detective",330f,-30f,760f,600f,255,Paint.Align.RIGHT)
        p.gradientRect(0f,0f,1080f,650f,intArrayOf(p.col(GooseArt.INK,252),p.col(GooseArt.INK,218),p.col(GooseArt.INK,0)),
            floatArrayOf(0f,.5f,1f),0f,0f,1080f,0f)
        p.gradientRect(0f,380f,1080f,310f,intArrayOf(p.col(GooseArt.INK,0),p.col(GooseArt.INK,255)),null,0f,380f,0f,690f)
        p.text(data.eyebrow,58f,96f,30f,p.col(accent),true,680f)
        p.pill(data.kind,1022f,55f,gold,27f,true,true)
        p.text(data.title,54f,232f,if(data.title.length>10)68f else 82f,cream,true,930f)
        p.text(data.subtitle,62f,296f,30f,p.col(GooseArt.CREAM,210),false,680f)
        var px=60f
        data.pills.take(4).forEach {(label,color)->
            val w=p.measure(label,27f,true)+52f
            if(px+w<1020f) {
                p.pill(label,px,336f,p.col(color),27f)
                px+=w+12f
            }
        }
        // 统计纸带
        p.roundRect(58f,statsY,964f,138f,34f,p.col(GooseArt.PAPER))
        data.stats.take(4).forEachIndexed {i,(label,value)->
            val x=82f+i*238f
            p.text(label,x,statsY+48f,25f,p.col(0xFF6C6688),false,210f)
            p.text(value,x,statsY+120f,38f,p.col(GooseArt.INK),true,214f)
            if(i<3)p.rect(x+208f,statsY+32f,2f,82f,p.col(0xFFE3DCC8))
        }
        // 分栏条形图
        sections.forEachIndexed {idx,section->
            val y=firstPanelY+idx*(panelH+18f)
            drawBarsPanel(p,section,58f,y,964f,panelH,accent)
        }
        // 记录
        p.roundRect(58f,cursor,964f,notesH,30f,p.col(GooseArt.NAVY,232),2f)
        p.text(data.notesTitle,86f,cursor+48f,31f,cream,true,620f)
        p.text("${shownNotes.size} 条",1022f,cursor+46f,24f,p.col(GooseArt.MUTED),true,180f,Paint.Align.RIGHT)
        if(shownNotes.isEmpty()) {
            p.text("所选范围暂无可用记录",86f,cursor+120f,27f,p.col(GooseArt.MUTED),false,860f)
        } else {
            shownNotes.forEachIndexed {i,note->
                val yy=cursor+94f+i*58f
                p.circle(98f,yy-8f,5f,p.col(listOf(GooseArt.GOLD,GooseArt.TEAL,GooseArt.ROSE,GooseArt.LAVENDER)[i%4]))
                p.paragraph(note,118f,yy,860f,25f,p.col(GooseArt.CREAM,232),false,2)
            }
        }
        p.footer(data.footer)
        p.close()
        return p.bitmap
    }

    private fun drawBarsPanel(p:PosterPaint,section:SummaryBarSection,x:Float,y:Float,w:Float,h:Float,accent:Int) {
        val cream=p.col(GooseArt.CREAM);val muted=p.col(GooseArt.MUTED);val gold=p.col(GooseArt.GOLD)
        p.roundRect(x,y,w,h,30f,p.col(GooseArt.NAVY,232),2f)
        p.text(section.title,x+26f,y+48f,31f,cream,true,500f)
        if(section.caption.isNotBlank())p.text(section.caption,x+w-26f,y+46f,22f,muted,false,360f,Paint.Align.RIGHT)
        val rows=section.rows.take(5)
        if(rows.isEmpty()) {
            p.text("暂无数据",x+28f,y+120f,27f,muted,false,w-56f)
            return
        }
        val top=y+88f
        val rowH=(h-108f)/rows.size
        val colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.VIOLET,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT)
        rows.forEachIndexed {i,row->
            val yy=top+i*rowH
            p.circle(x+38f,yy+rowH*.35f,6f,p.col(colors[i%colors.size]))
            p.text(row.label,x+54f,yy+rowH*.48f,minOf(27f,rowH*.58f),cream,true,260f)
            val bx=x+330f;val bw=w-470f
            val barH=minOf(13f,rowH*.34f)
            p.roundRect(bx,yy+rowH*.3f,bw,barH,barH*.5f,p.col(GooseArt.MUTED,45))
            p.roundRect(bx,yy+rowH*.3f,bw*row.fraction.coerceIn(0f,1f),barH,barH*.5f,p.col(colors[i%colors.size]))
            p.text(row.value,x+w-24f,yy+rowH*.48f,minOf(25f,rowH*.54f),cream,true,128f,Paint.Align.RIGHT)
        }
    }
}

internal fun roleSummaryPosterData(summary:RoleSummary):SummaryCardData {
    val mapMax=max(1,summary.maps.maxOfOrNull {it.count} ?: 1)
    val roleMaps=summary.maps.take(5).map {SummaryBar(it.name,"${it.count} 局",it.count.toFloat()/mapMax)}
    val denom=summary.games.coerceAtLeast(1)
    val results=listOf(
        SummaryBar("胜局","${summary.wins} 局",summary.wins.toFloat()/denom),
        SummaryBar("负局","${summary.losses} 局",summary.losses.toFloat()/denom),
        SummaryBar("未记录","${summary.unknownResults} 局",summary.unknownResults.toFloat()/denom),
    )
    val notes=summary.highlights.take(14).map {line->
        listOfNotNull("${line.date} ${line.gameTime}",line.mapName,"R${line.round} ${TimeFmt.mmss(line.offsetMs)}",line.text,line.place).joinToString(" · ")
    }
    return SummaryCardData(
        kind="角色高光",
        eyebrow="ROLE HIGHLIGHT · 角色高光",
        title="${summary.roleName} · 多局高光",
        subtitle="把 ${summary.games} 局里这个角色的心跳收在一起",
        heroRoleId=summary.roleId,
        accent=GooseArt.accent(summary.roleId),
        pills=listOfNotNull("${summary.games} 局出场" to GooseArt.GOLD,
            summary.faction?.let {factionLabel(it) to GooseArt.TEAL },"结算胜率 ${summary.winRateText}" to GooseArt.ROSE),
        stats=listOf("出场对局" to "${summary.games}","结算胜率" to summary.winRateText,
            "总轮次" to "${summary.rounds} 轮","高光记录" to "${summary.skills+summary.kills} 条"),
        sections=listOf(
            SummaryBarSection("地图出场","按该角色的出场对局",roleMaps),
            SummaryBarSection("胜负手账","已读到的公开结算",results),
        ),
        notesTitle="多局高光记录",
        notes=notes,
        footer="角色高光 · 多局汇总  /  已隐藏昵称",
    )
}

internal fun multiSummaryPosterData(summary:MultiSummary):SummaryCardData {
    val mapMax=max(1,summary.maps.maxOfOrNull {it.count} ?: 1)
    val areaMax=max(1L,summary.areas.maxOfOrNull {it.ms} ?: 1L)
    val maps=summary.maps.take(5).map {SummaryBar(it.name,"${it.count} 局",it.count.toFloat()/mapMax)}
    val areas=summary.areas.take(5).map {SummaryBar(it.area,formatDwell(it.ms),it.ms.toFloat()/areaMax)}
    val notes=summary.highlights.take(14).map {line->
        listOfNotNull("${line.date} ${line.gameTime}",line.mapName,"R${line.round} ${TimeFmt.mmss(line.offsetMs)}",line.text,line.place).joinToString(" · ")
    }
    return SummaryCardData(
        kind="多局复盘",
        eyebrow="MULTI-MATCH REVIEW · 多局复盘",
        title="最近 ${summary.gameCount} 局的多局复盘",
        subtitle="地图、区域停留、逐轮相遇与高光线索叠在一起看",
        heroRoleId="detective",
        accent=GooseArt.TEAL,
        pills=listOf("${summary.gameCount} 局" to GooseArt.GOLD,"${summary.rounds} 轮" to GooseArt.TEAL,"${summary.meetings} 次会议" to GooseArt.LAVENDER),
        stats=listOf("纳入对局" to "${summary.gameCount}","相遇记录" to "${summary.encounters} 次",
            "技能/高光" to "${summary.skills} 条","采样停留" to formatDwell(summary.sampledMs)),
        sections=listOf(
            SummaryBarSection("地图出场","按所选多局",maps),
            SummaryBarSection("区域停留热区","连续采样累加",areas),
        ),
        notesTitle="多局高光记录",
        notes=notes,
        footer="多局复盘 · 多局叠加统计  /  不补采样缺口",
    )
}
