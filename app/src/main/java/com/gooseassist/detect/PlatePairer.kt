package com.gooseassist.detect

import com.gooseassist.capture.OcrLine
import kotlin.math.abs

/** 名牌在识别基准图上的包围盒（用于 HUD 锚定到游戏画面） */
data class PlateBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** 名牌识别结果：编号 + 名字 + 圆点颜色 + 位置框（颜色/位置可能晚几帧才取到） */
data class PlayerPlate(
    val number: String,
    val name: String,
    val color: String? = null,
    val box: PlateBox? = null,
    val redName: Boolean = false,
    val nameBox: PlateBox? = null,
)

/**
 * 把 OCR 行配成「编号 ↔ 名字」。
 * 实拍截图里编号圆点在名字左侧、几乎同一高度；也可能被 OCR 连成一行「14迪士尼在逃」。
 */
object PlatePairer {

    // 名字必须以非数字开头，否则「14」会被拆成「1」+「4」
    private val INLINE = Regex("^(\\d{1,2})\\s*(\\D.*)$")

    fun pair(
        lines: List<OcrLine>,
        colorOf: (OcrLine) -> String? = { null },
        isValidName: (String) -> Boolean = { it.isNotBlank() },
    ): List<PlayerPlate> {
        // 纯数字行是编号本身，不能当名字候选（否则「14」会和自己配对）
        val nameLines = lines.filter {
            it.text.trim().toIntOrNull() == null && isValidName(it.text)
        }
        val plates = mutableListOf<PlayerPlate>()
        for (line in lines) {
            val text = line.text.trim()
            val inline = INLINE.find(text)
            if (inline != null) {
                val number = inline.groupValues[1].toIntOrNull()
                val name = inline.groupValues[2].trim().take(10)
                if (number != null && number in 1..15 && isValidName(name)) {
                    plates += PlayerPlate(
                        number.toString(), name, colorOf(line),
                        PlateBox(line.left, line.top, line.right, line.bottom),
                        nameBox=PlateBox(line.left,line.top,line.right,line.bottom),
                    )
                    continue
                }
            }
            val number = text.takeIf { it.length <= 2 }?.toIntOrNull()
            if (number == null || number !in 1..15) continue
            val near = nameLines.filter { candidate ->
                val dy = abs((candidate.top + candidate.bottom) - (line.top + line.bottom)) / 2
                val dx = candidate.left - line.right
                dy <= 60 && dx in -30..260
            }.minByOrNull { it.left - line.right } ?: continue
            val name = near.text.trim().take(10)
            if (!isValidName(name)) continue
            plates += PlayerPlate(
                number.toString(), name, colorOf(line),
                PlateBox(line.left, line.top, line.right, line.bottom),
                nameBox=PlateBox(near.left,near.top,near.right,near.bottom),
            )
        }
        return consistentNumbers(plates)
    }

    fun consistentNumbers(plates: List<PlayerPlate>): List<PlayerPlate> = plates.groupBy {it.number}.values.mapNotNull {group ->
        if(group.map {it.name}.filter {it.isNotBlank()}.distinct().size>1)null
        else group.maxByOrNull {if(it.name.isNotBlank())2 else if(it.color!=null)1 else 0}
    }

    fun unmatchedNameLines(lines: List<OcrLine>,plates: List<PlayerPlate>,isValidName: (String)->Boolean): List<OcrLine> =
        lines.filter {line -> isValidName(line.text) && plates.none {plate ->
            val box=plate.nameBox
            box!=null && (line.left+line.right)/2 in box.left..box.right &&
                (line.top+line.bottom)/2 in box.top..box.bottom
        }}
}
