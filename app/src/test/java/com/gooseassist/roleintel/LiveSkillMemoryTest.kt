package com.gooseassist.roleintel

import com.gooseassist.capture.OcrLine
import com.gooseassist.detect.*
import com.gooseassist.perception.FastBadge
import com.gooseassist.perception.FastBadgeTracks
import org.junit.Assert.*
import org.junit.Test

class LiveSkillMemoryTest {
    @Test fun captionsNeedIndependentFramesAndExplicitExit() {
        val memory = VentButtonMemory()
        fun frame(seq: Long, vararg labels: String) = memory.observe(seq, seq * 500, labels.toList())
        assertNull(frame(1, "离开地道"))
        assertNull(frame(1, "离开地道"))
        assertNull(frame(7, "离开地道"))
        assertTrue(frame(8, "离开地道")!!.startsWith("地道内"))
        assertNull(frame(9))
        assertNull(frame(10, "进入地道", "离开地道"))
        assertNull(frame(11, "进入地道"))
        assertTrue(frame(12, "进人地道")!!.startsWith("地道外"))
        memory.reset()
        assertNull(frame(13, "进入地道"))
    }

    @Test fun newViewOrRoundClearsSightings() {
        val memory = WatchSightings()
        assertEquals(listOf(2,4), memory.fresh(1,1,9,listOf(4,2,9,4)))
        assertEquals(listOf(5), memory.fresh(1,1,9,listOf(4,5)))
        assertEquals(listOf(4), memory.fresh(1,2,9,listOf(4)))
        assertEquals(listOf(4), memory.fresh(2,2,9,listOf(4)))
    }

    @Test fun cooldownRetainsNewCyclesAndVerifiedZero() {
        val memory = CooldownHighlights()
        val cd = SkillCooldown("调查", CooldownChannel.ABILITY, 1, CooldownStart.FIRST_ROUND,
            CooldownStatus.COUNTDOWN, 10, 0, 10000, 1, false)
        assertTrue(memory.accept(cd))
        assertFalse(memory.accept(cd.copy(observedSeconds = 9)))
        assertFalse(memory.accept(cd.copy(status = CooldownStatus.UNKNOWN)))
        assertTrue(memory.accept(cd.copy(status = CooldownStatus.END_ESTIMATED)))
        assertTrue(memory.accept(cd.copy(status = CooldownStatus.ZERO_OBSERVED, observedSeconds = 0)))
        assertFalse(memory.accept(cd))
        assertTrue(memory.accept(cd.copy(cycle = 2)))
        memory.reset()
        assertTrue(memory.accept(cd))
    }

    @Test fun detectiveOcrCorrectionOnlyInHud() {
        fun role(x: Int) = OwnRoleReader.read(listOf(OcrLine("侦採",x,93,x+30,108)),1280,800,
            listOf("侦探" to "detective"),"GAME",.99f,Phase.ROUND,false,false,true)?.roleId
        assertEquals("detective",role(398))
        assertNull(role(600))
    }

    @Test fun movingCrowdMaintainsConfirmedSeatsOnly() {
        val tracks = FastBadgeTracks()
        fun badge(n:Int,x:Float,y:Float) = FastBadge(n,"",x,y,.04f,.99f,false)
        fun frame(at:Long,vararg badges:FastBadge) = tracks.observe(at,at,badges.toList(),1).map { it.number }
        assertTrue(frame(1,badge(4,.39f,.39f),badge(2,.28f,.40f)).isEmpty())
        frame(100,badge(4,.39f,.42f),badge(2,.29f,.47f))
        assertEquals(listOf(4,2),frame(408,badge(4,.37f,.58f),badge(2,.35f,.67f),badge(3,.34f,.6f)))
        assertTrue(frame(720,badge(4,.39f,.38f),badge(2,.36f,.95f)).isEmpty())
    }
}
