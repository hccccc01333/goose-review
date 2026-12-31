package com.gooseassist.detect

/**
 * 模板类型：与状态机信号对应。
 * MEETING 类型同时产生 MEETING_START（出现）与 MEETING_END（消失）两个信号。
 */
enum class DetectKind { GAME_START, MEETING, GAME_END }

/**
 * 已加载的可匹配模板（灰度图 + 匹配置信度阈值）。
 */
class DetectTemplate(
    val id: String,
    val kind: DetectKind,
    val threshold: Double,
    val gray: GrayFrame,
)
