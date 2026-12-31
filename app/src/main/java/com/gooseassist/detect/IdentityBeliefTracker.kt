package com.gooseassist.detect

/**
 * 身份置信度跨扫描累积：单次目击只能算弱证据（0.5），
 * 多次在同一红点上吻合才会升到可用于复述的阈值；没再看到的推测会缓慢衰减。
 */
class IdentityBeliefTracker(private val threshold: Double = 0.70) {

    private val beliefs = mutableMapOf<String, MutableMap<String, Double>>()

    fun update(
        observations: Map<String, List<IdentityCandidate>>,
    ): Map<String, List<IdentityCandidate>> {
        beliefs.values.forEach { nameMap ->
            nameMap.keys.toList().forEach { name ->
                nameMap[name] = (nameMap.getValue(name) - 0.05).coerceAtLeast(0.0)
            }
        }
        observations.forEach { (dotId, candidates) ->
            val nameMap = beliefs.getOrPut(dotId) { mutableMapOf() }
            candidates.forEach { candidate ->
                val previous = nameMap[candidate.name] ?: 0.0
                nameMap[candidate.name] = if (previous > 0) {
                    (previous + 0.20).coerceAtMost(0.98)
                } else 0.5
            }
        }
        return confirmed()
    }

    fun confirmed(): Map<String, List<IdentityCandidate>> =
        beliefs.entries.mapNotNull { (dotId, nameMap) ->
            val strong = nameMap.filterValues { it >= threshold }
                .map { (name, confidence) -> IdentityCandidate(dotId, name, confidence) }
            if (strong.isEmpty()) null else dotId to strong
        }.toMap()

    fun reset() {
        beliefs.clear()
    }
}
