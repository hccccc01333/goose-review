package com.gooseassist.game.goose

import com.gooseassist.detect.Phase
import com.gooseassist.harness.runtime.LocalGameQuery
import org.json.JSONObject

/** Interaction policy belongs to the game pack, not to a generic chat screen. */
object GooseInteractions {
    fun queries(phase: Phase, roleId: String?): List<LocalGameQuery> {
        if (phase == Phase.IDLE) return emptyList()
        val queries = mutableListOf<LocalGameQuery>()
        if (phase != Phase.ROUND) queries += LocalGameQuery("brief", "整理本轮摘要", "query_meeting_brief")
        roleQuery(phase, roleId)?.let { queries += it }
        queries += LocalGameQuery("events", "查相遇与事件", "query_timeline")
        queries += LocalGameQuery("route", "查本轮经过", "query_route")
        queries += LocalGameQuery("skills", "查技能记录", "query_role_intel")
        return queries
    }

    /** Real tools only: the same role descriptor drives App shortcuts and the in-game panel. */
    fun roleQuery(phase: Phase, roleId: String?): LocalGameQuery? {
        if (phase == Phase.IDLE) return null
        return when (roleId) {
            "detector", "awaken_detector" -> LocalGameQuery("scan", "查探测快照", "query_scan_comparison")
            "engineer" -> LocalGameQuery("engineer", "查破坏与红圈", "query_engineer_events")
            "tracker" -> if (phase != Phase.ROUND) LocalGameQuery("tracker", "推断跟踪路线", "query_tracker_route")
                else roleRecords(roleId, "查跟踪方位")
            "medium" -> roleRecords(roleId, "查通灵人数")
            "mortician" -> roleRecords(roleId, "查验尸结果")
            "detective" -> roleRecords(roleId, "查侦探记录")
            "birdwatcher" -> roleRecords(roleId, "查特殊视野")
            else -> null
        }
    }

    private fun roleRecords(role: String, title: String) = LocalGameQuery(role, title, "query_role_intel",
        JSONObject().put("roleId", role).toString())

    fun featureOrder(phase: Phase, roleId: String?): List<String> {
        val role = when (roleId) {
            "detector", "awaken_detector" -> "scan"
            "engineer" -> "engineer"
            "tracker", "medium", "mortician", "detective", "birdwatcher" -> "skills"
            else -> null
        }
        val preferred = if (phase == Phase.MEETING) listOfNotNull("brief", role, "marks", "route")
            else listOfNotNull(role, "encounter", "cd", "marks")
        return (preferred + listOf("encounter", "body", "kill", "skills", "cd", "marks", "route", "brief", "scan", "engineer", "ai")).distinct()
    }

    fun toolLabel(name: String): String = when (name) {
        "query_route" -> "路线采样"
        "query_timeline" -> "事件时间轴"
        "query_meeting_brief" -> "会议摘要"
        "query_player_evidence" -> "玩家证据"
        "query_role_intel" -> "技能情报"
        "query_tracker_route" -> "跟踪路线推断"
        "query_skill_cooldowns" -> "技能冷却"
        "query_engineer_events" -> "破坏与红圈"
        "query_scan_comparison" -> "探测快照"
        "query_player_claims" -> "玩家陈述"
        "query_skill_opportunities" -> "技能信息机会"
        "query_role_knowledge" -> "角色机制"
        "query_map_knowledge" -> "地图知识"
        else -> "对局工具"
    }
}
