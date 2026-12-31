package com.gooseassist.analysis

import com.gooseassist.assist.EventType
import com.gooseassist.data.db.EventEntity
import kotlin.math.exp

/** 本地训练样本：特征 + 是否已揭示为非鹅阵营 */
data class LieSample(val player: String, val features: FloatArray, val label: Boolean)

/**
 * 轻量本地怀疑度模型：5 维特征，感知机 + sigmoid。
 * 只用玩家自己的对局样本训练，不上传任何数据。
 */
class LieModel(
    var weights: FloatArray = FloatArray(5) { 0.01f },
    var bias: Float = 0f,
) {

    fun score(features: FloatArray): Float {
        var z = bias
        for (i in features.indices) z += weights[i] * features[i]
        return (1f / (1f + exp(-z))).coerceIn(0f, 1f)
    }

    fun train(samples: List<LieSample>, epochs: Int = 400, learningRate: Float = 0.05f) {
        if (samples.isEmpty()) return
        repeat(epochs) {
            samples.forEach { sample ->
                val pred = score(sample.features)
                val target = if (sample.label) 1f else 0f
                val err = target - pred
                for (i in weights.indices) weights[i] += learningRate * err * sample.features[i]
                bias += learningRate * err
            }
        }
    }

    fun accuracy(samples: List<LieSample>): Float {
        if (samples.isEmpty()) return 0f
        val correct = samples.count { (score(it.features) >= 0.5f) == it.label }
        return correct.toFloat() / samples.size
    }

    companion object {

        /** 从本局事件 + 揭示身份构建训练样本 */
        fun buildSamples(
            events: List<EventEntity>,
            revealedRoles: Map<String, String>,
            nonGooseRoleNames: Set<String>,
        ): List<LieSample> {
            val speeches = events.filter { it.type == EventType.SPEECH.name || it.type == EventType.TRANSCRIPT.name }
            val grouped = speeches.groupBy { parseSpeaker(it.note) }
            val contradictions = ClueAnalyzer.analyze(events).suspicions
            val observes = events.filter { it.type == EventType.OBSERVE.name }

            return grouped.mapNotNull { (player, list) ->
                val role = revealedRoles[player] ?: return@mapNotNull null
                val seconds = list.sumOf { Regex("(\\d+)\\s*秒").find(it.note)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
                val contradictionCount = contradictions.count { it.contains(player) }
                val observeCount = observes.count { it.note.contains(player) }
                LieSample(
                    player = player,
                    features = floatArrayOf(
                        (seconds / 60f).coerceAtMost(1f),
                        (list.size / 10f).coerceAtMost(1f),
                        (contradictionCount / 5f).coerceAtMost(1f),
                        (observeCount / 10f).coerceAtMost(1f),
                        if (role in nonGooseRoleNames) 1f else 0f,
                    ),
                    label = role in nonGooseRoleNames,
                )
            }
        }

        private fun parseSpeaker(note: String): String =
            note.substringBefore("：").substringBefore(" 发言").ifBlank { "未知" }
    }
}
