package com.gooseassist.detect

/**
 * 击倒冷却自动同步：实拍截图里「击倒」按钮正上方就是冷却秒数（如 18）。
 * OCR 行顺序通常把数字放在按钮文字相邻行，只在"新开始的冷却"时回报秒数，
 * 倒计时过程中的 17、16… 不重复触发。
 */
class CooldownTracker {

    private var last: Int? = null

    /** 手册/攻略页也含「击倒」，不是游戏内按钮 */
    private val noiseWords = listOf(
        "手册", "图鉴", "Copilot", "模板管理", "角色详情", "好人鹅", "坏人鸭子",
        "地图介绍", "白色鹅任务", "黑色鸭任务", "技能机制",
    )

    fun update(lines: List<String>): Int? {
        if (lines.any { line -> noiseWords.any { it in line } }) return null
        val killIndex = lines.indexOfFirst { it.contains("击倒") }
        if (killIndex < 0) {
            last = null
            return null
        }
        val neighbours = listOf(killIndex - 1, killIndex + 1).filter { it in lines.indices }
        val seconds = neighbours.mapNotNull { lines[it].trim().toIntOrNull() }
            .firstOrNull { it in 1..60 }
        if (seconds == null) {
            last = null
            return null
        }
        // 秒数变大 = 新冷却开始；变小只是倒计时，不重复触发
        val isNew = last == null || seconds > last!!
        last = seconds
        return if (isNew) seconds else null
    }

    fun reset() {
        last = null
    }
}
