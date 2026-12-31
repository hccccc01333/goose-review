package com.gooseassist.assist

/**
 * Settlement-screen role/name text parser. It only runs on OCR lines from a screen already
 * classified as the public result; it never promotes a meeting card or a player claim.
 */
object SettlementReveals {
    private val noise = setOf("已离开", "获胜", "鸭子", "鹅阵营", "中立", "本局", "身份", "淘汰", "胜利", "失败")

    fun isSettlement(lines: List<String>): Boolean {
        val text = lines.joinToString(" ")
        return listOf("结算", "对局结束", "游戏结束", "本局最佳", "全场最佳",
            "所有鸭子出局", "所有鹅出局").any { it in text }
    }

    fun parse(lines: List<String>, roleNames: List<String>): List<Pair<String, String>> {
        val names = roleNames.filter { it.length >= 2 }.distinct().sortedByDescending { it.length }
        val uiLines = listOf("所有鸭子出局", "所有鹅出局", "获胜了", "全场最佳", "本局最佳",
            "特别感谢", "返回结算", "点击任意处", "对局奖励")
        val pairs = mutableListOf<Pair<String, String>>()
        lines.forEachIndexed { index, raw ->
            val original = raw.trim()
            if (original.isEmpty() || uiLines.any { it in original }) return@forEachIndexed
            // “已离开”是玩家状态叠层，不是角色名的替代；角色标签仍可能留在同一行。
            val line = original.replace("已离开", " ").replace("逃跑", " ").trim()
            if (line.isEmpty()) return@forEachIndexed
            // A player name can itself contain a role name (default names like 大白鹅玩家).
            // Prefer the rightmost role token, but skip one immediately followed by 玩家.
            val roleName = names.mapNotNull { name ->
                val at = line.indexOf(name)
                if (at < 0 || line.startsWith("玩家", at + name.length)) null else at to name
            }.maxByOrNull { it.first }?.second ?: return@forEachIndexed
            val before = line.substringBefore(roleName).trim()
            val after = line.substringAfter(roleName).trim()
            val number = Regex("(?:^|[^0-9])(1[0-5]|[1-9])号").find(line)?.groupValues?.get(1)?.toIntOrNull()
            val withoutNumber = before.replace(Regex("^(1[0-5]|[1-9])号\\s*"), "").trim()
            // Identity cards use both "玩家名 角色名" and the result overlay's "角色名 玩家名".
            val nameCandidate = when {
                withoutNumber.isNotBlank() -> withoutNumber.split(Regex("[\\s·|：:]+"))
                    .filter { it.isNotBlank() && it.length in 2..16 && it !in noise }
                    .lastOrNull()
                after.isNotBlank() -> after.split(Regex("[\\s·|：:]+"))
                    .filter { it.isNotBlank() && it.length in 2..16 && it !in noise }
                    .firstOrNull()
                else -> lines.getOrNull(index - 1)?.trim()?.takeIf {
                    it.length in 2..16 && it !in noise
                }
            }
            if (nameCandidate != null && nameCandidate.count { it.isLetterOrDigit() } >= 2 &&
                nameCandidate !in setOf("复盘","对局奖励","全场最佳") && !nameCandidate.contains("人精选场"))
                pairs += nameCandidate to roleName
            // A settlement row can contain only a seat number and a role (e.g. "7号 侦探").
            if (number != null) pairs += "${number}号" to roleName
        }
        return pairs.distinct()
    }
}
