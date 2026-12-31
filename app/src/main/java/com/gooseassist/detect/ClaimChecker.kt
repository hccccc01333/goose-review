package com.gooseassist.detect

import com.gooseassist.data.GameAreas

/** 会议发言核对所需的客观证据：红点按区域计数 + 主视角目击 */
data class ClaimEvidence(
    val areaCounts: Map<String, Int> = emptyMap(),
    val encounters: List<Encounter> = emptyList(),
    /** 发言人及其已累积确认的匿名红点（置信度不足时为空，不做交叉核对） */
    val speaker: String? = null,
    val identityBySpeaker: Map<String, String> = emptyMap(),
    val dotPaths: Map<String, List<MapDot>> = emptyMap(),
)

/**
 * 会议说谎检测（规则版）：把发言里的「某区域有几个人」与红点快照、
 * 目击记录对照，列出可复核的矛盾点，而不是直接判定谁说谎。
 */
object ClaimChecker {

    private val COUNT = Regex("([0-9一二三四五六七八九十]{1,3})\\s*(个|名)?\\s*人")
    private val CN_NUMBER = mapOf(
        "一" to 1, "二" to 2, "两" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10,
    )

    fun check(claim: String, evidence: ClaimEvidence): List<String> {
        val areas = GameAreas.ALL.filter { it in claim }
        if (areas.isEmpty()) return emptyList()

        val issues = mutableListOf<String>()
        val claimed = COUNT.find(claim)?.let { match ->
            match.groupValues[1].toIntOrNull() ?: CN_NUMBER[match.groupValues[1]]
        }
        if (claimed != null) {
            areas.forEach { area ->
                val observed = evidence.areaCounts[area]
                if (observed != null && observed != claimed) {
                    issues += "「$area 有 $claimed 人」与红点不符：快照显示 $observed 个"
                }
            }
        }
        // 「只有我一个人」类说法：同区域同时段有目击到别人即矛盾
        if ("只有我" in claim || "就我一个" in claim) {
            areas.forEach { area ->
                val others = evidence.encounters.filter { it.area == area }
                if (others.isNotEmpty()) {
                    issues += "「$area 只有我」与目击不符：同区域见过 ${others.joinToString("、") { it.name }}"
                }
            }
        }
        // 高置信度身份的红点轨迹可以核对「我一直在某地」这类说法
        val speakerId = evidence.speaker?.let { evidence.identityBySpeaker[it] }
        if (speakerId != null && "一直" in claim) {
            val visited = evidence.dotPaths[speakerId].orEmpty().map { it.area }.toSet()
            val elsewhere = visited - areas.toSet()
            if (elsewhere.isNotEmpty()) {
                issues += "「${evidence.speaker} 声称一直在 ${areas.joinToString("/")}」但对应红点还去过：${elsewhere.joinToString("、")}"
            }
        }
        return issues
    }
}
