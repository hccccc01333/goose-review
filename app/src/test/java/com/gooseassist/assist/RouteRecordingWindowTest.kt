package com.gooseassist.assist

import org.junit.Assert.*
import org.junit.Test

class RouteRecordingWindowTest {
    @Test fun noRouteIsAcceptedBeforeAnExplicitGameAndRoundStart() {
        val window = RouteRecordingWindow()
        assertNull(window.locate(10, 1_000))
        window.beginGame(10)
        assertNull(window.locate(10, 1_000))
        window.beginRound(1, 1_000)
        assertNull(window.locate(10, 999))
        val located = window.locate(10, 1_000)!!
        assertEquals(10L, located.gameEpoch)
        assertEquals(1, located.round)
        assertEquals(1_000L, located.anchor)
        assertNull(located.endExclusive)
    }

    @Test fun meetingCloseRetainsEarlierSourcesButRejectsTheBoundaryAndMeeting() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        window.endRound(2_000)
        val delayed = window.locate(10, 1_999)!!
        assertEquals(1, delayed.round)
        assertEquals(1_000L, delayed.anchor)
        assertEquals(2_000L, delayed.endExclusive)
        assertNull(window.locate(10, 2_000))
        assertNull(window.locate(10, 2_500))
    }

    @Test fun nextRoundDoesNotRelabelLatePreviousRoundSourcesOrFillTheMeetingGap() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        window.endRound(2_000)
        window.beginRound(2, 3_000)
        assertEquals(1, window.locate(10, 1_999)!!.round)
        assertEquals(1_000L, window.locate(10, 1_999)!!.anchor)
        assertNull(window.locate(10, 2_000))
        assertNull(window.locate(10, 2_999))
        assertEquals(2, window.locate(10, 3_000)!!.round)
        assertEquals(3_000L, window.locate(10, 3_000)!!.anchor)
    }

    @Test fun newGameRejectsOldEpochEvenWhenItsSourceTimeFitsTheNewRound() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        assertNotNull(window.locate(10, 1_500))
        window.beginGame(20)
        window.beginRound(1, 1_000)
        assertNull(window.locate(10, 1_500))
        assertNull(window.locate(30, 1_500))
        assertEquals(20L, window.locate(20, 1_500)!!.gameEpoch)
    }

    @Test fun sameMillisecondRoundHandoffAssignsTheSharedBoundaryOnlyToTheNewRound() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        window.endRound(2_000)
        assertNull(window.locate(10, 2_000))
        window.beginRound(2, 2_000)
        assertEquals(1, window.locate(10, 1_999)!!.round)
        val next = window.locate(10, 2_000)!!
        assertEquals(2, next.round)
        assertEquals(2_000L, next.anchor)
    }

    @Test fun currentGameRetainsClosedRoundsAcrossSeveralMeetings() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        window.endRound(2_000)
        window.beginRound(2, 3_000)
        window.endRound(4_000)
        window.beginRound(3, 5_000)
        assertEquals(listOf(1, 2, 3), listOf(1_999L, 3_999L, 5_000L).map { window.locate(10, it)!!.round })
        assertNull(window.locate(10, 4_000))
        assertNull(window.locate(10, 4_999))
    }

    @Test fun controlledDeliveryAfterRealLogMeetingBoundaryStillBelongsToPreviousRound() {
        // Source times from game 212 demonstrate the ordering risk. This is a controlled
        // delayed-delivery fixture: original fast-log row 7048 has no recovered batch.
        // It is not evidence that games 213/214/216 lost history at a meeting boundary.
        val window = RouteRecordingWindow()
        window.beginGame(715881161)
        window.beginRound(2, 716012489)
        window.endRound(716065363)
        val delayedSourceAt = 716065185L
        val deliveryFrameAt = 716065472L
        assertTrue(deliveryFrameAt > 716065363L)
        val located = window.locate(715881161, delayedSourceAt)!!
        assertEquals(2, located.round)
        assertEquals(716012489L, located.anchor)
        assertEquals(52_696L, delayedSourceAt - located.anchor)
        assertNull(window.locate(715881161, 716065363))
        assertNull(window.locate(715881161, deliveryFrameAt))
    }

    @Test fun zeroLengthRoundAcceptsNoSourceAndRepeatedCloseDoesNotExtendIt() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        window.endRound(1_000)
        window.endRound(2_000)
        assertNull(window.locate(10, 999))
        assertNull(window.locate(10, 1_000))
        assertNull(window.locate(10, 1_500))
    }

    @Test fun resetRejectsEvenPreviouslyValidEpochAndTime() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        window.reset()
        assertNull(window.locate(10, 1_500))
        window.beginGame(20)
        assertNull(window.locate(20, 1_500))
    }

    @Test fun overlappingRoundsAndBackwardsBoundariesAreRejectedWithoutChangingTheWindow() {
        val window = RouteRecordingWindow()
        window.beginGame(10)
        window.beginRound(1, 1_000)
        expectFailure<IllegalStateException> { window.beginRound(2, 1_500) }
        expectFailure<IllegalArgumentException> { window.endRound(999) }
        assertEquals(1, window.locate(10, 1_500)!!.round)
        window.endRound(2_000)
        expectFailure<IllegalArgumentException> { window.beginRound(2, 1_999) }
        expectFailure<IllegalArgumentException> { window.beginRound(1, 3_000) }
        assertNull(window.locate(10, 2_000))
        window.beginRound(2, 3_000)
        assertEquals(2, window.locate(10, 3_000)!!.round)
    }

    private inline fun <reified T : Throwable> expectFailure(action: () -> Unit) {
        try {
            action()
            throw AssertionError("Expected ${T::class.java.simpleName}")
        } catch (error: Throwable) {
            if (error !is T) throw error
        }
    }
}
