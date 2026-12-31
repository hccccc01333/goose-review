package com.gooseassist.detect

/** 扫描技能按钮上的冷却秒数：数字变大视为新一轮 CD 开始，倒计时不重复触发 */
class ScanCooldownTracker {

    private var last: Int? = null

    fun update(lines: List<String>): Int? {
        if (lines.any { line ->
            listOf("手册", "图鉴", "角色详情", "好人鹅", "坏人鸭子", "技能机制")
                .any { it in line }
        }
        ) return null
        val index = lines.indexOfFirst { it.contains("扫描") }
        if (index < 0) {
            last = null
            return null
        }
        val seconds = listOf(index - 1, index + 1).filter { it in lines.indices }
            .mapNotNull { lines[it].trim().toIntOrNull() }
            .firstOrNull { it in 1..120 }
        if (seconds == null) {
            last = null
            return null
        }
        val isNew = last == null || seconds > last!!
        last = seconds
        return if (isNew) seconds else null
    }

    fun reset() {
        last = null
    }
}
