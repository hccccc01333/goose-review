package com.gooseassist.assist

import android.content.Context
import com.gooseassist.data.db.GameEntity
import com.gooseassist.data.repo.GameKind
import com.gooseassist.data.repo.GameRepository
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.regex.Pattern

/**
 * 历史单人训练回填。
 *
 * 以前的版本没有保存对局模式。这里只使用当前设备里已经落盘的屏幕 OCR
 * （files/debug_sessions/<capture>/frames.jsonl）与事件笔记做一次识别：
 * - 画面文字里出现「单人训练」；
 * - 训练局固定玩家名「大白鹅玩家」「鸭子玩家」。
 *
 * 只跑一次；之后的对局由实时 OCR 自动判断，用户也可以在单局页手动改。
 */
internal object TrainingHistoryBackfill {
    private const val PREFS = "training_history_backfill"
    private const val DONE_KEY = "v2"

    private val markers = listOf("单人训练", "大白鹅玩家", "鸭子玩家")
    private val wallClockPattern: Pattern = Pattern.compile("\"wallClock\"\\s*:\\s*(\\d+)")
    private const val PRE_GAME_WINDOW_MS = 60_000L

    suspend fun runOnce(context: Context, repo: GameRepository) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(DONE_KEY, false)) return

        val games = repo.games().first()
        val evidenceIds = mutableSetOf<Long>()
        evidenceIds.addAll(repo.trainingEvidenceGameIds())
        evidenceIds.addAll(scanDebugSessions(context, games))

        val knownIds = games.mapTo(mutableSetOf()) { it.id }
        val trainingIds = linkedSetOf<Long>().apply {
            addAll(evidenceIds)
            addAll(games.filter { it.training }.map { it.id })
            retainAll(knownIds)
        }
        trainingIds.forEach { repo.setKind(it, GameKind.TRAINING) }
        prefs.edit().putBoolean(DONE_KEY, true).apply()
    }

    private fun scanDebugSessions(context: Context, games: List<GameEntity>): Set<Long> {
        val debugDir = File(context.filesDir, "debug_sessions")
        if (!debugDir.isDirectory) return emptySet()

        val times = linkedSetOf<Long>()
        debugDir.listFiles().orEmpty().forEach { session ->
            val frames = File(session, "frames.jsonl")
            if (!frames.isFile) return@forEach
            runCatching {
                frames.useLines { lines ->
                    lines.forEach { line ->
                        if (markers.any { it in line }) {
                            val matcher = wallClockPattern.matcher(line)
                            if (matcher.find()) matcher.group(1)?.toLongOrNull()?.let(times::add)
                        }
                    }
                }
            }
        }
        return trainingGamesForTimes(games, times)
    }

    /**
     * 把证据时刻映射到同一时刻正在进行的对局；如果证据落在开局前 60 秒内，
     * 则映射到紧接着开始的那一局（训练入口文字通常出现在开局前）。
     */
    internal fun trainingGamesForTimes(games: List<GameEntity>, times: Iterable<Long>): Set<Long> {
        val ended = games.filter { it.endedAt != null }.sortedBy { it.startedAt }
        if (ended.isEmpty()) return emptySet()

        val ids = linkedSetOf<Long>()
        for (time in times) {
            val active = ended.lastOrNull {
                it.startedAt <= time && (it.endedAt ?: Long.MAX_VALUE) >= time
            }
            if (active != null) {
                ids += active.id
                continue
            }
            val upcoming = ended.firstOrNull {
                it.startedAt > time && it.startedAt - time <= PRE_GAME_WINDOW_MS
            }
            if (upcoming != null) ids += upcoming.id
        }
        return ids
    }
}
