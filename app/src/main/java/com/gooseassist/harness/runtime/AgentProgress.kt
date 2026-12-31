package com.gooseassist.harness.runtime

enum class AgentStage { MODEL, TOOL }
data class AgentProgress(val stage: AgentStage, val step: Int, val tool: String? = null)
