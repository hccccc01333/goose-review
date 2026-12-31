package com.gooseassist.perception

import com.gooseassist.capture.OcrLine
import com.gooseassist.detect.VisibleCooldownTracker
import com.gooseassist.roleintel.*
import org.junit.Assert.*
import org.junit.Test

class ScanCooldownConsensusTest {
    private fun read(number: String="12",shift: Int=0)=CooldownUiRead(listOf(OcrLine("扫描",214+shift,344,234+shift,356),OcrLine(number,213+shift,300,235+shift,330)),1)
    @Test fun twoSupportedThresholdsKeepExactFractionInsteadOfRoundingToZero() {
        val r=ScanCooldownConsensus.select(listOf(read("0.6"),read("0.6"),CooldownUiRead(emptyList(),0)),640,500)!!
        assertEquals("0.6",r.lines.last().text)
    }
    @Test fun aSingleDimReadingCannotClaimAVisibleCD() {
        assertNull(ScanCooldownConsensus.select(listOf(read(),CooldownUiRead(emptyList(),0)),640,500))
        assertNotNull(ScanCooldownConsensus.select(listOf(read()),640,500,1))
    }
    @Test fun anyConflictingClearValueKeepsTheResultUnknownRatherThanVotingItAway() {
        assertNull(ScanCooldownConsensus.select(listOf(read("5"),read("5"),read("15")),640,500))
    }
    @Test fun mapRoomTextOrDisplacedCaptionsCannotBorrowNumbers() {
        assertNull(ScanCooldownConsensus.select(listOf(read(shift=150),read(shift=150)),640,500))
        assertNull(ScanCooldownConsensus.select(listOf(read(),read(shift=15)),640,500))
        val wrong=CooldownUiRead(listOf(OcrLine("扫描",214,344,234,356),OcrLine("12",500,300,530,330)),1)
        assertNull(ScanCooldownConsensus.select(listOf(wrong,wrong),640,500))
    }
    @Test fun duplicateAmbiguousMissingOrMalformedNumbersNeverBecomeZero() {
        val cases=listOf(read().copy(ambiguousLabels=setOf("扫描")),read().copy(lines=listOf(read().lines.first())),read("0,6"),
            read().let {it.copy(lines=it.lines+it.lines.first())},read().let {it.copy(lines=it.lines+OcrLine("7",260,300,280,330))})
        for(r in cases)assertNull(ScanCooldownConsensus.select(listOf(r,r),640,500))
    }
    @Test fun onlyReviewedDetectorMapControlsOptInAndTransitionsRejectInflightFrames() {
        assertTrue(CooldownMapPolicy.canCapture("detector",true))
        for(role in listOf("duck","engineer","awaken_detector",null))assertFalse(CooldownMapPolicy.canCapture(role,true))
        assertTrue(CooldownMapPolicy.accepts("detector",true,true,true))
        assertFalse(CooldownMapPolicy.accepts("detector",true,false,true));assertFalse(CooldownMapPolicy.accepts("detector",false,true,true))
        assertFalse(CooldownMapPolicy.accepts("duck",true,true,true));assertTrue(CooldownMapPolicy.accepts("duck",false,false,false))
    }
    @Test fun anUnverifiedMapResultIsConsumedToInvalidateTheOldReadingAndCannotRemind() {
        val t=VisibleCooldownTracker();t.update(read("0.6").lines,640,1000);t.update(read("0.3").lines,640,1300)
        assertTrue(CooldownMapPolicy.acceptsSource("detector",true,true))
        assertFalse(CooldownMapPolicy.accepts("detector",true,true,false))
        t.update(emptyList(),640,1500);assertTrue(t.ready(1600).isEmpty())
    }
    @Test fun sourceModeSurvivesUnknownStatusAndRoundResetDoesNotCarryItForward() {
        val t=VisibleCooldownTracker();val j=CooldownJournal()
        t.update(read("0.6").lines,640,1000);j.observed(t.snapshot(),1,1000,true,"SCAN_MAP_DIM_CONSENSUS")
        t.update(read("0.3").lines,640,1300);j.observed(t.snapshot(),2,1300,true,"SCAN_MAP_DIM_CONSENSUS")
        val observed=j.changed(t,1300,1000).single();assertEquals(true,observed.mapOpenAtObservation)
        t.update(emptyList(),640,1400);val unknown=j.changed(t,1400,1000).single()
        assertEquals("SCAN_MAP_DIM_CONSENSUS",unknown.readingMethod);assertEquals(observed.observedOffsetMs,unknown.observedOffsetMs)
        assertEquals(unknown,SkillCooldown.read(unknown.json()))
        j.reset(CooldownStart.AFTER_MEETING);t.reset();assertTrue(j.changed(t,2000,2000).isEmpty())
    }
}
