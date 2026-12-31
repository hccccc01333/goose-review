package com.gooseassist.assist

import org.junit.Assert.*
import org.junit.Test

class RecordingLifeGateTest {
    private fun life(state: SelfLifeState, at: Long, source: String = "PLAYER_RECORDED", id: String = "$state:$at") =
        SelfLifeStatus(state, 7, 1, at, 10_000L + at, id, source)
    private fun observe(gate: RecordingLifeGate, status: SelfLifeStatus, now: Long = 500L) =
        gate.observeStatus(status, now, 10_000L + now)

    @Test fun publicExileStopsSourceRecordingAndItsRetractionReopensIt() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.DEAD, 100, "PUBLIC_MEETING"))
        assertEquals(100L, gate.cutoffElapsed)
        assertEquals(RecordingDeathSource.PUBLIC_MEETING, gate.deathSource)
        assertFalse(gate.observeBanner(200, true))
        observe(gate, SelfLifeStatus(selfNumber = 6)) // corrected own seat, or a skipped result revision
        assertNull(gate.cutoffElapsed)
        assertTrue(gate.observeBanner(300, true))
    }

    @Test fun explicitManualDeathAlsoEstablishesAWriterBoundary() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.DEAD, 100))
        assertEquals(100L, gate.cutoffElapsed)
        assertEquals(RecordingDeathSource.STRUCTURED_LIFE, gate.deathSource)
        observe(gate, SelfLifeStatus())
        assertEquals(100L, gate.cutoffElapsed)
    }

    @Test fun startupUnknownDoesNotInventADeathOrEraseAPendingScreenDeath() {
        val gate = RecordingLifeGate()
        observe(gate, SelfLifeStatus())
        assertNull(gate.cutoffElapsed)
        assertTrue(gate.observeBanner(100, true))
        observe(gate, SelfLifeStatus()) // event persistence/flow has not caught up yet
        assertEquals(100L, gate.cutoffElapsed)
        assertEquals(RecordingDeathSource.SCREEN, gate.deathSource)
    }

    @Test fun retractingAPublicDeathCannotEraseAnIndependentEarlierScreenDeath() {
        val gate = RecordingLifeGate()
        assertTrue(gate.observeBanner(100, true))
        observe(gate, life(SelfLifeState.DEAD, 200, "PUBLIC_MEETING"))
        observe(gate, SelfLifeStatus())
        assertEquals(100L, gate.cutoffElapsed)
        assertEquals(RecordingDeathSource.SCREEN, gate.deathSource)
    }

    @Test fun aliveBeforeSlowDeathResultPreventsAnyRouteTruncation() {
        val gate = RecordingLifeGate()
        // The death frame was captured at 100; OCR completes after the user's alive correction at 200.
        observe(gate, life(SelfLifeState.ALIVE, 200))
        assertEquals(200L, gate.aliveOverrideElapsed)
        assertFalse(gate.observeBanner(100, true))
        assertNull(gate.cutoffElapsed)
        // Even an already queued structured record for the old capture cannot stop the writer.
        observe(gate, life(SelfLifeState.DEAD, 100))
        assertNull(gate.cutoffElapsed)
    }

    @Test fun aliveAtTheSameSourceInstantWinsOverTheDeathCandidate() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.ALIVE, 200))
        assertFalse(gate.observeBanner(200, true))
        observe(gate, life(SelfLifeState.DEAD, 200))
        assertNull(gate.cutoffElapsed)
    }

    @Test fun aliveCorrectionClearsScreenAndStructuredBoundariesButKeepsTheCurrentBannerSuppressed() {
        val gate = RecordingLifeGate()
        assertTrue(gate.observeBanner(100, true))
        observe(gate, life(SelfLifeState.DEAD, 100))
        observe(gate, life(SelfLifeState.ALIVE, 200))
        assertNull(gate.cutoffElapsed)
        assertTrue(gate.bannerOverridden)
        assertFalse(gate.observeBanner(210, true))
        assertFalse(gate.observeBanner(220, true))
        assertNull(gate.cutoffElapsed)
    }

    @Test fun onlyAFreshNonDeathFrameAfterTheCorrectionRearmsBannerDetection() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.ALIVE, 200))
        gate.observeBanner(150, false) // slow pre-correction OCR must not clear the override
        gate.observeBanner(200, false)
        assertTrue(gate.bannerOverridden)
        assertFalse(gate.observeBanner(210, true))
        gate.observeBanner(220, false)
        assertFalse(gate.bannerOverridden)
        assertTrue(gate.observeBanner(230, true))
        assertEquals(230L, gate.cutoffElapsed)
    }

    @Test fun repeatedAliveSnapshotDoesNotRearmAnAlreadyClearedBannerOverride() {
        val gate = RecordingLifeGate()
        val alive = life(SelfLifeState.ALIVE, 200)
        observe(gate, alive)
        gate.observeBanner(210, false)
        observe(gate, alive, 600)
        assertFalse(gate.bannerOverridden)
        assertTrue(gate.observeBanner(220, true))
    }

    @Test fun oldAliveSnapshotCannotUndoANewerPendingScreenDeath() {
        val gate = RecordingLifeGate()
        assertTrue(gate.observeBanner(300, true))
        observe(gate, life(SelfLifeState.ALIVE, 200))
        assertEquals(300L, gate.cutoffElapsed)
        assertFalse(gate.bannerOverridden)
    }

    @Test fun anOlderAliveRecordCannotWeakenTheLatestCorrection() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.ALIVE, 300))
        observe(gate, life(SelfLifeState.ALIVE, 200))
        assertEquals(300L, gate.aliveOverrideElapsed)
        assertFalse(gate.observeBanner(250, true))
    }

    @Test fun duplicateAndOutOfOrderBannerFramesNeverClearTheOverrideOrRepeatADeath() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.ALIVE, 100))
        assertFalse(gate.observeBanner(200, true))
        gate.observeBanner(150, false)
        gate.observeBanner(200, false)
        assertTrue(gate.bannerOverridden)
        gate.observeBanner(210, false)
        assertTrue(gate.observeBanner(220, true))
        assertFalse(gate.observeBanner(220, true))
        assertFalse(gate.observeBanner(230, true))
    }

    @Test fun futureSourceWallClockCannotCreateAFutureCutoff() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.DEAD, 900), 500)
        assertEquals(500L, gate.cutoffElapsed)
        val capture = RecordingLifeGate()
        assertTrue(capture.observeBanner(900, true, nowElapsed = 500))
        assertEquals(500L, capture.cutoffElapsed)
    }

    @Test fun oldOrMissingWallClocksAreBoundedWithoutUsingRoundOffsetAsElapsed() {
        val old = RecordingLifeGate()
        old.observeStatus(life(SelfLifeState.DEAD, 100).copy(sinceWallClock = 1), 500, Long.MAX_VALUE)
        assertEquals(0L, old.cutoffElapsed)
        val legacy = RecordingLifeGate()
        observe(legacy, life(SelfLifeState.DEAD, 100).copy(sinceWallClock = null))
        assertEquals(500L, legacy.cutoffElapsed)
    }

    @Test fun repeatedSourceKeepsItsFirstClockMapping() {
        val gate = RecordingLifeGate()
        val death = life(SelfLifeState.DEAD, 100, "PUBLIC_MEETING")
        observe(gate, death)
        gate.observeStatus(death, 600, 10_900) // a wall-clock adjustment is not a later death
        assertEquals(100L, gate.cutoffElapsed)
    }

    @Test fun resetAllowsTheNextGameToRecordAndForgetsThePreviousBannerLease() {
        val gate = RecordingLifeGate()
        observe(gate, life(SelfLifeState.ALIVE, 200))
        gate.observeBanner(250, false)
        assertTrue(gate.observeBanner(300, true))
        gate.reset()
        assertNull(gate.cutoffElapsed)
        assertNull(gate.aliveOverrideElapsed)
        assertFalse(gate.bannerOverridden)
        assertTrue(gate.observeBanner(50, true))
    }
}
