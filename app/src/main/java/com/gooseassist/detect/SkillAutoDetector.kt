package com.gooseassist.detect

/**
 * 角色技能自动检测：OCR 文本里出现该角色技能的画面提示词时，
 * 自动记一次技能使用（含区域），连续多次自动连成轨迹。
 */
object SkillAutoDetector {

    private val keywords: Map<String, List<String>> = mapOf(
        "detector" to listOf("扫描", "雷达", "探测"),
        "awaken_detector" to listOf("扫描", "雷达", "探测"),
        "tracker" to listOf("跟踪", "箭头", "脚印"),
        "engineer" to listOf("红圈", "破坏", "管道"),
        "birdwatcher" to listOf("视野", "穿墙"),
        "astral" to listOf("灵魂", "出窍"),
        "medium" to listOf("通灵", "幽灵"),
        "mortician" to listOf("验尸", "尸体信息"),
        "detective" to listOf("查验", "红刀", "白刀"),
        "canadian" to listOf("报警", "自动报告"),
        "bomber" to listOf("炸弹", "传递"),
        "pigeon" to listOf("感染"),
        "pelican" to listOf("吞噬", "腹中"),
        "vulture" to listOf("秃鹫", "吞食"),
        "sheriff" to listOf("击倒", "出刀"),
        "vigilante" to listOf("开枪", "击倒"),
        "duck" to listOf("击倒", "出刀"),
        "hitman" to listOf("击倒", "出刀"),
        "ninja" to listOf("雾区", "击倒"),
        "sniper" to listOf("瞄准", "狙击"),
        "gravy" to listOf("赏金", "弹刀"),
        "cuckoo" to listOf("下蛋", "红包"),
        "grandpa" to listOf("葫芦", "穿山甲"),
    )

    data class SkillUse(val roleId: String, val area: String, val matched: String)

    fun detect(
        roleId: String?,
        lines: List<String>,
        areas: List<String>,
    ): SkillUse? {
        if (roleId == null) return null
        val words = keywords[roleId] ?: return null
        val matched = words.firstOrNull { word -> lines.any { it.contains(word) } } ?: return null
        val area = areas.firstOrNull { a -> lines.any { it.contains(a) } } ?: "未知区域"
        return SkillUse(roleId, area, matched)
    }
}
