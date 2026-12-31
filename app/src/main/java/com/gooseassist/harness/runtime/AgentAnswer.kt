package com.gooseassist.harness.runtime

/** 一次工具调用的本地证据摘要，界面据此显示「有记录 / 无记录」。 */
data class AgentEvidence(
    val tool: String,
    val summary: String,
    val factCount: Int,
    val empty: Boolean,
    val ok: Boolean,
)

data class AgentAnswer(
    val text: String,
    /** 至少一个工具返回了非空记录。 */
    val grounded: Boolean,
    /** 模型没有调用任何工具，Runtime 主动拒答。 */
    val refused: Boolean,
    val evidence: List<AgentEvidence>,
    val steps: Int,
    val latencyMs: Long,
    val traceId: String,
    val model: String,
    val error: String? = null,
)
