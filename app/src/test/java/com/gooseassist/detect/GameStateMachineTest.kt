package com.gooseassist.detect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameStateMachineTest {

    @Test
    fun `开局后进入回合`() {
        val machine = GameStateMachine()
        assertTrue(machine.onSignal(Signal.GAME_START))
        assertEquals(Phase.ROUND, machine.phase)
        assertEquals(0, machine.meetingCount)
    }

    @Test
    fun `待机时乱序信号被忽略`() {
        val machine = GameStateMachine()
        assertFalse(machine.onSignal(Signal.MEETING_START))
        assertFalse(machine.onSignal(Signal.MEETING_END))
        assertFalse(machine.onSignal(Signal.GAME_END))
        assertEquals(Phase.IDLE, machine.phase)
    }

    @Test
    fun `会议开始与结束`() {
        val machine = GameStateMachine()
        machine.onSignal(Signal.GAME_START)
        assertTrue(machine.onSignal(Signal.MEETING_START))
        assertEquals(Phase.MEETING, machine.phase)
        assertEquals(1, machine.meetingCount)
        assertTrue(machine.onSignal(Signal.MEETING_END))
        assertEquals(Phase.ROUND, machine.phase)

        assertTrue(machine.onSignal(Signal.MEETING_START))
        assertEquals(Phase.MEETING, machine.phase)
        assertEquals(2, machine.meetingCount)
    }

    @Test
    fun `会议中重复的会议开始信号被忽略`() {
        val machine = GameStateMachine()
        machine.onSignal(Signal.GAME_START)
        machine.onSignal(Signal.MEETING_START)
        assertFalse(machine.onSignal(Signal.MEETING_START))
        assertEquals(1, machine.meetingCount)
    }

    @Test
    fun `回合中重复开局信号被忽略`() {
        val machine = GameStateMachine()
        machine.onSignal(Signal.GAME_START)
        assertFalse(machine.onSignal(Signal.GAME_START))
        assertEquals(Phase.ROUND, machine.phase)
    }

    @Test
    fun `结束后重新开局`() {
        val machine = GameStateMachine()
        machine.onSignal(Signal.GAME_START)
        machine.onSignal(Signal.MEETING_START)
        assertTrue(machine.onSignal(Signal.GAME_END))
        assertEquals(Phase.ENDED, machine.phase)

        assertTrue(machine.onSignal(Signal.GAME_START))
        assertEquals(Phase.ROUND, machine.phase)
        assertEquals(0, machine.meetingCount)
    }

    @Test
    fun `重置回到待机`() {
        val machine = GameStateMachine()
        machine.onSignal(Signal.GAME_START)
        machine.onSignal(Signal.MEETING_START)
        assertTrue(machine.onSignal(Signal.RESET))
        assertEquals(Phase.IDLE, machine.phase)
        assertEquals(0, machine.meetingCount)
    }
}
