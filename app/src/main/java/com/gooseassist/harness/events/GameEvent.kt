package com.gooseassist.harness.events

import com.gooseassist.harness.common.EvidenceSource
import org.json.JSONObject

/**
 * 统一游戏事件协议：所有游戏（或同一游戏的适配器）都通过它进入 World State 与 Memory。
 * data 只放结构化小字段（区域、玩家、角色 id 等），完整文本仍在 note 里。
 */
enum class GameEventKind(val label: String) {
    GAME_START("开局"),
    ROUND_START("新回合"),
    MEETING_START("会议开始"),
    MEETING_END("会议结束"),
    GAME_END("对局结束"),
    ROOM_CHANGE("途经"),
    ENCOUNTER("相遇"),
    ENCOUNTER_LEFT("离开"),
    BODY_FOUND("尸体"),
    ROLE_DETECTED("角色识别"),
    ROLE_REVEALED("身份揭示"),
    SPEECH("发言"),
    TRANSCRIPT("发言内容"),
    MANUAL_NOTE("记录"),
    OBSERVATION("观察"),
}

data class GameEvent(
    val id: String,
    val gameId: Long?,
    val kind: GameEventKind,
    /** 回合序号，从 1 开始；0 表示与回合无关。 */
    val round: Int,
    val offsetMs: Long,
    val wallClock: Long,
    val note: String,
    val source: EvidenceSource = EvidenceSource.OBSERVED,
    val confidence: Float? = null,
    val data: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject {
        val payload = JSONObject()
        data.forEach { (key, value) -> payload.put(key, value) }
        return JSONObject()
            .put("id", id)
            .put("gameId", gameId ?: JSONObject.NULL)
            .put("kind", kind.name)
            .put("round", round)
            .put("offsetMs", offsetMs)
            .put("wallClock", wallClock)
            .put("note", note)
            .put("source", source.name)
            .put("confidence", confidence?.toDouble() ?: JSONObject.NULL)
            .put("data", payload)
    }

    companion object {
        fun fromJson(json: JSONObject): GameEvent? {
            val id = json.optString("id")
            val kind = GameEventKind.entries.firstOrNull { it.name == json.optString("kind") } ?: return null
            if (id.isBlank()) return null
            val source = EvidenceSource.entries.firstOrNull { it.name == json.optString("source") }
                ?: EvidenceSource.OBSERVED
            val dataJson = json.optJSONObject("data") ?: JSONObject()
            val data = buildMap {
                dataJson.keys().forEach { key -> put(key, dataJson.optString(key)) }
            }
            return GameEvent(
                id = id,
                gameId = if (json.has("gameId") && !json.isNull("gameId")) json.optLong("gameId") else null,
                kind = kind,
                round = json.optInt("round", 0),
                offsetMs = json.optLong("offsetMs", 0L),
                wallClock = json.optLong("wallClock", 0L),
                note = json.optString("note"),
                source = source,
                confidence = if (json.has("confidence") && !json.isNull("confidence")) {
                    json.optDouble("confidence").toFloat()
                } else {
                    null
                },
                data = data,
            )
        }
    }
}
