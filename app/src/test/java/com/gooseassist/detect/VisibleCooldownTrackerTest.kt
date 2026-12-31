package com.gooseassist.detect

import com.gooseassist.capture.OcrLine
import org.junit.Assert.*
import org.junit.Test

class VisibleCooldownTrackerTest {
    private fun button(seconds: Int, name: String = "击倒") = listOf(
        OcrLine(seconds.toString(), 110, 100, 130, 120), OcrLine(name, 100, 135, 140, 155))
    @Test fun readsDifferentFirstAndLaterRoundCooldowns() {
        val tracker = VisibleCooldownTracker()
        assertEquals(17000L, tracker.update(button(17), 400, 0).single().endsAt)
        tracker.reset()
        assertTrue(tracker.snapshot().isEmpty())
        assertEquals(40000L, tracker.update(button(20), 400, 20000).single().endsAt)
    }
    @Test fun supportsAllFactionsWithoutFixedDurations() {
        for (name in listOf("击倒", "扫描", "感染", "吞噬", "隐身", "查验")) {
            assertEquals(name, VisibleCooldownTracker().update(button(12, name), 400, 0).single().label)
        }
    }
    @Test fun readyRequiresConsecutiveCountdownEvidenceAndNotifiesOnce() {
        val tracker = VisibleCooldownTracker()
        tracker.update(button(2), 400, 0)
        assertTrue(tracker.ready(2000).isEmpty())
        tracker.update(button(1), 400, 1000)
        assertEquals(listOf("击倒"), tracker.ready(2000))
        assertTrue(tracker.ready(2100).isEmpty())
    }
    @Test fun unlabelledNumbersAndStaleScreensDoNotInventAvailability() {
        val tracker = VisibleCooldownTracker()
        assertTrue(tracker.update(listOf(OcrLine("15", 0, 0, 10, 10)), 400, 0).isEmpty())
        tracker.update(button(2), 400, 0); tracker.update(button(1), 400, 1000)
        assertTrue(tracker.ready(10000).isEmpty())
    }
}
