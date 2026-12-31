package com.gooseassist.util

import com.gooseassist.assist.TimerSnapshot
import com.gooseassist.detect.Phase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TimeFmt {

    /** 毫秒 -> mm:ss */
    fun mmss(ms: Long): String {
        val total = ms / 1000
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** epoch 毫秒 -> HH:mm:ss */
    fun wallClock(epochMs: Long): String {
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
    }
}

/**
 * 给定当前 elapsedRealtime 计算回合内已进行时间。
 * 回合中：now - 锚点；会议中/结束时：冻结值。
 */
fun TimerSnapshot.roundElapsedAt(nowElapsed: Long): Long {
    val value = if (phase == Phase.ROUND && timerRunning) {
        nowElapsed - roundAnchorElapsed
    } else {
        frozenElapsedMs
    }
    return value.coerceAtLeast(0L)
}
