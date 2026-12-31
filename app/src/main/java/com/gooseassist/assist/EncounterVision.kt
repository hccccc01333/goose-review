package com.gooseassist.assist

import com.gooseassist.capture.OcrLine
import com.gooseassist.data.GameAreas

/**
 * 遭遇记录专用 OCR 过滤。
 * 调用方必须先裁掉身份栏、任务栏、地图和底部操作区，这里只做文字层面的玩家名牌过滤。
 */
object EncounterVision {

    // Exact control captions (including observed OCR variants), rather than
    // substring rejection: a nickname such as 小破坏王 remains a candidate.
    private val controlCaptions=setOf("破坏","波坏","硬坏","近政坏","使用","技能","通风口")

    private val uiWords = listOf(
        "单人训练", "进度条", "实时增加", "任务", "完成", "淘汰", "所有", "鸭子",
        "废物分类", "校准激光器", "维修冷水机", "提交每日报告", "整理箱子",
        "设置", "公告", "版本", "房间", "人数", "开始", "等待", "返回", "关闭",
        "提示", "地图", "更多", "奖励", "新手", "活动", "扭蛋", "热销", "商城",
        "背包", "个人岛", "组局", "快速匹配", "找房间", "社交", "送礼", "乐园",
        "报告", "扫描", "击倒", "发言", "会议", "投票", "跳过", "弃票", "放逐",
        "服务器", "断开连接", "重新登录", "退出游戏", "再玩一会", "确认", "取消",
        "分享", "录制", "应用范围", "警告", "错误",
    )

    private val modalWords = listOf(
        "服务器断开", "与服务器", "断开连接", "重新登录", "退出游戏", "再玩一会",
        "确认退出", "取消", "分享或录制", "应用范围",
    )

    fun hasModal(lines: List<OcrLine>): Boolean = lines.any { line ->
        modalWords.any { it in line.text }
    }

    fun names(lines: List<OcrLine>): List<String> = lines
        .filter { isLikelyNameText(it.text) }
        .map { cleanName(it.text) }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(24)

    fun numbers(lines: List<OcrLine>): List<String> = lines
        .flatMap { line ->
            val text = line.text.trim()
            val explicit = Regex("(\\d{1,2})\\s*号").findAll(text)
                .map { "${it.groupValues[1]}号" }.toList()
            val standalone = text.takeIf { it.matches(Regex("\\d{1,2}")) }
                ?.toIntOrNull()?.takeIf { it in 1..15 }?.let { "${it}号" }
            val inline = Regex("^(\\d{1,2})\\s*\\D.*$").find(text)
                ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..15 }?.let { "${it}号" }
            listOfNotNull(explicit.lastOrNull(), standalone, inline)
        }
        .distinct()

    fun isLikelyNameText(raw: String): Boolean {
        val text = cleanName(raw)
        if (text.length !in 2..10) return false
        if (text.all { it.isDigit() }) return false
        if (text.none { it.isLetter() || isCjk(it) }) return false
        if(text.trim('“','”','\"','\'') in controlCaptions)return false
        if (uiWords.any { it in text }) return false
        if (GameAreas.ALL.any { it in text }) return false
        return true
    }

    private fun cleanName(raw: String): String {
        val cleaned = raw.trim()
            .replace("鴨", "鸭")
            .replace(Regex("^[\\s\\d.、)）·|]+"), "")
            .trim('|', '-', '—', '[', ']', '【', '】', '《', '》', '。', '.', '…', ' ', '·', '\\')
        return when {
            "大白鹅玩家" in cleaned -> cleaned.substringAfter("大白鹅玩家").let { "大白鹅玩家$it" }
            "大自鹅玩家" in cleaned -> cleaned.replace("大自鹅玩家", "大白鹅玩家")
            cleaned.endsWith("鸭玩家") && cleaned.length <= 6 -> "大白鹅玩家"
            else -> cleaned
        }
    }

    private fun isCjk(c: Char): Boolean = c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF
}
