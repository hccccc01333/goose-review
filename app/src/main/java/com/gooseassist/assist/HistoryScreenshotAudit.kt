package com.gooseassist.assist

import android.content.Context
import com.gooseassist.data.db.GameEntity
import com.gooseassist.data.repo.GameKind
import com.gooseassist.data.repo.GameRepository
import com.gooseassist.data.repo.gameKind
import kotlinx.coroutines.flow.first

/**
 * 2026-12-19 历史局内截图审计（只跑一次）。
 *
 * 这次审计逐张看了当前设备落盘的局内截图，结论是：
 * - 194、237 的截图顶部是「单人训练模式下进度条会实时增加」，应为单人训练；
 * - 有正常局内截图的真实对局只有 213、235、238；
 * - 其余没有局内截图证据的局（包括原来按 60 秒规则误判的 146 局）归为未确认；
 * - 从截图右侧身份框补回 185=鸭子、186=刺客。
 *
 * 用这 6 局的开局时间戳做数据集签名，避免在别的数据上误套用这份人工审计。
 */
internal object HistoryScreenshotAudit {
    private const val PREFS = "history_screenshot_audit"
    private const val DONE_KEY = "v2"

    private val datasetSignature = mapOf(
        194L to 1796532341791L,
        213L to 1796809117109L,
        235L to 1797142892280L,
        238L to 1797343466974L,
    )
    private val trainingOverrides = setOf(194L, 237L)
    private val confirmedReal = setOf(213L, 235L, 238L)
    private val roleOverrides = listOf(
        Triple(185L, 1796205600940L, "duck"),
        Triple(186L, 1796212901638L, "assassin"),
    )

    suspend fun runOnce(context: Context, repo: GameRepository) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE_KEY, false)) return

        val games = repo.games().first()
        val byId = games.associateBy { it.id }
        if (datasetSignature.any { (id, startedAt) -> byId[id]?.startedAt != startedAt }) return

        val trainingIds = games.filter { it.training }.mapTo(mutableSetOf()) { it.id }.apply {
            addAll(trainingOverrides)
        }
        val audited = auditedKinds(games, trainingIds, confirmedReal)
        audited.forEach { (id, kind) ->
            if (byId[id]?.gameKind() != kind) repo.setKind(id, kind)
        }

        roleOverrides.forEach { (gameId, startedAt, roleId) ->
            if (byId[gameId]?.startedAt == startedAt && byId[gameId]?.myRole.isNullOrBlank()) {
                repo.setMyRole(gameId, roleId)
            }
        }
        prefs.edit().putBoolean(DONE_KEY, true).apply()
    }

    /** 只重判已结束的对局；没有训练证据的局只有在截图确认过角色/正常画面时才判真实。 */
    internal fun auditedKinds(
        games: List<GameEntity>,
        trainingIds: Set<Long>,
        confirmedReal: Set<Long>,
    ): Map<Long, GameKind> = games.filter { it.endedAt != null }.associate { game ->
        game.id to when {
            game.id in trainingIds -> GameKind.TRAINING
            game.id in confirmedReal -> GameKind.REAL
            else -> GameKind.UNCONFIRMED
        }
    }
}
