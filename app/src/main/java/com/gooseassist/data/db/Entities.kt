package com.gooseassist.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Index

/** 对局 */
@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    /** null 表示进行中 */
    val endedAt: Long? = null,
    /** 我的角色 id（roles.json） */
    val myRole: String? = null,
    val playerCount: Int = 0,
    /** true = 单人训练；false = 非训练（真实对局或未确认，由 sample 区分） */
    val training: Boolean = false,
    /** true = 未确认（没有局内截图/身份框证据，不进入真实对局统计）；字段名沿用旧库的 sample */
    val sample: Boolean = false,
)

/** 对局中的玩家记本 */
@Entity(tableName = "players")
data class PlayerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gameId: Long,
    /** 座位序号，决定默认颜色 */
    val slot: Int,
    val name: String,
    /** 见 GameRepository.PLAYER_COLORS */
    val colorIndex: Int,
    /** PlayerMark.ordinal */
    val mark: Int = 0,
    val isAlive: Boolean = true,
)

/** 对局事件。id 是数据库写入序号，业务发生时间使用 roundIndex / offsetMs / wallClock。 */
@Entity(tableName = "events", indices = [
    Index(value = ["gameId", "sourceEventId"], unique = true),
    Index(value = ["gameId", "roundIndex", "offsetMs"]),
])
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val gameId: Long,
    /** EventType.name */
    val type: String,
    val roundIndex: Int,
    /** 本回合内相对时间戳（毫秒） */
    val offsetMs: Long,
    val wallClock: Long,
    val note: String,
    /** Null keeps every v1 row intact, including identical historical observations. */
    val sourceEventId: String? = null,
)

@Entity(tableName = "replay_sources", foreignKeys = [androidx.room.ForeignKey(
    entity=GameEntity::class, parentColumns=["id"], childColumns=["gameId"],
    onDelete=androidx.room.ForeignKey.CASCADE)])
data class ReplaySource(@PrimaryKey val gameId:Long,val data:String)
