package com.gooseassist.data

/** 房间锚点使用整屏归一化坐标（0~1），直接对应 2560×1600 横屏布局。 */
data class MapRoom(
    val id: String,
    val name: String,
    val x: Float,
    val y: Float,
    val neighbors: Set<String>,
)

object MotherGooseMap {

    val rooms: List<MapRoom> = listOf(
        MapRoom("engine", "发动机", 0.235f, 0.535f, setOf("reactor", "security")),
        MapRoom("reactor", "反应器", 0.335f, 0.535f, setOf("engine", "prison", "cafeteria")),
        MapRoom("security", "保安室", 0.350f, 0.440f, setOf("engine", "medbay")),
        MapRoom("prison", "监狱", 0.365f, 0.590f, setOf("reactor", "cafeteria")),
        MapRoom("cafeteria", "食堂", 0.450f, 0.600f, setOf("reactor", "prison", "hatchery", "admin", "storage")),
        MapRoom("hatchery", "孵化室", 0.435f, 0.755f, setOf("cafeteria", "cargo")),
        MapRoom("medbay", "医疗室", 0.500f, 0.455f, setOf("security", "weapons", "admin")),
        MapRoom("weapons", "武器房", 0.590f, 0.455f, setOf("medbay", "comms", "storage")),
        MapRoom("admin", "娱乐室", 0.545f, 0.565f, setOf("cafeteria", "medbay", "storage")),
        MapRoom("storage", "储物间", 0.645f, 0.585f, setOf("cafeteria", "admin", "weapons", "comms", "cargo")),
        MapRoom("comms", "通讯间", 0.725f, 0.565f, setOf("storage", "weapons", "bridge")),
        MapRoom("bridge", "舰桥", 0.810f, 0.555f, setOf("comms")),
        MapRoom("electrical", "电机室", 0.410f, 0.315f, setOf("dorm", "security")),
        MapRoom("dorm", "船员宿舍", 0.535f, 0.270f, setOf("electrical", "pond", "showers")),
        MapRoom("pond", "池塘", 0.535f, 0.210f, setOf("dorm")),
        MapRoom("showers", "淋浴室", 0.595f, 0.235f, setOf("dorm")),
        MapRoom("cargo", "货舱", 0.705f, 0.755f, setOf("hatchery", "storage")),
        MapRoom("corridor", "走廊", 0.485f, 0.680f, setOf("cafeteria", "admin", "medbay", "weapons", "storage")),
    )

    private val byName = rooms.associateBy { it.name }
    private val byId = rooms.associateBy { it.id }

    fun room(name: String?): MapRoom? = name?.let { byName[it.trim()] }

    fun anchor(name: String?): Pair<Float, Float>? = room(name)?.let { it.x to it.y }

    fun isAdjacent(from: String, to: String): Boolean {
        if (from == to) return true
        val room = byId[from] ?: byName[from] ?: return false
        return to in room.neighbors || byId[to]?.let { to in room.neighbors } == true
    }
}
