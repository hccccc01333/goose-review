package com.gooseassist.roleintel

/** Actual 1.1.15 S_Behavior_* templates from the installed client's public language table.
 * A success toast confirms use/target, never an absent red/white knife or autopsy role result. */
object RoleToastReader {
    private data class Toast(val prefix: String, val roles: Set<String>, val key: String, val label: String, val scope: SkillScope = SkillScope.UNKNOWN)
    private val toasts = listOf(
        Toast("你吞噬了", setOf("pelican"), "swallow", "吞噬"),
        Toast("你感染了", setOf("pigeon", "awaken_pigeon"), "infect", "感染", SkillScope.ROUND),
        Toast("你查验了", setOf("mortician"), "autopsy", "验尸使用"),
        Toast("你调查了", setOf("detective"), "investigate", "调查使用", SkillScope.GAME),
        Toast("你跟踪了", setOf("tracker"), "mark", "跟踪标记"),
        Toast("你吸取了", setOf("shapeshifter"), "appearance", "形象采集"),
        Toast("你将炸弹传给了", setOf("bomber", "awaken_bomber"), "bomb", "传递炸弹"),
    )
    private val failed=Regex("失败|未成功|未生效|已取消|没有生效|未命中|无效")
    fun supports(roleId: String?): Boolean = roleId != null && (TargetFeedback.supports(roleId) || toasts.any {roleId in it.roles})
    fun read(roleId: String?, lines: List<String>): List<RoleIntel> {
        if(roleId==null)return emptyList()
        return lines.mapNotNull { raw ->
            val text=raw.replace(" ","")
            TargetFeedback.read(roleId,text)?.let { return@mapNotNull it }
            val template=toasts.firstOrNull { roleId in it.roles && text.startsWith(it.prefix) } ?: return@mapNotNull null
            if(failed.containsMatchIn(text))return@mapNotNull null
            val match=Regex("^${template.prefix}(1[0-5]|[1-9])号([^\\r\\n]{0,30})$").find(text) ?: return@mapNotNull null
            RoleIntel(roleId,IntelKind.ACTION,"${template.label}成功提示；结果及目标位置另需证据",match.groupValues[1].toInt(),
                origin=IntelOrigin.SCREEN,effect=SkillEffect(template.key,template.label,EffectStatus.APPLIED,template.scope))
        }.distinct()
    }
}
