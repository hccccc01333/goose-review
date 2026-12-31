package com.gooseassist.review

import com.gooseassist.assist.*
import com.gooseassist.data.db.GameEntity
import com.gooseassist.roleintel.*
import org.junit.Assert.*
import org.junit.Test

class EngineTimelineTest {
    private val game=GameEntity(id=42,startedAt=10000L,endedAt=90000L)
    private fun event(id:Long,kind:EventType,note:String,round:Int=1)=
        RoundEvent(id,kind,round,1000L,10000L+id*2000L,note)

    @Test fun originalSkillJournalRetainsTargetAndImage() {
        val image=EvidenceImage("evidence/game42/skill.jpg",1,1000L,3000L)
        val skill=RoleIntel("detective",IntelKind.CHECK,"红刀",target=7,origin=IntelOrigin.SCREEN,image=image)
        val replay=engineTimeline(game,listOf(event(2,EventType.MANUAL_NOTE,skill.note())),null,true)
        val mark=replay.marks.first {it.kind=="技能"}
        assertEquals(listOf(7),mark.seats)
        assertTrue(mark.text.contains("红刀"))
        assertEquals("engine:"+image.path,replay.sources[mark.frame])
        assertEquals("settlement:42",replay.sources.last())
    }

    @Test fun meetingSpeechAndMultipleRoundsKeepGameClock() {
        val rows=listOf(event(1,EventType.MEETING_START,"开会"), event(3,EventType.TRANSCRIPT,"5号：我在礼拜堂"),
            event(5,EventType.MEETING_END,"结束",2),event(6,EventType.SPEECH,"11号 轮到发言",2))
        val replay=engineTimeline(game,rows,null,false)
        assertEquals(listOf(2000L,6000L,10000L,12000L),replay.marks.map {it.at})
        assertEquals(listOf(5),replay.marks[1].seats)
        assertEquals(listOf(11),replay.marks.last().seats)
        assertFalse(replay.marks.any {it.frame>=0})
    }

    @Test fun earlyExitWithoutResultsDoesNotInventVictory() {
        val note=EncounterNote.format(EncounterEventKind.MET,listOf("8号","11号"),"彩灯区")
        val replay=engineTimeline(game,listOf(event(1,EventType.OBSERVE,note)),null,false)
        assertEquals(listOf(8,11),replay.marks.single().seats)
        assertTrue(replay.marks.single().text.contains("彩灯区"))
        assertTrue(replay.sources.isEmpty())
    }
}