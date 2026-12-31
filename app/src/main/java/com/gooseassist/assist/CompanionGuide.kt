package com.gooseassist.assist

import com.gooseassist.detect.Phase

/** Player-facing instructions describe the live capability, rather than asking players to run tools. */
data class CompanionGuide(val recording: String, val automatic: String, val next: String) {
    companion object {
        fun build(phase: Phase, running: Boolean, captureActive: Boolean, recording: Boolean,
                  role: String?, selfNumber: String?): CompanionGuide {
            val state = when {
                !running -> "辅助已停止 · 已有记录仍可回看"
                !captureActive -> "等待连接游戏画面"
                !recording -> "自动记录已暂停"
                phase == Phase.ROUND && selfNumber == null -> "本人号码待确认 · 相遇记录尚未开始"
                phase == Phase.MEETING && selfNumber == null -> "本轮未确认本人号码 · 相遇记录可能缺失"
                phase == Phase.ROUND -> "路线与相遇正在自动记录"
                phase == Phase.MEETING -> "本轮行动结束 · 可回看本轮路线"
                else -> "等待进入对局 · 大厅不计时"
            }
            val automatic = when (role) {
                "detector", "awaken_detector" -> "探测画面自动保存；取得稳定候选后，自动整理前后红点变化。"
                "engineer" -> "紧急事件出现时提醒开图；地图里的红圈自动记录，无需另点保存。"
                "tracker" -> "边缘跟踪箭头自动保存；可靠定位时叠到本轮地图，方位线不代表目标路线。"
                "detective" -> "已支持的白色查验标记与号码自动保存；其他结果图样尚未覆盖。"
                "birdwatcher" -> "观察启停自动识别；观察中看到的号码另记为特殊视野目击，不当作同室相遇。"
                null -> "角色尚未确认，角色专属提醒暂未启用；路线记录独立运行。"
                else -> "路线、相遇和已识别的技能结果会自动保存。"
            }
            val next = when {
                !running -> "先在 App 启动辅助，再回到游戏。"
                !captureActive -> "在系统提示中允许共享游戏画面。"
                !recording -> "如需继续记录，可在右上角辅助设置中恢复。"
                phase == Phase.MEETING -> "点「路线回看」查看本轮地图；其他功能可直接在列表中选择。"
                phase != Phase.ROUND -> "正常进入游戏即可，不需要先点查询。"
                role in setOf("detector", "awaken_detector") -> "正常使用游戏扫描并打开地图；关地图后自动显示红点候选。"
                role == "engineer" -> "按游戏内提示打开地图即可。"
                role == "tracker" -> "正常使用游戏内跟踪；进入会议后点「路线回看」查看方位线。"
                role == "detective" -> "正常使用调查；出现支持的结果标记后自动记录，可在「侦探查验」回看。"
                role == "birdwatcher" -> "正常开启或关闭游戏里的观察，无需另点保存；会议和赛后可回看目击。"
                else -> "正常玩游戏；进入会议后再回看这一轮。"
            }
            return CompanionGuide(state, automatic, next)
        }
    }
}
