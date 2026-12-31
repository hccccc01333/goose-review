package com.gooseassist.detect

/**
 * 纯 OCR 状态检测：不依赖模板、不依赖手动按钮。
 * 会议界面连续命中关键词 → 会议开始；消失数帧 → 会议结束；结算画面 → 对局结束；
 * 角色牌被识别 → 新开局。状态机本身会忽略乱序信号。
 */
class OcrStateDetector {

    private val meetingWords = listOf(
        "讨论环节", "跳过投票", "弃票", "放逐", "会议中", "发言中", "请准备",
    )
    /** 「胜利/失败」单独出现不算结算——会议界面角色卡也有「胜利条件」；必须命中强词 */
    private val endWords = listOf("结算", "对局结束", "游戏结束", "全场最佳",
        "所有鸭子出局", "所有鹅出局")
    private val roleWords = listOf("你的角色", "你的身份", "身份卡")
    /** 本 App 自己的界面文字，不能触发游戏状态 */
    private val noiseWords = listOf(
        "技能机制", "手册", "图鉴", "Copilot", "复盘", "历史对局",
        "模板管理", "发言档案", "工具箱", "AI 接口", "事件（",
        // 角色手册 / 地图攻略截图里的文字，不能当成游戏状态
        "角色详情", "角色介绍", "好人鹅", "坏人鸭子", "地图介绍",
        "白色鹅任务", "黑色鸭任务", "任务点位",
    )
    /** 大厅专有 UI；不使用裸「大厅」「匹配」，避免误伤结算页和匹配成功页 */
    private val lobbyWords = listOf(
        "快速匹配", "找房间", "个人房间", "创建房间", "加入房间",
        "房间号", "开始匹配", "匹配中", "游戏模式",
    )
    /** 悬浮窗常驻/事件文字逐行剔除，不能混入上面的整页 noiseWords */
    private val overlayWords = listOf(
        "实时记录", "回合进行中", "待机", "自动：", "观察日志", "手动兜底",
        "本轮发言", "无人发言", "下一位：", "会议进行中 · 等待发言",
        "GAME_START", "MEETING_START", "MEETING_END", "GAME_END",
        "MANUAL_NOTE", "OBSERVE", "SPEECH", "TRANSCRIPT",
        "【复盘", "【回合总结",
    )
    private val meetingCountLine = Regex("第\\s*\\d+\\s*次会议")
    private val clockLine = Regex("\\d{1,3}:\\d{2}")

    private var meetingStreak = 0
    private var meetingMiss = 0
    private var meetingOpen = false
    private var endStreak = 0
    private var lobbyStreak = 0

    /** 画面分类兜底：会议必须有会议文字确认，避免暗色局内场景被颜色分类误判 */
    fun looksLikeMeeting(lines: List<String>): Boolean {
        val (gameLines, _) = prepareLines(lines)
        if (hasNoisePage(gameLines)) return false
        return gameLines.any { line -> meetingWords.any { it in line } }
    }

    /** 画面分类兜底：必须有「你的角色/你的身份」这类身份牌专有文字。
     *  「游戏模式」不能作为依据——大厅界面也有这四个字，会提前开局 */
    fun looksLikeRoleCard(lines: List<String>): Boolean {
        val (gameLines, _) = prepareLines(lines)
        if (hasNoisePage(gameLines)) return false
        return gameLines.any { line -> roleWords.any { it in line } }
    }

    fun looksLikeLobby(lines: List<String>): Boolean = prepareLines(lines).second

    fun looksLikeMatchSuccess(lines: List<String>): Boolean {
        val (gameLines, _) = prepareLines(lines)
        if (hasNoisePage(gameLines)) return false
        return gameLines.any { "匹配成功" in it }
    }

    private fun resultPage(lines:List<String>)=lines.any { line -> endWords.any { it in line } } ||
        com.gooseassist.assist.SettlementWinner.confirmedPage(lines)

    fun looksLikeResult(lines: List<String>): Boolean {
        val (gameLines, _) = prepareLines(lines)
        if (hasNoisePage(gameLines)) return false
        return resultPage(gameLines)
    }

    fun detect(lines: List<String>, roleJustDetected: Boolean = false): List<Signal> {
        val signals = mutableListOf<Signal>()
        val (gameLines, lobbyHit) = prepareLines(lines)
        if (hasNoisePage(gameLines)) return signals

        val resultHit = resultPage(gameLines)
        val roleCardHit = gameLines.any { line -> roleWords.any { it in line } }
        val matchHit = gameLines.any { "匹配成功" in it }
        val meetingHit = gameLines.any { line -> meetingWords.any { it in line } }

        // 结算优先：返回大厅等大厅 UI 不能把真实结算重置掉
        if (resultHit) {
            lobbyStreak = 0
            endStreak++
            resetMeetingTracking()
            if (endStreak >= 2) signals += Signal.GAME_END
            return signals
        }
        endStreak = 0

        // 匹配成功与已确认的角色牌是强开局证据，同屏出现「游戏模式」等大厅词也不能复位
        if (roleJustDetected || matchHit) {
            lobbyStreak = 0
            resetMeetingTracking()
            signals += Signal.GAME_START
            return signals
        }
        // 身份牌文字可能整局可见，这里只用于阻止大厅复位；开局仍走角色识别/颜色分类链路
        if (roleCardHit) {
            lobbyStreak = 0
            resetMeetingTracking()
            return signals
        }

        if (meetingHit) {
            lobbyStreak = 0
            meetingStreak++
            meetingMiss = 0
            if (!meetingOpen && meetingStreak >= 2) {
                meetingOpen = true
                signals += Signal.MEETING_START
            }
            return signals
        }

        // 只有排除了结算/身份牌/匹配成功/真实会议，才允许大厅连续两帧复位
        if (lobbyHit) {
            lobbyStreak++
            resetMeetingTracking()
            if (lobbyStreak == 2) signals += Signal.RESET
            return signals
        }
        lobbyStreak = 0

        meetingStreak = 0
        if (meetingOpen) {
            meetingMiss++
            if (meetingMiss >= 3) {
                meetingOpen = false
                signals += Signal.MEETING_END
            }
        }
        return signals
    }

    fun reset() {
        meetingStreak = 0
        meetingMiss = 0
        meetingOpen = false
        endStreak = 0
        lobbyStreak = 0
    }

    private fun resetMeetingTracking() {
        meetingStreak = 0
        meetingMiss = 0
        meetingOpen = false
    }

    /** 先剔悬浮窗，再识别大厅；大厅里悬浮窗自己的「会议中/对局结束」不能反过来当证据 */
    private fun prepareLines(lines: List<String>): Pair<List<String>, Boolean> {
        val base = lines.filterNot(::isOverlayLine)
        val lobbyHit = !hasNoisePage(base) && (base.any { line -> lobbyWords.any { it in line } } || homeShell(base))
        val gameLines = if (lobbyHit) {
            base.filterNot { it.trim() in setOf("会议中", "对局结束") }
        } else {
            base
        }
        return gameLines to lobbyHit
    }

    /** Actual main-city navigation may OCR 快速 / 匹配 as separate controls. A bare
     * 匹配, a nickname or a role instruction is insufficient to reset a live round. */
    internal fun mainCityVisible(lines: List<String>): Boolean {
        val base=lines.filterNot(::isOverlayLine)
        return homeShell(base) && !hasNoisePage(base) && base.none { line ->
            "匹配成功" in line || meetingWords.any { it in line } ||
                roleWords.any { it in line } || endWords.any { it in line }
        }
    }

    private fun homeShell(lines: List<String>): Boolean {
        val labels=lines.map {it.replace(" ","").trim()}.toSet()
        val groups=listOf(setOf("组局","組局"),setOf("个人岛","金人岛"),setOf("商城","商坂"),
            setOf("通行证","通行征"),setOf("快速"),setOf("匹配"),setOf("主城","主城关闭"))
        val navigation=groups.count {group->group.any {it in labels}}
        val friendsPanel=lines.any {"去认识新朋友" in it || "这只鹅好可怜一个好友都没有" in it.replace(" ","")}
        return navigation>=4 || friendsPanel && navigation>=2
    }

    private fun isOverlayLine(line: String): Boolean {
        val text = line.trim()
        return text.isEmpty() ||
            overlayWords.any { it in text } ||
            meetingCountLine.containsMatchIn(text) ||
            clockLine.matches(text)
    }

    private fun hasNoisePage(lines: List<String>): Boolean =
        lines.any { line -> noiseWords.any { word -> word in line &&
            !(word=="复盘" && line.trim()=="复盘" && com.gooseassist.assist.SettlementWinner.confirmedPage(lines)) } }
}
