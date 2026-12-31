package com.gooseassist.assist

import com.gooseassist.capture.OcrLine
import com.gooseassist.perception.*
import com.gooseassist.roleintel.*
import org.junit.Assert.*
import org.junit.Test

class ContinuousMemoryTest {
    private fun image(at:Long,round:Int=1)=EvidenceImage("evidence/a/$at.jpg",round,at,1000+at)
    private val bell=RoundEvent(1,EventType.MEETING_START,1,5000,6000,"会议")
    private fun sight(at:Long,photo:Long?=null,n:Int=2)=SeatSighting(1,at,n,
        SpatialEvidence(null,null,image=photo?.let {image(it)}),listOf(3),mapOf(3 to 680L))

    @Test fun previousPictureKeepsItsOwnTimestampAndNeverCrossesSeatRoundOrBell() {
        fun index(vararg input:SeatSighting)=SeatMemory.build(1,7,listOf(bell),input.toList())
        val last=sight(4500)
        val first=sight(3700,3650)
        val row=index(last,first,sight(5200,5200)).overview.single().row
        assertEquals(4500L,row.at)
        assertTrue("早850毫秒" in row.label && "累计同框" in row.label)
        assertEquals(3650L,EvidenceCaption.image(row.open!!)!!.offsetMs)
        assertNull(index(last,sight(3500,3499)).overview.single().row.open)
        assertNull(index(last,first.copy(round=2)).overview.single().row.open)
        assertNull(index(last,first.copy(number=8)).overview.first().row.open)
        assertNull(index(last,first.copy(spatial=first.spatial.copy(perceptionMode="BIRDWATCH"))).overview.single().row.open)
    }

    @Test fun onlyCandidatesAreSeparateAndEarlierSightingsSurviveReturns() {
        val ref=image(4200)
        val card=RecallCard(RecallKind.SIGHTING,ref,listOf(ref),setOf(2,5,7),emptySet(),null,null)
        val ev=RoundEvent(2,EventType.OBSERVE,1,4200,6200,card.note(null))
        val table=SeatMemory.build(1,7,listOf(ev,bell),listOf(sight(100),sight(2700),sight(4620)),
            emptyList(),null,setOf(2,5,7,9))
        assertEquals(listOf(2),table.overview.map {it.seat})
        assertEquals(listOf(5),table.candidates.map {it.seat})
        assertEquals(listOf(9),table.unseen)
        assertTrue(table.players.getValue(2).any {"再次目击" in it.label})
        assertNotNull(table.candidates.single().row.open)
    }

    @Test fun openingImageMustHaveIndependentSupportAndExcludeSelf() {
        val r=RoundRecall({true},{_,_,_->null}) { fail("unverified post") }
        r.begin(1,1000)
        fun badge(n:Int)=FastBadge(n,"",.45f,.35f,.04f,.95f,false)
        val badges=listOf(badge(2),badge(7),badge(9),badge(9))
        r.observeOpening(1100,1,badges,image(100))
        r.observeOpening(1220,1,badges,null)
        assertTrue(r.provisional().isEmpty())
        r.observeOpening(1260,2,badges,null)
        assertEquals(2,r.provisional().size)
        r.finish(1400,true)
        val recovered=mutableListOf<Int>()
        repeat(2){r.bindSelf(7){photo,n->assertEquals(100L,photo.offsetMs);recovered+=n}}
        assertEquals(listOf(2),recovered)
        assertTrue(r.provisional().isEmpty())
        r.begin(1,2000)
        r.observeOpening(2100,4,badges,image(100).copy(sourceAt=2100))
        r.interrupt(2150)
        r.observeOpening(2300,5,badges,null)
        assertTrue(r.provisional().isEmpty())
    }

    @Test fun singleUnboundGlimpseStaysCandidateAndNeverBecomesAConfirmedEncounter() {
        val cards=mutableListOf<RecallCard>()
        val r=RoundRecall({true},{f,_,_->image(f.at-1000)}){ cards+=it }
        r.begin(1,1000)
        r.frame(RecallFrame(1100,1,byteArrayOf(1),setOf(4)),null)
        r.frame(RecallFrame(1500,2,byteArrayOf(2),emptySet()),null)
        assertEquals(1,r.provisional().size)
        r.bindSelf(7){_,_->fail("candidate promoted")}
        assertTrue(cards.single().repeated.isEmpty())
    }

    @Test fun repeatedPairNeedsTwoActualSharedFrames() {
        fun frame(at:Long,vararg seats:Int)=RecallFrame(at,at,byteArrayOf(1),seats.toSet())
        val w=RecallWindow(0)
        w.append(frame(100,1),7)
        w.append(frame(220,2),7)
        assertFalse(w.append(frame(330,1,2),7).any {it.kind==RecallKind.CROWD})
        val pair=w.append(frame(480,1,2),7).single {it.kind==RecallKind.CROWD}
        assertEquals(setOf(1,2),pair.confirmedSeats)
        val group=w.append(frame(591,1,2,3),7).single {it.kind==RecallKind.CROWD}
        assertEquals(setOf(1,2,3),group.primary.seats)
    }

    @Test fun changedButtonsBypassQueueButNotAmbiguousOrUnverifiedScan() {
        val gate=CooldownDispatch()
        val local=CooldownUiRead(listOf(OcrLine("9",0,0,10,10)),1)
        assertTrue(gate.preferLocal("engineer",1,100,local))
        assertFalse(gate.preferLocal("engineer",1,350,local))
        assertTrue(gate.preferLocal("engineer",1,500,local.copy(lines=listOf(OcrLine("8",0,0,10,10)))))
        assertFalse(gate.preferLocal("engineer",1,800,local.copy(ambiguousLabels=setOf("隐藏"))))
        assertFalse(gate.preferLocal("detector",1,900,local))
        val cadence=VentScanCadence()
        assertFalse(cadence.take("engineer",1))
        cadence.measured("engineer",false,2100.0)
        assertTrue(cadence.take("engineer",1))
        assertFalse(cadence.take("engineer",1))
        cadence.measured("engineer",false,900.0)
        assertFalse(cadence.take("engineer",2))
    }

    @Test fun rapidTaskFramesAndOneMissingBirdwatchExitFrame() {
        val journal=MeetingTaskJournal()
        val sample=TaskProgressSample(TaskCountEstimate(1,1),6,22)
        for(i in 1L..3L)assertNull(journal.observe(1,1,i,i*50,sample))
        assertNotNull(journal.observe(1,1,4,200,sample))
        val gate=ViewControlTracker()
        val policy=VisionPolicy().transition(VisionMode.BIRDWATCH,1000)
        assertNull(gate.observe("birdwatcher",1,1500,VisionMode.NORMAL,policy))
        assertNull(gate.observe("birdwatcher",2,1600,null,policy))
        assertEquals(VisionMode.NORMAL,gate.observe("birdwatcher",3,1760,VisionMode.NORMAL,policy)?.mode)
    }
}
