package com.gooseassist.assist

import com.gooseassist.capture.OcrLine

/**
 * 单人训练识别。
 *
 * 实际游戏画面给出的线索：
 * - 左上角小字「单人训练」，OCR 常见为「单人训练模式下进度条会实时增加」「游戏模式:单人训练」；
 * - 训练局里的非本人玩家名固定为「大白鹅玩家」「鸭子玩家」，而且不会移动。
 *
 * 这里只做文本与位置判断；多条线索可以互相补充，最终结果仍然允许用户手动改。
 */
object TrainingModeDetector {
    const val MARKER = "单人训练"

    private const val TOP_LEFT_MAX_X = 0.72f
    private const val TOP_LEFT_MAX_Y = 0.24f
    private const val SMALL_TEXT_MAX_HEIGHT = 0.08f

    private val trainingPlayerNames = listOf("大白鹅玩家", "鸭子玩家")

    /** 顶部 HUD（含右侧身份框）是否显示「单人训练」的说明文字。 */
    fun hudTrainingMarker(lines: List<OcrLine>, width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val maxLeft = width * TOP_LEFT_MAX_X
        val maxTop = height * TOP_LEFT_MAX_Y
        val maxTextHeight = height * SMALL_TEXT_MAX_HEIGHT
        return lines.any { line ->
            val text = normalize(line.text)
            MARKER in text &&
                line.left <= maxLeft &&
                line.top <= maxTop &&
                (line.bottom - line.top) <= maxTextHeight
        }
    }

    /** 玩家名 OCR 里出现了哪些训练局固定玩家名。 */
    fun trainingNamesIn(names: Collection<String>): Set<String> {
        val normalized = names.map(::normalize)
        return trainingPlayerNames.filterTo(linkedSetOf()) { bot ->
            normalized.any { it.contains(bot) }
        }
    }

    /** 只有两个固定玩家名都看到时，才把它当作名字侧的强证据。 */
    fun hasBothTrainingNames(names: Collection<String>): Boolean =
        trainingNamesIn(names).containsAll(trainingPlayerNames)

    private fun normalize(text: String): String = text
        .replace(" ", "")
        .replace("　", "")
        .replace("：", ":")
        .replace(":", "")
        .replace("·", "")
}
