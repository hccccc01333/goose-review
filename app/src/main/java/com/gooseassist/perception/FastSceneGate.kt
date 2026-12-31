package com.gooseassist.perception

import com.gooseassist.detect.Phase
import com.gooseassist.detect.Signal

data class TimedSignal(val signal: Signal, val atMs: Long)

/** Debounce measured in capture time, not in slow OCR iterations. */
class FastSceneGate(private val resumeProofMs:Long=35L, private val lobbyProofMs:Long=35L) {
    private var resumedAt:Long?=null
    private var lastResumeSample=Long.MIN_VALUE
    private var candidate: Signal?=null
    private var firstAt=0L
    private var count=0
    private var lastLobby=Long.MIN_VALUE
    private var roleSeenAt=Long.MIN_VALUE/2
    private var minimumAt=Long.MIN_VALUE
    private var cardAt = Long.MIN_VALUE / 2
    private var markedStart = 0L
    private var lastMarked = 0L
    private var markedCount = 0

    /** Only fresh OCR from the pre-game role reveal can arm the early clock. */
    fun observeRoleCard(phase: Phase, atMs: Long, lines: List<String>) {
        if (phase != Phase.IDLE && phase != Phase.ENDED) return
        if (atMs < minimumAt || atMs <= cardAt) return
        if (lines.any { "你的角色" in it } && lines.any { "游戏模式" in it || "阵营" in it }) {
            cardAt = atMs
            markedCount = 0
        }
    }

    /** Accepted transitions can also arrive from OCR/manual controls. Queued
     * observations from before that transition must not reverse the phase. */
    fun advanceTo(atMs: Long) {
        minimumAt=maxOf(minimumAt,atMs)
        resumedAt=null
        cardAt = Long.MIN_VALUE / 2
        markedCount = 0
        if(firstAt<minimumAt) {candidate=null;count=0}
    }
    fun update(phase: Phase, scene: ScenePrediction, marker: Boolean, atMs: Long): TimedSignal? {
        if(atMs<minimumAt)return null
        if (scene.label == "LOBBY" && scene.confidence >= .9f) cardAt = Long.MIN_VALUE / 2
        // Overlapping sprites can suppress the scene score. Require a short burst
        // of independent map markers after the reveal, without guessing a seat.
        if ((phase == Phase.IDLE || phase == Phase.ENDED) && atMs - cardAt in 1L..10000L &&
            scene.label == "GAME" && marker) {
            if (markedCount == 0 || atMs - lastMarked !in 1L..250L) {
                markedStart = atMs
                markedCount = 0
            }
            lastMarked = atMs
            markedCount++
            if (markedCount >= 3 && atMs - markedStart >= 35L) {
                candidate = null
                count = 0
                markedCount = 0
                cardAt = Long.MIN_VALUE / 2
                return TimedSignal(Signal.GAME_START, markedStart)
            }
        } else markedCount = 0
        // The final exile can flash the game HUD for ~750 ms before the winner banner.
        // Require sustained map evidence but retain the start of the confirmed interval.
        if(phase==Phase.MEETING && resumeProofMs>35L) {
            if(scene.label=="GAME" && marker && scene.confidence>=.5f) {
                if(resumedAt==null || atMs-lastResumeSample !in 1..300)resumedAt=atMs
                lastResumeSample=atMs
                val start=resumedAt!!
                if(atMs-start>=resumeProofMs) {
                    resumedAt=null
                    return TimedSignal(Signal.MEETING_END,start)
                }
            } else resumedAt=null
            if(scene.label!="LOBBY") {candidate=null;count=0;return null}
        }
        if (scene.confidence<.9f) { candidate=null;count=0;return null }
        if (scene.label=="ROLE") roleSeenAt=atMs
        val next=when {
            scene.label=="LOBBY" && phase!=Phase.IDLE -> Signal.RESET
            scene.label in setOf("REPORT","MEETING") && phase==Phase.ROUND -> Signal.MEETING_START
            scene.label=="GAME" && (marker || atMs-roleSeenAt<10000) && phase==Phase.MEETING -> Signal.MEETING_END
            scene.label=="GAME" && (marker || atMs-roleSeenAt<10000) && phase in setOf(Phase.IDLE,Phase.ENDED) -> Signal.GAME_START
            else -> null
        }
        if (next==null) { candidate=null;count=0;return null }
        if (next==Signal.RESET && phase==Phase.ROUND) {
            // A visible minimap marker contradicts an abrupt lobby classification.
            if (marker) {candidate=null;count=0;return null}
            if (candidate==next && atMs-lastLobby !in 1..300) candidate=null
            lastLobby=atMs
        }
        if (candidate==next) count++ else { candidate=next;firstAt=atMs;count=1 }
        val proof=if(next==Signal.RESET && phase==Phase.ROUND) lobbyProofMs else 35L
        if (count<2 || atMs-firstAt<proof) return null
        candidate=null;count=0
        return TimedSignal(next,firstAt)
    }
}
