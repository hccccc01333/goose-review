package com.gooseassist.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.OnConflictStrategy
import kotlinx.coroutines.flow.Flow

@Dao
interface GameDao {
    @Insert
    suspend fun saveSource(item:ReplaySource):Long
    @Query("SELECT data FROM replay_sources WHERE gameId=:id")
    suspend fun source(id:Long):String?

    @Insert
    suspend fun insert(game: GameEntity): Long

    @Query("UPDATE games SET endedAt = :endedAt WHERE id = :id")
    suspend fun finishGame(id: Long, endedAt: Long)

    @Query("UPDATE games SET myRole = :roleId WHERE id = :id")
    suspend fun setMyRole(id: Long, roleId: String?)

    @Query("UPDATE games SET myRole = :roleId WHERE id = :id AND (myRole IS NULL OR myRole = '')")
    suspend fun fillMyRole(id: Long, roleId: String): Int

    @Query("UPDATE games SET playerCount = :count WHERE id = :id")
    suspend fun setPlayerCount(id: Long, count: Int)

    @Query("UPDATE games SET training = :training WHERE id = :id")
    suspend fun setTraining(id: Long, training: Boolean)

    @Query("UPDATE games SET training = :training, sample = :sample WHERE id = :id")
    suspend fun setKind(id: Long, training: Boolean, sample: Boolean)

    /** 冷启动时恢复上次未归档的对局 */
    @Query("SELECT * FROM games WHERE endedAt IS NULL ORDER BY startedAt DESC LIMIT 1")
    suspend fun latestUnfinished(): GameEntity?

    @Query("DELETE FROM games WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM games ORDER BY startedAt DESC")
    fun allGames(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games WHERE id = :id")
    fun gameById(id: Long): Flow<GameEntity?>
}

@Dao
interface PlayerDao {
    @Insert
    suspend fun insert(player: PlayerEntity): Long

    @Query("DELETE FROM players WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM players WHERE gameId = :gameId")
    suspend fun deleteAllOf(gameId: Long)

    @Query("UPDATE players SET mark = :mark WHERE id = :id")
    suspend fun setMark(id: Long, mark: Int)

    @Query("UPDATE players SET isAlive = :alive WHERE id = :id")
    suspend fun setAlive(id: Long, alive: Boolean)

    @Query("SELECT * FROM players WHERE gameId = :gameId ORDER BY slot")
    fun playersOf(gameId: Long): Flow<List<PlayerEntity>>

    @Query("SELECT COUNT(*) FROM players WHERE gameId = :gameId")
    suspend fun countOf(gameId: Long): Int
}

data class GameTotals(val gameId:Long,val meetings:Int,val hasSkills:Int)

@Dao
interface EventDao {
    @Query("SELECT MAX(wallClock) FROM events WHERE gameId=:id")
    suspend fun lastRecordedAt(id:Long):Long?

    @Query("""SELECT gameId, COUNT(DISTINCT CASE WHEN type='MEETING_START' THEN roundIndex END) AS meetings,
        MAX(CASE WHEN note LIKE '【出刀】%' OR instr(note,'@role-intel:')>0 THEN 1 ELSE 0 END) AS hasSkills
        FROM events GROUP BY gameId""")
    fun cardTotals(): Flow<List<GameTotals>>

    @Query("SELECT DISTINCT gameId FROM events WHERE type = 'MEETING_START'")
    fun meetingGameIds(): Flow<List<Long>>

    @Query("SELECT DISTINCT gameId FROM events WHERE note LIKE '%单人训练%' OR note LIKE '%大白鹅玩家%' OR note LIKE '%鸭子玩家%'")
    suspend fun trainingEvidenceGameIds(): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: EventEntity): Long

    @Query("SELECT * FROM events WHERE gameId = :gameId ORDER BY id")
    fun eventsOf(gameId: Long): Flow<List<EventEntity>>

    @Query("DELETE FROM events WHERE gameId = :gameId")
    suspend fun deleteAllOf(gameId: Long)

    @Query("SELECT COUNT(*) FROM events WHERE gameId = :gameId")
    suspend fun countOf(gameId: Long): Int
}
