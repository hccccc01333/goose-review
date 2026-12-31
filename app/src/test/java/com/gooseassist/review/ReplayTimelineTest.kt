package com.gooseassist.review

import org.junit.Assert.*
import org.junit.Test
import com.gooseassist.assist.ResultPlayer
import com.gooseassist.assist.RosterMerge
import com.gooseassist.roleintel.SkillResultReader

class ReplayTimelineTest {
    @Test fun widePhoneGetsExtraPasses() {
        assertEquals(listOf(500),badgeScales(2560,1600))
        assertTrue(badgeScales(1600,720).size>1)
    }
    @Test fun differentScalesCannotDuplicateOrDisagreeOnSeat() {
        val eight=BadgeHit(8,.48f,.57f)
        val eleven=BadgeHit(11,.47f,.38f)
        assertEquals(listOf(8,11),mergeBadges(listOf(eleven,eight,eleven.copy(x=.471f))))
        assertEquals(listOf(11),mergeBadges(listOf(eight,eleven,eight.copy(seat=9,y=.572f))))
    }
    @Test fun mapOverlayDoesNotProveMovement() {
        val lines=listOf("轮麦阶段","法院","议长办公室","理发店")
        assertTrue(meetingScreen(lines))
        assertTrue(chapelScreen(lines.joinToString(" ")))
        assertFalse(hasActionHud(lines))
        assertTrue(hasActionHud(listOf("职责：完成任务")))
        assertFalse(chapelScreen("法院"))
    }
    @Test fun screenshotSamplingStartsAtOne() {
        assertEquals(1,imageSampleSize(2560,1152))
        assertEquals(2,imageSampleSize(3840,2160))
        assertEquals(8,imageSampleSize(24000,14000))
    }
    @Test fun preserveSeatAndTime() {
        val mark=ClipMark(3124,1,2,"同场","多人",listOf(4,11,13))
        val t=ReplayTimeline(listOf("content://mock/a","content://mock/b"),0,listOf(mark),2)
        assertEquals(t,ReplayTimeline.read(t.encode()))
    }
    @Test fun neverLoseConclusionsAtEdges() {
        for(ms in listOf(1L,2000L,17302L,312880L,14_400_000L)) {
            val ts=sampleTimes(ms)
            assertEquals(0L,ts.first())
            assertEquals((ms-150).coerceAtLeast(0),ts.last())
            assertTrue(ts.all {it in 0 until ms})
            assertTrue(ts.size<=188)
            assertEquals(ts.sorted().distinct(),ts)
        }
    }
    @Test(expected=IllegalArgumentException::class) fun invalidVideo() {sampleTimes(0)}
    @Test fun ambiguousIdentityIsUnknown() {
        assertNull(confident(listOf("A","B")))
        assertNull(confident(listOf("A","B","A","C")))
        assertEquals("A",confident(listOf("A","B","A")))
    }
    @Test fun keepManualRoleOnMerge() {
        val marked=ResultPlayer(8,3,null,"detective","侦探")
        val read=ResultPlayer(8,3,null,"goose","大白鹅")
        assertEquals("detective",RosterMerge.fill(listOf(marked),listOf(read)).single().roleId)
    }
    @Test fun skillNeedsVisibleResult() {
        assertTrue(SkillResultReader.read("detective",listOf("点击查验2号"),null).isEmpty())
        assertEquals(2,SkillResultReader.read("detective",listOf("查验2号为红刀"),null).single().target)
    }
}
