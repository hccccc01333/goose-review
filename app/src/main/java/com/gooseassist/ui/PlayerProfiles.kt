package com.gooseassist.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.gooseassist.assist.*
import com.gooseassist.data.roles.RoleInfo
import com.gooseassist.util.TimeFmt

internal data class PlayerSighting(val round:Int,val ms:Long,val place:String,val fromSettlement:Boolean=false)
internal data class PlayerDossier(
    val seat:Int,
    val nickname:String?,
    val roleId:String?,
    val role:String?,
    val faction:String?,
    val sightings:List<PlayerSighting>,
    val checks:List<PreparedRecord>,
    val sawWinner:Boolean?,
) {
    val validSightings get()=sightings.filter {it.round>0 && !it.place.contains("未确认")}
    val rounds get()=sightings.map {it.round}.distinct().sorted()
}

/** 只根据本局结算名单、相遇记录与技能结果生成，不跨局合并同名玩家。 */
internal fun buildPlayerDossiers(digest:MatchDigest):List<PlayerDossier> {
    val roles=ServiceLocator.rolesRepository.all()
    val byId=roles.associateBy {it.id}
    val factionByName=roles.associate {it.name to it.faction}
    val rosterBySeat=digest.roster.associateBy {it.seat}
    val seats=(digest.roster.map {it.seat}+digest.people+
        digest.rows.flatMap {it.players}+digest.marks.mapNotNull {it.moment.seat}).filter {it in 1..15}.distinct().sorted()
    val interactions=digest.rows.filter {it.category=="skills" && it.players.isNotEmpty()}
    val winnerFaction=when(digest.winner) {
        null -> null
        "鹅","鹅阵营","大白鹅","好人" -> "goose"
        "鸭","鸭子","鸭阵营","鸭子阵营" -> "duck"
        "中立","第三方" -> "neutral"
        else -> factionByName[digest.winner]
    }
    return seats.map {seat->
        val rp=rosterBySeat[seat]
        val roleId=rp?.roleId
        val roleName=roleId?.let {byId[it]?.name} ?: rp?.role
        val faction=roleId?.let {byId[it]?.faction}
        val sightings=mutableListOf<PlayerSighting>()
        digest.rows.filter {it.category=="encounter" && seat in it.players}.forEach {row->
            val kind=EncounterNote.parse(row.event.note)?.kind
            if(kind==EncounterEventKind.LEFT)return@forEach
            val place=row.detail.takeUnless {EncounterPlaces.isUnknown(it) }
                ?: EncounterPlaces.areaAt(digest.points,row.event.roundIndex,row.event.offsetMs,4000)
                ?: "地点未记录"
            sightings+=PlayerSighting(row.event.roundIndex,row.event.offsetMs,place)
        }
        // Route frames can be the only surviving observation for a seat in a round.
        digest.marks.filter {it.moment.seat==seat && !it.moment.skill && it.moment.round>0}
            .sortedBy {it.moment.ms}.forEach {mark->
                if(sightings.none {it.round==mark.moment.round})
                    sightings+=PlayerSighting(mark.moment.round,mark.moment.ms,mark.room ?: "地点未记录")
            }
        // Roster's firstSeenMs is a fallback only for rounds not already covered by encounters.
        val covered=sightings.map {it.round to it.place}.toSet()
        rp?.firstSeenMs.orEmpty().forEach {(round,ms)->
            if(round>0 && ms>=0 && sightings.none {it.round==round}) {
                val place=EncounterPlaces.areaAt(digest.points,round,ms,4000) ?: "路线未记录"
                if((round to place) !in covered)sightings+=PlayerSighting(round,ms,place,true)
            }
        }
        sightings.sortWith(compareBy<PlayerSighting> {it.round}.thenBy {it.ms})
        val checks=interactions.filter {seat in it.players}
        val sawWinner=if(winnerFaction!=null && faction!=null)winnerFaction==faction else null
        PlayerDossier(seat,rp?.displayName,roleId,roleName,faction,sightings,checks,sawWinner)
    }.sortedWith(compareByDescending<PlayerDossier> {it.sightings.isNotEmpty()}.thenBy {it.seat})
}

@Composable
internal fun SingleGamePlayersContent(digest:MatchDigest,focusSeat:Int?=null,onOpenSettlement:()->Unit={}) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val players=remember(digest){buildPlayerDossiers(digest)}
    val ordered=remember(players,focusSeat){if(focusSeat==null)players else players.sortedByDescending {it.seat==focusSeat}}
    var editingSeat by remember(digest.session.game.id) {mutableStateOf<Int?>(null)}
    val withRole=players.count {it.role!=null}
    val seen=players.count {it.sightings.isNotEmpty()}
    val accent=Color(GooseArt.accent(digest.roleId))
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        var expanded by remember(digest.session.game.id,focusSeat) {mutableStateOf(focusSeat)}
        Headline("赛后名单",size=20)
        CaptionLine(if(digest.roster.isEmpty()) "未读到结算名单，仅展示这局见过的玩家" else "已知身份 $withRole 人  ·  相遇 $seen 人")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns=if(maxWidth>=620.dp)2 else 1
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                ordered.sortedBy {it.seat}.chunked(columns).forEach {line->
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        line.forEach {player->
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable {
                                expanded=if(expanded==player.seat)null else player.seat
                            }){NotebookPlayer(player)}
                        }
                        if(line.size<columns)Spacer(Modifier.weight(1f))
                    }
                    line.firstOrNull {it.seat==expanded}?.let {player->
                        PlayerDossierCard(player,digest,true,onEditRole={editingSeat=player.seat})
                    }
                }
            }
        }
        SettlementPhotoCard(digest.session.game.id,height=170)
        // 位置索引：一眼看到每一轮是在哪儿遇见谁
        if(players.any {it.sightings.isNotEmpty()}) {
            ArtCard(accent=accent) {
                SectionTitle("按轮看相遇",eyebrow="ROUND MAP")
                val rounds=(1..(digest.rounds.maxOrNull() ?: 1)).filter {r->players.any {p->p.sightings.any {it.round==r}}}
                rounds.forEach {round->
                    val entries=players.flatMap {p->p.sightings.filter {it.round==round}.map {p.seat to it}}
                    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        ArtPill("第${round}轮",Color(GooseArt.GOLD),filled=true)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            entries.chunked(1).forEach {pair->
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                    pair.forEach {(seat,s)->
                                        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                            SeatDot(seat,24)
                                            Text("${digest.playerLabel(seat)} · ${s.place}",style=MaterialTheme.typography.labelMedium,
                                                maxLines=3,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                                        }
                                    }

                                }
                            }
                        }
                    }
                    if(round!=rounds.last())HorizontalDivider(Modifier.padding(vertical=3.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.6f))
                }
            }
        }
        if(players.isEmpty()) {
            ArtCard {
                Column(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Detective(72)
                    Text("这局还没有玩家身份或相遇记录",style=MaterialTheme.typography.titleMedium)
                    Text("结算原图读到名单，或出现相遇事件后，会在这里按号码自动整理。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        editingSeat?.let {seat->
            val player=players.firstOrNull {it.seat==seat}
            RoleEditDialog(seat,player,onDismiss={editingSeat=null}) {role->
                LocalRoster.updateRole(context,digest.session.game.id,seat,role.id,role.name)
                editingSeat=null
            }
        }
    }
}

@Composable
private fun PlayerDossierCard(player:PlayerDossier,digest:MatchDigest,focused:Boolean=false,onEditRole:()->Unit) {
    val accent=Color(GooseArt.accent(player.roleId))
    val factionColor=Color(GooseArt.factionColor(player.faction))
    val witnessed=player.sightings.isNotEmpty()
    Surface(shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surface,
        border=BorderStroke(if(focused)2.dp else 1.dp,if(focused)Color(GooseArt.GOLD) else if(witnessed)accent.copy(alpha=.34f) else MaterialTheme.colorScheme.outlineVariant),
        shadowElevation=1.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(seatColor(player.seat)),contentAlignment=Alignment.Center) {
                    Text(player.seat.toString(),color=seatTextColor(player.seat),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Black)
                }
                CareerIcon(player.roleId,42)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text(player.nickname?.takeIf {it.isNotBlank()} ?: "${player.seat}号玩家",style=MaterialTheme.typography.titleSmall,
                        fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(player.role ?: "身份未读清",color=accent,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
                        if(player.faction!=null)Text("· ${factionLabel(player.faction)}",style=MaterialTheme.typography.labelMedium,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                        player.sawWinner?.let {won->
                            Text(if(won)"· 胜方阵营" else "· 未获胜",style=MaterialTheme.typography.labelMedium,
                                color=if(won)Color(GooseArt.TEAL) else MaterialTheme.colorScheme.onSurfaceVariant,fontWeight=FontWeight.Bold)
                        }
                    }
                }
                ArtPill(if(witnessed)"已目击" else "未遇",if(witnessed)factionColor else Color(GooseArt.MUTED))
            }
            if(player.role==null) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("结算图没读清这个号码的身份，可手动补全；总览、赛后总结和分享卡会同步更新。",
                        style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.weight(1f))
                    FilledTonalButton(onClick=onEditRole,contentPadding=PaddingValues(horizontal=12.dp,vertical=0.dp),
                        modifier=Modifier.height(30.dp)) {
                        Text("补全身份",style=MaterialTheme.typography.labelSmall)
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterEnd) {
                    TextButton(onClick=onEditRole,contentPadding=PaddingValues(horizontal=6.dp,vertical=0.dp),
                        modifier=Modifier.height(26.dp)) {
                        Text("更正身份",style=MaterialTheme.typography.labelSmall,color=Color(GooseArt.MUTED))
                    }
                }
            }
            if(focused)ArtPill("从首页号码打开",Color(GooseArt.GOLD),filled=true)
            if(player.sightings.isNotEmpty()) {
                Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text("哪一轮 · 在哪里遇见",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight=FontWeight.Bold)
                    player.sightings.forEach {s->
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("第${s.round}轮",color=accent,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Black,modifier=Modifier.width(44.dp))
                            Text(s.place,style=MaterialTheme.typography.bodySmall,modifier=Modifier.weight(1f))
                            Text(if(s.fromSettlement)"结算记录" else TimeFmt.mmss(s.ms),style=MaterialTheme.typography.labelSmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                Text(if(player.role!=null)"本局没有记录到与这位玩家的相遇；身份仍来自赛后结算图。"
                    else "本局没有记录到与这位玩家的相遇，结算图也没有读到明确身份。",style=MaterialTheme.typography.bodySmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(player.checks.isNotEmpty()) {
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("相关技能",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,fontWeight=FontWeight.Bold)
                    player.checks.take(2).forEach {row->ArtPill(row.title,Color(GooseArt.GOLD))}
                }
            }
        }
    }
}

@Composable
private fun RoleEditDialog(seat:Int,player:PlayerDossier?,onDismiss:()->Unit,onPick:(RoleInfo)->Unit) {
    val roles=remember {
        ServiceLocator.rolesRepository.all().sortedWith(
            compareBy<RoleInfo> {when(it.faction){"goose"->0;"duck"->1;else->2}}.thenBy {it.name}
        )
    }
    var query by remember {mutableStateOf("")}
    val filtered=remember(query,roles) {
        val q=query.trim()
        if(q.isEmpty())roles else roles.filter {it.name.contains(q) || it.id.contains(q,true)}
    }
    Dialog(onDismissRequest=onDismiss) {
        Surface(shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface,tonalElevation=6.dp) {
            Column(Modifier.fillMaxWidth().heightIn(max=560.dp).padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("补全 ${seat}号 的身份",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Text(listOfNotNull(
                    player?.nickname?.takeIf {it.isNotBlank()},
                    player?.role?.let {"当前：$it"},
                    "OCR 未读清或读错时可手动选择，只在本地保存",
                ).joinToString(" · "),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(value=query,onValueChange={query=it},singleLine=true,modifier=Modifier.fillMaxWidth(),
                    placeholder={Text("搜索角色名")})
                if(filtered.isEmpty()) {
                    Text("没有匹配的角色",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier=Modifier.padding(vertical=18.dp))
                } else {
                    LazyVerticalGrid(columns=GridCells.Fixed(2),modifier=Modifier.fillMaxWidth().weight(1f,fill=false),
                        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        items(filtered,key={it.id}) {role->
                            val current=role.id==player?.roleId
                            Surface(shape=RoundedCornerShape(14.dp),
                                color=if(current)Color(GooseArt.GOLD).copy(alpha=.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.55f),
                                border=if(current)BorderStroke(1.dp,Color(GooseArt.GOLD)) else null,
                                modifier=Modifier.clickable {onPick(role)}) {
                                Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=8.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    CareerIcon(role.id,28)
                                    Column(Modifier.weight(1f)) {
                                        Text(role.name,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Bold,
                                            maxLines=1,overflow=TextOverflow.Ellipsis)
                                        Text(factionLabel(role.faction),style=MaterialTheme.typography.labelSmall,
                                            color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                    TextButton(onClick=onDismiss) {Text("取消")}
                }
            }
        }
    }
}
