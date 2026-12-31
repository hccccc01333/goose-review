package com.gooseassist.review

import org.junit.Assert.*
import org.junit.Test

class RecordingRulesTest {
    @Test fun orientationChangePreservesAspect() {
        assertEquals(2560 to 1600,captureSize(2560,1600))
        assertEquals(1080 to 2400,captureSize(1080,2400))
        assertEquals(2560 to 1440,captureSize(3840,2160))
    }
    @Test fun onlyStableResultsEndMatch() {
        val gate=SettlementGate()
        assertFalse(gate.observe(0,true))
        assertFalse(gate.observe(1200,true))
        assertFalse(gate.observe(2000,false))
        assertFalse(gate.observe(3000,true))
        assertFalse(gate.observe(3600,true))
        assertFalse(gate.observe(4200,true))
        assertTrue(gate.observe(4800,true))
    }
    @Test fun rejectHomeAndNotification() {
        assertFalse(gameplayText(listOf("对局手记","启动记录","复盘","经典13人","对局奖励")))
        assertFalse(gameplayText(listOf("时钟","文件管理","10:34")))
        assertFalse(gameplayText(listOf("请准备")))
        assertTrue(gameplayText(listOf("职责：淘汰所有鹅或成功进行破坏")))
        assertTrue(gameplayText(listOf("对局奖励","经典-13人","再来一局")))
    }
    @Test fun reserveSpaceForImportantPictures() {
        assertFalse(canKeepShot(0,1000,true))
        assertFalse(canKeepShot(125L*1024*1024,500000000,false))
        assertTrue(canKeepShot(125L*1024*1024,500000000,true))
        assertFalse(canKeepShot(150L*1024*1024,500000000,true))
    }
    @Test fun privateFrameNamesCannotEscape() {
        val name="01234567-0123-4567-89ab-987654321abc.jpg"
        assertTrue(safeShotName(name))
        assertFalse(safeShotName("../"+name))
        assertFalse(safeShotName("content://files/"+name))
    }
    @Test fun distinguishOldImportsFromRecordings() {
        val old="""{"u":["content://example"],"len":23000,"n":20,"marks":[]}"""
        assertFalse(ReplayTimeline.read(old).recorded)
        val recorded=ReplayTimeline(listOf("review-shot:frame"),65000,listOf(ClipMark(20,0,1,"地点","街道")),12,true)
        assertEquals(recorded,ReplayTimeline.read(recorded.encode()))
    }
}