package com.gooseassist.assist

import com.gooseassist.detect.PlayerPlate

/**
 * 会议一句话速记：把时间轴里的最新信息拼成一段可以直接复述的发言稿。
 * 全部来自本地 OCR / 自动记录，不调用任何外部服务。
 */
object MeetingBrief {

    private val AREA = Regex("区域：([^ ·]+)")
    private val PREFIX = Regex("^【[^】]+】")

    fun build(notes: List<String>, plates: Map<String, PlayerPlate>, roleName: String?): String {
        val parts = mutableListOf<String>()

        notes.asReversed().firstNotNullOfOrNull { AREA.find(it)?.groupValues?.get(1) }
            ?.takeIf { it.isNotBlank() && it != "未知区域" }
            ?.let { parts += "我在$it" }

        val taskNotes = notes.filter { "【任务】" in it }.takeLast(2).map(::clean)
        if (taskNotes.isNotEmpty()) parts += taskNotes.joinToString("、")

        if (plates.isNotEmpty()) {
            val known = plates.values.toList().takeLast(4).joinToString("、") { p ->
                "${p.number}号${p.name}" + (p.color?.let { "（$it）" }.orEmpty())
            }
            parts += "附近有：$known"
        }

        roleName?.takeIf { it.isNotBlank() }?.let { parts += "我是$it" }

        val skillNotes = notes.filter { it.contains("技能触发") || it.contains("【冷却】") }
            .takeLast(1).map(::clean)
        if (skillNotes.isNotEmpty()) parts += skillNotes

        return if (parts.isEmpty()) "暂无可复述的信息，等待画面识别…"
        else parts.joinToString("；") + "。"
    }

    private fun clean(note: String): String = note.replace(PREFIX, "").trim()
}
