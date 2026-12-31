package com.gooseassist.ui

import android.content.Context
import com.gooseassist.assist.*
import com.gooseassist.data.db.GameEntity
import com.gooseassist.roleintel.IntelKind
import java.time.LocalDateTime

internal enum class CardType(val label:String) {
    ROLE("角色高光"), MATCH("单局分析"), STATS("个人分析"), YEAR("年度报告"), MULTI("多局复盘")
}

internal data class Session(val game:GameEntity,val date:LocalDateTime,val role:String?,val meetings:Int,val skills:Boolean)

internal data class ShareRequest(
    val type:CardType,
    val session:Session?=null,
    val year:Int?=null,
    val longForm:Boolean=true,
    val period:Int=0,
    val roleId:String?=null,
    val multiLimit:Int=0,
    val dates:Pair<java.time.LocalDate,java.time.LocalDate>?=null,
)

/** 精简卡的纯数据模型，保持与旧测试的字段语义一致。 */
internal fun summaryPoster(year:Int?,archive:List<Session>):StoryPoster? {
    val games=archive.filter { it.game.endedAt!=null && (year==null || it.date.year==year) }
    if(games.isEmpty())return null
    val days=games.map { it.date.toLocalDate() }.distinct()
    val months=List(12) { m-> games.count { it.date.monthValue==m+1 } }
    val roles=games.mapNotNull { it.role }.groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String,Int>> { it.value }.thenBy { it.key })
    val annual=year!=null
    val rows=if(annual) months.withIndex().filter { it.value>0 }.sortedByDescending { it.value }
        .take(3).map { "${it.index+1} 月" to "${it.value} 局" }
    else roles.take(4).map { it.key to "${it.value} 局" }.ifEmpty {
        games.groupingBy { it.date.toLocalDate() }.eachCount().entries.sortedByDescending { it.value }
            .take(4).map { it.key.toString() to "${it.value} 局" }
    }
    return StoryPoster(if(annual) CardType.YEAR else CardType.STATS,
        if(annual) "${year} · 我的鹅鸭杀" else "我的对局手记",
        "${days.minOrNull()}   —   ${days.maxOrNull()}",
        listOf("归档对局" to "${games.size} 局","活跃天数" to "${days.size} 天","参加会议" to "${games.sumOf { it.meetings }} 次"),
        if(annual) "最活跃的月份" else if(roles.isNotEmpty()) "常玩角色" else "活跃日期",rows,
        if(annual) "有 ${months.count { it>0 }} 个月留下了对局记录" else "已记录角色 ${roles.sumOf { it.value }} 局  ·  共 ${roles.size} 种角色",
        if(annual) months else emptyList())
}

// Never export a free-text result, a nickname, an annotation or the original event note.
internal fun highlight(row:PreparedRecord):String? {
    if(row.category=="kill")return row.players.singleOrNull()?.let { "击倒 ${it} 号" }
    val i=row.intel ?: return null
    val target=i.target?.takeIf { it in 1..15 }?.let { " ${it} 号" }.orEmpty()
    return when {
        i.engineer?.range!=null -> "记录破坏范围"
        i.localScan!=null -> "探测到 ${i.localScan.points.size} 个标记"
        i.kind==IntelKind.BODY_CHECK -> "验尸$target"
        i.kind==IntelKind.CHECK -> "查验$target"+(i.result.takeIf { it=="红刀" || it=="白刀" }?.let { " · $it" } ?: "")
        i.roleId=="medium" && i.dead!=null -> "通灵 · ${i.dead} 人死亡"
        i.roleId=="medium" && i.metric?.key=="ghost_count" -> "通灵 · ${i.metric.value} 个幽灵"
        i.roleId=="tracker" && i.effect?.key=="mark" -> "跟踪$target"
        i.roleId=="detective" && i.effect?.key=="investigate" -> "查验$target"
        else -> null
    }
}

/** 单局分享卡：短卡走新的图鉴卡；长图仍保留路线/时间轴/相遇关系的完整图谱。 */
internal fun posterForDigest(digest:MatchDigest,type:CardType,longForm:Boolean):SharePoster? {
    val role=type==CardType.ROLE
    if(digest.timeline.isEmpty() && digest.winner==null && digest.points.isEmpty() && digest.marks.isEmpty()) return null
    if(role && digest.roleId==null && digest.skills.isEmpty() && digest.skillMarks.isEmpty()) return null
    if(!longForm) return GameCardPoster(digest,type)
    if(type==CardType.ROLE || type==CardType.MATCH) {
        val card=StoryPoster(type,digest.title,digest.subtitle,digest.stats,
            if(role)"技能瞬间" else "关键时间线",
            digest.timeline.take(if(digest.winner==null) 5 else 4).map {(e,text)->"第${e.roundIndex}轮  ${com.gooseassist.util.TimeFmt.mmss(e.offsetMs)}" to text}+
                listOfNotNull(digest.winner?.let {"赛后结算" to "${it}获胜"}),
            if(digest.timeline.size>4 && digest.winner!=null)"前 4 条记录与公开结算" else if(digest.timeline.size>5)"精选前 5 条  ·  共 ${digest.timeline.size} 条记录" else "本局视角  ·  时间从每轮开始计算")
        if(digest.map==null || digest.points.isEmpty())return GameCardPoster(digest,type)
        return MatchAtlas(card,digest.roleId,digest.map,digest.points,digest.marks)
    }
    return GameCardPoster(digest,type)
}

internal suspend fun matchPoster(context:Context,session:Session,type:CardType,longForm:Boolean):SharePoster? {
    val digest=buildMatchDigest(context,session,withRoster=type==CardType.MATCH||type==CardType.ROLE)
    return posterForDigest(digest,type,longForm)
}

/** 战绩中心四个页面的分享入口：页面里的数据与分享卡使用同一份结论。 */
internal suspend fun createSharePoster(
    context:Context,
    request:ShareRequest,
    archive:List<Session>,
    reports:List<ReportGame>,
):SharePoster? {
    val roles=ServiceLocator.rolesRepository.all()
    val factionByName=roles.associate {it.name to it.faction}
    return when(request.type) {
        CardType.ROLE -> {
            if(request.roleId!=null)return null
            val session=request.session ?: archive.firstOrNull() ?: return null
            matchPoster(context,session,request.type,request.longForm)
        }
        CardType.MATCH -> {
            val session=request.session ?: archive.firstOrNull() ?: return null
            matchPoster(context,session,request.type,request.longForm)
        }
        CardType.MULTI -> null
        CardType.STATS -> {
            val today=java.time.LocalDate.now()
            val (start,end)=request.dates ?: personalRange(request.period,today,archive)
            val stats=buildCareerStats(reports,start,end,factionByName,skills=archive.count {it.skills && it.date.toLocalDate() in start..end})
            if(stats.total==0)null else CareerCardPoster(stats,request.type,request.longForm)
        }
        CardType.YEAR -> {
            val year=request.year ?: archive.maxOfOrNull {it.date.year} ?: return null
            val stats=buildCareerStats(reports.filter {it.date.year==year},
                java.time.LocalDate.of(year,1,1),java.time.LocalDate.of(year,12,31),factionByName)
            if(stats.total==0)null else CareerCardPoster(stats,request.type,request.longForm)
        }
    }
}
