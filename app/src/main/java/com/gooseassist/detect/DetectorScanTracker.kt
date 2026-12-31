package com.gooseassist.detect

/**
 * 探测员专用：截图里的红点是**匿名**的，只落在地图区域上，不带名字/编号。
 * 所以快照按「区域 → 红点数量」记录，对比相邻两次扫描得到：
 * - 净流动：A 少一个、B 多一个 → 推断有人从 A 走到 B（不指认身份）
 * - 可疑点：总数变少时，红点减少的区域可能就是死亡地点
 */
data class ScanSnapshot(
    val atMs: Long,
    val counts: Map<String, Int>,
) {
    val total: Int get() = counts.values.sum()
}

data class ScanAnalysis(
    /** 本次比上次净增/净减的红点数 */
    val totalChange: Int,
    /** 红点减少的区域（总数下降时按技能说明视为可疑刀点） */
    val suspicious: List<String>,
    /** 匿名流动推断，如「食堂 → 储藏间」 */
    val flows: List<String>,
) {
    fun isEmpty(): Boolean = totalChange == 0 && suspicious.isEmpty() && flows.isEmpty()
}

class DetectorScanTracker {

    private val scans = mutableListOf<ScanSnapshot>()

    /** @return 与上一次扫描的对比；第一次扫描返回 null */
    fun record(snapshot: ScanSnapshot): ScanAnalysis? {
        val prev = scans.lastOrNull()
        scans += snapshot
        if (prev == null) return null

        val decreases = mutableListOf<Pair<String, Int>>()
        val increases = mutableListOf<Pair<String, Int>>()
        (prev.counts.keys + snapshot.counts.keys).distinct().forEach { area ->
            val delta = (snapshot.counts[area] ?: 0) - (prev.counts[area] ?: 0)
            if (delta < 0) decreases += area to -delta
            if (delta > 0) increases += area to delta
        }
        val up = increases.sumOf { it.second }
        val down = decreases.sumOf { it.second }

        // 一减一增配对成流动，不猜测具体是谁
        val remaining = increases.toMutableList()
        val flows = mutableListOf<String>()
        decreases.forEach { (from, count) ->
            var left = count
            while (left > 0 && remaining.isNotEmpty()) {
                val (to, available) = remaining[0]
                val take = minOf(left, available)
                flows += "$from → $to"
                left -= take
                remaining[0] = to to (available - take)
                if (remaining[0].second == 0) remaining.removeAt(0)
            }
        }

        val suspicious = if (down > up) {
            decreases.map { "${it.first}（少 ${it.second} 个红点，可疑）" }
        } else emptyList()

        return ScanAnalysis(up - down, suspicious, flows)
    }

    fun history(): List<ScanSnapshot> = scans.toList()

    fun reset() {
        scans.clear()
    }

    companion object {
        /** VLM 读出的「区域: 数量」直接构建快照 */
        fun fromCounts(atMs: Long, counts: Map<String, Int>): ScanSnapshot =
            ScanSnapshot(atMs, counts.filterValues { it > 0 })

        /** 手动补记：把点过的区域名转成计数 */
        fun fromAreas(atMs: Long, areas: List<String>): ScanSnapshot =
            ScanSnapshot(atMs, areas.filter { it.isNotBlank() }.groupingBy { it }.eachCount())
    }
}
