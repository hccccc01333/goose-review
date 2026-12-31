package com.gooseassist.assist

/** 已人工核定的非飞船房间表。未收录的地图/区域返回 null，绝不回退到飞船房间名。 */
object MapRooms {
    fun area(mapId: String,x: Float,y: Float): String? = when(mapId) {
        "basement_v1" -> BasementRooms.area(x,y)
        "goosechapel_v1" -> GoosechapelRooms.area(x,y)
        "jungle_v1" -> JungleRooms.area(x,y)
        else -> null
    }
    fun verifiedNames(mapId: String): List<String> = when(mapId) {
        "basement_v1" -> BasementRooms.names
        "goosechapel_v1" -> GoosechapelRooms.names
        "jungle_v1" -> JungleRooms.names
        else -> emptyList()
    }
    fun labels(mapId: String): List<Pair<String,Pair<Float,Float>>> = when(mapId) {
        "basement_v1" -> BasementRooms.labels
        "goosechapel_v1" -> GoosechapelRooms.labels
        "jungle_v1" -> JungleRooms.labels
        else -> AreaAtlas.labels(mapId)
    }
    fun hasVerifiedRooms(mapId: String)=verifiedNames(mapId).isNotEmpty()
}
