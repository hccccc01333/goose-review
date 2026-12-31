package com.gooseassist.data.llm

import com.gooseassist.detect.CheckResult
import com.gooseassist.detect.PlayerPlate

/** 视觉模型从一帧画面里读出的场景信息 */
data class VlmScene(
    val area: String? = null,
    val tasks: List<String> = emptyList(),
    val plates: List<PlayerPlate> = emptyList(),
    /** round / meeting / result / role / matching */
    val phase: String? = null,
    /** 探测员扫描时地图上的匿名红点：区域 → 数量 */
    val probeDots: Map<String, Int> = emptyMap(),
    /** 每个红点的地图归一化坐标，用于跨扫描轨迹匹配 */
    val probePoints: List<SceneDot> = emptyList(),
    val mediumReading: SceneMedium? = null,
    val bodyChecks: List<SceneBody> = emptyList(),
    val detectiveChecks: List<SceneCheck> = emptyList(),
    val tracks: List<SceneTrack> = emptyList(),
    val sabotages: List<String> = emptyList(),
    val vents: List<String> = emptyList(),
    val report: String? = null,
    val witnesses: List<SceneWitness> = emptyList(),
    val kills: List<SceneKill> = emptyList(),
    val identities: List<SceneIdentity> = emptyList(),
    val taskDone: List<String> = emptyList(),
    val wallSights: List<SceneWallSight> = emptyList(),
)

data class SceneDot(val area: String, val x: Float, val y: Float)

data class SceneMedium(val alive: Int, val dead: Int)

data class SceneBody(val area: String, val role: String)

data class SceneCheck(val target: String, val result: CheckResult)

data class SceneTrack(val target: String, val area: String)

data class SceneWitness(val killer: String, val area: String)

data class SceneKill(val target: String, val area: String)

data class SceneIdentity(val name: String, val role: String)

data class SceneWallSight(val target: String, val area: String)

/**
 * 解析视觉模型的行格式输出。
 * 用行格式而不是 JSON，模型输出抖动时也能尽量多救回几条信息。
 */
object VlmSceneParser {

    fun parse(text: String): VlmScene {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        val area = lines.firstNotNullOfOrNull { valueAfter(it, "区域") }
        val tasks = lines.mapNotNull { valueAfter(it, "任务") }
        val plates = lines.mapNotNull { line ->
            val body = valueAfter(line, "名牌") ?: return@mapNotNull null
            val parts = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            val number = parts.firstOrNull()?.toIntOrNull()?.takeIf { it in 1..15 } ?: return@mapNotNull null
            if (parts.size < 2) return@mapNotNull null
            val color = parts.lastOrNull()?.takeIf { it.length <= 3 && it.toIntOrNull() == null }
            val nameEnd = if (color != null) parts.size - 1 else parts.size
            val name = parts.subList(1, nameEnd).joinToString("").take(10)
            if (name.isBlank()) null else PlayerPlate(number.toString(), name, color)
        }
        val probeDots = lines.mapNotNull { line ->
            val body = valueAfter(line, "红点") ?: return@mapNotNull null
            val parts = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            val count = parts.lastOrNull()?.toIntOrNull()?.takeIf { it in 1..15 }
            val area = (if (count != null) parts.dropLast(1) else parts).joinToString("").take(12)
            if (area.isBlank()) null else area to (count ?: 1)
        }.toMap()
        val probePoints = lines.mapNotNull { line ->
            val body = valueAfter(line, "红点坐标") ?: return@mapNotNull null
            val parts = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.size < 3) return@mapNotNull null
            val x = parts[parts.size - 2].toFloatOrNull() ?: return@mapNotNull null
            val y = parts.last().toFloatOrNull() ?: return@mapNotNull null
            val area = parts.dropLast(2).joinToString("").take(12)
            if (area.isBlank() || x !in 0f..1000f || y !in 0f..1000f) null
            else SceneDot(area, x, y)
        }
        val mediumBody = lines.firstNotNullOfOrNull { valueAfter(it, "通灵") }
        val numbers = mediumBody?.let { Regex("\\d+").findAll(it).map { m -> m.value.toInt() }.toList() }
        val medium = numbers?.takeIf { it.size >= 2 }?.let { SceneMedium(it[0], it[1]) }
        val bodies = lines.mapNotNull { line ->
            val body = valueAfter(line, "验尸") ?: return@mapNotNull null
            val parts = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.size < 2) null else SceneBody(parts[0], parts.drop(1).joinToString(""))
        }
        val checks = lines.mapNotNull { line ->
            val body = valueAfter(line, "查验") ?: return@mapNotNull null
            val parts = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.size < 2) return@mapNotNull null
            val result = when {
                "红刀" in body -> CheckResult.RED
                "白刀" in body -> CheckResult.WHITE
                else -> return@mapNotNull null
            }
            SceneCheck(parts[0], result)
        }
        val tracks = lines.mapNotNull { line ->
            val body = valueAfter(line, "跟踪") ?: return@mapNotNull null
            val parts = body.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.size < 2) null else SceneTrack(parts[0], parts.drop(1).joinToString(""))
        }
        val sabotages = lines.mapNotNull { valueAfter(it, "红圈") }
        val vents = lines.mapNotNull { valueAfter(it, "管道") }
        val report = lines.firstNotNullOfOrNull { valueAfter(it, "报告") }
        val phase = lines.firstNotNullOfOrNull { valueAfter(it, "阶段") }
            ?.lowercase()?.takeIf { it in setOf("round", "meeting", "result", "role", "matching") }
        fun lineParts(prefix: String): List<List<String>> = lines.mapNotNull { line ->
            valueAfter(line, prefix)?.split(Regex("\\s+"))?.filter { it.isNotBlank() }
        }
        val witnesses = lineParts("目击").filter { it.size >= 2 }
            .map { SceneWitness(it[0], it.drop(1).joinToString("")) }
        val kills = lineParts("击倒").filter { it.size >= 2 }
            .map { SceneKill(it[0], it.drop(1).joinToString("")) }
        val identities = lineParts("身份").filter { it.size >= 2 }
            .map { SceneIdentity(it[0], it.drop(1).joinToString("")) }
        val taskDone = lines.mapNotNull { valueAfter(it, "任务完成") }
        val wallSights = lineParts("穿墙").filter { it.size >= 2 }
            .map { SceneWallSight(it[0], it.drop(1).joinToString("")) }
        return VlmScene(
            area, tasks, plates, phase, probeDots, probePoints, medium, bodies, checks,
            tracks, sabotages, vents, report, witnesses, kills, identities,
            taskDone, wallSights,
        )
    }

    private fun valueAfter(line: String, key: String): String? {
        val prefix = "$key:"
        if (!line.startsWith(prefix)) return null
        return line.removePrefix(prefix).trim().takeIf { it.isNotBlank() }
    }
}
