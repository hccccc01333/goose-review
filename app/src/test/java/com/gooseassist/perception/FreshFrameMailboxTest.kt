package com.gooseassist.perception

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class FreshFrameMailboxTest {
    @Test fun storedScreenshotCannotSatisfyTheNextOcrRequest()=runBlocking {
        val frames=FreshFrameMailbox<Long> {it};frames.publish(1)
        val next=async(start=CoroutineStart.UNDISPATCHED) {frames.awaitNew()}
        assertFalse(next.isCompleted);assertTrue(frames.consumeRequest())
        frames.publish(2);assertEquals(2L,next.await())
    }
    @Test fun concurrentScreenshotAndOcrRequestsCanShareOneNewCapture()=runBlocking {
        val frames=FreshFrameMailbox<Long> {it}
        val a=async(start=CoroutineStart.UNDISPATCHED) {frames.awaitNew()}
        val b=async(start=CoroutineStart.UNDISPATCHED) {frames.awaitNew()}
        assertTrue(frames.consumeRequest());assertFalse(frames.consumeRequest())
        frames.publish(5);assertEquals(5L,a.await());assertEquals(5L,b.await())
    }
    @Test fun pausedProducerTimesOutWithoutReturningAnOldFrame()=runBlocking {
        val frames=FreshFrameMailbox<Long> {it};frames.publish(3)
        assertNull(frames.awaitNew(10))
    }
}
