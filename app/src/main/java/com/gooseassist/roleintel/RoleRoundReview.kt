package com.gooseassist.roleintel

import com.gooseassist.harness.events.GameEvent

/** The notebook must use the same historical boundary for records, conclusions and suggestions. */
data class RoleRoundReview(
    val entries: List<IntelEntry>,
    val claims: List<PlayerClaim>,
    val findings: List<IntelFinding>,
    val skillState: RoleSkillState?,
    val opportunities: List<SkillOpportunity>,
    /** Source records marked FALSE_POSITIVE by the local review ledger, still shown but not derived from. */
    val suppressedEvidenceIds: Set<String> = emptySet(),
) {
    companion object {
        fun build(events: List<GameEvent>, round: Int, roles: Map<String, String>, roleId: String?,
                  throughMs: Long = Long.MAX_VALUE, suppressedEvidenceIds: Set<String> = emptySet()): RoleRoundReview {
            require(round > 0 && throughMs >= 0)
            val history = events.filter { it.round < round || it.round == round && it.offsetMs <= throughMs }
            val currentIds = history.filter { it.round == round }.map { it.id }.toSet()
            val analysis = history.filter { it.id !in suppressedEvidenceIds }
            val rawFindings = RoleIntelAnalysis.findings(history, roles)
                .filter { finding -> finding.evidenceIds.any { it in currentIds } } +
                RoleEvidenceLinks.findings(history, round, throughMs)
            return RoleRoundReview(
                RoleIntelAnalysis.entries(history).filter { it.event.round == round },
                RoleIntelAnalysis.claims(history, roles).filter { it.event.round == round },
                rawFindings.map { if (it.evidenceIds.any { id -> id in suppressedEvidenceIds }) it.copy(disputed = true) else it },
                roleId?.let { SkillStateReducer.build(it, round, analysis, throughMs) },
                RoleIntelAnalysis.opportunities(roleId, round, analysis),
                suppressedEvidenceIds,
            )
        }
    }
}
