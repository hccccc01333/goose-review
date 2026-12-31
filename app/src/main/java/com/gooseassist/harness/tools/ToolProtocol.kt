package com.gooseassist.harness.tools

import com.gooseassist.harness.common.EvidenceSource
import org.json.JSONArray
import org.json.JSONObject

/** 兼容旧命名；证据来源的唯一实现见 [EvidenceSource]。 */
typealias FactSource = EvidenceSource

data class Fact(
    val statement: String,
    val source: FactSource,
    val confidence: Float? = null,
)

/** 一个可被模型调用的游戏工具，parameters 使用 JSON Schema。 */
data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: JSONObject,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject()
                .put("name", name)
                .put("description", description)
                .put("parameters", parameters),
        )
}

/** 工具执行结果：contentJson 回传给模型，facts 供本地校验与界面展示。 */
data class ToolResult(
    val toolName: String,
    val ok: Boolean,
    val summary: String,
    val contentJson: String,
    val facts: List<Fact> = emptyList(),
    val empty: Boolean = false,
    val error: String? = null,
)

interface GameTool {
    val spec: ToolSpec
    suspend fun execute(arguments: JSONObject): ToolResult
}

class ToolRegistry(tools: List<GameTool>) {
    private val byName = tools.associateBy { it.spec.name }

    val specs: List<ToolSpec> get() = byName.values.map { it.spec }

    fun specsJson(): JSONArray = JSONArray().apply { specs.forEach { put(it.toJson()) } }

    fun get(name: String): GameTool? = byName[name]

    fun names(): List<String> = byName.keys.toList()
}
