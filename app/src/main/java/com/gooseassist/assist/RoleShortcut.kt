package com.gooseassist.assist

internal data class RoleShortcut(val id:String,val title:String,val hint:String) {
    fun accepts(row:PreparedRecord,role:String?)=when(id) {
        "kill" -> row.category=="kill"
        "encounter" -> row.category=="encounter" && row.title.startsWith("特殊视野")
        else -> row.intel?.roleId==role && row.intel!=null
    }
}

internal fun roleShortcut(role:String?)=when(role) {
    "tracker" -> RoleShortcut("tracker","跟踪方位","标记目标后，查看方位线和推测路线")
    "engineer" -> RoleShortcut("engineer","破坏范围","紧急任务时打开地图，记录红圈")
    "detective" -> RoleShortcut("detective","侦探查验","查验后显示号码和结果")
    "medium" -> RoleShortcut("medium","通灵结果","使用技能后查看死亡人数变化")
    "mortician" -> RoleShortcut("mortician","验尸结果","验尸后查看号码和公开身份")
    "detector","awaken_detector" -> RoleShortcut("scan","探测记录","使用技能后查看探测标记")
    "birdwatcher" -> RoleShortcut("encounter","观鸟目击","查看本轮相遇和特殊视野目击")
    "sheriff","vigilante","falcon" -> RoleShortcut("kill","出刀记录","查看本轮出刀时间和对象")
    else -> null
}
