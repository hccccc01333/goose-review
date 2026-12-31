package com.gooseassist.review

import com.gooseassist.assist.RoleBadgeCatalog
import com.gooseassist.capture.OcrLine
import org.junit.Assert.*
import org.junit.Test

class CommunityTest {
    @Test fun onlyExplicitSeatLabelsInsidePlayFieldCount() {
        fun line(text: String, x: Int = 470) = OcrLine(text, x, 230, x + 60, 270)
        val lines = listOf(line("15号玩家"), line("3 号"), line("3号"), line("0号"),
            line("16号"), line("2号", 0), line("12"), line("00:08"), line("投给5号"))
        assertEquals(listOf(3, 15), visibleNumbers(lines, 1000, 500))
        assertTrue(visibleNumbers(lines, 0, 500).isEmpty())
    }

    @Test fun reviewWindowIsExcluded() {
        assertFalse(gameplayText(listOf("对局手记", "你的身份", "鹅阵营")))
        assertTrue(gameplayText(listOf("你的身份", "鹅阵营")))
    }

    @Test fun withoutAnIconRequireTwoTextSignals() {
        val names = mapOf("first" to "侦探", "next" to "警长")
        val words = names.keys.associateWith {
            IntArray(120 * 32) { i -> if (i % 120 < 61) 225 else 8 }
        }
        val model = RoleBadgeCatalog(names, emptyMap(), words)
        fun reading(margin: Float) = RoleBadgeCatalog.Reading(null,
            RoleBadgeCatalog.Match("first", .89f, margin))
        assertEquals("first", model.decide(reading(.13f), listOf("侦探")))
        assertNull(model.decide(reading(.13f), emptyList()))
        assertNull(model.decide(reading(.13f), listOf("警长")))
        assertNull(model.decide(reading(.02f), listOf("侦探")))
        assertNull(model.inspect(IntArray(2560 * 100), 60, 20).icon)
    }
}
