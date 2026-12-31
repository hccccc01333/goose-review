package com.gooseassist.roleintel

import com.gooseassist.capture.OcrLine
import com.gooseassist.detect.VisibleCooldownTracker
import org.junit.Assert.*
import org.junit.Test

class SkillCooldownJournalTest {
    private fun button(n: Int) = listOf(OcrLine("$n", 110, 100, 130, 120), OcrLine("击倒", 100, 135, 140, 155))
    @Test fun `first round meeting reset and observed restart have separate provenances`() {
        val tracker = VisibleCooldownTracker(); val journal = CooldownJournal()
        fun read(n: Int, at: Long, seq: Long): SkillCooldown {
            journal.observed(tracker.update(button(n), 400, at), seq, at)
            return journal.changed(tracker, at, 0).single()
        }
        assertEquals(CooldownStart.FIRST_ROUND, read(2, 0, 1).start)
        val confirmed = read(1, 1000, 2)
        assertEquals(CooldownStatus.COUNTDOWN, confirmed.status)
        assertEquals(IntelOrigin.SCREEN, confirmed.intel("sheriff").origin)
        assertEquals(confirmed, RoleIntel.read(confirmed.intel("sheriff").note())!!.cooldown)
        assertEquals(CooldownStatus.UNKNOWN, read(20, 2000, 3).status)
        assertEquals(CooldownStart.OBSERVED_RESTART, read(19, 3000, 4).start)
        tracker.reset(); journal.reset(CooldownStart.AFTER_MEETING)
        assertEquals(CooldownStart.AFTER_MEETING, read(25, 10000, 5).start)
    }

    @Test fun `timer estimate is inferred and remains distinct from observing zero`() {
        val tracker = VisibleCooldownTracker(); val journal = CooldownJournal()
        journal.observed(tracker.update(button(2), 400, 0), 1, 0); journal.changed(tracker, 0, 0)
        journal.observed(tracker.update(button(1), 400, 1000), 2, 1000); journal.changed(tracker, 1000, 0)
        tracker.ready(2000)
        val estimate = journal.changed(tracker, 2000, 0).single()
        assertEquals(CooldownStatus.END_ESTIMATED, estimate.status)
        assertEquals(1, estimate.observedSeconds)
        assertEquals(1000, estimate.observedOffsetMs)
        assertEquals(2, estimate.sourceSequence)
        assertTrue(estimate.notified)
        assertEquals(IntelOrigin.DERIVED, estimate.intel("duck").origin)
        assertTrue(journal.changed(tracker, 2100, 0).isEmpty())
        assertEquals(CooldownStatus.UNKNOWN, journal.changed(tracker, 3000, 0).single().status)
    }

    @Test fun `journal never carries a previous round timestamp or fabricates a new source sequence`() {
        val tracker = VisibleCooldownTracker(); val journal = CooldownJournal()
        journal.observed(tracker.update(button(20), 400, 1000), 42, 1000)
        assertTrue(journal.changed(tracker, 2000, 3000).isEmpty())
        assertTrue(CooldownJournal().changed(tracker, 1000, 0).isEmpty())
    }
}
