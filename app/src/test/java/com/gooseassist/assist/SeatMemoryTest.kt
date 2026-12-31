package com.gooseassist.assist

import com.gooseassist.roleintel.*
import org.junit.Assert.*
import org.junit.Test

class SeatMemoryTest {
    private fun frame(at:Long,vararg seats:Int)=RecallFrame(at,at,byteArrayOf(1),seats.toSet())
    private fun record(cards:MutableList<RecallCard>)=RoundRecall({true},{ f,r,a ->
        EvidenceImage("evidence/a/${f.sequence}.jpg",r,f.at-a,f.at)
    }) {cards+=it}.apply {begin(1,1000)}

    @Test fun laterFramesOnlyCorroborateOriginalNumbers() {
        val cards=mutableListOf<RecallCard>()
        val r=record(cards)
        r.frame(frame(1100,3,9),null)
        r.frame(frame(1290,2,3,9),null)
        r.frame(frame(1425,2,5),null)
        r.finish(1800,true)
        val card=cards.single { it.kind==RecallKind.CROWD }
        assertEquals(setOf(2,3,9),card.repeated)
        assertFalse(5 in card.seats)
        assertEquals(card,RecallCard.read(card.note(null)))
        val recovered=mutableSetOf<Int>()
        r.bindSelf(3) { _,n->recovered+=n }
        assertEquals(setOf(2,9),recovered)
        val event=RoundEvent(1,EventType.OBSERVE,1,290,1234,card.note(null))
        val index=SeatMemory.build(1,3,listOf(event),emptyList())
        assertFalse(3 in index.players)
        val seen=index.players.getValue(5).single()
        assertEquals(425L,seen.at)
        assertEquals(1425L,RecallCard.read(seen.open!!.note)!!.primary.sourceAt)
        assertFalse("5号" in index.players.getValue(9).single().label)
    }

    @Test fun viewSwitchCannotCorroborateNormalCrowdOrBackfillBirdwatch() {
        val cards=mutableListOf<RecallCard>()
        val r=record(cards)
        r.frame(frame(1050,1),null)
        r.frame(frame(1200,1,2,3),null)
        r.frame(frame(1350,2,3,4),null,false)
        r.frame(frame(1500,2,3,4),null,false)
        r.finish(2000,true)
        val normal=cards.single {it.kind==RecallKind.CROWD && !it.specialView}
        assertEquals(setOf(1),normal.repeated)
        val peers=mutableSetOf<Int>()
        r.bindSelf(1) { _,n->peers+=n }
        assertTrue(peers.isEmpty())
    }

    @Test fun missingExitIsExplicitAndCooldownIsNotAnAction() {
        fun effect(t:Long,status:EffectStatus)=RoundEvent(t,EventType.OBSERVE,1,t,1234,
            RoleIntel("engineer",IntelKind.ACTION,"按钮",origin=IntelOrigin.SCREEN,
                effect=SkillEffect("vent","地道",status,SkillScope.ROUND)).note())
        val start=effect(200,EffectStatus.APPLIED)
        val end=effect(400,EffectStatus.ENDED)
        val cd=start.copy(note=RoleIntel("engineer",IntelKind.COOLDOWN,"3秒").note())
        val m=SeatMemory.build(1,1,listOf(cd,start),emptyList())
        assertTrue(m.summary.contains("结束时间未确认"))
        assertEquals(1,m.skills.size)
        assertFalse(SeatMemory.build(1,1,listOf(end,start),emptyList()).summary.contains("结束时间未确认"))
        assertTrue(SeatMemory.build(2,1,listOf(start),emptyList()).skills.isEmpty())
    }

    @Test fun taskEstimateNeedsAdditionalEvidenceBeforeDecreasing() {
        val j=MeetingTaskJournal()
        fun read(seq:Long,n:Int?)=j.observe(1,1,seq,seq*500,
            TaskProgressSample(n?.let {TaskCountEstimate(it,it)},22,20))
        read(1,5);read(2,5)
        read(3,null);read(4,null)
        assertEquals(5,j.latest(1,1)!!.sample.count!!.minimum)
        read(5,4);assertNull(read(6,4));assertNotNull(read(7,4))
    }
}
