package com.gooseassist.perception

import org.junit.Assert.*
import org.junit.Test

class CaptureVisibilityTest {
    @Test fun `review screen rejects both fresh images and outstanding game frames`() {
        val review=CaptureVisibility().transition(true,1000)
        assertFalse(review.accepts(900));assertFalse(review.accepts(1000));assertFalse(review.accepts(1100))
    }
    @Test fun `closing review still rejects queued images captured inside the app`() {
        val game=CaptureVisibility().transition(true,1000).transition(false,2000)
        assertFalse(game.accepts(1500));assertFalse(game.accepts(2000));assertTrue(game.accepts(2001))
    }
    @Test fun `stale or duplicate lifecycle changes cannot reopen the source gate`() {
        val review=CaptureVisibility().transition(true,1000)
        assertEquals(review,review.transition(false,900))
        assertEquals(review,review.transition(true,1100))
    }
}
