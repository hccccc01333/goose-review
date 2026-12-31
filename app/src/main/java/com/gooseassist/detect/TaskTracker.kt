package com.gooseassist.detect

/**
 * 任务面板自动跟踪：任务名来自用户提供的实拍截图与地图攻略图。
 * OCR 逐帧给出文本行，任务连续出现视为「接到任务」、连续消失视为「完成任务」，
 * 产出可写入时间轴的证据（配合当前区域就是"我在哪做了什么"）。
 */
class TaskTracker {

    enum class Kind { START, DONE }

    data class Event(val kind: Kind, val task: String)

    /** 用短名去重，兼容「去钓鱼」「重新整理箱子」「提款[0/2]」等 OCR 写法 */
    private val tasks = listOf(
        "钓鱼", "扫羽毛", "整理箱子", "倒饮料", "提款", "拿书", "扫楼梯", "拍蚊子",
        "刷指纹", "印章文件", "找不同", "擦甲板", "拿证据", "敲老鼠", "切蔬菜",
        "拿杯子", "修雕像", "敲锁", "挑硬币", "点蜡烛", "擦画像", "拼图",
        "抛椰子", "搭帐篷", "生火", "交换雕像", "拿日志", "拿地图", "垃圾分类",
        "检查医疗报告", "给电池充电", "连接电线", "调温度计", "整理柜子", "校准天线",
    )

    /** 攻略页/手册里的任务文字不是游戏内任务面板，直接忽略 */
    private val noiseWords = listOf(
        "手册", "图鉴", "Copilot", "模板管理", "角色详情", "好人鹅", "坏人鸭子",
        "地图介绍", "白色鹅任务", "黑色鸭任务", "任务点位",
    )

    private val known = mutableSetOf<String>()
    private val presentStreak = mutableMapOf<String, Int>()
    private val absentStreak = mutableMapOf<String, Int>()

    fun update(lines: List<String>): List<Event> {
        if (lines.isEmpty()) return emptyList()
        if (lines.any { line -> noiseWords.any { it in line } }) return emptyList()

        val current = lines.map(::normalize).mapNotNull { line ->
            tasks.firstOrNull { it in line }
        }.toSet()
        // 整帧没看到任务面板（会议 / 结算 / OCR 失手）时保持状态，不误报完成
        if (current.isEmpty()) return emptyList()

        val events = mutableListOf<Event>()
        for (task in tasks) {
            if (task in current) {
                absentStreak.remove(task)
                if (task in known) continue
                val streak = (presentStreak[task] ?: 0) + 1
                presentStreak[task] = streak
                if (streak >= 2) {
                    known += task
                    presentStreak.remove(task)
                    events += Event(Kind.START, task)
                }
            } else {
                presentStreak.remove(task)
                if (task !in known) continue
                val streak = (absentStreak[task] ?: 0) + 1
                absentStreak[task] = streak
                if (streak >= 3) {
                    known -= task
                    absentStreak.remove(task)
                    events += Event(Kind.DONE, task)
                }
            }
        }
        return events
    }

    fun reset() {
        known.clear()
        presentStreak.clear()
        absentStreak.clear()
    }

    private fun normalize(text: String): String =
        text.replace(Regex("[\\s\\[\\]（）()【】《》0-9/·•・:：，,。.、]"), "").trim()
}
