package com.gooseassist.detect

/** Only a room label AND gameplay controls can start/resume play. Missing OCR never ends a meeting. */
class LivePhaseDetector {
    private var candidate: Signal? = null
    private var streak = 0

    fun update(phase: Phase, lines: List<String>, room: String?, controls: List<String>): Signal? {
        val text = lines.joinToString(" ")
        val lobby = listOf("快速匹配", "开始匹配", "匹配中", "找房间", "创建房间", "加入房间",
            "点击登录", "登录游戏", "扫码登录", "用户协议", "隐私政策", "正在加载", "资源加载", "进入游戏", "公告")
            .any { it in text }
        val result = com.gooseassist.assist.SettlementWinner.confirmedPage(lines) || listOf("对局结束", "游戏结束", "结算", "本局最佳").any { it in text }
        val meeting = listOf("轮麦阶段", "投票阶段", "公布阶段", "讨论环节", "投票环节", "跳过投票", "弃票", "发言中", "请准备", "剩余发言")
            .any { it in text }
        val action = controls.any { line -> listOf("报告", "击倒", "技能", "扫描", "破坏", "吞噬", "查验", "验尸", "跟踪", "出窍", "放置", "感染", "变形", "隐身").any { it in line } }
        val playing = !lobby && !meeting && !result && room != null && action
        val next = when {
            result && phase in setOf(Phase.ROUND, Phase.MEETING) -> Signal.GAME_END
            lobby && phase != Phase.IDLE -> Signal.RESET
            meeting && phase == Phase.ROUND -> Signal.MEETING_START
            playing && phase == Phase.MEETING -> Signal.MEETING_END
            playing && phase in setOf(Phase.IDLE, Phase.ENDED) -> Signal.GAME_START
            else -> null
        }
        if (next == null) { candidate = null; streak = 0; return null }
        if (candidate == next) streak++ else { candidate = next; streak = 1 }
        if (streak < 2) return null
        candidate = null
        streak = 0
        return next
    }
}
