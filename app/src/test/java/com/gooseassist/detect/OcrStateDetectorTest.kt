package com.gooseassist.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrStateDetectorTest {

    @Test fun actualJungleExitMainCityResetsAfterTwoFramesWithSplitMatchButtons() {
        // Navigation labels retained from the 2.0.62 game231 exit frames; no guessed character number.
        val home=listOf("商坂","金人岛","组局","快速","匹配","通行征","主城 关闭",
            "这只鹅好可怜一个好友都没有","去认识新朋友","ExamplePlayer")
        val d=OcrStateDetector()
        assertTrue(d.looksLikeLobby(home))
        assertTrue(d.detect(home).isEmpty())
        assertTrue(Signal.RESET in d.detect(home))
    }

    @Test fun isolatedHomeWordsAndGameplayTextDoNotResetTheRound() {
        for(lines in listOf(listOf("快速","匹配"),listOf("快速完成任务","个人岛玩家","商城玩家"),
            listOf("去认识新朋友","组局"))) {
            val d=OcrStateDetector();assertFalse(d.looksLikeLobby(lines))
            assertTrue(d.detect(lines).isEmpty());assertTrue(d.detect(lines).isEmpty())
        }
        val d=OcrStateDetector()
        assertTrue(Signal.GAME_START in d.detect(listOf("组局","个人岛","商城","快速","匹配","匹配成功")))
    }

    private val meetingScreen = listOf("会议中", "讨论环节", "跳过投票", "玩家1", "玩家2")
    private val lobbyScreen = listOf("快速匹配", "找房间", "个人房间", "地图", "第 0 次会议", "回合进行中")

    @Test
    fun roleCardStartsGame() {
        val d = OcrStateDetector()
        assertTrue(Signal.GAME_START in d.detect(listOf("你的身份", "加拿大鹅"), roleJustDetected = true))
    }

    @Test
    fun meetingNeedsTwoConsecutiveFrames() {
        val d = OcrStateDetector()
        assertTrue(d.detect(meetingScreen).isEmpty())
        assertTrue(Signal.MEETING_START in d.detect(meetingScreen))
    }

    @Test
    fun meetingNeedsThreeMissingFramesToEnd() {
        val d = OcrStateDetector()
        d.detect(meetingScreen)
        val started = d.detect(meetingScreen)
        assertEquals(true, Signal.MEETING_START in started)
        assertTrue(d.detect(emptyList()).isEmpty())
        assertTrue(d.detect(emptyList()).isEmpty())
        assertTrue(Signal.MEETING_END in d.detect(emptyList()))
    }

    @Test
    fun ignoresAppUiText() {
        val d = OcrStateDetector()
        val appUi = listOf("技能机制手册", "讨论环节", "会议中", "事件（3）")
        assertTrue(d.detect(appUi).isEmpty())
        assertTrue(d.detect(appUi).isEmpty())
    }

    @Test
    fun resultScreenEndsGame() {
        val d = OcrStateDetector()
        val result = listOf("胜利", "结算", "返回大厅")
        assertTrue(d.detect(result).isEmpty())
        assertTrue(Signal.GAME_END in d.detect(result))
    }

    @Test
    fun ignoresRoleManualAndMapGuideText() {
        val d = OcrStateDetector()
        // 手册/攻略页含「胜利」「会议」等字眼，但不应触发任何状态信号
        val guide = listOf("角色详情", "警长[鹅]", "胜利", "好人鹅", "地图介绍", "白色鹅任务")
        assertTrue(d.detect(guide).isEmpty())
        assertTrue(d.detect(guide).isEmpty())
    }

    @Test
    fun visualFallbackRequiresOcrConfirmation() {
        val d = OcrStateDetector()
        assertTrue(d.looksLikeMeeting(listOf("会议中", "跳过投票")))
        assertTrue(!d.looksLikeMeeting(listOf("角色详情", "会议中")))
        assertTrue(d.looksLikeRoleCard(listOf("游戏模式", "13人进阶场", "你的角色", "警长")))
        assertTrue(!d.looksLikeRoleCard(listOf("角色详情", "你的角色", "警长")))
        // 大厅里也有「游戏模式」，不能据此判定身份牌
        assertTrue(!d.looksLikeRoleCard(listOf("游戏模式", "13人进阶场", "开始游戏")))
    }

    @Test
    fun matchSuccessScreenStartsGameImmediately() {
        val d = OcrStateDetector()
        assertTrue(Signal.GAME_START in d.detect(listOf("匹配成功!")))
    }

    @Test
    fun victoryWordAloneDoesNotEndGame() {
        // 会议界面角色卡也写「胜利条件」，单独出现不能当结算
        val d = OcrStateDetector()
        assertTrue(d.detect(listOf("胜利条件：完成任务或淘汰所有鸭子")).isEmpty())
        assertTrue(d.detect(listOf("胜利条件：完成任务或淘汰所有鸭子")).isEmpty())
        assertTrue(d.detect(listOf("对局结束", "返回大厅")).isEmpty())
        assertTrue(Signal.GAME_END in d.detect(listOf("对局结束", "返回大厅")))
    }

    @Test
    fun roleResultOverlayEndsGameButRoleHelpDoesNot() {
        val d = OcrStateDetector()
        assertTrue(d.detect(listOf("[鹅]获胜了", "所有鸭子出局")).isEmpty())
        assertTrue(Signal.GAME_END in d.detect(listOf("[鹅]获胜了", "所有鸭子出局")))
        val help = OcrStateDetector()
        assertTrue(help.detect(listOf("胜利条件", "完成任务或淘汰所有鸭子")).isEmpty())
        assertTrue(help.detect(listOf("胜利条件", "完成任务或淘汰所有鸭子")).isEmpty())
    }

    @Test
    fun overlayTextCannotTriggerMeeting() {
        val d = OcrStateDetector()
        val overlay = listOf(
            "实时记录 开", "00:41", "回合进行中", "第 1 次会议",
            "本轮发言（0段）：无人发言", "自动：计时·视觉",
        )
        assertFalse(d.looksLikeMeeting(overlay))
        assertTrue(d.detect(overlay).isEmpty())
        assertTrue(d.detect(overlay).isEmpty())
    }

    @Test
    fun mergedOverlayLineCannotTriggerMeeting() {
        val d = OcrStateDetector()
        val overlay = listOf("实时记录 开 00:41 回合进行中 第1次会议")
        assertFalse(d.looksLikeMeeting(overlay))
        assertTrue(d.detect(overlay).isEmpty())
        assertTrue(d.detect(overlay).isEmpty())
    }

    @Test
    fun bareMeetingWordIsNotEvidence() {
        val d = OcrStateDetector()
        assertFalse(d.looksLikeMeeting(listOf("会议")))
        assertTrue(d.detect(listOf("会议")).isEmpty())
        assertTrue(d.detect(listOf("会议")).isEmpty())
    }

    @Test
    fun lobbyNeedsTwoConsecutiveFramesToReset() {
        val d = OcrStateDetector()
        assertTrue(d.looksLikeLobby(lobbyScreen))
        assertTrue(d.detect(lobbyScreen).isEmpty())
        assertEquals(listOf(Signal.RESET), d.detect(lobbyScreen))
        assertTrue(d.detect(lobbyScreen).isEmpty())
    }

    @Test
    fun lobbyResetReaccumulatesAfterDetectorReset() {
        val d = OcrStateDetector()
        d.detect(lobbyScreen)
        assertEquals(listOf(Signal.RESET), d.detect(lobbyScreen))
        d.reset()
        assertTrue(d.detect(lobbyScreen).isEmpty())
        assertEquals(listOf(Signal.RESET), d.detect(lobbyScreen))
    }

    @Test
    fun staleOverlayPhaseCannotBlockLobbyReset() {
        val d = OcrStateDetector()
        val lobby = listOf("快速匹配", "找房间", "会议中", "对局结束", "第 1 次会议")
        assertTrue(d.detect(lobby).isEmpty())
        assertEquals(listOf(Signal.RESET), d.detect(lobby))
    }

    @Test
    fun overlayNoiseDoesNotSuppressRealMeeting() {
        val d = OcrStateDetector()
        val lines = listOf("实时记录 开", "第 0 次会议", "讨论环节", "跳过投票")
        assertTrue(d.looksLikeMeeting(lines))
        assertTrue(d.detect(lines).isEmpty())
        assertTrue(Signal.MEETING_START in d.detect(lines))
    }

    @Test
    fun resultEvidenceBeatsLobbyReset() {
        val d = OcrStateDetector()
        val result = listOf("结算", "返回大厅", "快速匹配")
        assertTrue(d.detect(result).isEmpty())
        assertEquals(listOf(Signal.GAME_END), d.detect(result))
    }

    @Test
    fun matchSuccessBeatsLobbyReset() {
        val d = OcrStateDetector()
        val matching = listOf("匹配成功", "匹配中", "快速匹配")
        assertEquals(listOf(Signal.GAME_START), d.detect(matching))
    }

    @Test
    fun meetingEvidenceBeatsLobbyReset() {
        val d = OcrStateDetector()
        val meeting = listOf("讨论环节", "跳过投票", "游戏模式")
        assertTrue(d.detect(meeting).isEmpty())
        assertEquals(listOf(Signal.MEETING_START), d.detect(meeting))
    }

    @Test
    fun confirmedRoleCardBeatsLobbyReset() {
        val d = OcrStateDetector()
        val roleCard = listOf("你的角色", "警长", "游戏模式")
        assertTrue(d.looksLikeRoleCard(roleCard))
        assertEquals(listOf(Signal.GAME_START), d.detect(roleCard, roleJustDetected = true))
    }

    @Test
    fun stateHelpersRejectLobbyAndOverlayText() {
        val d = OcrStateDetector()
        assertFalse(d.looksLikeLobby(listOf("返回大厅", "胜利")))
        assertFalse(d.looksLikeMatchSuccess(listOf("匹配中", "快速匹配")))
        assertFalse(d.looksLikeResult(listOf("返回大厅", "胜利")))
        assertTrue(d.looksLikeMatchSuccess(listOf("匹配成功!")))
        assertTrue(d.looksLikeResult(listOf("结算", "返回大厅")))
    }
}
