package com.gooseassist.assist

import org.json.JSONArray
import org.json.JSONObject

/**
 * Static map knowledge. Only room boundaries that were actually checked are usable for
 * point-to-room lookup; public name references without verified boundaries stay labelled.
 */
data class MapKnowledge(
    val mapId: String,
    val name: String,
    val referenceAsset: String,
    val walkGridAsset: String,
    val verifiedRooms: List<String>,
    val referenceOnlyRooms: List<String>,
    val labels: List<Pair<String, Pair<Float, Float>>>,
    val boundaryVerified: Boolean,
    val notes: String,
) {
    fun json(): JSONObject = JSONObject()
        .put("mapId", mapId).put("name", name)
        .put("referenceAsset", referenceAsset).put("walkGridAsset", walkGridAsset)
        .put("boundaryVerified", boundaryVerified)
        .put("verifiedRoomCount", verifiedRooms.size)
        .put("verifiedRooms", JSONArray(verifiedRooms))
        .put("referenceOnlyRooms", JSONArray(referenceOnlyRooms))
        .put("notes", notes)
        .put("limits", "未核定边界的地图只提供公开房间名称参考，不返回坐标房间；任务点、公共报警点、地图机关和楼层连接尚未接入。")
}

object MapKnowledgeCatalog {
    private val referenceOnlyRooms = mapOf(
        "mallard_v1" to listOf("图书馆", "书房", "饭厅", "西翼", "东翼"),
        "desert_v1" to listOf("金字塔", "花园", "鹅蛋庙"),
        "bloodhaven_v1" to listOf("犯罪小巷", "太平间", "药剂师", "医院", "教堂", "公墓"),
    )

    fun all(): List<MapKnowledge> = GameMaps.all.map { map ->
        val verified = when (map.id) {
            GameMaps.SHIP -> ShipRooms.names
            else -> MapRooms.verifiedNames(map.id)
        }
        MapKnowledge(
            mapId = map.id,
            name = map.name,
            referenceAsset = map.referenceAsset,
            walkGridAsset = "vision/navigation/${map.id}.walk",
            verifiedRooms = verified,
            referenceOnlyRooms = referenceOnlyRooms[map.id].orEmpty(),
            labels = MapRooms.labels(map.id),
            boundaryVerified = verified.isNotEmpty(),
            notes = when {
                map.id == GameMaps.SHIP -> "房间多边形已核定；走廊是不属于具体房间的剩余区域。"
                verified.isNotEmpty() -> "房间边界来自公开 checkmap，并用留存帧核对；未收录区域保持未知。"
                AreaAtlas.anchors(map.id).isNotEmpty() -> "公开房间名称可作展示参考；已接入公开区域中心用于显示地点名，精确边界和任务点仍待核定。"
                else -> "公开房间名称可作参考，但边界和任务点尚未核定；不能用这些名称反向生成坐标房间。"
            },
        )
    }

    fun find(query: String?): MapKnowledge? {
        val value = query?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return all().firstOrNull { it.mapId == value || it.name == value }
            ?: all().firstOrNull { value in it.name || it.name in value }
    }

    /** Null means the map boundary is not verified or the point is not inside a known room. */
    fun roomAt(mapId: String, x: Float, y: Float): String? {
        if (mapId !in GameMaps.all.map { it.id }) return null
        if (x !in 0f..1f || y !in 0f..1f) return null
        if (mapId != GameMaps.SHIP && !MapRooms.hasVerifiedRooms(mapId)) return null
        return GameMaps.area(mapId, x, y)
    }
}
