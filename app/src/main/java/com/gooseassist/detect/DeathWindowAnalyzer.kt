package com.gooseassist.detect

/**
 * 扫描减少窗口：两次快照间少了点，不能仅凭此证明发生死亡。
 * 把窗口内的目击/名牌列出来，开会时可以直接复述"几点到几点、在哪、见过谁"。
 */
data class DeathWindow(
    val area: String,
    val fromMs: Long,
    val toMs: Long,
    val witnesses: List<String>,
    val dropped: Int,
)

object DeathWindowAnalyzer {

    fun build(
        previous: ScanSnapshot?,
        current: ScanSnapshot,
        encounters: List<Encounter>,
    ): List<DeathWindow> {
        if (previous == null || previous.total <= current.total) return emptyList()
        return (previous.counts.keys + current.counts.keys).distinct()
            .mapNotNull { area ->
                val before = previous.counts[area] ?: 0
                val after = current.counts[area] ?: 0
                if (before <= after) return@mapNotNull null
                val witnesses = encounters.filter { encounter ->
                    encounter.area == area && encounter.atMs in previous.atMs..current.atMs
                }.map { it.name }.distinct()
                DeathWindow(area, previous.atMs, current.atMs, witnesses, before - after)
            }
    }
}
