package com.gooseassist.roleintel

/** Reads explicit HUD counters/toasts. No CD formulas or guessed success from a button press. */
object SkillProgressReader {
    private data class Counter(val key: String, val label: String, val roles: Set<String>, val unit: String)
    private val counters = listOf(
        Counter("infection", "感染进度", setOf("pigeon", "awaken_pigeon"), "人"),
        Counter("swallowed", "腹中人数", setOf("pelican"), "人"),
        Counter("corruption", "腐化进度", setOf("demonhunter", "sinner", "crow"), "%"),
        Counter("bodies_eaten", "吞食数量", setOf("vulture", "eater"), "具"),
        Counter("eggs", "孵化进度", setOf("cuckoo"), "枚"),
        Counter("gourds", "葫芦数量", setOf("grandpa"), "株"),
        Counter("correct_guesses", "猜对数量", setOf("magpie", "assassin"), "次"),
        Counter("tasks", "任务进度", setOf("soldier"), "个"),
        Counter("votes", "累计票数", setOf("persuader"), "票"),
        Counter("remaining_uses", "剩余次数", emptySet(), "次"),
        Counter("remaining_skill_uses", "剩余技能次数", emptySet(), "次"),
    )
    private data class Action(val prefix: String, val roles: Set<String>, val key: String, val label: String, val status: EffectStatus)
    private val actions = listOf(
        Action("已感染", setOf("pigeon", "awaken_pigeon"), "infect", "感染", EffectStatus.APPLIED),
        Action("你感染了", setOf("pigeon", "awaken_pigeon"), "infect", "感染", EffectStatus.APPLIED),
        Action("已吞噬", setOf("pelican"), "swallow", "吞噬", EffectStatus.APPLIED),
        Action("你吞噬了", setOf("pelican"), "swallow", "吞噬", EffectStatus.APPLIED),
        Action("已释放", setOf("pelican"), "swallow", "吞噬", EffectStatus.RELEASED),
        Action("炸弹已交给", setOf("bomber", "awaken_bomber"), "bomb", "炸弹", EffectStatus.APPLIED),
        Action("已采集", setOf("shapeshifter"), "appearance", "形象采集", EffectStatus.APPLIED),
        Action("已静语", setOf("silent"), "silence", "静语", EffectStatus.APPLIED),
        Action("已标记", setOf("tracker", "scapegoat"), "mark", "标记", EffectStatus.APPLIED),
    )
    fun read(roleId: String, lines: List<String>): List<RoleIntel> = buildList {
        lines.forEach { raw ->
            val text = raw.replace(" ", "")
            if (listOf("可以", "能够", "说明", "点击", "例如", "任务要求").any { it in text }) return@forEach
            counters.filter { it.roles.isEmpty() || roleId in it.roles }.forEach counterLoop@{ c ->
                val match = Regex("^(本轮|累计)?${c.label}[：:](\\d{1,3})(?:/(\\d{1,3}))?(?:人|次|具|枚|株|个|票|%)?$").find(text) ?: return@counterLoop
                val value = match.groupValues[2].toInt()
                val max = match.groupValues[3].toIntOrNull()
                if (max != null && value > max || c.key == "corruption" && value > 100) return@counterLoop
                val scope = when { match.groupValues[1] == "本轮" -> SkillScope.ROUND; match.groupValues[1] == "累计" || c.label.startsWith("累计") -> SkillScope.GAME; else -> SkillScope.UNKNOWN }
                val metric = SkillMetric(c.key, c.label, value, max, c.unit, scope)
                add(RoleIntel(roleId, IntelKind.PROGRESS, raw, origin = IntelOrigin.SCREEN, metric = metric))
            }
            actions.filter { roleId in it.roles }.forEach actionLoop@{ action ->
                val m = Regex("^${action.prefix}(1[0-5]|[1-9])号(?:玩家)?[！!。]?$" ).find(text) ?: return@actionLoop
                add(RoleIntel(roleId, IntelKind.ACTION, raw, m.groupValues[1].toInt(), origin = IntelOrigin.SCREEN,
                    effect = SkillEffect(action.key, action.label, action.status)))
            }
        }
    }.distinct()
}
