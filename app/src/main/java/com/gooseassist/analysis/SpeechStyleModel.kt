package com.gooseassist.analysis

import com.gooseassist.assist.EventType
import com.gooseassist.data.db.EventEntity
import kotlin.math.ln

/** 一条发言训练样本：玩家 + 转写文字 + 赛后揭示的阵营 */
data class SpeechSample(val player: String, val text: String, val faction: String)

/**
 * 说话风格模型：中文二元分词 + 多项式朴素贝叶斯。
 * 用「转写文字 + 赛后身份牌」训练鹅/鸭/中立三类说法，全在本地。
 */
class SpeechStyleModel(
    val wordCounts: MutableMap<String, MutableMap<String, Int>> = linkedMapOf(),
    val docCounts: MutableMap<String, Int> = linkedMapOf(),
    val tokenTotals: MutableMap<String, Int> = linkedMapOf(),
) {

    fun train(samples: List<SpeechSample>) {
        samples.forEach { s ->
            val tokens = tokenize(s.text)
            if (tokens.isEmpty()) return@forEach
            val bucket = wordCounts.getOrPut(s.faction) { mutableMapOf() }
            tokens.forEach { bucket[it] = (bucket[it] ?: 0) + 1 }
            docCounts[s.faction] = (docCounts[s.faction] ?: 0) + 1
            tokenTotals[s.faction] = (tokenTotals[s.faction] ?: 0) + tokens.size
        }
    }

    /** 返回各阵营的对数后验分数（越大越可能） */
    fun predict(text: String): Map<String, Double> {
        val tokens = tokenize(text)
        if (tokens.isEmpty() || docCounts.isEmpty()) return emptyMap()
        val totalDocs = docCounts.values.sum().toDouble()
        val vocab = wordCounts.values.flatMap { it.keys }.distinct().size.toDouble().coerceAtLeast(1.0)
        val classes = FACTIONS.filter { docCounts.containsKey(it) }
        return classes.associateWith { c ->
            var logP = ln((docCounts[c]!! + 1.0) / (totalDocs + classes.size))
            val total = (tokenTotals[c] ?: 0).toDouble()
            tokens.forEach { token ->
                val count = wordCounts[c]?.get(token) ?: 0
                logP += ln((count + 1.0) / (total + vocab))
            }
            logP
        }
    }

    fun topWords(faction: String, limit: Int = 8): List<Pair<String, Int>> =
        wordCounts[faction]?.entries?.sortedByDescending { it.value }?.take(limit)
            ?.map { it.key to it.value } ?: emptyList()

    fun trainedFactions(): List<String> = FACTIONS.filter { docCounts.containsKey(it) }

    companion object {
        private val FACTIONS = listOf("goose", "duck", "neutral")

        private val STOPWORDS = setOf(
            "的", "了", "是", "我", "你", "他", "她", "在", "就", "都", "也", "这", "那",
            "有", "不", "人", "个", "说", "会", "被", "把", "给", "和", "跟", "还", "没",
            "啊", "吧", "呢", "吗", "自己", "他们", "我们", "你们", "什么", "怎么", "然后",
            "因为", "所以", "但是", "可以", "可能", "觉得", "应该", "就是", "不是", "一个",
            "这个", "那个", "一下", "现在", "知道", "感觉", "没有", "真的", "一起",
        )

        /** 中文按单字+二元组切分，英文数字按词切分 */
        fun tokenize(text: String): List<String> {
            val cleaned = text.replace(Regex("[^\\u4e00-\\u9fa5a-zA-Z0-9]+"), " ")
            val result = mutableListOf<String>()
            cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { seg ->
                if (seg[0] in '0'..'9' || seg[0] in 'a'..'z' || seg[0] in 'A'..'Z') {
                    result.add(seg.lowercase())
                } else {
                    if (seg.length == 1 && seg !in STOPWORDS) result.add(seg)
                    for (i in 0 until seg.length - 1) {
                        val bi = seg.substring(i, i + 2)
                        if (bi !in STOPWORDS) result.add(bi)
                    }
                }
            }
            return result.filterNot { it in STOPWORDS }
        }

        /** 从转写事件 + 揭示身份构建样本 */
        fun buildSamples(
            events: List<EventEntity>,
            revealedRoles: Map<String, String>,
            factionOfRole: (String) -> String?,
        ): List<SpeechSample> =
            events.filter { it.type == EventType.TRANSCRIPT.name }
                .mapNotNull { event ->
                    val speaker = event.note.substringBefore("：").ifBlank { return@mapNotNull null }
                    val text = event.note.substringAfter("：", "").takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    val role = revealedRoles[speaker] ?: return@mapNotNull null
                    val faction = factionOfRole(role) ?: return@mapNotNull null
                    SpeechSample(speaker, text, faction)
                }
    }
}
