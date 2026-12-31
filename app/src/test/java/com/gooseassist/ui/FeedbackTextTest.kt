package com.gooseassist.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedbackTextTest {
    @Test fun defaultContainsOnlyVersionAndInput() {
        assertEquals("对局手记 · test\n打开战绩\n找不到记录", feedbackText("test", "  打开战绩\n找不到记录 ", null))
    }
    @Test fun optInAddsOnlyChosenDeviceInfo() {
        assertEquals("对局手记 · v1\n设备 · PAD · Android 15\n卡顿", feedbackText("v1", "卡顿", "PAD · Android 15"))
    }
    @Test fun blankDeviceIsOmitted() {
        assertEquals(feedbackText("v1", "卡顿", null), feedbackText("v1", "卡顿", " "))
    }
}
