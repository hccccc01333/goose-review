package com.gooseassist.capture

/** 带画面坐标的 OCR 文本行：用于把玩家编号与旁边的名字配对 */
data class OcrLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)
