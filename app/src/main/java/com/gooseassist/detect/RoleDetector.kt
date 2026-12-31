package com.gooseassist.detect

/** 自动角色识别结果 */
data class RoleDetection(
    val roleId: String,
    val name: String,
    val confidence: Double,
    val matchedLine: String,
    val reason: String,
)

/**
 * 从截屏 OCR 文本里自动识别角色牌上的职业。
 * 规则：命中角色名（精确优先）+ 附近有角色牌语义词；排除手册/图鉴等本 App 界面文字。
 */
object RoleDetector {

    private val contextKeywords = listOf(
        "你的身份", "身份", "职业", "角色", "你是", "身份卡", "获胜条件", "技能", "阵营", "胜利",
        // 手游角色牌真实文案（来自用户截图）
        "你的角色", "职责", "本回合", "你可以", "完成任务", "淘汰所有", "游戏模式",
    )
    private val noiseKeywords = listOf(
        "手册", "图鉴", "Copilot", "角色辅助", "技能机制", "历史对局", "模板管理", "复盘", "时间轴",
        // 角色手册 / 地图攻略页（来自用户提供的截图），不是游戏内身份牌
        "角色详情", "角色介绍", "好人鹅", "坏人鸭子", "白色鹅任务", "黑色鸭任务", "地图介绍",
    )

    /** 手册与身份牌上的写法与角色库不一致，按角色 id 给出别名 */
    private val aliases = mapOf(
        "goose" to listOf("大白鹅"),
        "gravy" to listOf("肉汁鹅"),
        "duck" to listOf("鸭子"),
    )

    fun detect(lines: List<String>, roles: List<Pair<String, String>>): RoleDetection? {
        var best: RoleDetection? = null
        lines.forEachIndexed { index, line ->
            val norm = normalize(line)
            if ("大白鹅" in norm && "肉汁" in norm) return@forEachIndexed
            roles.forEach { (name, id) ->
                val candidates = listOf(name) + aliases[id].orEmpty()
                candidates.forEach inner@{ candidate ->
                    val nName = normalize(candidate)
                    // 「鹅」「鸭」这类单字太泛，不做自动识别
                    if (nName.length < 2) return@inner
                    val exact = norm == nName
                    val contained = nName.length >= 3 && norm.contains(nName) && !norm.contains("大白鹅玩家")
                    if (!exact && !contained) return@inner

                    val from = (index - 2).coerceAtLeast(0)
                    val to = (index + 3).coerceAtMost(lines.size)
                    val nearby = lines.subList(from, to).joinToString(" ")
                    if (noiseKeywords.any { nearby.contains(it) }) return@inner

                    val hasContext = contextKeywords.any { nearby.contains(it) }
                    val confidence = when {
                        exact && hasContext -> 0.98
                        exact -> 0.90
                        hasContext -> 0.78
                        else -> 0.60
                    }
                    if (best == null || confidence > best!!.confidence) {
                        best = RoleDetection(
                            roleId = id,
                            name = candidate,
                            confidence = confidence,
                            matchedLine = line,
                            reason = if (hasContext) "角色牌语义 + 职业名" else "精确职业名",
                        )
                    }
                }
            }
        }
        return best?.takeIf { it.confidence >= 0.75 }
    }

    /** 去掉阵营角标与标点空格，兼容「警长[鹅]」「肉汁[鹅]」等 OCR 写法 */
    private fun normalize(text: String): String =
        text.replace(Regex("[\\[【](鹅|鸭子|鸭|中立)[\\]】]"), "")
            .replace(Regex("[\\s·•・:：，,。.、（）()\\[\\]【】《》]"), "")
            .trim()
}
