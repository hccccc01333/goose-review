package com.gooseassist.roleintel

/** Conservative local OCR ingress. Button labels, cooldowns and role instructions are NOT results. */
object SkillResultReader {
    fun read(roleId: String?, lines: List<String>, area: String?): List<RoleIntel> {
        if (roleId == null) return emptyList()
        return (lines.mapNotNull { raw ->
            val text = raw.replace(" ", "")
            if (listOf("可以", "能够", "技能说明", "冷却", "秒后", "点击", "任务:", "任务：").any { it in text }) return@mapNotNull null
            TargetFeedback.read(roleId,text)?.let {return@mapNotNull it}
            when (roleId) {
                "detective" -> {
                    val m = Regex("(?:查验结果[：:]?|查验[：:]?)(1[0-5]|[1-9])号?(?:[：:]|为|是)?(红刀|白刀)").find(text)
                        ?: return@mapNotNull null
                    RoleIntel(roleId, IntelKind.CHECK, m.groupValues[2], m.groupValues[1].toInt(), origin = IntelOrigin.SCREEN)
                }
                "medium" -> {
                    val d = Regex("^(?:当前幽灵|幽灵数量)[：:]?(\\d{1,2})(?:人|只|个)?[。！!]?$" ).find(text)
                        ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..15 } ?: return@mapNotNull null
                    RoleIntel(roleId, IntelKind.COUNT, "幽灵数量读数 $d", origin = IntelOrigin.SCREEN,
                        metric = SkillMetric("ghost_count", "幽灵数量", d, unit = "个"))
                }
                "mortician" -> {
                    val r = Regex("(?:验尸结果|尸体身份)[：:](?:(1[0-5]|[1-9])号(?:玩家)?[：:]?)?([^，。；]{2,10})").find(text)
                        ?: return@mapNotNull null
                    RoleIntel(roleId, IntelKind.BODY_CHECK, r.groupValues[2],target=r.groupValues[1].toIntOrNull(),origin = IntelOrigin.SCREEN)
                }
                "engineer" -> Regex("破坏(?:者)?位置提示[：:]([^，。；]{2,12})").find(text)?.let {
                    RoleIntel(roleId, IntelKind.SABOTAGE, "游戏提示范围，非玩家精确位置", area = it.groupValues[1], origin = IntelOrigin.SCREEN)
                }
                // Actual mode ingress requires icon + adjacent control text in ViewControlReader.
                // A hypothetical state sentence elsewhere on screen cannot switch capture policy.
                else -> null
            }
        } + SkillProgressReader.read(roleId, lines)).distinct()
    }
}
