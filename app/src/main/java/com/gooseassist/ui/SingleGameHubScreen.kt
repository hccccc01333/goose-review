@file:Suppress("ProduceStateDoesNotAssignValue")

package com.gooseassist.ui

import androidx.compose.runtime.*
import kotlinx.coroutines.flow.combine
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gooseassist.assist.LocalRoster
import com.gooseassist.assist.ResultPlayer
import com.gooseassist.assist.AssistRuntime
import com.gooseassist.assist.GameMaps
import com.gooseassist.assist.RouteArchiveGame
import com.gooseassist.assist.ServiceLocator
import com.gooseassist.data.db.GameEntity
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class SingleGameRow(
    val game: GameEntity,
    val date: LocalDateTime,
    val roleName: String?,
    val mapName: String?,
    val rounds: Int,
    val meetings: Int,
    val hasSkills: Boolean,
    val seat:Int? = null,
    val result:Boolean? = null,
    val names:List<String> = emptyList(),
)


// Display only. A restored nickname cannot override a confirmed in-game badge.
// A candidate nickname or a matching role alone is never enough to infer a seat.
internal fun notebookSeat(saved:Int?,game:GameEntity,ownName:String?,players:List<ResultPlayer>):Int? {
    saved?.takeIf {it in 1..15}?.let {return it}
    if(game.training || game.sample || ownName.isNullOrBlank() || game.myRole==null) return null
    val row=players.singleOrNull {it.gameId==game.id && it.nickname==ownName} ?: return null
    return row.seat.takeIf {it in 1..15 && row.roleId==game.myRole}
}

internal data class NotebookArchive(
    val sessions:List<Session>, val reports:List<ReportGame>, val rows:List<SingleGameRow>
)
internal val LocalNotebook = androidx.compose.runtime.compositionLocalOf<NotebookArchive?> { null }

@Composable
internal fun rememberNotebook(training:Boolean=false):NotebookArchive? {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val repo = ServiceLocator.gameRepository
    val store = ServiceLocator.routeArchiveStore
    val sourceData by remember(repo) {
        combine(repo.games(),repo.cardTotals()) { games,totals -> games to totals }
    }.collectAsStateWithLifecycle(initialValue=null)
    val ownName by AssistRuntime.selfName.collectAsStateWithLifecycle()
    val revision by LocalRoster.revision.collectAsStateWithLifecycle()
    val snapshot by produceState<NotebookArchive?>(null,sourceData,revision,training,ownName) {
        val (games,totals) = sourceData ?: return@produceState
        value = withContext(Dispatchers.IO) {
            val source = games.filter { it.training==training && (training || !it.sample) && it.endedAt!=null }
            if(!training && source.isNotEmpty()) store.linkLegacy(source.map {RouteArchiveGame(it.id,it.startedAt)})
            val sessions = reportSessions(context,source,totals).sortedByDescending {it.game.startedAt}
            val reports = summaryGames(context,sessions,null)
            val factions = ServiceLocator.rolesRepository.all().associate { it.name to it.faction }
            val seats=context.getSharedPreferences("confirmed_game_seats",android.content.Context.MODE_PRIVATE)
            val rows = sessions.mapIndexed { index,s ->
                val info = ArchiveIndex.summary(context,s.game,store)
                val roster = runCatching { LocalRoster.read(context,s.game.id) }.getOrNull().orEmpty()
                SingleGameRow(s.game,s.date,s.role,GameMaps.find(info.mapId)?.name ?: reports[index].map,
                    maxOf(info.rounds,s.meetings,1),s.meetings,s.skills,
                    notebookSeat(seats.getInt(s.game.id.toString(),0),s.game,ownName,roster),
                    if(training)null else outcomeOf(reports[index],factions),roster.mapNotNull {it.nickname})
            }
            NotebookArchive(sessions,reports,rows)
        }
    }
    return snapshot
}
