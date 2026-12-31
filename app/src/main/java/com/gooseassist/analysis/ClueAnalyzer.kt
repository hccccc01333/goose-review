package com.gooseassist.analysis

import com.gooseassist.data.db.EventEntity

/** 一条可分析的信息：来源角色、动作、主体、结论/地点、回合内时间 */
data class Clue(
    val role: String,
    val action: String,
    val subject: String,
    val value: String,
    val offsetMs: Long,
)

data class ClueReport(
    /** 按人汇总的说法 */
    val claims: List<String>,
    /** 破绽：矛盾说法、短时间跨图等 */
    val suspicions: List<String>,
    /** 轨迹：多次探测/跟踪点连成的路线 */
    val trajectories: List<String>,
    /** 总览 */
    val overview: String,
)

/**
 * 线索分析：把事件备注「【角色·动作】主体 · 结论/地点」解析成结构化信息，
 * 找出前后矛盾的人，并把多次探测点连成轨迹推断走向。
 */
object ClueAnalyzer {

    private val noteRegex = Regex("^【([^】]+)】(.+)$")
    private val sep = Regex("\\s*·\\s*")

    private val claimActions = setOf("验尸", "查验", "互证", "报身份", "收到的信息", "开枪")
    private val trackActions = setOf(
        "探测点", "跟踪方位", "尸体位置", "视野观察", "地图红圈", "红圈位置",
        "出刀点", "击杀", "路人", "目击",
    )

    fun analyze(events: List<EventEntity>): ClueReport {
        val clues = events.mapNotNull { parse(it) }
        if (clues.isEmpty()) {
            return ClueReport(emptyList(), emptyList(), emptyList(), "暂无可分析的角色信息")
        }

        val claims = buildClaims(clues)
        val suspicions = buildSuspicions(clues)
        val trajectories = buildTrajectories(clues)
        return ClueReport(
            claims = claims,
            suspicions = suspicions,
            trajectories = trajectories,
            overview = "共 ${clues.size} 条信息 · 涉及 ${clues.map { it.subject }.filter { it.isNotBlank() }.distinct().size} 人" +
                " · 疑点 ${suspicions.size} 处",
        )
    }

    private fun parse(event: EventEntity): Clue? {
        val m = noteRegex.find(event.note) ?: return null
        val head = m.groupValues[1]
        val detail = m.groupValues[2]
        val headParts = head.split(sep)
        val parts = detail.split(sep).filter { it.isNotBlank() }
        return Clue(
            role = headParts.getOrNull(0) ?: "",
            action = headParts.getOrNull(1) ?: "",
            subject = parts.getOrNull(0) ?: "",
            value = parts.drop(1).joinToString(" · "),
            offsetMs = event.offsetMs,
        )
    }

    private fun buildClaims(clues: List<Clue>): List<String> =
        clues.filter { it.action in claimActions && it.subject.isNotBlank() }
            .groupBy { it.subject }
            .toSortedMap()
            .map { (subject, list) ->
                "$subject：${list.joinToString("、") { "${it.action}=${it.value.ifBlank { "—" }}" }}"
            }

    private fun buildSuspicions(clues: List<Clue>): List<String> {
        val result = mutableListOf<String>()

        // 同一人的身份/结论前后不一致
        clues.filter { it.action in claimActions && it.subject.isNotBlank() }
            .groupBy { it.subject }
            .forEach { (subject, list) ->
                val values = list.map { it.value }.filter { it.isNotBlank() }.distinct()
                if (values.size > 1) {
                    result += "$subject 说法矛盾：${values.joinToString(" / ")}"
                }
            }

        // 短时间内出现在两个不同区域：疑似管道或瞬移
        clues.filter { it.action in trackActions && it.subject.isNotBlank() && it.value.isNotBlank() }
            .groupBy { it.subject }
            .forEach { (subject, list) ->
                val points = list.sortedBy { it.offsetMs }
                for (i in 1 until points.size) {
                    val prev = points[i - 1]
                    val curr = points[i]
                    if (prev.value != curr.value && curr.offsetMs - prev.offsetMs in 0..15_000) {
                        result += "$subject ${curr.offsetMs / 1000}s 内从「${prev.value}」到「${curr.value}」"
                    }
                }
            }
        return result.distinct()
    }

    private fun buildTrajectories(clues: List<Clue>): List<String> =
        clues.filter { it.action in trackActions && it.subject.isNotBlank() && it.value.isNotBlank() }
            .groupBy { it.subject }
            .toSortedMap()
            .map { (subject, list) ->
                val points = list.sortedBy { it.offsetMs }
                "$subject 轨迹：${points.joinToString(" → ") { "${it.value}(${it.offsetMs / 1000}s)" }}"
            }
}
