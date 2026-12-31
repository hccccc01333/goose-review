package com.gooseassist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gooseassist.assist.*
import com.gooseassist.util.TimeFmt
import kotlin.math.abs

internal data class AreaDwell(val area:String,val ms:Long)
internal data class RoundEncounterItem(val seat:Int,val place:String,val ms:Long,val fromSettlement:Boolean=false)
internal data class RoundInfoItem(val ms:Long,val text:String,val place:String?,val kind:String)
internal data class RoundStory(
    val round:Int,
    val spanMs:Long,
    val areas:List<String>,
    val encounters:List<RoundEncounterItem>,
    val info:List<RoundInfoItem>,
    val hasMeeting:Boolean,
    val meetingPlaces:List<String>,
)
internal data class SingleGameReport(
    val dwell:List<AreaDwell>,
    val sampledMs:Long,
    val rounds:List<RoundStory>,
    val topPeople:List<Pair<Int,Int>>,
    val encounterCount:Int,
    val killCount:Int,
    val bodyCount:Int,
    val skillInfoCount:Int,
    val peopleCount:Int,
)

/**
 * 单局分析专用汇总：停留时间只累加同一轮、同一连续采样段内 ≤5 秒的相邻点，
 * 采样缺口不补成停留；逐轮内容来自已保存路线、相遇、技能与会议记录。
 */
internal fun buildSingleGameReport(digest:MatchDigest,players:List<PlayerDossier> = buildPlayerDossiers(digest)):SingleGameReport {
    val points=digest.points.sortedWith(compareBy<RoutePoint> {it.round}.thenBy {it.offsetMs})
    val dwell=LinkedHashMap<String,Long>()
    for(i in 1 until points.size) {
        val a=points[i-1];val b=points[i]
        if(a.round!=b.round || a.mapId!=b.mapId || a.segment!=b.segment || b.breakBefore==true)continue
        val dt=b.offsetMs-a.offsetMs
        if(dt !in 1..5000)continue
        val area=GameMaps.displayArea(a.mapId,a.x,a.y) ?: continue
        dwell[area]=(dwell[area] ?: 0L)+dt
    }
    val dwellRows=dwell.entries.map {AreaDwell(it.key,it.value)}.sortedWith(compareByDescending<AreaDwell> {it.ms}.thenBy {it.area})
    val byRound=points.groupBy {it.round}
    val roundNumbers=(byRound.keys+digest.rounds+digest.meetingRounds).filter {it>0}.distinct().sorted()
    val reportRounds=roundNumbers.map {round->
        val roundPoints=byRound[round].orEmpty()
        val areas=roundPoints.mapNotNull {GameMaps.displayArea(it.mapId,it.x,it.y) }.fold(mutableListOf<String>()) {acc,area->
            if(acc.lastOrNull()!=area)acc+=area;acc
        }
        val span=roundPoints.takeIf {it.isNotEmpty()}?.let {it.maxOf {p->p.offsetMs}-it.minOf {p->p.offsetMs}} ?: 0L
        val encounters=players.flatMap {p->
            p.sightings.filter {it.round==round}.map {s->RoundEncounterItem(p.seat,s.place,s.ms,s.fromSettlement) }
        }.sortedWith(compareBy<RoundEncounterItem> {it.ms}.thenBy {it.seat})
        val info=digest.rows.filter {it.event.roundIndex==round && it.category in setOf("skills","kill","body")}.mapNotNull {row->
            val text=when(row.category) {
                "skills" -> highlight(row) ?: row.title.takeIf {it.isNotBlank()}
                "kill" -> highlight(row) ?: row.title.takeIf {it.isNotBlank()}
                else -> row.title.takeIf {it.isNotBlank()} ?: "发现尸体"
            } ?: return@mapNotNull null
            val place=digest.marks.firstOrNull {it.moment.round==round && abs(it.moment.ms-row.event.offsetMs)<=250 && it.moment.skill}?.room
                ?: digest.marks.firstOrNull {it.moment.round==round && abs(it.moment.ms-row.event.offsetMs)<=250}?.room
                ?: EncounterPlaces.areaAt(digest.points,round,row.event.offsetMs,4000)
            RoundInfoItem(row.event.offsetMs,text,place,row.category)
        }.distinctBy {it.ms to it.text}.sortedBy {it.ms}
        val meetings=digest.marks.filter {it.moment.round==round && it.moment.text=="召开会议"}.mapNotNull {it.room}.distinct()
        RoundStory(round,span,areas,encounters,info,round in digest.meetingRounds,meetings)
    }
    val peopleRounds=players.map {p->p.seat to p.sightings.map {it.round}.filter {it>0}.distinct().size}
        .filter {it.second>0}.sortedWith(compareByDescending<Pair<Int,Int>> {it.second}.thenBy {it.first})
    val encounters=digest.rows.count {row->
        row.category=="encounter" && EncounterNote.parse(row.event.note)?.kind!=EncounterEventKind.LEFT &&
            row.event.type!=EventType.MEETING_START
    }
    return SingleGameReport(
        dwell=dwellRows,sampledMs=dwellRows.sumOf {it.ms},rounds=reportRounds,topPeople=peopleRounds,
        encounterCount=encounters,killCount=digest.rows.count {it.category=="kill"},
        bodyCount=digest.rows.count {it.category=="body"},skillInfoCount=reportRounds.sumOf {it.info.size},peopleCount=digest.people.size,
    )
}

internal fun formatDwell(ms:Long):String {
    val sec=(ms/1000.0)
    return if(sec>=60) "${(sec/60).toInt()}分${(sec%60).toInt()}秒" else "${sec.toInt()}秒"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SingleGameAnalysisContent(
    digest:MatchDigest,
) {
    val players=remember(digest){buildPlayerDossiers(digest)}
    val report=remember(digest,players){buildSingleGameReport(digest,players)}
    val terrainSeries=remember(digest){buildTerrainSeries(digest)}
    val terrainRounds=remember(report){report.rounds.map {it.round}.ifEmpty {listOf(1)}}
    val accent=Color(GooseArt.accent(digest.roleId))
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        report.rounds.forEachIndexed {index,round->
            ArtCard {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    ArtPill("第${round.round}轮",accent,filled=true)
                    Text("路线 ${TimeFmt.mmss(round.spanMs)}",style=MaterialTheme.typography.labelMedium,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(round.hasMeeting)ArtPill("召开会议",Color(GooseArt.GOLD))
                }
                if(round.areas.isNotEmpty()) Text(round.areas.take(8).joinToString("  →  ")+(if(round.areas.size>8)" …" else ""),style=MaterialTheme.typography.bodyMedium,color=Apple.Secondary)
                if(round.encounters.isEmpty()) Text("本轮未记录到相遇",color=Apple.Secondary)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                val narrow=maxWidth<410.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale>1.35f
                Column {
                round.encounters.forEachIndexed {i,item->
                    val p=digest.roster.firstOrNull {it.seat==item.seat}
                    val repeat=round.encounters.take(i).count {it.seat==item.seat}+1
                    if(i>0)HorizontalDivider(color=Apple.Separator)
                    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(TimeFmt.mmss(item.ms),style=MaterialTheme.typography.labelLarge.copy(fontFeatureSettings="tnum"),color=Apple.Secondary)
                        SeatDot(item.seat,34)
                        Column(Modifier.weight(1f)) {
                            Text(p?.displayName ?: "${item.seat}号玩家",style=MaterialTheme.typography.titleMedium)
                            val detail=listOfNotNull(if(narrow)item.place else null,p?.role,if(item.fromSettlement)"首次目击 · 昵称匹配" else if(repeat>1)"第${repeat}次相遇" else null).joinToString(" · ")
                            if(detail.isNotEmpty())Text(detail,style=MaterialTheme.typography.bodySmall,color=Apple.Secondary)
                        }
                        if(!narrow)Text(item.place,Modifier.widthIn(max=112.dp),style=MaterialTheme.typography.bodyMedium,color=Apple.Blue)
                    }
                }
                }
                }
                if(round.info.isNotEmpty()) Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text("技能与现场信息",style=MaterialTheme.typography.titleSmall)
                    round.info.forEach {item->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text(TimeFmt.mmss(item.ms),color=accent,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Black,modifier=Modifier.width(42.dp))
                            Text(digest.namedText(item.text),style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            if(item.place!=null)Text(item.place,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if(round.meetingPlaces.isNotEmpty())
                    Text("会议地点：${round.meetingPlaces.joinToString("、")}",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ArtCard(dark=true,accent=accent) {
            SectionTitle("停留分布",trailing={
                ArtPill("已记录 ${formatDwell(report.sampledMs)}",Color(GooseArt.TEAL))
            })
            DwellTerrain3D(terrainSeries,terrainRounds,digest.map?.id)
            if(report.dwell.isEmpty()) {
                Text("这局没有可计算的连续路线采样，停留时间暂不显示。",color=MaterialTheme.colorScheme.onSurfaceVariant,
                    style=MaterialTheme.typography.bodySmall)
            } else {
                Text("区域停留汇总",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight=FontWeight.Bold)
                CareerRanking(
                    rows = report.dwell.take(8).map { RankRow(it.area, formatDwell(it.ms)) },
                )
            }
        }
        RoundAreaMatrixCard(report.rounds)
        EventTimelineCard(digest)
    }
}
