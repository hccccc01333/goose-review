package com.gooseassist.harness.tools

import com.gooseassist.assist.MapKnowledgeCatalog
import org.json.JSONArray
import org.json.JSONObject

/** Static map/room knowledge. It never invents task points or unverified room boundaries. */
class QueryMapKnowledgeTool : GameTool {
    override val spec = ToolSpec(
        "query_map_knowledge",
        "查询七张地图的静态知识：已核定房间名称/边界、仅公开名称参考、步行格网与参考底图。可选传入归一化坐标返回已核定房间；未核定地图不返回坐标房间，也不虚构任务点或地图机关。",
        JSONObject().put("type", "object").put("additionalProperties", false)
            .put("properties", JSONObject()
                .put("map", JSONObject().put("type", "string")
                    .put("description", "地图ID或中文名，如 mother_goose_v1 / 飞船 / 地下室"))
                .put("x", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)
                    .put("description", "归一化参考坐标x，与y同时提供"))
                .put("y", JSONObject().put("type", "number").put("minimum", 0).put("maximum", 1)
                    .put("description", "归一化参考坐标y，与x同时提供")))
            .put("required", JSONArray(listOf("map"))),
    )

    override suspend fun execute(arguments: JSONObject): ToolResult {
        if (arguments.keys().asSequence().any { it !in setOf("map", "x", "y") })
            return invalid("存在不支持的参数")
        val map = MapKnowledgeCatalog.find(arguments.opt("map") as? String)
            ?: return invalid("未找到该地图，请使用七张已接入地图的ID或中文名")
        val hasX = arguments.has("x")
        val hasY = arguments.has("y")
        if (hasX != hasY) return invalid("x和y必须同时提供")
        val x = if (hasX) number(arguments, "x")?.takeIf { it in 0.0..1.0 } ?: return invalid("x必须在0—1之间") else null
        val y = if (hasY) number(arguments, "y")?.takeIf { it in 0.0..1.0 } ?: return invalid("y必须在0—1之间") else null
        val room = if (x != null && y != null) MapKnowledgeCatalog.roomAt(map.mapId, x.toFloat(), y.toFloat()) else null
        val roomStatus = when {
            x == null -> "NOT_QUERIED"
            !map.boundaryVerified -> "UNVERIFIED_BOUNDARY"
            room == null -> "OUTSIDE_OR_CORRIDOR"
            else -> "VERIFIED"
        }
        val payload = map.json().put("tool", spec.name)
            .put("queryX", x ?: JSONObject.NULL).put("queryY", y ?: JSONObject.NULL)
            .put("room", room ?: JSONObject.NULL).put("roomStatus", roomStatus)
            .put("empty", false)
        val summary = when (roomStatus) {
            "VERIFIED" -> "${map.name} · 坐标对应已核定房间：$room"
            "OUTSIDE_OR_CORRIDOR" -> "${map.name} · 该坐标不在已核定房间内（可能是走廊或未收录区域）"
            "UNVERIFIED_BOUNDARY" -> "${map.name} · 房间边界尚未核定，不能由坐标返回房间"
            else -> "${map.name} · ${map.verifiedRooms.size}个已核定房间"
        }
        return ToolResult(spec.name, true, summary, payload.toString(),
            facts = listOf(Fact("${map.name}：${map.verifiedRooms.ifEmpty { map.referenceOnlyRooms }.joinToString("、")}${if (!map.boundaryVerified) "（仅公开名称参考）" else ""}",
                FactSource.RULE)),
            empty = false)
    }

    private fun number(json: JSONObject, key: String): Double? = (json.opt(key) as? Number)?.toDouble()
        ?.takeIf { it.isFinite() }

    private fun invalid(message: String) = ToolResult(spec.name, false, message,
        JSONObject().put("tool", spec.name).put("error", "invalid_arguments").put("detail", message).toString(),
        error = "invalid_arguments")
}
