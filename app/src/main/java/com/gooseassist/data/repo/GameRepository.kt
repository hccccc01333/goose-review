package com.gooseassist.data.repo

import androidx.compose.ui.graphics.Color
import com.gooseassist.data.db.AppDatabase
import com.gooseassist.data.db.EventEntity
import com.gooseassist.data.db.GameEntity
import com.gooseassist.data.db.PlayerEntity
import kotlinx.coroutines.flow.MutableStateFlow

/** 玩家标记 */
enum class PlayerMark(val label: String, val color: Color) {
    NONE("未知", Color(0xFF9E9E9E)),
    ALLY("互证", Color(0xFF2E7D32)),
    SUSPECT("怀疑", Color(0xFFF9A825)),
    ACCUSED("查杀", Color(0xFFC62828)),
    OUT("出局", Color(0xFF616161)),
}

/** 对局的三种性质：真实对局、单人训练、未确认（没有局内截图/身份框证据）。 */
enum class GameKind(val label: String, val training: Boolean, val sample: Boolean) {
    REAL("真实对局", false, false),
    TRAINING("单人训练", true, false),
    UNCONFIRMED("未确认", false, true),
}

fun GameEntity.gameKind(): GameKind = when {
    training -> GameKind.TRAINING
    sample -> GameKind.UNCONFIRMED
    else -> GameKind.REAL
}

/**
 * 对局数据仓库：当前对局生命周期 + 事件/玩家读写。
 */
class GameRepository(db: AppDatabase, private val forgetRoster:(Long)->Unit = {}) {

    private val gameDao = db.gameDao()
    private val playerDao = db.playerDao()
    private val eventDao = db.eventDao()

    /** 当前进行中的对局 id（null = 无） */
    val currentGameId = MutableStateFlow<Long?>(null)

    /** 进程重启后恢复未归档的对局；已有当前对局时不覆盖 */
    suspend fun restoreCurrentGame() {
        if (currentGameId.value == null) {
            // A new match may have started while the Room query was suspended.
            val restored=gameDao.latestUnfinished()?.id
            currentGameId.compareAndSet(null,restored)
        }
    }

    suspend fun startGame(training: Boolean = false): Long {
        // 若有未结束的对局，先归档
        currentGameId.value?.let {
            val end = System.currentTimeMillis()
            gameDao.finishGame(it, end)
        }
        val id = gameDao.insert(GameEntity(startedAt = System.currentTimeMillis(), training = training))
        currentGameId.value = id
        return id
    }

    suspend fun finishGame(gameId: Long) {
        val end = System.currentTimeMillis()
        gameDao.finishGame(gameId, end)
        if (currentGameId.value == gameId) currentGameId.value = null
    }

    /** 删除对局及其全部玩家和事件（历史页使用） */
    suspend fun deleteGame(gameId: Long) {
        playerDao.deleteAllOf(gameId)
        eventDao.deleteAllOf(gameId)
        gameDao.delete(gameId)
        forgetRoster(gameId)
        if (currentGameId.value == gameId) currentGameId.value = null
    }

    suspend fun addEvent(gameId: Long, type: String, roundIndex: Int, offsetMs: Long, wallClock: Long, note: String,
        sourceEventId: String? = null) {
        eventDao.insert(
            EventEntity(
                gameId = gameId,
                type = type,
                roundIndex = roundIndex,
                offsetMs = offsetMs,
                wallClock = wallClock,
                note = note,
                sourceEventId = sourceEventId,
            ),
        )
    }

    suspend fun fillMyRole(gameId:Long, roleId:String) = gameDao.fillMyRole(gameId,roleId)
    suspend fun setMyRole(gameId: Long, roleId: String?) = gameDao.setMyRole(gameId, roleId)

    suspend fun setTraining(gameId: Long, training: Boolean) = gameDao.setKind(gameId, training, false)

    suspend fun setKind(gameId: Long, kind: GameKind) = gameDao.setKind(gameId, kind.training, kind.sample)

    suspend fun trainingEvidenceGameIds(): List<Long> = eventDao.trainingEvidenceGameIds()

    suspend fun addPlayer(gameId: Long, name: String): Int {
        val slot = playerDao.countOf(gameId)
        playerDao.insert(
            PlayerEntity(
                gameId = gameId,
                slot = slot,
                name = name,
                colorIndex = slot % PLAYER_COLORS.size,
            ),
        )
        gameDao.setPlayerCount(gameId, slot + 1)
        return slot
    }

    suspend fun deletePlayer(gameId: Long, playerId: Long) {
        playerDao.delete(playerId)
        gameDao.setPlayerCount(gameId, playerDao.countOf(gameId))
    }

    suspend fun setMark(playerId: Long, mark: PlayerMark) = playerDao.setMark(playerId, mark.ordinal)

    suspend fun setAlive(playerId: Long, alive: Boolean) = playerDao.setAlive(playerId, alive)

    fun cardTotals() = eventDao.cardTotals()
    fun meetingGameIds() = eventDao.meetingGameIds()
    fun eventsOf(gameId: Long) = eventDao.eventsOf(gameId)

    fun playersOf(gameId: Long) = playerDao.playersOf(gameId)

    fun games() = gameDao.allGames()

    fun gameById(gameId: Long) = gameDao.gameById(gameId)

    companion object {
        /** 玩家颜色盘（近似鹅鸭杀常用色） */
        val PLAYER_COLORS = listOf(
            0xFFE53935, 0xFF1E88E5, 0xFF43A047, 0xFFFDD835,
            0xFF8E24AA, 0xFFFB8C00, 0xFF00ACC1, 0xFFD81B60,
            0xFF5E35B1, 0xFF7CB342, 0xFFFF7043, 0xFF26C6DA,
            0xFFEC407A, 0xFF9CCC65, 0xFFFFB300, 0xFF6D4C41,
        )
    }
}
