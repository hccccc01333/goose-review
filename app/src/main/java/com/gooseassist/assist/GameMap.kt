package com.gooseassist.assist

/** Persist the coordinate system with every point. Unknown maps have no ship-room fallback. */
data class GameMap(val id: String,val name: String,val referenceAsset: String,val maskAsset: String?=null)

object GameMaps {
    const val SHIP="mother_goose_v1"
    const val UNKNOWN="unknown"
    val all=listOf(
        GameMap(SHIP,"老妈鹅飞船","vision/mother_goose_reference_v2.png","vision/mother_goose_mask_v2.png"),
        GameMap("basement_v1","地下室","vision/maps/basement_v1.png"),
        GameMap("mallard_v1","马拉德庄园","vision/maps/mallard_v1.png"),
        GameMap("goosechapel_v1","鹅教堂","vision/maps/goosechapel_v1.png"),
        GameMap("jungle_v1","丛林神殿","vision/maps/jungle_v1.png"),
        GameMap("desert_v1","古代沙漠","vision/maps/desert_v1.png"),
        GameMap("bloodhaven_v1","暮色港湾","vision/maps/bloodhaven_v1.png")
    )
    fun find(id: String?)=all.firstOrNull {it.id==id}
    /** 严格区域：只返回已核定的房间多边形（飞船可返回“走廊”）。用于锚点/定位可靠性判断。 */
    fun area(mapId: String,x: Float,y: Float): String? =
        if(mapId==SHIP)ShipRooms.area(x,y) else MapRooms.area(mapId,x,y)
    /** A named room only; the ship's corridor fallback is not evidence of a verified location. */
    fun namedArea(mapId: String,x: Float,y: Float): String? =
        if(mapId==SHIP)ShipRooms.namedArea(x,y) else MapRooms.area(mapId,x,y)
    /**
     * 展示用地点：七张地图都给出具体区域名。优先已核定多边形，其次用公开客户端区域中心
     * 做最近归属；飞船走廊仍显示为“走廊”。不会影响上面的定位可靠性判断。
     */
    fun displayArea(mapId: String,x: Float,y: Float): String? = when(mapId) {
        SHIP -> ShipRooms.area(x,y) ?: AreaAtlas.nearest(mapId,x,y)
        UNKNOWN -> null
        else -> MapRooms.area(mapId,x,y) ?: AreaAtlas.nearest(mapId,x,y)
    }
    fun displayNamedArea(mapId: String,x: Float,y: Float): String? = displayArea(mapId,x,y)
    /** A corrupt or mixed coordinate system must not silently select the first map. */
    fun forRound(points: List<RoutePoint>): GameMap? = points.map {it.mapId}.distinct().singleOrNull()?.let(::find)
}
