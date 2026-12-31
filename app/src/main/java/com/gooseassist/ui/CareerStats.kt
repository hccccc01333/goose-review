package com.gooseassist.ui

import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal data class RoleTally(val roleId:String?,val name:String,val faction:String?,val count:Int)
internal data class NameTally(val name:String,val count:Int)

/**
 * 个人战绩与年度报告共用的纯数据层。页面可视化与分享长图都读取这同一份结论，
 * 避免应用里与分享卡上出现两套数字。
 */
internal data class CareerStats(
    val games:List<ReportGame>,
    val start:LocalDate,
    val end:LocalDate,
    val total:Int,
    val activeDays:Int,
    val meetings:Int,
    val roles:List<RoleTally>,
    val factions:Map<String,Int>,
    val maps:List<NameTally>,
    val winners:List<NameTally>,
    val wins:Int,
    val losses:Int,
    val unknownResults:Int,
    val months:List<Int>,
    val hours:List<Int>,
    val weekdays:List<Int>,
    val days:List<Pair<LocalDate,Int>>,
    val longestStreak:Int,
    val bestDay:LocalDate?,
    val bestDayCount:Int,
    val favoriteHour:Int?,
    val favoriteRole:RoleTally?,
    val favoriteFaction:String?,
    val uniqueMaps:Int,
    val knownRoleGames:Int,
    val skills:Int,
    val encounters:Int,
) {
    val knownResults get()=wins+losses
    val winRate:Float? get()=if(knownResults>0)wins.toFloat()/knownResults else null
    val winRateText get()=winRate?.let {"${(it*100).toInt()}%"} ?: "—"
    val mapCoverage get()=if(total==0) 0f else (maps.sumOf {it.count}.toFloat()/total).coerceIn(0f,1f)
    val roleCoverage get()=if(total==0) 0f else (knownRoleGames.toFloat()/total).coerceIn(0f,1f)
}

internal fun outcomeOf(game:ReportGame,factionByName:Map<String,String>):Boolean? {
    val winner=game.winner?.takeIf {it.isNotBlank()} ?: return null
    val faction=canonicalFaction(game.faction?.takeIf {it.isNotBlank()}) ?: return null
    val winnerFaction=when(winner) {
        "鹅","鹅阵营","大白鹅","好人","goose" -> "goose"
        "鸭","鸭子","鸭阵营","鸭子阵营","duck" -> "duck"
        "中立","第三方","neutral" -> "neutral"
        else -> factionByName[winner]
    } ?: return null
    return winnerFaction==faction
}

/** ReportGame 兼容旧版中文阵营与新版角色阵营 id，统计前统一成 goose/duck/neutral。 */
internal fun canonicalFaction(value:String?):String?=when(value?.trim()) {
    null,"" -> null
    "鹅","鹅阵营","goose" -> "goose"
    "鸭","鸭子","鸭阵营","duck" -> "duck"
    "中立","第三方","neutral" -> "neutral"
    else -> value.trim()
}

internal fun buildCareerStats(
    games:List<ReportGame>,
    start:LocalDate,
    end:LocalDate,
    factionByName:Map<String,String>,
    skills:Int=0,
    encounters:Int=0,
):CareerStats {
    val inRange=games.filter {!it.date.toLocalDate().isBefore(start) && !it.date.toLocalDate().isAfter(end)}
        .sortedBy {it.date}
    val active=inRange.map {it.date.toLocalDate()}
    val activeSet=active.toSet()
    val roleGroups=inRange.filter {it.role!=null}.groupBy {it.role!!}.entries
        .sortedWith(compareByDescending<Map.Entry<String,List<ReportGame>>> {it.value.size}.thenBy {it.key})
        .map {RoleTally(it.value.first().roleId,it.key,canonicalFaction(it.value.first().faction),it.value.size)}
    val factionCounts=inRange.mapNotNull {canonicalFaction(it.faction)}.groupingBy {it}.eachCount()
    val maps=inRange.mapNotNull {it.map}.groupingBy {it}.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key})
        .map {NameTally(it.key,it.value)}
    val winnerCounts=inRange.mapNotNull {it.winner}.groupingBy {it}.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key})
        .map {NameTally(it.key,it.value)}
    var wins=0;var losses=0;var unknown=0
    inRange.forEach {g->
        when(outcomeOf(g,factionByName)) {
            true -> wins++
            false -> losses++
            null -> unknown++
        }
    }
    val months=List(12) {m->inRange.count {it.date.monthValue==m+1}}
    val hours=List(24) {h->inRange.count {it.date.hour==h}}
    val weekdays=List(7) {d->inRange.count {it.date.dayOfWeek.value==d+1}}
    val span=if(start.isAfter(end))emptyList() else {
        (0..ChronoUnit.DAYS.between(start,end).toInt()).map {i->
            val day=start.plusDays(i.toLong())
            day to (inRange.count {it.date.toLocalDate()==day})
        }
    }
    var best=0;var run=0;var previous:LocalDate?=null
    active.distinct().sorted().forEach {day->
        run=if(previous!=null && ChronoUnit.DAYS.between(previous,day)==1L) run+1 else 1
        best=maxOf(best,run)
        previous=day
    }
    val dayCounts=active.groupingBy {it}.eachCount()
    val bestDay=dayCounts.entries.maxWithOrNull(compareBy<Map.Entry<LocalDate,Int>> {it.value}.thenByDescending {it.key})?.key
    val favoriteHour=hours.indices.maxByOrNull {hours[it]}?.takeIf {hours[it]>0}
    return CareerStats(
        games=inRange,start=start,end=end,total=inRange.size,activeDays=activeSet.size,
        meetings=inRange.sumOf {it.meetings},roles=roleGroups,factions=factionCounts,maps=maps,
        winners=winnerCounts,wins=wins,losses=losses,unknownResults=unknown,
        months=months,hours=hours,weekdays=weekdays,days=span,longestStreak=best,
        bestDay=bestDay,bestDayCount=bestDay?.let {dayCounts[it] ?: 0 } ?: 0,
        favoriteHour=favoriteHour,favoriteRole=roleGroups.firstOrNull(),
        favoriteFaction=factionCounts.entries.maxByOrNull {it.value}?.key,
        uniqueMaps=maps.size,knownRoleGames=roleGroups.sumOf {it.count},skills=skills,encounters=encounters,
    )
}

internal fun personalRange(period:Int,today:LocalDate,archive:List<Session>):Pair<LocalDate,LocalDate> {
    val dates=archive.map {it.date.toLocalDate()}
    return when(period) {
        7,30 -> today.minusDays(period-1L) to today
        else -> (dates.minOrNull() ?: today) to (dates.maxOrNull() ?: today)
    }
}

internal fun factionLabel(key:String?):String=when(key) {"goose"->"鹅阵营";"duck"->"鸭阵营";"neutral"->"中立";else->"未记录"}
