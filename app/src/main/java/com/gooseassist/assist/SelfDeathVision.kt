package com.gooseassist.assist

import com.gooseassist.capture.OcrLine

/**
 * Narrow OCR signal for the local player's death overlay. Chat lines such as
 * "有人被击倒了" are ignored; the game also prints a spectator tip on the same screen.
 */
object SelfDeathVision {
    fun matches(lines: List<String>): Boolean {
        val normalized = lines.map { it.filter { c -> c.isLetterOrDigit() } }
        val text = normalized.joinToString(" ")
        // The exit confirmation always explains the rules for eliminated players.
        // That conditional help text says nothing about the local player's life state.
        val died = normalized.any { it in setOf("被击倒了", "你已阵亡", "你已出局") }
        if (!died) return false
        return "你可以随时点击左上角" in text ||
            "输入弹幕消息" in text
    }

    /** Recorded 1280x800 death banner and spectator input, normalized to the OCR image.
     * The observed game-214 OCR typo is accepted only inside this large banner slot. */
    fun matches(lines: List<OcrLine>, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val banner = lines.any {
            val text = it.text.filter { c -> c.isLetterOrDigit() }
            val x = (it.left + it.right) / 2f / width
            val y = (it.top + it.bottom) / 2f / height
            text in setOf("被击倒了", "你已阵亡", "你已出局", "波击圓了") &&
                x in .35f.. .65f && y in .22f.. .40f &&
                (it.right - it.left) >= width * .10f && (it.bottom - it.top) >= height * .035f
        }
        val spectatorInput = lines.any {
            val x = (it.left + it.right) / 2f / width
            val y = (it.top + it.bottom) / 2f / height
            "输入弹幕消息" in it.text && x in .35f.. .65f && y in .85f.. .98f
        }
        return banner && spectatorInput
    }
}
