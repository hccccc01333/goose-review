@file:OptIn(ExperimentalLayoutApi::class)

package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gooseassist.assist.*
import com.gooseassist.util.TimeFmt
import java.time.LocalDate
import kotlin.math.abs

internal data class HighlightLine(
    val gameId:Long,
    val date:LocalDate,
    val gameTime:String,
    val mapName:String,
    val roleId:String?,
    val round:Int,
    val offsetMs:Long,
    val text:String,
    val place:String?,
    val kind:String,
)

private val highlightTimeFmt=java.time.format.DateTimeFormatter.ofPattern("HH:mm")

internal data class RoleGameLine(
    val gameId:Long,
    val date:LocalDate,
    val mapName:String,
    val winner:String?,
    val result:String,
    val rounds:Int,
    val meetings:Int,
)

internal data class RoleSummary(
    val roleId:String?,
    val roleName:String,
    val faction:String?,
    val games:Int,
    val wins:Int,
    val losses:Int,
    val unknownResults:Int,
    val rounds:Int,
    val meetings:Int,
    val encounters:Int,
    val skills:Int,
    val kills:Int,
    val maps:List<NameTally>,
    val months:List<Int>,
    val hours:List<Int>,
    val highlights:List<HighlightLine>,
    val recentGames:List<RoleGameLine>,
) {
    val knownResults get()=wins+losses
    val winRateText get()=if(knownResults>0) "${wins*100/knownResults}%" else "—"
}

internal data class RoundBucket(val round:Int,val games:Int,val encounters:Int,val info:Int)

internal data class MultiSummary(
    val gameCount:Int,
    val rounds:Int,
    val meetings:Int,
    val encounters:Int,
    val skills:Int,
    val kills:Int,
    val sampledMs:Long,
    val wins:Int,
    val losses:Int,
    val unknownResults:Int,
    val maps:List<NameTally>,
    val roles:List<RoleTally> = emptyList(),
    val areas:List<AreaDwell>,
    val roundBuckets:List<RoundBucket>,
    val winners:List<NameTally>,
    val highlights:List<HighlightLine>,
    val mapHeat:List<MapHeatLayer> = emptyList(),
    val start:LocalDate?,
    val end:LocalDate?,
)

private fun highlightLines(roleFaction:String?,digests:List<MatchDigest>):List<HighlightLine> =
    digests.sortedByDescending {it.session.date}.flatMap {digest->
        digest.rows.filter {it.category in setOf("skills","kill","body")}.mapNotNull {row->
            val text=when(row.category) {
                "skills" -> highlight(row) ?: row.title.takeIf {it.isNotBlank()}
                "kill" -> highlight(row) ?: row.title.takeIf {it.isNotBlank()}
                else -> row.title.takeIf {it.isNotBlank()} ?: "发现尸体"
            } ?: return@mapNotNull null
            val place=digest.marks.firstOrNull {it.moment.round==row.event.roundIndex && abs(it.moment.ms-row.event.offsetMs)<=250}?.room
                ?: EncounterPlaces.areaAt(digest.points,row.event.roundIndex,row.event.offsetMs,4000)
            HighlightLine(digest.session.game.id,digest.session.date.toLocalDate(),digest.session.date.format(highlightTimeFmt),digest.mapName,digest.roleId,
                row.event.roundIndex,row.event.offsetMs,digest.namedText(text),place,row.category)
        }
    }.distinctBy {listOf(it.gameId,it.round,it.place,it.text)}

private fun syntheticReport(d:MatchDigest):ReportGame? {
    val roleId=d.roleId ?: return null
    val role=ServiceLocator.rolesRepository.byId(roleId) ?: return null
    return ReportGame(d.session.date,roleId,role.name,role.faction,d.map?.name,d.winner,d.session.meetings)
}

private fun resultOf(d:MatchDigest,factionByName:Map<String,String>):Pair<String,Boolean?> {
    val outcome=syntheticReport(d)?.let {outcomeOf(it,factionByName)}
    return when(outcome) {true->"胜" to true;false->"负" to false;null->"未记录" to null}
}

/** 战绩中心的「角色高光」是同一角色多局汇总，不是某一局路线回放。 */
internal fun buildRoleSummary(roleId:String?,roleName:String,digests:List<MatchDigest>):RoleSummary {
    val roles=ServiceLocator.rolesRepository.all()
    val factionByName=roles.associate {it.name to it.faction}
    val faction=roleId?.let {id->roles.firstOrNull {it.id==id}?.faction}
    val ordered=digests.sortedByDescending {it.session.date}
    val maps=ordered.mapNotNull {it.map?.name}.groupingBy {it}.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key}).map {NameTally(it.key,it.value)}
    val months=MutableList(12){0};val hours=MutableList(24){0}
    var wins=0;var losses=0;var unknown=0;var rounds=0;var meetings=0;var encounters=0;var skills=0;var kills=0
    val recent=mutableListOf<RoleGameLine>()
    ordered.forEach {d->
        val (result,outcome)=resultOf(d,factionByName)
        when(outcome){true->wins++;false->losses++;null->unknown++}
        months[d.session.date.monthValue-1]++
        hours[d.session.date.hour]++
        rounds+=d.rounds.size
        meetings+=d.meetingRounds.size
        encounters+=d.rows.count {it.category=="encounter" && EncounterNote.parse(it.event.note)?.kind!=EncounterEventKind.LEFT}
        skills+=d.rows.count {it.category=="skills" && highlight(it)!=null}
        kills+=d.rows.count {it.category=="kill"}
        recent+=RoleGameLine(d.session.game.id,d.session.date.toLocalDate(),d.mapName,d.winner,result,d.rounds.size,d.meetingRounds.size)
    }
    return RoleSummary(
        roleId=roleId,roleName=roleName,faction=faction,games=digests.size,wins=wins,losses=losses,unknownResults=unknown,
        rounds=rounds,meetings=meetings,encounters=encounters,skills=skills,kills=kills,maps=maps,
        months=months,hours=hours,highlights=highlightLines(faction,ordered),recentGames=recent,
    )
}

/** 战绩中心的「多局复盘」：把所选的多局路线、区域停留、相遇、技能与结果叠在一起统计。 */
internal fun buildMultiSummary(digests:List<MatchDigest>):MultiSummary {
    val roles=ServiceLocator.rolesRepository.all()
    val roleById=roles.associateBy {it.id}
    val factionByName=roles.associate {it.name to it.faction}
    val ordered=digests.sortedByDescending {it.session.date}
    val maps=linkedMapOf<String,Int>();val areas=linkedMapOf<String,Long>()
    val winners=linkedMapOf<String,Int>()
    val layerDwell=linkedMapOf<String,MutableMap<Pair<Int,Int>,Long>>()
    val layerName=linkedMapOf<String,String>()
    val layerGames=linkedMapOf<String,Int>()
    val roleCounts=linkedMapOf<String,Int>()
    val roleNames=linkedMapOf<String,String>()
    val rounds=linkedMapOf<Int,IntArray>()
    var wins=0;var losses=0;var unknown=0;var totalRounds=0;var meetings=0;var encounters=0;var skills=0;var kills=0;var sampled=0L
    ordered.forEach {d->
        d.map?.name?.let {maps[it]=(maps[it] ?: 0)+1}
        d.roleId?.let {id->
            val name=d.roleName ?: roleById[id]?.name ?: return@let
            roleCounts[id]=(roleCounts[id] ?: 0)+1
            roleNames[id]=name
        }
        d.map?.let {map->
            layerName[map.id]=map.name
            if(d.points.isNotEmpty())layerGames[map.id]=(layerGames[map.id] ?: 0)+1
            val grid=dwell(d.points)
            if(grid.isNotEmpty()) {
                val target=layerDwell.getOrPut(map.id){mutableMapOf()}
                grid.forEach {(cell,value)->target[cell]=(target[cell] ?: 0L)+value}
            }
        }
        val players=buildPlayerDossiers(d)
        val report=buildSingleGameReport(d,players)
        report.dwell.forEach {areas[it.area]=(areas[it.area] ?: 0L)+it.ms}
        sampled+=report.sampledMs
        totalRounds+=d.rounds.size;meetings+=d.meetingRounds.size
        encounters+=d.rows.count {it.category=="encounter" && EncounterNote.parse(it.event.note)?.kind!=EncounterEventKind.LEFT}
        skills+=d.rows.count {it.category=="skills" && highlight(it)!=null}
        kills+=d.rows.count {it.category=="kill"}
        d.winner?.let {winners[it]=(winners[it] ?: 0)+1}
        when(resultOf(d,factionByName).second){true->wins++;false->losses++;null->unknown++}
        val maxRound=maxOf(d.rounds.maxOrNull() ?: 0,d.meetingRounds.maxOrNull() ?: 0)
        for(r in 1..maxRound) {
            val bucket=rounds.getOrPut(r){IntArray(3)}
            bucket[0]++
        }
        report.rounds.forEach {rs->
            val bucket=rounds.getOrPut(rs.round){IntArray(3)}
            bucket[1]+=rs.encounters.size
            bucket[2]+=rs.info.count {it.kind=="skills"}
        }
    }
    return MultiSummary(
        gameCount=digests.size,rounds=totalRounds,meetings=meetings,encounters=encounters,skills=skills,kills=kills,
        sampledMs=sampled,wins=wins,losses=losses,unknownResults=unknown,
        maps=maps.entries.sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key}).map {NameTally(it.key,it.value)},
        roles=roleCounts.entries.sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key})
            .map {RoleTally(it.key,roleNames[it.key] ?: "角色",roleById[it.key]?.faction,it.value)},
        areas=areas.entries.map {AreaDwell(it.key,it.value)}.sortedWith(compareByDescending<AreaDwell> {it.ms}.thenBy {it.area}),
        roundBuckets=rounds.entries.sortedBy {it.key}.map {RoundBucket(it.key,it.value[0],it.value[1],it.value[2])},
        winners=winners.entries.sortedWith(compareByDescending<Map.Entry<String,Int>> {it.value}.thenBy {it.key}).map {NameTally(it.key,it.value)},
        highlights=highlightLines(null,ordered),
        mapHeat=layerDwell.entries.filter {it.value.isNotEmpty()}.map {(id,cells)->
            MapHeatLayer(id,layerName[id]?:"地图",layerGames[id]?:0,cells)
        }.sortedWith(compareByDescending<MapHeatLayer> {it.gameCount}.thenBy {it.mapName}),
        start=ordered.minOfOrNull {it.session.date.toLocalDate()},end=ordered.maxOfOrNull {it.session.date.toLocalDate()},
    )
}

@Composable
private fun HighlightFeedCard(title:String,eyebrow:String,lines:List<HighlightLine>,emptyText:String) {
    ArtCard {
        SectionTitle(title,eyebrow=eyebrow)
        if(lines.isEmpty()) {
            Text(emptyText,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            lines.take(8).forEachIndexed {i,line->
                Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                    CareerIcon(line.roleId,30)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                            Text(line.text,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            ArtPill("R${line.round} · ${TimeFmt.mmss(line.offsetMs)}",Color(GooseArt.GOLD))
                        }
                        Text(listOfNotNull("${line.date} ${line.gameTime}",line.mapName,line.place,when(line.kind){"skills"->"技能信息";"kill"->"出刀";else->"尸体"}).joinToString(" · "),
                            style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if(i!=minOf(7,lines.lastIndex))HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            }
        }
    }
}

@Composable
private fun FactionWinCard(summary:RoleSummary) {
    val slices=listOf(GooseArt.TEAL to summary.wins,GooseArt.ROSE to summary.losses,0xFF5A4D7E to summary.unknownResults)
    ArtCard(dark=true,accent=Color(GooseArt.GOLD)) {
        SectionTitle("胜负分布",trailing={ArtPill("记录 ${summary.knownResults} 局",Color(GooseArt.GOLD))})
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            CareerDonut(slices,Modifier.size(126.dp),summary.winRateText,"胜率",
                centerColor=MaterialTheme.colorScheme.onSurface,centerSubColor=MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("胜局" to summary.wins,"负局" to summary.losses,"未记录" to summary.unknownResults).forEachIndexed {i,(label,value)->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(Color(listOf(GooseArt.TEAL,GooseArt.ROSE,0xFF5A4D7E)[i]),RoundedCornerShape(50)))
                        Spacer(Modifier.width(7.dp))
                        Text(label,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelMedium,modifier=Modifier.weight(1f))
                        Text("$value 局",color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Black)
                    }
                }
            }
        }
    }
}

@Composable
internal fun RolePicker(roleOptions:List<RoleTally>,selectedRoleId:String?,onSelectRole:(String?)->Unit) {
    Choices(roleOptions.map { "${it.name}  ${it.count}" },roleOptions.indexOfFirst {it.roleId==selectedRoleId}) {
        onSelectRole(roleOptions[it].roleId)
    }
}

@Composable
internal fun RoleCenterContent(
    summary:RoleSummary,
    heat:List<MapHeatLayer>,
    roleOptions:List<RoleTally>,
    selectedRoleId:String?,
    onSelectRole:(String?)->Unit,
    onShareLong:()->Unit,
    onShareShort:()->Unit,
    onOpenGame:(Long)->Unit,
) {
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        AppleGameHeader(summary.roleId,summary.roleName,
            "${summary.games} 场  ·  ${summary.wins} 胜 ${summary.losses} 负  ·  胜率 ${summary.winRateText}",
            null,onShareShort,onShareLong,heading=factionLabel(summary.faction))
        RolePicker(roleOptions,selectedRoleId,onSelectRole)
        val recent=summary.recentGames.take(5)
        Row(Modifier.fillMaxWidth().background(SkyPaper,RoundedCornerShape(24.dp)).padding(18.dp),
            horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Headline("最近 ${recent.size} 场",size=18)
                CaptionLine("累计 ${summary.rounds} 轮  ·  相遇 ${summary.encounters} 次",color=Ink)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                recent.reversed().forEach {entry->
                    val bg=when(entry.result) {"胜"->WinInk;"负"->LossInk;else->Ink}
                    Surface(onClick={onOpenGame(entry.gameId)},shape=RoundedCornerShape(50),color=bg,modifier=Modifier.size(28.dp)) {
                        Box(contentAlignment=Alignment.Center){Text(if(entry.result in listOf("胜","负"))entry.result else "—",color=Color.White,style=MaterialTheme.typography.labelMedium)}
                    }
                }
            }
        }
        if(heat.isNotEmpty()) MultiRouteHeatCard(heat)
        AdaptivePair(first={
            ArtCard {
                SectionTitle("常玩地图")
                if(summary.maps.isEmpty())Text("还没有识别到地图",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                else CareerRankBars(summary.maps.map {it.name to it.count},
                    colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.VIOLET,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT,GooseArt.AMBER))
            }
        },second={FactionWinCard(summary)})
        RoleRecentGamesCard(summary,onOpenGame)
        HighlightFeedCard("多局高光记录","HIGHLIGHT FEED",summary.highlights,"这些对局还没有读到技能高光、出刀或尸体记录。")
    }
}

@Composable
private fun MultiRoleDistributionCard(summary:MultiSummary) {
    ArtCard {
        SectionTitle("多局角色出场",eyebrow="ROLES ACROSS MATCHES",trailing={
            ArtPill("${summary.roles.size} 个角色",Color(GooseArt.AMBER))
        })
        if(summary.roles.isEmpty()) {
            Text("所选对局没有明确的角色记录。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            return@ArtCard
        }
        val rows=summary.roles.take(5)
        CareerRanking(
            rows = rows.map { RankRow(it.name, it.count.toString(), "局") },
            colors = rows.map { GooseArt.factionColor(it.faction) },
            icon = { _, index -> { CareerIcon(rows[index].roleId, 26) } },
        )
    }
}

@Composable
private fun RoleRecentGamesCard(summary:RoleSummary,onOpenGame:(Long)->Unit) {
    if(summary.recentGames.isEmpty())return
    val rows=summary.recentGames.take(8)
    val maxRounds=rows.maxOfOrNull {it.rounds}?.coerceAtLeast(1) ?: 1
    ArtCard {
        SectionTitle("最近对局",trailing={
            ArtPill(if(rows.size<summary.games)"最近 ${rows.size} 局 · 共 ${summary.games} 局" else "共 ${summary.games} 局",Color(GooseArt.TEAL))
        })
        rows.forEachIndexed {i,row->
            val resultColor=when(row.result) {
                "胜"->Color(GooseArt.TEAL)
                "负"->Color(GooseArt.ROSE)
                else->Color(GooseArt.MUTED)
            }
            Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text("${row.date} · ${row.mapName}",style=MaterialTheme.typography.titleSmall,
                            fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis,
                            modifier=Modifier.weight(1f))
                        ArtPill(row.result,resultColor)
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
                        repeat(row.rounds.coerceIn(0,8)) {
                            Box(Modifier.size(6.dp).background(resultColor.copy(alpha=.72f),RoundedCornerShape(50)))
                        }
                        if(row.rounds>8)Text("+${row.rounds-8}",style=MaterialTheme.typography.labelSmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${row.rounds} 轮 · ${row.meetings} 次会议 · ${row.winner?.let {"$it 获胜"} ?: "胜方未记录"}",
                        style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick={onOpenGame(row.gameId)},contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp)) {
                    Text("单局分析 ›",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
                }
            }
            if(i!=rows.lastIndex)HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
        }
    }
}

@Composable
private fun DwellRows(rows:List<AreaDwell>,maxRows:Int=7) {
    if(rows.isEmpty()) {
        Text("所选对局没有连续路线采样，无法统计区域停留。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    CareerRanking(rows = rows.take(maxRows).map { RankRow(it.area, formatDwell(it.ms)) })
}

@Composable
internal fun MultiReviewContent(
    summary:MultiSummary,
    onShareLong:()->Unit,
    onShareShort:()->Unit,
) {
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        ShareStrip(onLong=onShareLong,onShort=onShareShort,label="多局复盘")
        ArtBanner(null,"MULTI-MATCH REVIEW · 多局复盘","把最近 ${summary.gameCount} 局放在一起",
            "地图出场、房间停留、逐轮节拍、胜负与高光，按多局叠加看趋势",accent=Color(GooseArt.TEAL),seed=7) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ArtPill("${summary.gameCount} 局",Color(GooseArt.GOLD))
                ArtPill("${summary.rounds} 轮",Color(GooseArt.TEAL))
                ArtPill("${summary.meetings} 次会议",Color(GooseArt.LAVENDER))
                summary.start?.let {start->summary.end?.let {end->ArtPill("$start — $end",Color(GooseArt.MINT))}}
            }
        }
        StatTilesGrid(listOf(
            "纳入对局" to "${summary.gameCount}",
            "相遇记录" to "${summary.encounters} 次",
            "技能/高光" to "${summary.skills} 条",
            "采样停留" to formatDwell(summary.sampledMs),
        ),listOf(GooseArt.GOLD,GooseArt.TEAL,GooseArt.VIOLET,GooseArt.ROSE))
        AdaptivePair(first={
            ArtCard {
                SectionTitle("常玩地图")
                if(summary.maps.isEmpty())Text("所选对局尚未识别到地图",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                else CareerRankBars(summary.maps.map {it.name to it.count},
                    colors=listOf(GooseArt.TEAL,GooseArt.GOLD,GooseArt.VIOLET,GooseArt.ROSE,GooseArt.SKY,GooseArt.MINT,GooseArt.AMBER))
            }
        },second={
            ArtCard {
                SectionTitle("区域停留排行",eyebrow="AREAS OVER MULTIPLE MATCHES",trailing={ArtPill(formatDwell(summary.sampledMs),Color(GooseArt.TEAL))})
                DwellRows(summary.areas,maxRows=4)
            }
        })
        MultiRouteHeatCard(summary.mapHeat)
        AdaptivePair(first={
            MultiRoleDistributionCard(summary)
        },second={
            ArtCard {
                val buckets=summary.roundBuckets.take(12)
                SectionTitle("多局轮次节拍",eyebrow="ROUND RHYTHM",trailing={ArtPill(if(summary.roundBuckets.size<=12)"共 ${buckets.size} 轮" else "前 12 轮",Color(GooseArt.VIOLET))})
                if(buckets.isEmpty())Text("还没有逐轮记录",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    CareerColumns(buckets.map {it.encounters},buckets.map {"${it.round}"},Modifier.fillMaxWidth(),
                        Color(GooseArt.VIOLET),highlight=Color(GooseArt.GOLD),height=132.dp)
                }
            }
        })
        AdaptivePair(first={
            ArtCard {
                SectionTitle("多局胜负与胜方",eyebrow="RESULTS")
                Text("已记录胜方 ${summary.wins+summary.losses} 局 · 未记录 ${summary.unknownResults} 局",
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(summary.winners.isNotEmpty())CareerRankBars(summary.winners.take(6).map {it.name to it.count},suffix="次")
                else Text("所选对局还没有读到公开结算胜方。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },second={
            ArtCard {
                SectionTitle("多局出刀与尸体",eyebrow="COMBAT")
                Text("跨 ${summary.gameCount} 局共记录到出刀 ${summary.kills} 次、技能高光 ${summary.skills} 条。",
                    style=MaterialTheme.typography.bodyMedium)
            }
        })
        HighlightFeedCard("多局高光记录","HIGHLIGHT FEED ACROSS MATCHES",summary.highlights,"所选对局还没有读到技能高光、出刀或尸体记录。")
    }
}
